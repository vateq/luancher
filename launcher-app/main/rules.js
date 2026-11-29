'use strict';

const OS_NAME = process.platform === 'win32' ? 'windows' : process.platform === 'darwin' ? 'osx' : 'linux';
const OS_ARCH = process.arch === 'ia32' ? 'x86' : process.arch;

/**
 * Evaluates Mojang's `rules` array. With no rules the entry is allowed. Otherwise it starts
 * disallowed and each matching rule sets the result to its action. A rule matches only when its
 * `os` block and every listed feature match exactly.
 */
function rulesAllow(rules, features = {}) {
  if (!rules || rules.length === 0) return true;
  let allowed = false;
  for (const rule of rules) {
    let matches = true;
    if (rule.os) {
      if (rule.os.name && rule.os.name !== OS_NAME) matches = false;
      if (rule.os.arch && rule.os.arch !== OS_ARCH) matches = false;
    }
    if (rule.features) {
      for (const [key, value] of Object.entries(rule.features)) {
        if (Boolean(features[key]) !== Boolean(value)) matches = false;
      }
    }
    if (matches) allowed = rule.action === 'allow';
  }
  return allowed;
}

/** Expands a version JSON `arguments.game`/`arguments.jvm` array (or legacy string). */
function expandArguments(list, vars, features) {
  if (!list) return [];
  if (typeof list === 'string') list = list.split(' ');
  const out = [];
  for (const entry of list) {
    if (typeof entry === 'string') {
      out.push(substitute(entry, vars));
    } else if (rulesAllow(entry.rules, features)) {
      const values = Array.isArray(entry.value) ? entry.value : [entry.value];
      for (const v of values) out.push(substitute(v, vars));
    }
  }
  return out;
}

function substitute(value, vars) {
  return value.replace(/\$\{([a-zA-Z0-9_]+)\}/g, (match, key) => (key in vars ? vars[key] : match));
}

/** Converts maven coordinates group:artifact:version[:classifier][@ext] into a relative path. */
function mavenPath(name) {
  let ext = 'jar';
  if (name.includes('@')) {
    [name, ext] = name.split('@');
  }
  const [group, artifact, version, classifier] = name.split(':');
  const file = `${artifact}-${version}${classifier ? '-' + classifier : ''}.${ext}`;
  return `${group.replace(/\./g, '/')}/${artifact}/${version}/${file}`;
}

/** Key used to de-duplicate libraries: group:artifact[:classifier]. */
function libraryKey(name) {
  const parts = name.split('@')[0].split(':');
  return [parts[0], parts[1], parts[3]].filter(Boolean).join(':');
}

module.exports = { rulesAllow, expandArguments, mavenPath, libraryKey, OS_NAME };
