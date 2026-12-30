"""Generates the Lua API reference (docs/LUA-API.md) and the editor completions (completions.txt)
straight from the mod's Lua sources, so the docs never drift from the code.

    python tools/gen_api.py  # all outputs including LUANCHER-FULL.md
    python tools/gen_api.py --docs-only  # skip mod and block editor outputs

Inputs:  lua-mod/src/main/resources/assets/luancher/lua/{services,ui,prelude,enums}.lua
         docs/guide.md (hand-written part of the reference) and tools/completions-head.txt
Outputs: docs/LUA-API.md, launcher-app/resources/docs/LUA-API.md, completions.txt in the mod,
         vscode-luancher/data/completions.txt (when the folder exists)
"""
import os
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import re
import api_metadata as meta
import hidden_api
import packet_names

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LUA = os.path.join(ROOT, 'lua-mod', 'src', 'main', 'resources', 'assets', 'luancher', 'lua')

SERVICE_START = re.compile(r'^(?:local\s+)?(?:(\w+)\s*=\s*)?(?:I\.)?service\("(\w+)"')
FUNC = re.compile(r'^  (\w+) = function\(([^)]*)\)')
FACTORY = re.compile(r'^  (\w+) = (mod|packet)\((.*)\),?\s*$')
ALIAS = re.compile(r'^  (\w+) = ([A-Za-z_][\w.]*),\s*$')
EXTRA = re.compile(r'^(?:Services\.)?(\w+)\.(\w+) = function\(([^)]*)\)')
EXTRA_SIGNAL = re.compile(r'^\s*(?:Services\.)?(\w+)\.(\w+) = (\w+|Signal\.new\(.*\)|eventSignal\(.*\)|Services\.EventService\.On\w+)\s*$')
# Services.GameService.Title = Title: a table of functions inside a service (Title.Get, Title.Set...)
NESTED = re.compile(r'^(?:Services\.)?(\w+)\.(\w+) = (\w+)\s*$')
METHOD = re.compile(r'^function (\w+)([:.])(\w+)\(([^)]*)\)')
COMMENT = re.compile(r'^\s*-- ?(.*)$')
# -- @field Block.Faces: text   (a field of an object, documented next to its methods)
FIELD = re.compile(r'^\s*-- ?@field\s+(\w+)\.(\w+)(?:\s*\(([^)]*)\))?\s*:\s*(.*)$')
# -- @method Item:Select(): text   (a method defined inside a table, which the patterns below cannot see)
METHOD_TAG = re.compile(r'^\s*-- ?@method\s+(\w+)([:.])(\w+)\(([^)]*)\)\s*:\s*(.*)$')
INDENTED_METHOD = re.compile(r'^\s+function ([A-Z]\w*)([:.])(\w+)\(([^)]*)\)')
MT_METHOD = re.compile(r'^(\w+)\.__index\.(\w+) = function\(\w+,?\s*([^)]*)\)')
# internal table names -> the name scripts know the object by
CLASS_NAMES = {'DialogObj': 'Dialog', 'ItemMT': 'Item'}
LOCAL_FN = re.compile(r'^local function (\w+)\(([^)]*)\)')


def read(name):
    with open(os.path.join(LUA, name), encoding='utf-8') as f:
        return f.read().split('\n')


def clean_params(p):
    p = p.strip()
    parts = [x.strip() for x in p.split(',') if x.strip()]
    if parts and parts[0] in ('self', '_'):
        parts = parts[1:]
    if len(parts) > 1 and parts[-1] == 'extra':   # the colon-call helper argument
        parts = parts[:-1]
    out = ', '.join(parts)
    if out.startswith('a, b, c'):
        out = 'pos or x, y, z' + out[7:]
    elif out == 'a, b':
        out = 'x, y'
    return out


def body_of(lines, i):
    """The lines of the function that starts on line i (until the next entry of the table or the end of it)."""
    out = [lines[i]]
    for line in lines[i + 1:i + 60]:
        if FUNC.match(line) or re.match(r'^}\)', line) or re.match(r'^  \w+ = ', line) or re.match(r'^(local )?function ', line):
            break
        out.append(line)
    return '\n'.join(out)


