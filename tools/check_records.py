"""Check the generated result contracts. No service is exempt, including existing ones."""
import json
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
SCALARS = {'void', 'string', 'number', 'boolean', 'nil'}
UNTYPED = {'', 'table', 'any', '...'}
# Historical multi-value signatures give names instead of types.
NAMED_VALUES = set('consumed x y success left level total first last result max percent progress ticks '
                   'reason nextOffset blockLight skyLight biome errorMessage'.split())
# These earlier records carry types in the field index and explanations in
# their caller's documentation. Require per-field help for all new records.
TYPE_ONLY = set('''CommandNode CommandResult DeletedLine RecipeChanges AdvancementChanges ScriptProfile CallbackStats
EntityState ContainerInfo SignEditor MovementFlags WorldBorder WorldBounds SignSide BlockEntityData Precipitation
Weather RGB TextLayout CameraMatrices ScoreRow TeamRow ObjectiveRow StackSnapshot MenuSlot MenuChange MenuState
Bundle StationItem Station ItemUse Cooldown RecipeDisplay RecipeDetails BookState BookSettings BookFilter RecipeGrid
GridCell EntityIndexRow EquipmentRow LoadedChunk HeightColumn PlayerProfile Roster Advancement AdvancementDetails
AdvancementChange MapChange MapData MapIcon PopupChange Suggestions Suggestion Waypoint ConnectionInfo'''.split())
# Old dynamic maps still have no item type. Adding another opaque field is an error.
OPAQUE_FIELDS = {'EntityState.Equipment', 'EntityState.Effects', 'BlockEntityData.Patterns',
                 'StationItem.Enchantments', 'Station.Choices', 'EquipmentRow.Equipment',
                 'AdvancementDetails.Criteria'}


def legacy():
    names = set()
    for line in (ROOT / 'tools/legacy_results.txt').read_text(encoding='utf-8').splitlines():
        if line.startswith('#') or not line.strip():
            continue
        owner, *members = line.split()
        names.update(owner + member for member in members)
    return names


def check(model, previous):
    errors = []
    classes = {g['name'] for g in model['classes'] if g['items']}
    records = model['records']
    help_text = model.get('recordHelp', {})
    seen = set()

    def record(name, caller, parents):
        if name in parents or name in classes or name in SCALARS:
            return
        fields = records.get(name)
        if not fields:
            errors.append(f'{caller}: no documented fields for {name}')
            return
        for field, raw in fields.items():
            path = f'{caller} -> {name}.{field}'
            if not isinstance(raw, str) or not raw.strip():
                errors.append(f'{path}: missing type')
                continue
            nested = re.fullmatch(r'table<string, (\w+)>', raw)
            child = nested[1] if nested else raw.rstrip('[]?')
            if child in UNTYPED:
                if f'{name}.{field}' not in OPAQUE_FIELDS:
                    errors.append(f'{path}: missing nested table fields')
            else:
                record(child, path, parents | {name})
            if (name not in TYPE_ONLY or name in help_text) and not help_text.get(name, {}).get(field, '').strip():
                errors.append(f'{path}: missing field description')

    for group in model['services'] + model['classes']:
        for item in group['items']:
            key = group['name'] + item.get('sep', '.') + item['name']
            if item['kind'] in ('fn', 'method'):
                # Never silently accept a new opaque table, even when the generator
                # has no annotation at all and even inside a previously known service.
                signature = item.get('type') or ''
                if not re.fullmatch(r'\{X: number, Y: number\}', signature):
                    for value in re.split(r',\s*| or ', signature):
                        result = value.strip().rstrip('[]?')
                        if result in UNTYPED:
                            if key not in previous:
                                errors.append(f'{key}: missing result type or table fields. Add a named record in table_types.py or declare a scalar/void.')
                            seen.add(key)
                        elif not (result in NAMED_VALUES and ',' in signature):
                            record(result, key, set())
            for kind in item.get('payloadTypes', []):
                record(kind.rstrip('[]?'), key, set())
            if item.get('changeType'):
                record(item['changeType'].rstrip('[]?'), key, set())
    for name in sorted(previous - seen):
        errors.append(f'{name}: remove resolved entry from tools/legacy_results.txt')
    return errors


def verify():
    model = json.loads((ROOT / 'launcher-app/resources/docs/api.json').read_text(encoding='utf-8'))
    problems = check(model, legacy())
    if problems:
        raise ValueError('\n'.join(problems))
    return len(model['records'])


if __name__ == '__main__':
    print(verify(), 'record types and new result contracts checked')
