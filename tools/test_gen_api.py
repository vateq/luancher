"""Small source fixtures. The generator must follow changes without branch-specific API entries."""
import unittest
import re
from pathlib import Path

import check_messages
import check_records
import api_metadata
import gen_api
import library_docs
import table_types
import json


class SignatureTests(unittest.TestCase):
    def test_table_metadata_resolves(self):
        root = Path(__file__).resolve().parents[1]
        api = json.loads((root / 'launcher-app/resources/docs/api.json').read_text(encoding='utf-8'))
        items = {g['name'] + item.get('sep', '.') + item['name']: item
                 for g in api['services'] + api['classes'] for item in g['items']}
        classes = {g['name'] for g in api['classes']}
        known = classes | set(api['records']) | {'number', 'table', 'string', 'boolean', 'void'}
        for key, typ in table_types.RETURNS.items():
            self.assertEqual(items[key]['type'], typ, key)
            self.assertIn(typ.split(',')[0].rstrip('[]?'), known, key)
        for key, typ in table_types.CHANGES.items():
            item = items[key]
            self.assertEqual(item['changeType'], typ)
            self.assertIn(typ.rstrip('[]?'), known)
            if item['kind'] == 'event':
                self.assertEqual(item['params'], 'before, after', key)
            else:
                self.assertEqual(item['type'], 'Signal', key)
        for key, types in table_types.PAYLOADS.items():
            self.assertEqual(len(items[key]['params'].split(',')), len(types), key)
            self.assertEqual(items[key]['payloadTypes'], types)
        for key, (position, name) in table_types.OPTIONS.items():
            self.assertEqual(items[key]['optionsType'], name)
            self.assertTrue(api['optionTables'][name])
            self.assertLessEqual(position, len(items[key]['params'].split(',')))
        for fields in api['records'].values():
            for typ in fields.values():
                element = re.fullmatch(r'table<string, (\w+)>', typ)
                self.assertIn(element[1] if element else typ.rstrip('[]?'), known)

    def test_new_result_requires_a_shape(self):
        self.assertGreaterEqual(check_records.verify(), 75)
        member = dict(name='GetFreshView', kind='fn', params='')
        fixture = dict(services=[dict(name='WorldService', items=[member])], classes=[], records={})
        for result in ('', 'table', 'table[]?', 'boolean, table?', 'number or Unlisted',
                       'boolean, Unlisted[]', 'NewView?, reason?'):
            member['type'] = result
            self.assertIn('WorldService.GetFreshView', check_records.check(fixture, set())[0])
        fixture['records']['NewView'] = {'Child': 'NestedRow[]'}
        self.assertIn('NestedRow', check_records.check(fixture, set())[0])
        fixture['records']['NestedRow'] = {'Value': 'table?'}
        self.assertIn('NestedRow.Value', check_records.check(fixture, set())[0])
        fixture['records']['NestedRow'] = {'Count': 'number'}
        self.assertIn('missing field description', check_records.check(fixture, set())[0])
        fixture['recordHelp'] = {'NewView': {'Child': 'Result rows.'}, 'NestedRow': {'Count': 'Number of hits.'}}
        self.assertEqual(check_records.check(fixture, set()), [])
        member['type'] = 'void'
        self.assertEqual(check_records.check(fixture, set()), [])

    def test_new_records_and_ui_are_in_generated_data(self):
        root = Path(__file__).resolve().parents[1]
        api = json.loads((root / 'launcher-app/resources/docs/api.json').read_text(encoding='utf-8'))
        inst = next(g for g in api['classes'] if g['name'] == 'Inst')
        controls = {item['name']: item for item in inst['items']}
        self.assertEqual(len(controls), len(inst['items']), 'Duplicate Inst property or method')
        for key, typ in {'TabIndex': 'number', 'RememberPosition': 'boolean or string', 'Tooltip': 'string',
                         'SelectionStart': 'number', 'CursorPosition': 'number'}.items():
            item = controls[key]
            self.assertEqual(item['type'], typ, key)
            self.assertIn(key, item['example'])
            self.assertTrue(item.get('handwritten') and item['desc'])
        for record in ('AttributeRow AttributeValue EffectRow EffectInfo TickState RespawnPoint AnimationProgress '
                       'AnimationClip DamageSource HurtNotice PickupNotice BlockUpdates BlockBox TraceHit '
                       'BlockPower SidePower FluidState LevelChange ChunkChange EntityChange BlockEntityChange '
                       'SoundData ParticleData DisplayInfo').split():
            self.assertEqual(api['recordHelp'][record].keys(), api['records'][record].keys())
            self.assertTrue(all(api['recordHelp'][record].values()))

    def test_error_fragments_exist_in_engine(self):
        self.assertGreaterEqual(check_messages.verify(), 51)

    def test_changed_diagnostic_identifies_message_even_if_comment_remains(self):
        name = "Expected valid input"
        page = f"### Common errors\n| `{name}` | An old argument. | Enter a value. |"
        with self.assertRaisesRegex(ValueError, 'malformed'):
            check_messages.mismatches(page + '\n| Not quoted | Bad | Row |', [])
        for language, comment in [('lua', '--'), ('java', '//')]:
            path = Path('mock.' + language)
            src = f'{comment} "{name}"\nfail("{name}")'
            self.assertFalse(check_messages.mismatches(page, [(path, src)]))
            for broken in (src.splitlines()[0], src.replace('input")', 'input text")')):
                problems = check_messages.mismatches(page, [(path, broken)])
                self.assertEqual(problems, ['Missing or changed diagnostic: ' + name])

    def test_joined_error_needs_the_caller_and_current_suffix(self):
        page = "### Common errors\n| `GetBlock: expected x` | Missing coordinate. | Supply a coordinate. |"
        source = 'xyz(a, b, c, "GetBlock")\nrawerror((what or "position") .. ": expected x", 3)'
        self.assertFalse(check_messages.mismatches(page, [(Path("mock.lua"), source)]))
        for broken in (source.replace('GetBlock', 'GetOther'), source.replace('expected x', 'expected y')):
            result = check_messages.mismatches(page, [(Path("mock.lua"), broken + '\nprint(": expected x")')])
            self.assertEqual(result, ['Missing or changed diagnostic: GetBlock: expected x'])

    def test_private_bridge_wrappers_and_query_schemas(self):
        methods = {}
        gen_api.collect(['function native.log(level, text) end', 'function I.log(level, text) end',
                         'function string.formatName(name) end'], {}, methods)
        self.assertEqual(list(methods), ['string'])
        # Scan metadata must follow actual declarations and stay local to this API build.
        empty = dict(services=[], classes=[])
        table_types.enrich(empty)
        self.assertNotIn('ModifierRow', empty['records'])
        for key, signature in table_types.SCAN_RESULTS.items():
            owner, name = key.split('.', 1)
            item = dict(name=name, kind='fn')
            model = dict(services=[dict(name=owner, items=[item])],
                         classes=[dict(name=c, items=[dict(kind='field', name='X', type='number')])
                                  for c in ('Vector3', 'Item')])
            table_types.enrich(model)
            self.assertEqual(item['type'], signature)
            self.assertEqual(check_records.check(model, set()), [])
        self.assertNotIn('ModifierRow', empty['records'])

    def test_source_controls_parameters(self):
        services, methods = {}, {}
        gen_api.collect([
            'local ps = service("PacketService", {',
            '  -- GetField(packet or id, path, options?): read a field.',
            '  GetField = function(p, field, export) return field end,',
            '  -- GetPage(cursor?): stale example without the new arguments.',
            '  GetPage = function(cursor, limit, extraFilter) return cursor end,',
            '})',
            '-- AttachTo(entity, part, opts?) returns a local attachment.',
            'function Model:AttachTo(entity, part, opts)',
            '-- block:PacketMine(extraTicks?): mine a block.',
            'function Block:PacketMine(extra)',
        ], services, methods)
        args = {key: params for _, key, params, _ in services['PacketService']['items']}
        self.assertEqual(args['GetField'], 'packetOrId, path, options?')
        self.assertEqual(args['GetPage'], 'cursor, limit, extraFilter')
        self.assertEqual(methods['Model'][0][1], 'entity, part, opts?')
        self.assertEqual(methods['Block'][0][1], 'extraTicks?')
        self.assertEqual(api_metadata.parameter_labels('PlayerService.SetSpeed', 'mult, future'),
                         'multiplier, future')

    def test_library_parameters_and_aliases_follow_source(self):
        body = """local Kit = {}
local changed = Signal.new()
Kit.Changed = changed
function Kit.new(title, count, future)
  local panel = {}
  function panel:Draw(text, color) end
  function panel.Update(self, items, keepPage) end
  function panel.Hide(self) end
  return panel
end
function Handle:Close() end
Handle.Destroy = Handle.Close
return Kit"""
        self.assertEqual(library_docs.public_functions('Kit', body, 'listener'), {
            'Kit.new': 'title, count, future', 'Kit.Changed:Connect': 'listener',
            'panel:Update': 'items, keepPage', 'panel:Hide': '',
            'panel:Draw': 'text, color', 'Handle:Close': '', 'Handle:Destroy': '',
        })

    def test_no_invented_declarations(self):
        # Drop a real feature from the in-memory source. Even metadata enrichment
        # must not put it back. The normal examples check would flag its stale keys.
        services, methods, fields = {}, {}, {}
        for file in ('services.lua', 'ui.lua', 'prelude.lua'):
            gen_api.collect(gen_api.read(file), services, methods, fields=fields)
        services.pop('ModelService')
        methods.pop('Model')
        fields.pop('Model')
        methods['Signal'] = [row for row in methods['Signal'] if row[0] != 'DisconnectAll']
        packet = services['PacketService']
        packet['items'] = [row for row in packet['items'] if row[1] != 'GetPage']
        api_metadata.enrich(services, methods, fields, '', '')
        self.assertNotIn('ModelService', services)
        self.assertNotIn('Model', methods)
        self.assertNotIn('Model', fields)
        self.assertFalse(any(row[0] == 'DisconnectAll' for row in methods['Signal']))
        self.assertFalse(any(row[1] == 'GetPage' for row in packet['items']))


if __name__ == '__main__':
    unittest.main()
