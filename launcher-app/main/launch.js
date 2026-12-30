'use strict';
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { spawn } = require('child_process');
const paths = require('./paths');
const { expandArguments } = require('./rules');

/** Same UUID the vanilla server computes for offline players (UUID v3 of "OfflinePlayer:<name>"). */
function offlineUuid(name) {
  const md5 = crypto.createHash('md5').update('OfflinePlayer:' + name, 'utf8').digest();
  md5[6] = (md5[6] & 0x0f) | 0x30;
  md5[8] = (md5[8] & 0x3f) | 0x80;
  return md5.toString('hex');
}

function buildCommand(plan, instance, account) {
  const { vanilla, fabric, libraries, clientJar, java, gameDir, logConfig } = plan;
  const sep = path.delimiter;
  const nativesDir = path.join(gameDir, '.natives');
  fs.mkdirSync(nativesDir, { recursive: true });

  const classpath = libraries.filter(l => !l.native).map(l => path.join(paths.libraries, l.path));
  classpath.push(clientJar);

  const versionName = fabric ? fabric.id : vanilla.id;
  const width = instance.width || 1280;
  const height = instance.height || 720;
  const name = (account && account.name) || 'Player';
  const online = account && account.type === 'msa' && account.accessToken;
  const vars = {
    auth_player_name: name,
    version_name: versionName,
    game_directory: gameDir,
    assets_root: paths.assets,
    assets_index_name: vanilla.assetIndex.id,
    auth_uuid: online ? account.uuid : offlineUuid(name),
    auth_access_token: online ? account.accessToken : '0',
    clientid: '0',
    auth_xuid: online ? (account.xuid || '0') : '0',
    user_type: online ? 'msa' : 'legacy',
    version_type: 'Luancher',
    natives_directory: nativesDir,
    launcher_name: 'Luancher',
    launcher_version: '0.6.0',
    classpath: classpath.join(sep),
    classpath_separator: sep,
    library_directory: paths.libraries,
    resolution_width: String(width),
    resolution_height: String(height),
  };
  // Only features we actually provide are enabled. Quick play stays off, which fixes the old crash.
  const features = { has_custom_resolution: true, is_demo_user: false };

  const memory = Math.max(1024, instance.memoryMb || 4096);
  const jvm = [
    `-Xmx${memory}M`,
    `-Xms${Math.min(memory, 1024)}M`,
    ...expandArguments(vanilla.arguments.jvm, vars, features),
    ...(fabric ? expandArguments(fabric.arguments && fabric.arguments.jvm, vars, features) : []),
  ];
  if (logConfig) jvm.push(logConfig.argument.replace('${path}', logConfig.path));
  if (instance.jvmArgs) jvm.push(...instance.jvmArgs.split(/\s+/).filter(Boolean));

  const game = [
    ...expandArguments(vanilla.arguments.game, vars, features),
    ...(fabric ? expandArguments(fabric.arguments && fabric.arguments.game, vars, features) : []),
  ];
  const mainClass = fabric ? fabric.mainClass : vanilla.mainClass;
  return { java, args: [...jvm, mainClass, ...game], cwd: gameDir };
}

/**
 * The vanilla log4j config prints XML events to stdout. This turns them back into readable
 * lines like "12:00:01 [Render thread/INFO] Minecraft: message". Plain lines pass through.
 */
function createLogParser(emit) {
  let event = null;
  let inThrowable = false;
  return line => {
    const start = line.match(/<log4j:Event logger="([^"]*)" timestamp="(\d+)" level="([^"]*)" thread="([^"]*)"/);
    if (start) {
      event = { logger: start[1].split('.').pop(), time: Number(start[2]), level: start[3], thread: start[4], message: [], throwable: [] };
      return;
    }
    if (!event) {
      const level = /\[[^\]]*\/(INFO|ERROR|FATAL|WARN|DEBUG)\]/.exec(line)?.[1] || 'INFO';
      if (line.trim()) emit({ level, text: line });
      return;
    }
    if (line.includes('</log4j:Event>')) {
      const t = new Date(event.time).toTimeString().slice(0, 8);
      const text = `${t} [${event.thread}/${event.level}] ${event.logger}: ${event.message.join('\n')}`;
      emit({ level: event.level, text: event.throwable.length ? text + '\n' + event.throwable.join('\n') : text });
      event = null;
      inThrowable = false;
      return;
    }
    const target = () => (inThrowable ? event.throwable : event.message);
    let s = line;
    if (s.includes('<log4j:Throwable>')) { inThrowable = true; s = s.replace(/.*<log4j:Throwable>/, ''); }
    else if (s.includes('<log4j:Message>')) { inThrowable = false; s = s.replace(/.*<log4j:Message>/, ''); }
    s = s.replace('<![CDATA[', '').replace(/\]\]>.*$/, '').replace(/<\/log4j:(Message|Throwable)>/, '');
    if (s.trim() !== '' || target().length) target().push(s);
  };
}

