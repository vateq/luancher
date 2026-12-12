"""Examples for every function of the API (used by gen_api.py for the interactive docs).

Hand-written examples come from tools/examples.txt; everything else gets a generated one built from the
parameter names, so it runs as it is in a world."""
import os
import re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def load_handwritten():
    out, key, buf = {}, None, []
    path = os.path.join(ROOT, 'tools', 'examples.txt')
    if not os.path.exists(path):
        return out
    for line in open(path, encoding='utf-8'):
        line = line.rstrip('\n')
        if line.startswith('@@ '):
            if key:
                out[key] = '\n'.join(buf).strip('\n')
            key, buf = line[3:].strip(), []
        elif key is not None:
            buf.append(line)
        # lines before the first @@ are comments
    if key:
        out[key] = '\n'.join(buf).strip('\n')
    return out


# Objects a method example needs first: class -> (variable, code that makes it, guard)
OBJECTS = {
    'Block': ('block', 'local block = Services.Blocks.GetTargetBlock()', True),
    'Entity': ('entity', 'local entity = Services.EntityService.GetNearest(16)', True),
    'Bind': ('bind', 'local bind = Services.BindService.CreateBind({ bind = Enum.KeyCode.G, bindstart = function() print("G") end })', False),
    'Inst': ('frame', 'local gui = Services.InstanceService.Create("LocalGui")\nlocal frame = Services.InstanceService.Create("Frame", gui)', False),
    'Signal': ('signal', 'local signal = Signal.new()\nsignal:Connect(function(...) print("fired", ...) end)', False),
    'Color3': ('color', 'local color = Color3.fromRGB(255, 80, 80)', False),
    'Vector3': ('v', 'local v = Vector3.new(1, 2, 3)', False),
    'Vector2': ('v', 'local v = Vector2.new(1, 2)', False),
    'UDim2': ('u', 'local u = UDim2.fromOffset(10, 20)', False),
    'Tween': ('tween', 'local gui = Services.InstanceService.Create("LocalGui")\nlocal f = Services.InstanceService.Create("Frame", gui)\n'
              'local tween = Services.TweenService.Create(f, { Time = 1 }, { Position = UDim2.fromOffset(200, 0) })', False),
    'GhostInventory': ('inv', 'local inv = Services.GhostService.SpawnInventory({ Title = "Ghost" })', False),
    'BillboardMethods': ('tag', 'local tag = Services.BillboardService.AddPoint(game.LocalPlayer.Position + Vector3.new(0, 3, 0), { Text = "Here" })', False),
    'HookPacketObj': ('packet', None, False),
    'Face': ('face', 'local block = Services.Blocks.GetTargetBlock()\nlocal face = block and block.BestFace', True),
    'Item': ('item', 'local item = Services.ItemService.GetHeldItem()', True),
    'Dialog': ('dialog', 'local dialog = Services.DialogService.Show({ Title = "Hello", Buttons = { "OK" } })', False),
    'Hitbox': ('hitbox', 'local entity = Services.EntityService.GetNearest(16)\nlocal hitbox = entity and entity.Hitbox', True),
    'RaycastResult': ('hit', 'local hit = game.World.Raycast()', True),
    'PacketHook': ('hook', 'local hook = Services.HookService.HookPacket("punch", function(packet) end)', False),
}

VALUES = [
    (r'^(entity|e|target|mob|player)$', 'Services.EntityService.GetNearest(16)'),
    (r'^(block|b)$', 'Services.Blocks.GetTargetBlock()'),
    (r'^(item|q|it|item or slot|stack)$', 'Enum.Items.Diamond_Sword'),
    (r'^(effect|ench)$', 'Enum.Effects.Speed'),
    (r'^(sound)$', '"minecraft:entity.experience_orb.pickup"'),
    (r'^(slot|hotbar|hotbarslot|from|a)$', '1'),
    (r'^(to|b2)$', '2'),
    (r'^(radius|range|r|distance|d|maxdistance)$', '16'),
    (r'^(seconds|timeout|duration|time|t|delay|stay|fadein|fadeout)$', '1'),
    (r'^(speed|mult|multiplier|scale|volume|pitch2|value|v|h|g|p|f|z)$', '1'),
    (r'^(yaw)$', '90'),
    (r'^(pitch)$', '0'),
    (r'^(x)$', 'p.X'), (r'^(y)$', 'p.Y'), (r'^(z)$', 'p.Z'),
    (r'^(pos|position|pos or x|point|goal|from|to)$', 'game.LocalPlayer.Position'),
    (r'^(name|title|id|key name)$', '"example"'),
    (r'^(text|msg|message|cmd|command|s|str|subtitle|description)$', '"Hello"'),
    (r'^(on|enabled|visible|all|force|human|take|craftableonly|shift)$', 'true'),
    (r'^(color)$', 'Color3.fromRGB(255, 80, 80)'),
    (r'^(key|input|bind|button)$', 'Enum.KeyCode.G'),
    (r'^(fn|callback|func|handler)$', 'function(...) print(...) end'),
    (r'^(opts|o|options|props|info|goals|changes|fields)$', '{}'),
    (r'^(count|n|limit|times|amount|level|index|index or item)$', '1'),
    (r'^(url)$', '"https://example.com"'),
    (r'^(dir|direction)$', '"forward"'),
    (r'^(hand)$', '"main"'),
    (r'^(profession)$', 'nil'),
    (r'^(dataType)$', 'Enum.DataType.Hitbox'),
]


