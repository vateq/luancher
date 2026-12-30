"""Build the standalone handbook and the launcher's lessons from the same API model."""
from pathlib import Path
import packet_names
import gen_server
import json
import re
import course
import library_docs
import table_types

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / 'docs'
RESOURCES = ROOT / 'launcher-app/resources'
INTRO = """# Luancher Lua handbook

Minecraft 26.3 · Fabric · Lua 5.1.5

[First script](#learn-by-doing) · [Recipes](#quick-recipes) · [Patterns](#working-with-the-engine) · [Services](#services) · [Objects](#objects) · [Enums](#enums) · [Libraries](#libraries) · [Common errors](#common-errors) · [Troubleshooting](#troubleshooting)

## Engine rules

- In Scripts create `first.mlua` or `first.lua`. Join a Lua-enabled world and choose **Execute**. F9 or Console shows output and line numbers. Right Shift opens Scripts.
- `scripts/autorun/` runs once at startup. Wait for `Services.RunService.WorldJoined:Once(fn)` before reading the player. Clear ends these runs. VS Code `luancher.runOnSave` is separate and opt-in.
- Execute starts a run. Changes survive normal completion. An uncaught main error rolls back that run. Callback and spawn errors log and end just that call. F9 and Docs use shared console tasks. Catch errors with pcall. Clear restores reversible changes. End stops all runs. Messages, server actions and files persist. Use `Services.FileService` within `scripts/workspace`.
- Read world data through `Services.X`, compute decisions in Lua and use service actions or packets. Leave reusable logic in libraries. Do not emulate mouse or keyboard input. Legacy input bindings are included for compatibility.
- Case matters. Call `Services.PlayerService.GetPosition()`, read `block.Name`, call `block:Refresh()`. Local aliases are fine. No `game:GetService`, `Instance.new`, `task`, `goto`, `//` or `+=`.
- Outside a world `PlayerService.GetPosition()` returns nil, `EntityService.GetEntities()` an empty list and `ItemService.IsUsing()` false, 0. Check `Services.RunService.IsInGame()` before acting.
- Lists usually start at 1. Check nil targets. Refresh snapshots after waits. Yield in loops with `wait(seconds)` or `waitTicks(n)`. Budget 100 ms per resume, 64 MiB per script.
- Use documented names and Lua 5.1. Supply complete scripts. Explain required files, libraries, permissions and cleanup.

> **Server rules** — Flying, disabling fall damage, changing speed and sending custom packets break the rules of many servers. Use singleplayer or obtain explicit permission. Treat Java, other mods and unreviewed scripts as trusted code only after review.

## Learn by doing

Run one step, check the result, try the edit and Clear.
"""
PATTERNS = """
## Working with the engine

### Editing and assistance

In game use Ctrl+F to search, F3/Shift+F3 to navigate, Ctrl+H to replace all literal matches, Ctrl+G for a line and F8 for the error. F5 or Ctrl+Enter executes, Shift+F5 profiles, F7 shows timings. In the launcher debugger F8 continues.
Lua AI is free by default, no key needed. The provider gets the handbook, chat, attachments and, by default, the full console. Remove secrets. Review code, mods, backups and autorun files before use.

### Events and timing

Use `signal:Connect(fn)` for repeats, `:Once(fn)` once, `:Wait(seconds)` to wait. Disconnect your listener. Only use DisconnectAll on your own signals. Heartbeat runs about 20 times/s.
EventService runs the specific handler before OnAnyEvent. The second argument is an Event. Check Cancelable and call `event:Cancel()` before yielding. Sneak and Sprint are observations. Cancellation cannot reverse server damage. UnCancel may replay a stored action until it expires. Built-in events can cause real actions. Use custom names for local events.

### Packets

- Use the global hookfunction to look at, stop, delay or change packets: `hookfunction(Enum.Packet.Attack, function(packet) packet:Cancel() end)`. The packet goes on by itself when the function does nothing.
- Inside: `packet:Cancel()`, `packet:Delay(seconds)`, `packet:Hold()` then `packet:Send()` later, `packet:Get(field)`, `packet:Set(field, value)`, `packet.Fields`, `packet.Name`. Never wait inside. Delay and Hold only work before the function returns.
- The result has `:Unhook()` and `:SetEnabled(boolean)`. Clear removes all hooks. "*" catches every packet. Pass "out" or "in" as the third argument for names that exist in both directions.
- Send with `Services.PacketService.Send(preset, ...)`, or `Resend(Create(name, fields, "out"))`. GetFieldTypes(name, "out") lists fields. Limit 40 per script per tick. PacketSent and PacketReceived only watch.
- `hookfunction(Services.X.Y, fn)` replaces a function and returns the old one. `hookmetamethod(object, "__index", fn)` does it for a metamethod. With "__namecall", getnamecallmethod() gives the method name.

### HTTP and JSON

Services.HttpService supports HTTP(S) without automatic cookies. RequestAsync accepts Url, Method (GET by default, HEAD, POST, PUT, PATCH or DELETE), optional Headers and Body. Tables become JSON. Get, Post and RequestAsync wait for HttpResponse. Success means 2xx, status 0 signals a transport error and header keys are lowercase. Use pcall for invalid requests. Request returns immediately. Poll returns nil while pending. Await waits. Successful Cancel gives Cancelled=true, StatusCode=0 and cannot undo remote effects. Binary=true enables ReadBytes on a base64 response. HttpGetAsync uses a callback. Avoid network calls in synchronous hooks and keep webhook URLs out of logs.

### UI layout

Use `Services.InstanceService.Create("LocalGui")` for a root, MinecraftGui for game styling or WorldGui with Adornee. Parent controls to a root or Frame. UDim2 combines parent fractions and pixels. AnchorPoint aligns the child. ShowOn takes Enum.ShowOn or a list. Free the cursor for interaction.

- Frame and ScrollingFrame support dragging. Set RememberPosition after Position. ListLayout orders children by LayoutOrder.
- Use TextButton.Activated, TextBox.FocusLost(enterPressed), Toggle.Toggled(boolean), Slider.ValueChanged(value) or Dropdown.SelectionChanged(option,index). Options is a string list.
- ImageLabel and ImageButton use ScaleType (Fit, Crop, Stretch). ItemIcon takes Item. Parent Corner, Stroke, Gradient or Padding to the styled element.
- Watch a named property with GetPropertyChangedSignal. Play tweens with :Play(). Disconnect external listeners before destroying their UI root.

### Models

Models are files the user puts in scripts/workspace. Load a workspace-relative GLB or OBJ with MTL and PNG (16 MiB total). Use pcall with ModelService.Load or LoadAsync. Attach to Services.Players.LocalPlayer with Enum.BodyPart. Offset uses blocks, Rotation degrees, Scale a number, Color a Color3, Transparency 0–1. HideInFirstPerson defaults true, FitEquipment and HideWhenSleeping false. GLB clips affect all attachments. Remove detaches one. Unload removes all. Clear releases both.

### Reading the reference

Use the service heading for short names. Under `Services.PacketService`, `Create(...)` means `Services.PacketService.Create(...)`. A qualified `PlayerService.GetPosition()` needs just `Services.`. Lowercase receivers are objects. Read `object.Field`. Names before `:` share a type. `?` means optional or possibly nil, `...` variable arguments, `void` no return values, `T[]` a list and `table<string, T>` a map keyed by strings. Coordinates can take a position or x, y, z where indicated.
"""
TROUBLE = """
## Troubleshooting

| Symptom | Check or fix |
|---|---|
| No game | Match Fabric 26.3 instance and account. Join a world. |
| Syntax | Use `["until"]` for reserved keys, `..` for text and `x = x + 1` to increment. |
| Duplicate messages | Disconnect, use Once or Clear between runs. |
| Hook does nothing | Check the packet name and direction. A wrong name shows a warning in the console. |
| Inactive GUI | Check Parent, Visible, Enabled, ShowOn, bounds and cursor. |
| Invisible model | Check path, scale and transparency. Try third person. Reattach after changing worlds. |
| Missing module | Install under Addons → Libraries or scripts/libraries. Omit the extension in require. |
| After Clear | Files, messages and accepted actions persist. Test in private worlds. |
"""


