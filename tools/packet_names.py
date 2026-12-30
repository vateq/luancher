"""Packet names for the editors, Docs and the handbook.

tools/packet-names.txt lists every packet of the bundled game version (id|direction|class|phase). The offline packet
test compares it with the game. HELP explains the packets people look for first, in the words they would use."""
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

HELP = {
    # You send
    'attack': 'You hit an entity. This is the packet that deals damage. Cancel it to stop the hit.',
    'punch': 'Arm swing on a left click. Cancelling it hides the swing but the hit still counts.',
    'interact': 'You right-click an entity, e.g. a villager.',
    'use_item': 'You use the held item, e.g. eat, throw or draw a bow.',
    'use_item_on': 'You right-click a block with a hand: place, open or press.',
    'player_action': 'You start, stop or finish mining, drop an item, swap hands, release an item or stab with a spear.',
    'move_player_pos': 'You move without turning.',
    'move_player_pos_rot': 'You move and turn.',
    'move_player_rot': 'You turn without moving.',
    'player_command': 'You start or stop sprinting, leave a bed or start gliding.',
    'player_input': 'Your movement keys, jump and sneak changed.',
    'player_abilities': 'Outgoing: you start or stop flying. Incoming: flight and speed set by the server.',
    'set_carried_item': 'You select a hotbar slot.',
    'container_click': 'You click a slot in a chest, inventory or other menu.',
    'container_close': 'A menu closes.',
    'container_button_click': 'You press a menu button, e.g. an enchantment.',
    'select_trade': 'You pick a villager offer.',
    'place_recipe': 'You click a recipe in the recipe book.',
    'chat': 'You send a chat message.',
    'chat_command': 'You send a command. The text has no slash.',
    'client_command': 'You respawn or ask for statistics.',
    'client_tick_end': 'Sent every tick.',
    'swing_animation': 'Another player or mob swings an arm.',
    # The server sends
    'set_health': 'Your health and food changed.',
    'hurt_animation': 'An entity shows the hurt effect.',
    'damage_event': 'An entity took damage, with its cause.',
    'set_entity_motion': 'Velocity of an entity. Knockback on you also comes this way.',
    'explode': 'An explosion, with your knockback.',
    'player_position': 'The server moves you, e.g. a teleport.',
    'system_chat': 'A message from the server or a plugin.',
    'player_chat': 'A chat message from a player.',
    'open_screen': 'The server opens a menu.',
    'container_set_content': 'All items of a menu.',
    'container_set_slot': 'One slot of a menu changed.',
    'block_update': 'One block changed.',
    'section_blocks_update': 'Several blocks changed at once.',
    'add_entity': 'An entity appears.',
    'remove_entities': 'Entities disappear.',
    'sound': 'A sound at a position.',
    'level_particles': 'Particles appear.',
    'set_time': 'World time.',
}


def pretty(name):
    return '_'.join(part.capitalize() for part in name.split('_'))


def rows():
    """(id, direction in/out/both, help), sorted by name. One id can exist in both directions."""
    found = {}
    for line in open(os.path.join(ROOT, 'tools', 'packet-names.txt'), encoding='utf-8'):
        if line.strip() and not line.startswith('#'):
            name, direction, _, _ = line.rstrip('\n').split('|')
            found[name] = direction if found.get(name, direction) == direction else 'both'
    unknown = sorted(set(HELP) - set(found))
    if unknown:
        raise ValueError('tools/packet_names.py explains packets the game does not have: ' + ', '.join(unknown))
    return [(name, found[name], HELP.get(name, '')) for name in sorted(found)]


DIRECTIONS = {'out': 'you send', 'in': 'server sends', 'both': 'both directions'}


def completions():
    return [f'Enum.Packet.{pretty(n)}|"{n}" ({DIRECTIONS[d]}) {h}'.rstrip() for n, d, h in rows()]


def table():
    """Markdown rows of the explained packets, outgoing first."""
    out = ['| You want to catch | Packet | Direction |', '|---|---|---|']
    known = {n: d for n, d, _ in rows()}
    for name, text in HELP.items():
        out.append(f'| {text} | `{name}` | {known[name]} |')
    return out


def index():
    """All names in two compact lines for the handbook."""
    data = rows()
    return ['- "out": ' + ' '.join(n for n, d, _ in data if d in ('out', 'both')),
            '- "in": ' + ' '.join(n for n, d, _ in data if d in ('in', 'both'))]
