'use strict';
// A bounded, read-only ZIP reader for mrpack. No shell, external extractor or
// archive-controlled target paths. Only stored and DEFLATE files are supported.
const fs = require('node:fs/promises');
const zlib = require('node:zlib');
const { Readable } = require('node:stream');
const { component, regular, unsafe } = require('./local-files');

const invalid = 'Invalid or unsupported modpack. Choose a Modrinth .mrpack file.';
const checksum = 'Checksum mismatch. Retry the download.';
function verify(value) { if (!value) throw new Error(invalid); }
function parts(name) {
  if (typeof name !== 'string' || name.length > 1024 || name.includes('\\')) throw new Error(unsafe);
  const items = name.split('/');
  if (items.length > 64) throw new Error(unsafe);
  return items.map(component);
}
async function read(handle, offset, length) {
  const data = Buffer.alloc(length);
  let done = 0;
  while (done < length) {
    const { bytesRead } = await handle.read(data, done, length - done, offset + done);
    verify(bytesRead);
    done += bytesRead;
  }
  return data;
}

async function openZip(file, signal) {
  const stat = await regular(file);
  verify(/\.mrpack$/i.test(file) && stat.size >= 22 && stat.size < 0xffffffff);
  const handle = await fs.open(file, 'r');
  try {
    const tailSize = Math.min(stat.size, 65557);
    const tail = await read(handle, stat.size - tailSize, tailSize);
    const end = tail.lastIndexOf(Buffer.from([80, 75, 5, 6]));
    verify(end >= 0 && end + 22 <= tailSize && end + 22 + tail.readUInt16LE(end + 20) === tailSize);
    const count = tail.readUInt16LE(end + 10), length = tail.readUInt32LE(end + 12), offset = tail.readUInt32LE(end + 16);
    verify(!tail.readUInt32LE(end + 4) && tail.readUInt16LE(end + 8) === count && count <= 20000 &&
      length <= 16 * 1024 * 1024 && offset + length === stat.size - tailSize + end);
    const table = await read(handle, offset, length);
    const entries = new Map(), names = new Set();
    let p = 0;
    for (let i = 0; i < count; i++) {
      signal.throwIfAborted();
      verify(p + 46 <= length && table.readUInt32LE(p) === 0x02014b50);
      const flags = table.readUInt16LE(p + 8), method = table.readUInt16LE(p + 10);
      const crc = table.readUInt32LE(p + 16), compressed = table.readUInt32LE(p + 20), size = table.readUInt32LE(p + 24);
      const n = table.readUInt16LE(p + 28), extra = table.readUInt16LE(p + 30), comment = table.readUInt16LE(p + 32);
      const attr = table.readUInt32LE(p + 38), start = table.readUInt32LE(p + 42);
      const type = (attr >>> 16) & 0xf000;
      verify(n && n <= 1024 && p + 46 + n + extra + comment <= length && !table.readUInt16LE(p + 34) &&
        !(flags & ~0x080e) && [0, 8].includes(method) && (method || size === compressed) &&
        [0, 0x4000, 0x8000].includes(type) && !(attr & 1024) && start + 30 + compressed <= offset);
      const raw = table.subarray(p + 46, p + 46 + n);
      let name;
      try { name = new TextDecoder('utf-8', { fatal: true }).decode(raw); } catch { throw new Error(invalid); }
      const dir = name.endsWith('/');
      parts(dir ? name.slice(0, -1) : name);
      verify(!names.has(name.toLowerCase()));
      names.add(name.toLowerCase());
      if (!dir) entries.set(name, { name, raw, start, compressed, size, method, flags, crc });
      p += 46 + n + extra + comment;
    }
    verify(p === length);
    async function *content(entry) {
      signal.throwIfAborted();
      const { start, compressed, size, method, flags, raw } = entry;
      const header = await read(handle, start, 30);
      const n = header.readUInt16LE(26);
      const data = start + 30 + n + header.readUInt16LE(28);
      verify(header.readUInt32LE(0) === 0x04034b50 && header.readUInt16LE(6) === flags &&
        header.readUInt16LE(8) === method && data + compressed <= offset &&
        n === raw.length && raw.equals(await read(handle, start + 30, n)));
      if (!(flags & 8)) verify(header.readUInt32LE(14) === entry.crc && header.readUInt32LE(18) === compressed &&
        header.readUInt32LE(22) === size);
      async function *chunks() {
        for (let i = 0; i < compressed; i += 65536) {
          signal.throwIfAborted();
          yield await read(handle, data + i, Math.min(65536, compressed - i));
        }
      }
      const source = Readable.from(chunks(), { objectMode: false });
      const decoded = method ? source.compose(zlib.createInflateRaw(), { signal }) : source;
      let crc = 0, bytes = 0;
      try {
        for await (const chunk of decoded) {
          signal.throwIfAborted();
          bytes += chunk.length;
          verify(bytes <= size);
          crc = zlib.crc32(chunk, crc);
          yield chunk;
        }
      } catch (e) {
        if (e.code?.startsWith('Z_')) throw new Error(invalid);
        throw e;
      } finally { source.destroy(); }
      if (bytes !== size || crc !== entry.crc) throw new Error(checksum);
    }
    return { entries, content, close: () => handle.close() };
  } catch (e) { await handle.close(); throw e; }
}

module.exports = { openZip, parts, invalid, checksum, verify };