# Reuse tested examples at the module level. Prefer useful output without writes or server actions.
LIBRARY_SAMPLES = {
    'tools': 'Tools.packetspy.load', 'pathing': 'Pathing.IsBusy', 'humancam': 'HumanCam.SetProfile',
    'esplib': 'ESP.new', 'timers': 'Timers.Every', 'hudstats': 'Hud.AddItem', 'waypoints': 'WP.GetAll',
    'inventory': 'Inv.DurabilityWarning', 'quickkeys': 'Keys.Toggle', 'speedrun': 'Run.Format',
    'profiler': 'Profiler.Begin', 'build': 'Build.Materials', 'macro': 'Macro.Play',
    'stats': 'Stats.OnChange:Connect', 'panels': 'Window:Every', 'charts': 'Charts.Bars',
}


# Keep risky operations with their warnings, protocol examples, and multi-step
# programs. The per-member reference still has every short demonstration.
PROTECTED = {'PacketService', 'HookService', 'HttpService', 'FileService', 'ModelService', 'Model', 'Attachment'}
CAUTION = re.compile(r'--.*\b(?:no|never|avoid|danger|trusted|server|unsafe|risk|private|confirm|opt|test|rule|singleplayer|'
                     r'checking which save|After closing a custom editor|A swing is visual|restore|only|enable|warning|uncomment|requires?|must|permi\w+|not|break|do not|careful|caution)\b', re.I)