// Mask individual credential values. A log message describing a token error
// or mentioning a cookie must still be readable, including text after a value.
function redact(text, secret) {
  const safe = secret ? text.replaceAll(secret, '<token>') : text;
  return safe
    .replace(/\beyJ[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]{2,}\.[A-Za-z0-9_-]{8,}/g, '<redacted>')
    .replace(/(\bBearer[ \t]+)[\w~+/-](?:[\w~+./-]{14,}[\w~+/-])={0,2}/gi, '$1<redacted>')
    .replace(/(\b(?:(?:access|refresh|id)[_-]?token|token|authorization|x-api-key|api[_-]?key|key|password|(?:client[_-]?)?secret|cookie|sid|session(?:[_-]?id)?)["']?[ \t]*[:=][ \t]*["']?)([\w~+/-][\w~+./-]{14,}[\w~+/-]={0,2})/gi,
      (match, label, value) => {
        const sample = value.slice(0, 128);
        const hex = /^[a-f\d]{24,}$/i.test(sample) && /[a-f]/i.test(sample);
        const mixedCase = /[a-z]/.test(sample) && /[A-Z]{2}|[a-z][A-Z][a-z][A-Z]/.test(sample);
        const mixed = mixedCase || (/[a-z]/i.test(sample) && /\d/.test(sample));
        return hex || (mixed && new Set(sample).size >= 7) ? label + '<redacted>' : match;
      });
}

/** Starts the game and streams its output to `onLine`. Returns the child process. */
function start(plan, instance, account, { onLine, onExit }) {
  const cmd = buildCommand(plan, instance, account);
  fs.mkdirSync(paths.logs, { recursive: true });
  const logFile = path.join(paths.logs, `${(arguments[3] && arguments[3].logName) || instance.id}-latest.log`);
  const log = fs.createWriteStream(logFile);
  log.on('error', () => onLine({ level: 'WARN', text: '[Luancher] Cannot write game log. Check free disk space and permissions.' }));
  // The access token never goes into the log file.
  const secret = account && account.accessToken;
  // JVM options may contain arbitrary user-provided credentials.
  log.write('> ' + redact(cmd.java, secret) + '\n\n');

  let child;
  try { child = spawn(cmd.java, cmd.args, { cwd: cmd.cwd, windowsHide: false }); }
  catch { log.end(); throw new Error('Java could not start. Check Custom Java and JVM arguments.'); }
  const pipe = (stream, parse) => {
    let buf = '';
    stream.setEncoding('utf8');
    stream.on('data', chunk => {
      buf += chunk;
      const lines = buf.split(/\r?\n/);
      buf = lines.pop();
      for (const line of lines) parse(line);
    });
    stream.on('end', () => { if (buf) parse(buf); });
  };
  const emit = entry => {
    entry.text = redact(entry.text, secret);
    if (!log.destroyed) log.write(entry.text + '\n');
    onLine(entry);
  };
  pipe(child.stdout, createLogParser(emit));
  pipe(child.stderr, line => emit({ level: 'ERROR', text: line }));
  child.once('error', () => emit({ level: 'ERROR', text: '[Luancher] Java could not start. Check Custom Java and JVM arguments.' }));
  // A failed spawn may never emit exit. close also waits for the last stderr chunks.
  child.once('close', code => { log.end(); onExit(code, logFile); });
  return child;
}

module.exports = { start, buildCommand, offlineUuid, redact };