# Per-class values that win over VALUES (value types take another value of their own type, tables take tables).
CLASS_VALUES = {
    'Vector3': {'o': 'Vector3.new(4, 5, 6)', 't': '0.5'},
    'Vector2': {'o': 'Vector2.new(4, 5)', 't': '0.5'},
    'Color3': {'o': 'Color3.new(0, 0, 1)', 't': '0.5', 'h': '0.5', 's': '1', 'v': '1', 'n': '0xFF5050'},
    'UDim2': {'o': 'UDim2.fromScale(0.5, 0.5)', 't': '0.5', 'x': '10', 'y': '20'},
    'math': {'a': '0', 'b': '10', 't': '0.5', 'x': '-2.6'},
    'table': {'t': '{ 3, 1, 2 }', 'fn': 'function(v) return v * 2 end', 'n': '3', 'value': '0'},
    'string': {'s': '"  Hello world  "'},
}
CURRENT_CLASS = [None]


def value_for(param):
    name = param.strip().rstrip('?').strip()
    low = name.lower()
    over = CLASS_VALUES.get(CURRENT_CLASS[0] or '', {})
    if low in over:
        return over[low]
    for pat, val in VALUES:
        if re.match(pat, low):
            return val
    if 'enum.' in low:
        return name
    return None


GETTER = re.compile(r'^(Get|Is|Has|Can|Find|Count|Current|List|To|Crit|Mace|In|Keys|Wait)[A-Z]?')


def call_args(params):
    """Arguments for a call: required parameters only. None when one of them has no known sample value."""
    if not params or params.strip() in ('', '...'):
        return '', False
    args, needs_p = [], False
    for raw in [x.strip() for x in params.split(',')]:
        if not raw or raw.endswith('?') or raw == '...':
            continue
        if raw.lower() in ('pos or x', 'x', 'y', 'z'):
            needs_p = True
        v = value_for(raw)
        if v is None:
            return None, False
        if v.startswith('p.'):
            needs_p = True
        if raw.lower() == 'pos or x':
            v = 'game.LocalPlayer.Position'
            needs_p = False
        args.append(v)
    return ', '.join(args), needs_p


def service_example(service, fn, params, kind):
    full = 'Services.%s.%s' % (service, fn)
    if kind == 'event':
        return '%s:Connect(function(...)\n  print("%s", ...)\nend)' % (full, fn)
    if kind == 'alias':
        return 'print(%s)' % full
    args, needs_p = call_args(params)
    if args is None:
        return None
    pre = 'local p = game.LocalPlayer.Position\n' if needs_p else ''
    call = '%s(%s)' % (full, args)
    if GETTER.match(fn):
        return pre + 'local result = %s\nprint(result)' % call
    return pre + call


def field_example(cls, fn):
    """print(block.Faces) for an object field, with the code that gets the object."""
    obj = OBJECTS.get(cls)
    if not obj or not obj[1]:
        return None
    var, make, guard = obj
    line = 'print(%s.%s)' % (var, fn)
    if guard:
        return make + '\nif %s then\n  %s\nend' % (var, line)
    return make + '\n' + line


def method_example(cls, fn, sep, params):
    CURRENT_CLASS[0] = cls
    try:
        args, needs_p = call_args(params)
    finally:
        CURRENT_CLASS[0] = None
    if args is None:
        return None
    pre = 'local p = game.LocalPlayer.Position\n' if needs_p else ''
    if sep == '.':
        call = '%s.%s(%s)' % (cls, fn, args)
        return pre + 'print(%s)' % call
    obj = OBJECTS.get(cls)
    if not obj or not obj[1]:
        return None
    var, make, guard = obj
    call = '%s:%s(%s)' % (var, fn, args)
    line = ('print(%s)' % call) if GETTER.match(fn) else call
    body = pre + make + '\n'
    if guard:
        body += 'if %s then\n  %s\nend' % (var, line)
    else:
        body += line
    return body