def include_sample(group, code):
    body = re.sub(r'--.*', '', code).strip()
    if group in PROTECTED:
        return True
    if len(code.splitlines()) <= 3 and not re.search(r'\b(?:for|function|while|spawn|pcall)\b|:Connect\(', body):
        # Keep explicit restrictions even on a single call. Most short comments
        # describe output ("only you see it") and stay with the full example in Docs.
        return bool(re.search(r'--.*\b(?:never|avoid|danger|trusted|unsafe|risk|private|confirm|rule|warning|'
                              r'uncomment|requires?|must|permi\w+|do not|careful|caution|restore|only send|'
                              r'leave\w*|close your game|no fall|until .*Clear)\b', code, re.I))
    if CAUTION.search(code) or re.search(r'\b(?:GetCommand\w*|GetRegistr\w*|RequestCommandSuggestions|PlayOn|'
                                         r'SpawnParticle|SelectText|GetScriptProfile|GetSignEditor|PickBlock|PickEntity|'
                                         r'SelectBundleItem|SetCrafterSlot|SetRecipeBookSettings|GetRecipeGrid)\(', body):
        return True
    if re.fullmatch(r'[\w.]+:(?:Connect|Once)\(function\([^)]*\)\s+print\([^\n]*\)\s*end\)', body):
        return False
    # Omit demonstrations that just print each row or reset a value after a delay.
    flow = re.sub(r'\bfor [^\n]+ do\s+print\([^\n]*\)\s*end\b', '', body)
    return (len([line for line in body.splitlines() if line.strip()]) > 6 or
            bool(re.search(r'\b(?:for|function|while|repeat|spawn|pcall|waitTicks)\b|:Connect\(', flow)))


# The stable chapters precede frequently changing declarations. Never insert a
# build time, revision or release note before them. See measure_handbook.py.
FIRST = ('Engine rules', 'Quick recipes', 'Enums', 'Learn by doing', 'Runtime and game tree',
         'Libraries', 'Working with the engine')


def stable_order(text):
    preface, *chapters = re.split(r'(?=^## )', text.strip(), flags=re.M)
    sections = {c.splitlines()[0][3:]: c.strip() for c in chapters}
    if len(sections) != len(chapters):
        raise ValueError('Duplicate handbook chapter')
    ordered = [sections.pop(name) for name in FIRST]
    return '\n\n'.join([preface.strip(), *ordered, *sections.values()]) + '\n'


def short_description(item, explain):
    """Omit descriptions made solely from the name, and redundant argument lists."""
    text = item['desc'].strip()
    if text == explain(item['name'], item['params']) and 'nil' not in text:
        return ''
    if item['kind'] == 'event':
        text = re.sub(r'^' + re.escape(item['name']) + r':Connect\(function\([^)]*\)\s*\.\.\.\s*end\):\s*', '', text)
    signature = item['name'] + '(' + item['params'] + ')'
    if item['kind'] == 'method':
        text = re.sub(r'^\w+[:.]' + re.escape(signature) + r':\s+', '', text)
    for separator in (': ', ' -> ', ' returns ', ' '):
        if text.startswith(signature + separator):
            return text[len(signature + separator):].strip()
    if item['kind'] == 'field' and text in ('event', item.get('type')):
        return ''
    return text


