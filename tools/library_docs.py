"""Read the public library surface and attach checked, runnable examples."""
from pathlib import Path
import json
import re
import hidden_api

BASE = Path(__file__).resolve().parent
IMPORTS = BASE.parent / 'launcher-app/resources/imports'


def examples():
    # A shared example demonstrates a complete workflow, e.g. starting and cancelling a timer.
    source = (BASE / 'library_examples.txt').read_text(encoding='utf-8')
    docs = {}
    for block in re.split(r'\n\s*\n', source.strip()):
        lines = block.splitlines()
        keys = []
        while lines and lines[0].startswith('@@ '):
            header, description = lines.pop(0)[3:].split(' | ', 1)
            header, _, receiver = header.partition(' -> ')
            key, *optional = header.split()
            keys.append((key, optional, description, receiver))
        if not keys or not lines:
            raise ValueError('Missing library heading or example in ' + block)
        for key, optional, desc, receiver in keys:
            if key in docs:
                raise ValueError('Duplicate library help for ' + key)
            docs[key] = (set(optional), desc, receiver, '\n'.join(lines))
    return docs


def public_functions(module, body, connect_args):
    # Top-level declarations include public methods on objects returned by constructors.
    members = dict(re.findall(r'^function ([\w.:]+)\(([^)]*)\)', body, re.M))
    for key, local in re.findall(r'^[ \t]*(' + module + r'\.\w+) = (\w+)$', body, re.M):
        fn = re.search(r'^local function ' + local + r'\(([^)]*)\)', body, re.M)
        if fn:
            members[key] = fn[1]
        elif re.search(r'^local ' + local + r' = Signal\.new\(', body, re.M):
            members[key + ':Connect'] = connect_args
        for method, params in re.findall(r'^  function ' + local + r'\.(\w+)\(([^)]*)\)', body, re.M):
            members[key + '.' + method] = params
    for owner, method, params in re.findall(r'^  function (\w+)(:\w+)\(([^)]*)\)', body, re.M):
        if re.search(r'^  return ' + owner + '$', body, re.M):
            members[owner + method] = params
    # An explicit self (function view.SetItems(self, items)) is still a method for callers.
    for owner, method, params in re.findall(r'^  function (\w+)\.(\w+)\(self(?:, *([^)]*))?\)', body, re.M):
        if re.search(r'^  return ' + owner + '$', body, re.M):
            members[owner + ':' + method] = params
    # Aliases on object prototypes, including inherited BlockESP methods.
    for owner, method, other, name in re.findall(r'^(\w+)\.(\w+) = (\w+)\.(\w+)$', body, re.M):
        if other + ':' + name in members:
            members[owner + ':' + method] = members[other + ':' + name]
    # Inventory watchers and stopwatches return anonymous tables with methods.
    for table in re.findall(r'^  return \{([^{}]*)\}', body, re.M):
        for method, params in re.findall(r'(\w+) = function\(([^)]*)\)', table):
            receiver = {'Timers': 'stopwatch', 'Inv': 'watch'}[module]
            members[receiver + ':' + method] = params
    factory = re.search(r'^local function tool\(.*?\nend$', body, re.M | re.S)
    if factory:
        methods = dict(re.findall(r'function t\.(\w+)\(([^)]*)\)', factory[0]))
        for alias, name in re.findall(r't\.(\w+) = t\.(\w+)', factory[0]):
            methods[alias] = methods[name]
        for tool in re.findall(r'^Tools\.(\w+) = tool\(', body, re.M):
            for name, args in methods.items():
                members[f'Tools.{tool}.{name}'] = args
    return members


def libraries(samples, classes):
    connect_args = next(item['params'] for group in classes if group['name'] == 'Signal'
                        for item in group['items'] if item['name'] == 'Connect')
    help_by_name = examples()
    result = []
    for entry in json.loads((IMPORTS / 'imports.json').read_text(encoding='utf-8')):
        name = entry['id']
        source = (IMPORTS / entry['file']).read_text(encoding='utf-8')
        module = re.findall(r'^return (\w+)\s*(?:--[^\n]*)?$', source, re.M)[-1]
        prefix = f'local {module} = require("{name}")\n'
        items = []
        exports = public_functions(module, source, connect_args)
        for key, args in exports.items():
            if key not in help_by_name:
                raise ValueError('Add help to library_examples.txt for ' + key)
            optional, desc, receiver, code = help_by_name.pop(key)
            if receiver and not any(k.startswith(receiver + ':') for k in exports):
                raise ValueError('Unknown returned object for ' + key)
            names = [p.strip() for p in args.split(',') if p.strip()]
            if optional.difference(names):
                raise ValueError('Optional argument missing in source for ' + key)
            params = ', '.join(p + ('?' if p in optional else '') for p in names)
            if key.startswith(hidden_api.LIBRARY):
                continue
            items.append(dict(name=key, params=params, signature=f'{key}({params})', desc=desc, example=prefix + code))
            if receiver:
                items[-1]['type'] = receiver
        featured = samples.get(name, items[0]['name'])
        example = next((i['example'] for i in items if i['name'] == featured), None)
        if not example:
            raise ValueError(f'No example for {name} export {featured}')
        result.append(dict(name=name, module=module, about=entry['tagline'], items=items,
                           functions=[i['signature'] for i in items],
                           example=example))
    if help_by_name:
        raise ValueError('Unknown library exports: ' + ', '.join(help_by_name))
    return result