def mark_optional(params, body):
    """Adds ? to parameters the function treats as optional (p or default, p == nil, if p then...)."""
    if not params or params in ('...', 'on'):
        return params
    out = []
    for p in [x.strip() for x in params.split(',')]:
        name = re.sub(r'\W', '', p.split(' ')[0])
        if name and not p.endswith('?') and re.search(
                r'\b%s\s+or\b|\b%s\s*[=~]=\s*nil\b|\bnot\s+%s\b|\bif\s+%s\s+then\b|\b%s\s+and\b|\btype\(%s\)\s*~=|\(%s\)\s+or\b|\b%s\s*~=\s*false' % ((re.escape(name),) * 8), body):
            p += '?'
        out.append(p)
    return ', '.join(out)


def words(name):
    return re.sub(r'(?<=[a-z0-9])(?=[A-Z])', ' ', name).lower()


def explain(fn, params):
    """A short explanation for functions without a comment, from their name."""
    w = words(fn).split(' ')
    rest = ' '.join(w[1:])
    verb = w[0]
    if verb == 'get':
        return 'Returns the ' + rest + '.' if rest else 'Returns the value.'
    if verb == 'set':
        return 'Sets the ' + rest + '.'
    if verb in ('is', 'has', 'can'):
        return 'true when ' + ('it ' if verb != 'can' else 'you can ') + (verb + ' ' if verb != 'is' else 'is ') + rest + '.'
    if verb == 'find':
        return 'Finds ' + rest + ' (nil when there is none).'
    if verb in ('start', 'stop', 'clear', 'reset', 'remove', 'add', 'show', 'hide', 'open', 'close', 'toggle', 'send', 'play'):
        return verb.capitalize() + 's ' + (rest or 'it') + '.'
    if verb == 'on':
        return 'Event: fires on ' + rest + '.'
    return words(fn).capitalize() + '.'


def documented_args(fn, params, desc):
    """Use a declaration's own signature comment, including optional and overloaded arguments."""
    # A default in a source signature (pitch?=1, loop?=false) marks an optional
    # argument. Preserve the defaults in prose, not in the parameter labels.
    desc = re.sub(r'\?=(?:-?\d+(?:\.\d+)?|true|false)(?=[,)])', '?', desc)
    sig = re.match(r'^(?:\w+[.:])?' + re.escape(fn) + r'\(([\w\s,?.]*)\)(?:\s*:|\s+)', desc)
    # A wrapper may take varargs, optional x/y/z coordinates or a colon-call helper.
    overload = (params.endswith((', seen', ', b2')) or params == '...' or 'a, b, c' in params
                or (params.startswith('pos or x, y, z') and sig and sig[1].startswith('target')))
    if sig and sig[1] and params and (overload or sig[1].count(',') == params.count(',')) and not re.search(
            r'\b(?:Enum\.|\d|true\b|false\b|nil\b)', sig[1]):
        args = re.sub(r'\b(\w+) or id\b', r'\1OrId', sig[1])
        if all(re.fullmatch(r'(?:[a-zA-Z_]\w*(?: or \w+)?\??|\.\.\.)', p.strip()) for p in args.split(',')):
            return args
    if desc.startswith(fn + '({'):
        # A table literal in the documentation is a single argument.
        if params.rstrip('?') in ('opts', 'options'):
            return 'options?' if params.endswith('?') or '}?)' in desc else 'options'
        if params.rstrip('?') == 'o' and 'since =' in desc:
            return 'filter' + ('?' if params.endswith('?') else '')
    return params


def function_signature(fn, params, desc):
    """Keep overloaded examples as descriptions. A shorter example must not hide a parameter."""
    args = documented_args(fn, params, desc)
    sig = re.match(r'^(?:\w+\.)?' + re.escape(fn) + r'\(([\w\s,?.]*)\)\s*:\s*(.*)$', desc)
    if sig and args == re.sub(r'\b(\w+) or id\b', r'\1OrId', sig[1]):
        desc = sig[2]
    return args, desc or explain(fn, args)