def compact_page(text):
    # Shared mechanics live next to the returned table index. Keep limits,
    # ordering and visibility rules beside the individual calls.
    text = re.sub(r' Start at 0(?:, stop at nil)?\.| Returns nil outside a world\.|, or nil outside a world', '', text)
    text = re.sub(r' Third result "?scan_limit"? (?:marks|indicates) [^.]+\.', '', text)
    text = text.replace(' The third result is "scan_limit" at 65536 rows.', '')
    text = re.sub(r' A nil nextOffset ends the live scan [^.]+\.', '', text)
    text = text.replace(' and nextOffset', '').replace(' Empty pages may have a nextOffset.', '')
    return text.replace(' Empty pages may still have a nextOffset.', '').replace(
        ' from offset 0 and returns visible living rows, nextOffset and optional scan_limit.', ', returning visible living rows.')


def registry_index(names):
    """Factor identical sets of variants. Never imply a combination that is missing."""
    by_suffix = {}
    for name in sorted(names):
        for split in re.finditer('_', name):
            by_suffix.setdefault(name[split.end():], []).append(name[:split.start()])
    groups = {}
    for suffix, roots in by_suffix.items():
        groups.setdefault(tuple(roots), []).append(suffix)

    def options(parts):
        return parts[0] if len(parts) == 1 else '{' + ','.join(parts) + '}'

    # Prefer the largest savings. A name such as Light_Blue_Wool can
    # participate in more than one candidate group, but must appear only once.
    candidates = []
    for roots, suffixes in groups.items():
        if len(roots) == len(suffixes) == 1:
            continue
        token = options(roots) + '_' + options(suffixes)
        expanded = {root + '_' + suffix for root in roots for suffix in suffixes}
        saved = len(' '.join(expanded)) - len(token)
        if saved >= 8:
            candidates.append((-saved, token, expanded))
    remaining = set(names)
    compact = []
    for _, token, expanded in sorted(candidates, key=lambda row: row[:2]):
        if remaining.issuperset(expanded):
            remaining.difference_update(expanded)
            compact.append(token)
    return sorted(compact + list(remaining))


# Keep each exercise and its solution verbatim. Later lessons can refer back to
# concepts already covered in Engine rules. Docs and VS Code use the full course.
LESSON_TIPS = {
    'PlayerService.GetPosition': 'Dots choose a service and function. () calls it. The result is a snapshot in blocks. Y is height. Outside a world nil means no value.',
    'Vector3.new': 'Subtract points to get a displacement. A colon calls a method. Both lengths are 5 blocks for a change of 3 along X and 4 along Y.',
    'PlayerService.GetBlockPosition': 'Stand on stone. Y minus one finds the block underfoot. Missing p skips the lookup. return exits early. %d prints integers and %s text.',
    'EventService.FireEvent': 'Connect registers a callback. FireEvent passes it data. Expect low health and 4. Real health stays unchanged. Disconnect prevents duplicate prints.',
    'Packet:Cancel': 'Hit a mob in singleplayer. The hook stops the hit, so it takes no damage. Without Cancel the packet goes on. Unhook removes the hook after ten seconds.',
    'Inst.Activated': 'Put a button under LocalGui. Pixel offsets go right and down. Unlock frees the cursor. Activated remembers count. Click twice for Count: 2. Clear removes it.',
    'settings-window': 'Toggle the label showing your starting height. Toggled supplies true or false. SaveConfig writes scripts/workspace/docs-window.json. The file survives Clear.',
    'textbox': 'Edit the TextBox and click Check path. The callback reads the latest Text. This only displays the path.',
    'load': 'Put hat.glb in scripts/workspace, or use the path of your own model from that folder. pcall gives true and a model or false and an error. Expect a triangle count or warning.',
    'head-fit': 'Reuse the path in third person. The hat follows your head for six seconds. Raise Y by 1/16 for helmet clearance. Remove detaches it. Unload frees its data.',
    'ModelService.Load': 'Paste the path. Click Wear on head in third person. Only you see it. Correct a bad path and retry. Set changes supplied options. Remove hat detaches and unloads.',
}


