"""Older names that keep working in scripts but stay out of the docs, completions and the AI handbook.

Editors and checks read them from api.json ("legacy"), so an old script shows no false warning."""

# Everything else in PacketService is older recording, history and replay code used by the packet spy window.
PACKET_SERVICE = {'Send', 'Create', 'Resend', 'GetFieldTypes', 'PacketSent', 'PacketReceived',
                  'InventoryPackets', 'MovementPackets', 'ActionPackets'}
SERVICES = {'HookService'}
CLASSES = {'ReplayHandle', 'PacketPage', 'CaptureInfo'}
FIELDS = {'BundleId', 'BundleIndex', 'Reason', 'Script', 'HookId', 'Bundled'}
LIBRARY = 'Tools.packets.'


def split(services, methods, fields):
    """Remove the hidden entries in place and return their full names."""
    legacy = []
    for name in SERVICES & set(services):
        legacy += ['Services.' + name] + ['Services.%s.%s' % (name, item[1]) for item in services.pop(name)['items']]
    if 'PacketService' in services:
        shown = []
        for item in services['PacketService']['items']:
            if item[1].split('.')[0] in PACKET_SERVICE:
                shown.append(item)
            else:
                legacy.append('Services.PacketService.' + item[1])
        services['PacketService']['items'] = shown
    for cls in CLASSES:
        methods.pop(cls, None)
        fields.pop(cls, None)
    for cls in ('Packet', 'PacketInfo', 'PacketRecord'):
        if cls in fields:
            fields[cls] = [f for f in fields[cls] if f[0] not in FIELDS]
    return sorted(legacy)