def collect(lines, services, methods, nested=None, fields=None):
    var_to_service = {}
    # local functions with their comment, for aliases like IsMouseButtonDown = isMouseButtonDown
    local_fns = {}
    pending = []
    for line in lines:
        fm = LOCAL_FN.match(line)
        if fm:
            local_fns[fm.group(1)] = (fm.group(2), ' '.join(pending).strip())
        c = COMMENT.match(line)
        pending = pending + [c.group(1).strip()] if c and not FIELD.match(line) else []
    current = None
    comment = []
    signals = set()
    for i, line in enumerate(lines):
        if re.match(r'^\s*local\s+\w+(\s*,\s*\w+)*\s*=\s*(?:Signal\.new|(?:barSignal|I\.packetSignal)\()', line) or re.match(r'^\s*\w+(?:\s*,\s*\w+)*\s*=\s*(?:Signal\.new|(?:barSignal|I\.packetSignal)\()', line):
            for n in re.findall(r'(\w+)\s*(?:,|=)', line.split('=')[0] + '='):
                signals.add(n)
        xm = re.match(r'^I\.extend\((?:Services\.)?(\w+),\s*\{\s*$', line)
        if xm and xm.group(1) in var_to_service:
            current = var_to_service[xm.group(1)]
            comment = []
            continue
        m = SERVICE_START.match(line)
        if m:
            var, name = m.group(1), m.group(2)
            current = name
            services.setdefault(name, {'items': [], 'about': ' '.join(comment)})
            if var:
                var_to_service[var] = name
            var_to_service[name] = name
            comment = []
            continue
        if current and re.match(r'^}\)', line):
            current = None
            comment = []
            continue
        mt = METHOD_TAG.match(line)
        if mt:
            methods.setdefault(mt.group(1), []).append((mt.group(3), mt.group(4).strip(), mt.group(2), mt.group(5).strip()))
            continue
        fd = FIELD.match(line)
        if fd:
            if fields is not None:
                fields.setdefault(fd.group(1), []).append((fd.group(2), (fd.group(3) or '').strip(), fd.group(4).strip()))
            continue
        c = COMMENT.match(line)
        if c and not line.strip().startswith('---'):
            comment.append(c.group(1).strip())
            continue
        desc = ' '.join(comment).strip()
        if current:
            fm = FUNC.match(line)
            if fm:
                params = mark_optional(clean_params(fm.group(2)), body_of(lines, i))
                services[current]['items'].append(('fn', fm[1], *function_signature(fm[1], params, desc)))
            else:
                inline_signal = re.match(r'^  (\w+) = (?:Signal\.new|eventSignal|barSignal|I\.packetSignal)\(', line)
                if inline_signal:
                    services[current]['items'].append(('event', inline_signal[1], '', desc))
                    comment = []
                    continue
                fa = FACTORY.match(line)
                if fa:
                    if fa.group(2) == 'mod':
                        services[current]['items'].append(('fn', fa.group(1), 'on', desc or 'true / number turns it on, false / nil turns it off'))
                    else:
                        args = re.findall(r'"([^"]*)"', fa.group(3))
                        services[current]['items'].append(('fn', fa.group(1), '...', desc or (args[2] if len(args) > 2 else '')))
                else:
                    am = ALIAS.match(line)
                    if am:
                        kind = 'event' if am.group(2) in signals or am.group(1).startswith('On') else 'alias'
                        if kind == 'alias' and am.group(2) in local_fns:
                            params, ldesc = local_fns[am.group(2)]
                            ldesc = desc or ldesc
                            sig = re.match(r'^(?:\w+\.)?%s\(([\w\s,?.]*)\)\s*:\s*(.*)$' % re.escape(am.group(1)), ldesc)
                            if sig:
                                params, ldesc = sig.group(1), sig.group(2)
                            services[current]['items'].append(('fn', am.group(1), clean_params(params), ldesc or explain(am.group(1), params)))
                        else:
                            services[current]['items'].append((kind, am.group(1), am.group(2), desc))
        else:
            em = EXTRA.match(line)
            if em and em.group(1) in var_to_service:
                params = clean_params(em.group(3))
                services[var_to_service[em[1]]]['items'].append(('fn', em[2], *function_signature(em[2], params, desc)))
            else:
                sm = EXTRA_SIGNAL.match(line)
                if sm and sm.group(1) in var_to_service and (sm.group(3) in signals or sm.group(3).startswith('Signal.new') or sm.group(3).startswith('eventSignal(') or sm.group(3).startswith('Services.EventService.On')):
                    services[var_to_service[sm.group(1)]]['items'].append(('event', sm.group(2), '', desc))
                else:
                    nm = NESTED.match(line)
                    if nm is not None and nested is not None and nm.group(1) in var_to_service and nm.group(2)[:1].isupper():
                        nested.append((var_to_service[nm.group(1)], nm.group(2), nm.group(3), desc))
                mm = METHOD.match(line) or INDENTED_METHOD.match(line)
                # Both tables are private to the bootstrap, including any Lua wrappers.
                if mm and mm.group(1) not in ('I', 'native'):
                    params = documented_args(mm.group(3), clean_params(mm.group(4)), desc)
                    methods.setdefault(mm.group(1), []).append((mm.group(3), params, mm.group(2), desc))
                else:
                    im = MT_METHOD.match(line)
                    if im:
                        params = clean_params(im.group(3))
                        sig = re.match(r'^(?:\w+[:.])?%s\(([\w\s,?.]*)\)\s*:\s*(.*)$' % re.escape(im.group(2)), desc)
                        d = desc
                        if sig:
                            params, d = sig.group(1), sig.group(2)
                        methods.setdefault(im.group(1), []).append((im.group(2), params, ':', d))
        if line.strip() == '' or not c:
            comment = []