def generate(api, examples, head, explain, guide):
    api['libraries'] = library_docs.libraries(LIBRARY_SAMPLES, api['classes'])
    table_types.enrich(api)
    api['lessons'] = course.lessons(examples)
    out = [INTRO]
    seen = set()
    for i, lesson in enumerate(api['lessons'], 1):
        code = lesson['example']
        seen.add(code)
        tip = LESSON_TIPS.get(lesson['key'])
        out.extend([f"### {i}. {lesson['title']}", '', tip or lesson['text'], '', '```lua', code, '```', ''])
        if not tip:
            out.extend([lesson['result'], ''])
        out.extend(['**Try** ' + lesson['task'], '',
                    f"`{lesson['original']}` → `{lesson['answer']}`", ''])
    api['recipes'] = [dict(key=key, title=title, text=text, example=examples[key])
                      for key, title, text in course.RECIPES]
    out.extend(['## Quick recipes', '', 'Run one recipe at a time. Use Clear between experiments.', ''])
    for recipe in api['recipes']:
        code = recipe['example']
        seen.add(code)
        out.extend(['### ' + recipe['title'], '', recipe['text'], '', '```lua', code, '```', ''])
    out.extend([PATTERNS, gen_server.CHAPTER, ''])
    for section, groups in [('Services', api['services']), ('Objects', api['classes'])]:
        service = section == 'Services'
        out.extend(['## ' + section, ''])
        for group in groups:
            name = group['name']
            owner = 'Services.' + name if service else name
            out.extend(['### ' + owner, ''])
            about = group.get('about')
            if not about and len(group['items']) > 1:
                descriptions = {x.get('desc') for x in group['items']}
                if len(descriptions) == 1:
                    about = descriptions.pop()
            if about:
                out.extend([about, ''])
            plain_fields = {}
            for item in group['items']:
                kind, sep = item['kind'], item.get('sep', '.')
                sig = item['name']
                if not service and kind != 'field':
                    receiver = name if sep == '.' and kind == 'method' else name[0].lower() + name[1:]
                    sig = receiver + sep + sig
                # Short sections share the namespace in their heading. Keep it on
                # each call in long sections where the heading can be far away.
                elif service and kind in ('fn', 'event') and (len(group['items']) > 32 or '.' in sig):
                    sig = name + '.' + sig
                if kind in ('fn', 'method'):
                    sig += '(' + item['params'] + ')'
                elif kind == 'event':
                    sig += ':Connect(function(' + item['params'] + ') end)'
                typ = item.get('type') or ('Connection' if kind == 'event' else 'table' if kind == 'table' else '')
                if typ:
                    sig += (' : ' if kind in ('field', 'table') else '->') + typ
                desc = short_description(item, explain)
                if desc == about:
                    desc = ''
                if 'nextOffset?' in typ:
                    desc = compact_page(desc)
                if item.get('payloadTypes'):
                    desc += ' Callback `(' + ', '.join(item['payloadTypes']) + ')`'
                if item.get('changeType'):
                    desc += ' `before, after : ' + item['changeType'] + '`'
                if not service and kind == 'field' and not desc:
                    plain_fields.setdefault(typ, []).append(item['name'])
                else:
                    out.append('- `' + sig + '`' + (' ' + desc if desc else ''))
            for typ, names in plain_fields.items():
                line = ''
                for name in names:
                    if line and len(line) + len(name) + len(typ) > 90:
                        out.append(f'- `{line} : {typ}`')
                        line = ''
                    line += (', ' if line else '') + name
                out.append(f'- `{line} : {typ}`')
            out.append('')
    out.extend(['## Returned tables', '', 'These names describe ordinary tables. A question mark means the value can be nil. '
                'Use the original snapshot for actions. A copy loses context. After a menu, world, stack or target change, '
                'read again and check the new target before acting. For (offset?, limit?) reads, start at 0 and use nextOffset until nil, even after an empty page. '
                'Outside a world the page is nil. A third result scan_limit marks the 65536-entry scan cap.', ''])
    for name, fields in api['records'].items():
        grouped = {}
        for field, typ in fields.items():
            grouped.setdefault(typ, []).append(field)
        labels = ' / '.join(', '.join(names) + ': ' + typ for typ, names in grouped.items())
        out.append(f'- `{name}` {labels}')
    out.append('')
    out.extend(['## Runtime and game tree', '', 'The game tree provides live read access. Prefer service methods for actions.', ''])
    out.append('- `pcall(fn, ...)` Run a protected call and return true plus results or false plus the error.')
    for line in head.splitlines():
        key, _, detail = line.partition('|')
        if key.startswith(('game.', 'script.')) or key in ('wait', 'waitTicks', 'spawn', 'print', 'warn', 'ticks', 'require', 'loadstring', 'on', 'once', 'hookfunction', 'hookmetamethod', 'getnamecallmethod'):
            args = re.match(r'\([^)]*\)', detail)
            params = args[0] if args else ''
            desc = 'Write values to the console.' if key == 'print' else detail[len(params):].strip()
            out.append(f'- `{key}{params}` {desc}'.rstrip())
    out.extend(['', '## Enums', '', 'Use `Enum.Type.Member`. Items have Name, Value and EnumType. Use `:GetEnumItems()` to list entries and `:FromValue(value)` on static enums or Enum.Packet. Registry contents depend on the running game.', ''])
    registries = {k: set(v) for k, v in api['registryMembers'].items()}
    for kind in api['enums']:
        values = api['enumMembers'].get(kind, {})
        desc = ', '.join(k if k == v else k + '=' + v for k, v in values.items())
        if kind == 'Packet':
            desc = 'Live protocol registry. Inspect PacketId, Class, Type (in, out, both) and Phase.'
        elif kind == 'Sounds':
            desc = 'Live sound registry. Enumerate at runtime or pass an ID such as minecraft:ui.button.click to SoundService.Play.'
        elif kind in registries:
            desc = 'See the registry index below. Use the live list for modded content.'
        out.append(f'- `Enum.{kind}` — ' + (desc or 'Live game registry.'))
    out.extend(['', '```lua', 'for _, entry in ipairs(Enum.Packet:GetEnumItems()) do', '  if entry.Type == "out" then print(entry.Name, entry.PacketId) break end', 'end', '```', ''])
    out.extend(['### Packet names', '', 'All packets of Minecraft 26.3. `attack` is the hit that deals damage, `punch` only the arm swing. Never guess a name.', '',
                *packet_names.index(), ''])
    if registries:
        out.extend(['### Registry index', '',
                    'Bundled Minecraft 26.3 names. Append one name to the prefix, for example `Enum.Items.Diamond_Sword`. '
                    'The lowercase form with namespace is `minecraft:diamond_sword`. In this index only, choose one alternative per brace group. `Oak_{Door,Sign}` lists Oak_Door and Oak_Sign. Omit braces in enum names.', ''])
        common = registries.get('Items', set()) & registries.get('Blocks', set())
        if common:
            registries['Items'] -= common
            registries['Blocks'] -= common
        groups = [('Enum.Items and Enum.Blocks', common)] + [('Enum.' + k, v) for k, v in registries.items()]
        for title, names in groups:
            if not names:
                continue
            out.extend(['#### ' + title, '', '```text'])
            line = ''
            for name in registry_index(names):
                if line and len(line) + len(name) > 102:
                    out.append(line.rstrip())
                    line = ''
                while len(name) > 102:
                    cut = name.rfind(',', 0, 102) + 1
                    if not cut:
                        break
                    out.append(name[:cut])
                    name = name[cut:]
                line += name + ' '
            out.extend([line.rstrip(), '```', ''])
    out.extend(['## Libraries', '', 'Install a library under Addons → Libraries. Each require returns a module table. Colon methods below belong to objects made by that module.', ''])
    for lib in api['libraries']:
        out.extend([f"### {lib['name']}", '', lib['about'], ''])
        out.extend(['```lua', lib['example'], '```', ''])
        for item in lib['items']:
            result = ' -> ' + item['type'] if 'type' in item else ''
            out.append('- `' + item['signature'] + '`' + result + ' ' + item['desc'])
        out.append('')
    out.extend(['## Example index', '', 'Run each block separately. Docs has every member example. Review commented actions before enabling them.', ''])
    for group in api['services'] + api['classes']:
        codes = {}
        for item in group['items']:
            code = item.get('example')
            if item.get('handwritten') and code and code not in seen and include_sample(group['name'], code):
                codes[code] = None
        if codes:
            out.extend([f"### {group['name']} examples", ''])
        for code in codes:
            seen.add(code)
            out.extend(['```lua', code, '```', ''])
    out.append(TROUBLE)
    errors = re.search(r'^### Common errors\n.*?(?=^#{1,3} |\Z)', guide, re.M | re.S)
    if not errors:
        raise ValueError('Missing Common errors section in docs/guide.md')
    out.append(errors[0].strip())
    text = stable_order('\n'.join(out))
    for folder in (DOCS, RESOURCES / 'docs', ROOT / 'vscode-luancher/data'):
        if folder.is_dir():
            (folder / 'LUANCHER-FULL.md').write_bytes(text.encode('utf-8'))
    print('LUANCHER-FULL.md:', len(text.encode('utf-8')), 'bytes,', text.count('```lua\n'), 'Lua blocks,',
          f'roughly {round(len(text) / 4)}-{round(len(text) / 3.5)} tokens')
    return text


if __name__ == '__main__':
    import sys
    import gen_api
    sys.argv.append('--docs-only')
    gen_api.main()
