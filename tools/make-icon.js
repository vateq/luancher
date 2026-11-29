// Draws the Luancher app icon (a green Lua-style planet with its moon on a dark grid tile) as PNG files.
//   node tools/make-icon.js
// Writes launcher-app/build/icon.png (512) and launcher-app/ui/icon-64.png. No dependencies.
'use strict';
const fs = require('fs');
const path = require('path');
const zlib = require('zlib');

function crc32(buf) {
  let c, crc = 0xffffffff;
  for (let n = 0; n < buf.length; n++) {
    c = (crc ^ buf[n]) & 0xff;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    crc = (crc >>> 8) ^ c;
  }
  return (crc ^ 0xffffffff) >>> 0;
}
function chunk(type, data) {
  const len = Buffer.alloc(4); len.writeUInt32BE(data.length);
  const td = Buffer.concat([Buffer.from(type), data]);
  const crc = Buffer.alloc(4); crc.writeUInt32BE(crc32(td));
  return Buffer.concat([len, td, crc]);
}
function png(size, rgba) {
  const raw = Buffer.alloc((size * 4 + 1) * size);
  for (let y = 0; y < size; y++) {
    raw[y * (size * 4 + 1)] = 0;
    rgba.copy(raw, y * (size * 4 + 1) + 1, y * size * 4, (y + 1) * size * 4);
  }
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(size, 0); ihdr.writeUInt32BE(size, 4);
  ihdr[8] = 8; ihdr[9] = 6; ihdr[10] = 0; ihdr[11] = 0; ihdr[12] = 0;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr),
    chunk('IDAT', zlib.deflateSync(raw, { level: 9 })), chunk('IEND', Buffer.alloc(0))]);
}

const mix = (a, b, t) => a + (b - a) * t;
const clamp = (x, a = 0, b = 1) => Math.max(a, Math.min(b, x));
const smooth = (e0, e1, x) => { const t = clamp((x - e0) / (e1 - e0)); return t * t * (3 - 2 * t); };
function over(dst, src, a) { return [mix(dst[0], src[0], a), mix(dst[1], src[1], a), mix(dst[2], src[2], a), dst[3] + (1 - dst[3]) * a]; }

// Signed distance to a rounded square of half size h and radius r (centered at 0).
function sdRoundBox(x, y, h, r) {
  const qx = Math.abs(x) - h + r, qy = Math.abs(y) - h + r;
  return Math.min(Math.max(qx, qy), 0) + Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) - r;
}

// Color of the icon at u, v in [-1, 1] (premultiplied composition on transparent).
function shade(u, v, px) {
  let c = [0, 0, 0, 0];
  const tile = sdRoundBox(u, v, 0.94, 0.26);
  const aa = px * 1.2;
  const inTile = smooth(aa, -aa, tile);
  if (inTile <= 0) return c;
  // background: deep navy with a green glow from the top right
  const g = clamp(1 - Math.hypot(u - 0.55, v + 0.6) / 1.6);
  let bg = [mix(13, 22, g), mix(16, 52, g), mix(24, 44, g)];
  // grid
  const cell = 0.25;
  const gx = Math.abs(((u + 1) / cell) % 1 - 0.5), gy = Math.abs(((v + 1) / cell) % 1 - 0.5);
  const line = Math.max(smooth(0.5 - px * 1.5 / cell, 0.5, gx), smooth(0.5 - px * 1.5 / cell, 0.5, gy));
  const fade = clamp(1.15 - Math.hypot(u, v) * 0.7);
  bg = [mix(bg[0], 61, line * 0.16 * fade), mix(bg[1], 220, line * 0.16 * fade), mix(bg[2], 132, line * 0.16 * fade)];
  // inner border
  const border = smooth(px * 2.5, 0, Math.abs(tile + px * 2)) * 0.5;
  bg = [mix(bg[0], 90, border * 0.5), mix(bg[1], 230, border * 0.5), mix(bg[2], 160, border * 0.5)];
  c = over(c, bg, inTile);

  // glow behind the planet
  const pcx = -0.08, pcy = 0.08, pr = 0.5;
  const dp = Math.hypot(u - pcx, v - pcy);
  const glow = Math.exp(-Math.pow(Math.max(0, dp - pr) / 0.18, 2)) * 0.55;
  c = over(c, [61, 220, 132], glow * inTile * 0.6);

  // planet with a shaded gradient
  const planet = smooth(aa, -aa, dp - pr);
  const t = clamp((u - pcx + (v - pcy)) / (pr * 2) + 0.5);
  let pc = [mix(120, 24, t), mix(255, 160, t), mix(180, 88, t)];
  // the "moon hole" cut into the planet (like the Lua logo)
  const hx = pcx + pr * 0.42, hy = pcy - pr * 0.42, hr = pr * 0.27;
  const hole = smooth(-aa, aa, Math.hypot(u - hx, v - hy) - hr);
  // rim light
  const rim = smooth(pr - px * 6, pr, dp) * 0.35;
  pc = [mix(pc[0], 230, rim), mix(pc[1], 255, rim), mix(pc[2], 240, rim)];
  c = over(c, pc, planet * hole * inTile);

  // orbit ring (dashed arc)
  const orr = 0.74;
  const ring = smooth(px * 2, 0, Math.abs(Math.hypot(u - pcx, v - pcy) - orr) - px * 1.2);
  const ang = Math.atan2(v - pcy, u - pcx);
  const dash = (Math.sin(ang * 14) > -0.2) ? 1 : 0;
  const ringVis = ring * dash * (dp > pr + 0.03 ? 1 : 0) * 0.55;
  c = over(c, [61, 220, 132], ringVis * inTile);

  // moon on the orbit (top right)
  const ma = -Math.PI / 4;
  const mx = pcx + Math.cos(ma) * orr, my = pcy + Math.sin(ma) * orr, mr = 0.13;
  const dm = Math.hypot(u - mx, v - my);
  const mglow = Math.exp(-Math.pow(Math.max(0, dm - mr) / 0.1, 2)) * 0.6;
  c = over(c, [61, 220, 132], mglow * inTile * 0.7);
  const moon = smooth(aa, -aa, dm - mr);
  const mt = clamp((u - mx + (v - my)) / (mr * 2) + 0.5);
  c = over(c, [mix(200, 60, mt), mix(255, 200, mt), mix(225, 120, mt)], moon * inTile);
  return c;
}

function render(size) {
  const ss = 3;
  const buf = Buffer.alloc(size * size * 4);
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      let r = 0, g = 0, b = 0, a = 0;
      for (let sy = 0; sy < ss; sy++) for (let sx = 0; sx < ss; sx++) {
        const u = ((x + (sx + 0.5) / ss) / size) * 2 - 1;
        const v = ((y + (sy + 0.5) / ss) / size) * 2 - 1;
        const c = shade(u, v, 2 / size);
        r += c[0] * c[3]; g += c[1] * c[3]; b += c[2] * c[3]; a += c[3];
      }
      const i = (y * size + x) * 4;
      buf[i] = a ? Math.round(r / a) : 0;
      buf[i + 1] = a ? Math.round(g / a) : 0;
      buf[i + 2] = a ? Math.round(b / a) : 0;
      buf[i + 3] = Math.round((a / (ss * ss)) * 255);
    }
  }
  return png(size, buf);
}

const root = path.join(__dirname, '..', 'launcher-app');
fs.writeFileSync(path.join(root, 'build', 'icon.png'), render(512));
fs.writeFileSync(path.join(root, 'ui', 'icon-64.png'), render(64));
console.log('icons written');