OBJ_VAR = {'Block': 'block', 'Entity': 'entity', 'Face': 'face', 'Item': 'item', 'Dialog': 'dialog', 'Hitbox': 'hitbox',
           'RaycastResult': 'hit', 'Packet': 'packet', 'PacketHook': 'hook', 'Inst': 'element', 'Vector3': 'vector', 'Vector2': 'vector',
           'Color3': 'color', 'LocalPlayer': 'player', 'JavaObject': 'object', 'BillboardMethods': 'billboard',
           'string': 'text', 'PacketRecord': 'packet', 'PacketInfo': 'info'}


def first_sentence(s, n=90):
    s = s.strip()
    if not s:
        return ''
    m = re.split(r'(?<=[.!?])\s', s, maxsplit=1)
    s = m[0]
    return s if len(s) <= n else s[:n - 1] + '…'


def method_list(methods):
    """One page with every method of every object, e.g. block:Break(). It closes the guide."""
    out = ['## All methods', '', 'Every method you can call on an object, with a colon: `block:Break()`, `packet:Cancel()`, `entity:Attack()`. '
           'Select one in **Docs → Reference** for an example.', '']
    for cls in sorted(methods, key=str.lower):
        rows = [m for m in methods[cls] if m[2] == ':' and not m[0].startswith('_')]
        if not rows:
            continue
        name = OBJ_VAR.get(cls, cls[0].lower() + cls[1:])
        out += ['### ' + name, '', '| Method | What it does |', '|---|---|']
        for fn, params, _, desc in rows:
            out.append('| `%s:%s(%s)` | %s |' % (name, fn, params, desc.replace('|', '/')))
        out.append('')
    return '\n'.join(out).rstrip('\n')


