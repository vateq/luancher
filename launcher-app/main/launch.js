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
    launcher_version: '0.5.2',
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
    if (!event) { if (line.trim()) emit({ level: 'INFO', text: line }); return; }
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

/** Starts the game and streams its output to `onLine`. Returns the child process. */
function start(plan, instance, account, { onLine, onExit }) {
  const cmd = buildCommand(plan, instance, account);
  fs.mkdirSync(paths.logs, { recursive: true });
  const logFile = path.join(paths.logs, `${(arguments[3] && arguments[3].logName) || instance.id}-latest.log`);
  const log = fs.createWriteStream(logFile);
  // The access token never goes into the log file.
  const secret = account && account.accessToken;
  const shown = cmd.args.map(a => (secret && a === secret ? '<token>' : a.length > 300 ? a.slice(0, 300) + '…' : a));
  log.write(`> ${cmd.java} ${shown.join(' ')}\n\n`);

  const child = spawn(cmd.java, cmd.args, { cwd: cmd.cwd, windowsHide: false });
  const pipe = (stream, parse) => {
    let buf = '';
    stream.setEncoding('utf8');
    stream.on('data', chunk => {
      buf += chunk;
      const lines = buf.split(/\r?\n/);
      buf = lines.pop();
      for (const line of lines) parse(line);
    });
  };
  const emit = entry => { log.write(entry.text + '\n'); onLine(entry); };
  pipe(child.stdout, createLogParser(emit));
  pipe(child.stderr, line => emit({ level: 'ERROR', text: line }));
  child.on('error', err => onLine({ level: 'ERROR', text: `[Luancher] Could not start Java: ${err.message}` }));
  child.on('exit', code => { log.end(); onExit(code, logFile); });
  return child;
}

module.exports = { start, buildCommand, offlineUuid };
