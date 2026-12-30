"""Examples for every function of the API (used by gen_api.py for the interactive docs).

Hand-written examples come from tools/examples.txt; only field reads and signal observers have automatic fallbacks."""
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def load_handwritten():
    """Multiple keys on one heading share a complete example (e.g. fields read together)."""
    out, keys, buf = {}, [], []

    def finish():
        for key in keys:
            if key in out:
                raise ValueError('Duplicate example: ' + key)
            out[key] = '\n'.join(buf).strip('\n')
    path = os.path.join(ROOT, 'tools', 'examples.txt')
    if not os.path.exists(path):
        return out
    for line in open(path, encoding='utf-8'):
        line = line.rstrip('\n')
        if line.startswith('@@') and not line.startswith('@@ '):
            raise ValueError('Use a checked @@ heading for every API example')
        if line.startswith('@@ '):
            finish()
            keys, buf = line.split()[1:], []
        elif keys:
            buf.append(line)
        # lines before the first @@ are comments
    finish()
    return out


# Receiver setup for fields computed by a metatable.
OBJECTS = {
    'Face': ('face', 'local block = Services.Blocks.GetTargetBlock()\nlocal face = block and block.BestFace'),
    'Hitbox': ('hitbox', 'local entity = Services.EntityService.GetNearest(16)\nlocal hitbox = entity and entity.Hitbox'),
}


def field_example(cls, fn):
    """Only read fields on known receivers. Never guess arguments for actions."""
    factories = {
        'Block': 'Services.Blocks.GetTargetBlock()', 'Entity': 'Services.EntityService.GetNearest(16)',
        'Item': 'Services.ItemService.GetHeldItem()', 'LocalPlayer': 'Services.Players.LocalPlayer',
        'Camera': 'Services.CameraService.CurrentCamera', 'UDim': 'UDim.new(0.5, 10)',
        'UDim2': 'UDim2.fromOffset(12, 24)', 'Vector3': 'Services.PlayerService.GetPosition()',
        'Vector2': 'Vector2.new(3, 4)', 'Color3': 'Color3.fromRGB(90, 180, 240)',
        'Event': 'Services.EventService.CreateEvent("Sample", 7)',
        'BossBar': 'Services.BossBarService.GetBossBars()[1]',
        'RaycastResult': 'game.World.Raycast()', 'Bind': 'Services.BindService.GetBinds()[1]',
    }
    if cls in factories:
        return 'local value = %s\nif value then print(value.%s) else print("No %s available") end' % (factories[cls], fn, cls)
    if cls == 'PacketInfo':
        return 'Services.PacketService.PacketSent:Once(function(info) print(info.%s) end)' % fn
    obj = OBJECTS.get(cls)
    if obj and obj[1]:
        var, make = obj
        return make + '\nif %s then print(%s.%s) else print("No %s available") end' % (var, var, fn, cls)
    return None


def service_example(service, fn, params, kind):
    full = 'Services.%s.%s' % (service, fn)
    if kind == 'event':
        return '%s:Once(function(...) print("%s", ...) end)' % (full, fn)
    return None