def main():
    services, methods, nested, fields = {}, {}, [], {}
    for f in ('services.lua', 'ui.lua', 'prelude.lua'):
        collect(read(f), services, methods, nested, fields)
    # Tables of functions inside a service: Services.GameService.Title.Get(), Services.Luancher.MLua.Run(code)
    for svc, field, var, desc in nested:
        if var not in methods:
            continue
        services[svc]['items'].append(('table', field, '', desc))
        for fn, params, sep, d in methods.pop(var):
            services[svc]['items'].append(('fn', field + '.' + fn, params, d))
    for old, new in CLASS_NAMES.items():
        if old in methods:
            methods.setdefault(new, [])[:0] = methods.pop(old)
        if old in fields:
            fields.setdefault(new, [])[:0] = fields.pop(old)
    # Signals with their own Fire (OnConsoleLog:Fire) are not object methods for scripts.
    for k in [k for k in methods if k.startswith('On')]:
        methods.pop(k)

    # dedupe (later definitions of the same name replace earlier ones, order kept)
    for s in services.values():
        seen = {}
        for it in s['items']:
            seen[it[1]] = it
        s['items'] = [seen[k] for k in dict.fromkeys(it[1] for it in s['items'])]

    enum_lines = read('enums.lua')
    enum_types = []
    for line in enum_lines:
        m = re.search(r'(\w+) = (?:staticEnum|registryEnum)\("(\w+)"', line) or re.search(r'local (\w+)[\w, ]* = staticEnum\("(\w+)"', line)
        if m and m.group(2) not in enum_types:
            enum_types.append(m.group(2))
        if re.match(r'^\s*Packet = packetEnum\(\)', line) and 'Packet' not in enum_types:
            enum_types.append('Packet')

    enum_members = meta.enum_members('\n'.join(enum_lines))
    docs_only = '--docs-only' in sys.argv
    # ---------------------------------------------------------------- completions.txt
    head = open(os.path.join(ROOT, 'tools', 'completions-head.txt'), encoding='utf-8').read().rstrip('\n')
    meta.enrich(services, methods, fields, '\n'.join(read('services.lua')), head, '\n'.join(read('ui.lua')))
    # Preserve fields removed from completion for diagnostics on old scripts.
    packet_fields = {field for field, _, _ in fields.get('Packet', [])}
    legacy = hidden_api.split(services, methods, fields)
    legacy.extend('Packet.' + field for field in sorted(packet_fields - {f[0] for f in fields.get('Packet', [])}))
    out = head.splitlines()
    for name in sorted(services):
        out.append('Services.%s|%s' % (name, first_sentence(services[name]['about'], 40) or 'service'))
        for kind, fn, params, desc in services[name]['items']:
            if kind == 'fn':
                out.append('Services.%s.%s|(%s) %s' % (name, fn, params, desc[:400].replace("|", "/")))
            elif kind == 'event':
                out.append('Services.%s.%s|event: :Connect(function(%s) end) %s' % (name, fn, params, desc.replace('|', '/')))
            elif kind == 'field':
                out.append('Services.%s.%s|field (%s): %s' % (name, fn, params, desc))
            elif kind == 'table':
                out.append('Services.%s.%s|%s' % (name, fn, desc[:400].replace("|", "/") or 'functions'))
    for cls in sorted(methods):
        for fn, params, sep, desc in methods[cls]:
            if cls in ('Signal', 'Connection') and fn.startswith('_'):
                continue
            row = '%s%s%s|(%s) %s' % (cls, sep, fn, params, desc[:400].replace("|", "/"))
            if desc or not any(r.startswith(cls + sep + fn + '|') for r in head.splitlines()):
                out.append(row)
    for cls in sorted(fields):
        for fn, typ, desc in fields[cls]:
            out.append('%s.%s|field%s: %s' % (cls, fn, (' (' + typ + ')') if typ else '', desc[:400].replace("|", "/")))
    for t in enum_types:
        out.append('Enum.%s|enum' % t)
        out.append('Enum.%s.GetEnumItems|() All current values.' % t)
        if t in enum_members or t == 'Packet':
            out.append('Enum.%s:FromValue|(value) Matching enum item or nil.' % t)
        for key, value in enum_members.get(t, {}).items():
            out.append(f'Enum.{t}.{key}|{t} = {value}')
        if t == 'Packet':
            out.extend(packet_names.completions())
    # Every item, block, entity and effect of the game (Enum.Entities.Player ...), from tools/registry-names.txt.
    kinds = {'Items': 'item', 'Blocks': 'block', 'Entities': 'entity', 'Effects': 'effect'}
    registry_members = {}
    have = set(r.split('|')[0] for r in out)
    reg = os.path.join(ROOT, 'tools', 'registry-names.txt')
    if os.path.exists(reg):
        for row in open(reg, encoding='utf-8'):
            row = row.strip()
            if not row or row.startswith('#'):
                continue
            enum, field = row.split(' ')
            pretty = '_'.join(x.capitalize() for x in field.lower().split('_'))
            registry_members.setdefault(enum, []).append(pretty)
            key = 'Enum.%s.%s' % (enum, pretty)
            if key not in have:
                out.append('%s|%s minecraft:%s' % (key, kinds.get(enum, ''), field.lower()))
                have.add(key)
    # Prefer the source description over duplicate entries in the hand-written header.
    completions = '\n'.join({row.split('|', 1)[0]: row.rstrip() for row in out}.values()) + '\n'
    targets = [os.path.join(LUA, 'completions.txt'), os.path.join(ROOT, 'launcher-app', 'resources', 'docs', 'completions.txt')]
    vs = os.path.join(ROOT, 'vscode-luancher', 'data')
    if os.path.isdir(vs):
        targets.append(os.path.join(vs, 'completions.txt'))
    for t in targets[1:] if docs_only else targets:
        with open(t, 'w', encoding='utf-8', newline='\n') as f:
            f.write(completions)

    # ---------------------------------------------------------------- LUA-API.md
    guide = open(os.path.join(ROOT, 'docs', 'guide.md'), encoding='utf-8').read().rstrip('\n')
    import gen_server
    guide += '\n\n' + method_list(methods).rstrip() + '\n\n' + gen_server.CHAPTER
    md = [guide, '', '---', '', '# Part 2: full reference (generated from the source)', '',
          'Every function below is called as `Services.<Service>.<Function>(...)`. A colon call',
          '(`Services.PlayerService:SetSpeed(2)`) also works. `event` entries are signals: `:Connect(fn)`, `:Wait()`, `:Once(fn)`.', '']
    md.append('## Services')
    md.append('')
    md.append(', '.join('[%s](#servicess)'.replace('#servicess', '#services' + n.lower()) % n for n in sorted(services)))
    md.append('')
    for name in sorted(services):
        s = services[name]
        md.append('### Services.%s' % name)
        md.append('')
        if s['about']:
            md.append(s['about'])
            md.append('')
        for kind, fn, params, desc in s['items']:
            if kind == 'fn':
                line = '- `%s(%s)`' % (fn, params)
            elif kind == 'event':
                line = '- `%s:Connect(function(%s) end)` (event)' % (fn, params)
            elif kind == 'field':
                line = '- `%s` (%s)' % (fn, params)
            elif kind == 'table':
                line = '- `%s` (functions below)' % fn
            else:
                line = '- `%s` = `%s`' % (fn, params)
            if desc:
                line += ': ' + desc
            md.append(line)
        md.append('')
    md.append('## Objects: fields and methods')
    md.append('')
    md.append('Objects you get from services (a block, an entity, a face, an item...). Fields are read as `obj.Field`, '
              'methods are called as `obj:Method()`.')
    md.append('')
    for cls in sorted(set(methods) | set(fields)):
        md.append('### %s' % cls)
        md.append('')
        for fn, typ, desc in fields.get(cls, []):
            md.append('- `%s.%s`%s' % (OBJ_VAR.get(cls, cls[0].lower() + cls[1:]), fn, (' (' + typ + ')') if typ else '') + (': ' + desc if desc else ''))
        for fn, params, sep, desc in methods.get(cls, []):
            line = '- `%s%s%s(%s)`' % (cls if sep == '.' else OBJ_VAR.get(cls, cls[0].lower() + cls[1:]), sep, fn, params)
            if desc:
                line += ': ' + desc
            md.append(line)
        md.append('')
    md.append('## Enums')
    md.append('')
    md.append('`Enum.Items`, `Enum.Blocks`, `Enum.Entities`, `Enum.Effects` and `Enum.Sounds` contain every registry entry of the game '
              '(`Enum.Items.Diamond_Sword`, `Enum.Blocks.Deepslate_Diamond_Ore`). Strings like `"minecraft:diamond_sword"` or `"diamond_sword"` '
              'are accepted everywhere an enum item is.')
    md.append('')
    for t in enum_types:
        md.append('- `Enum.%s`' % t)
    md.append('')
    md.append('## Packet names')
    md.append('')
    md.append('Every packet of Minecraft 26.3. `Enum.Packet.Attack` and `"attack"` mean the same.')
    md.append('')
    md.extend(packet_names.index())
    md.append('')
    doc = '\n'.join(md) + '\n'
    for t in (os.path.join(ROOT, 'docs', 'LUA-API.md'), os.path.join(ROOT, 'launcher-app', 'resources', 'docs', 'LUA-API.md')):
        os.makedirs(os.path.dirname(t), exist_ok=True)
        with open(t, 'w', encoding='utf-8', newline='\n') as f:
            f.write(doc)
    # ---------------------------------------------------------------- api.json (interactive docs in the launcher)
    import json
    import gen_examples
    hand = gen_examples.load_handwritten()
    used = set()
    api = {'legacy': legacy, 'globals': [], 'services': [], 'classes': [], 'enums': enum_types, 'enumMembers': enum_members, 'registryMembers': registry_members}
    api['enumExamples'] = {
        kind: f'local items = Enum.{kind}:GetEnumItems()\nfor i = 1, math.min(10, #items) do\n  print(items[i].Name, items[i].Value)\nend'
        for kind in enum_types
    }
    missing = 0
    rows = dict(row.split('|', 1) for row in head.splitlines() if '|' in row)
    for name in ('hookfunction', 'hookmetamethod', 'getnamecallmethod'):
        params, desc = re.match(r'\((.*?)\) (.*)', rows[name]).groups()
        used.add('Global.' + name)
        api['globals'].append({'name': name, 'params': params, 'desc': desc, 'example': hand['Global.' + name],
                               'type': {'hookfunction': 'PacketHook', 'getnamecallmethod': 'string'}.get(name, 'function')})
    for name in sorted(services):
        s = services[name]
        items = []
        for kind, fn, params, desc in s['items']:
            key = '%s.%s' % (name, fn)
            ex = hand.get(key)
            if ex is not None:
                used.add(key)
            elif kind == 'field':
                ex = 'print(Services.%s.%s)' % (name, fn)
            elif kind == 'table':
                ex = ('-- Services.%s.%s holds functions:' + chr(10) + 'for name in pairs(Services.%s.%s) do print(name) end') % (name, fn, name, fn)
            else:
                ex = gen_examples.service_example(name, fn, params, kind)
            if not ex:
                missing += 1
            items.append({'kind': kind, 'name': fn, 'params': params if kind in ('fn', 'event') else '',
                          'type': params if kind == 'field' else meta.RETURNS.get(key, ''), 'desc': desc,
                          'example': ex or '', 'handwritten': key in hand})
        api['services'].append({'name': name, 'about': s['about'], 'items': items})
    for cls in sorted(set(methods) | set(fields)):
        items = []
        for fn, typ, desc in fields.get(cls, []):
            key = '%s.%s' % (cls, fn)
            ex = hand.get(key)
            if ex is not None:
                used.add(key)
            else:
                ex = gen_examples.field_example(cls, fn)
            items.append({'kind': 'field', 'name': fn, 'sep': '.', 'params': '', 'type': typ, 'desc': desc, 'example': ex or '',
                          'handwritten': key in hand})
        for fn, params, sep, desc in methods.get(cls, []):
            if cls in ('Signal', 'Connection') and fn.startswith('_'):
                continue
            key = '%s%s%s' % (cls, sep, fn)
            ex = hand.get(key)
            if ex is not None:
                used.add(key)
            else:
                ex = None
            if not ex:
                missing += 1
            items.append({'name': fn, 'sep': sep, 'kind': 'method', 'params': params, 'type': meta.RETURNS.get(key, ''), 'desc': desc, 'example': ex or '', 'handwritten': key in hand})
        api['classes'].append({'name': cls, 'items': items})
    import gen_full
    gen_full.generate(api, hand, head, explain, guide)
    import example_notes
    example_notes.annotate(api)
    recipe_keys = {r['key'] for r in api['recipes'] if r['key'].startswith('Recipe.')}
    unused = sorted(set(hand) - used - recipe_keys)
    if unused:
        raise ValueError('examples.txt keys that match nothing: ' + ', '.join(unused))
    t = os.path.join(ROOT, 'launcher-app', 'resources', 'docs', 'api.json')
    with open(t, 'w', encoding='utf-8', newline=chr(10)) as f:
        # The guide includes the cookbook. docs:get may instead return the AI handbook.
        json.dump(dict(api, guideMarkdown=guide), f, ensure_ascii=False, separators=(',', ':'))
    vs_api = os.path.join(ROOT, 'vscode-luancher', 'data')
    if os.path.isdir(vs_api):
        with open(os.path.join(vs_api, 'api.json'), 'w', encoding='utf-8', newline=chr(10)) as f:
            json.dump(api, f, ensure_ascii=False, separators=(',', ':'))
        import shutil
        for name in ('LUA-API.md',):
            shutil.copyfile(os.path.join(ROOT, 'docs', name), os.path.join(vs_api, name))
        with open(os.path.join(vs_api, 'guide.md'), 'w', encoding='utf-8', newline='\n') as f:
            f.write(guide + '\n')
    print('api.json: handwritten examples', len(used), 'without example', missing)

    n_fn = sum(1 for s in services.values() for it in s['items'] if it[0] == 'fn')
    print('services:', len(services), 'functions:', n_fn, 'methods:', sum(len(v) for v in methods.values()),
          'fields:', sum(len(v) for v in fields.values()),
          'enums:', len(enum_types), 'completions:', completions.count('\n'))
    if not docs_only:
        import gen_blocks
        gen_blocks.main()


if __name__ == '__main__':
    main()
