'use strict';
// ScratchCode addon: build scripts from blocks (Blockly). A block script is saved as a normal Lua file
// (name.blocks.lua): the Lua the blocks make, plus the blocks themselves in a comment at the end, so the game runs it
// like any script and the launcher can open the blocks again.
(function () {
  const MARK = '--[==[SCRATCHCODE';
  const END = ']==]';
  const isBlockFile = name => /\.blocks\.lua$/i.test(name || '');

  // ------------------------------------------------------------------ colours of the categories
  const C = { events: '#d9a520', actions: '#3d8bd9', player: '#2bb56b', world: '#9b6bff', camera: '#e0624a', values: '#21a0a0' };

  const KEYS = [
    ...'RFGVXCZBHJKLNMPOIUYTQEWASD'.split('').map(k => [k, k]),
    ['Right mouse button', 'MouseButton2'], ['Left mouse button', 'MouseButton1'], ['Middle mouse button', 'MouseButton3'],
    ['Side mouse button 4', 'MouseButton4'], ['Side mouse button 5', 'MouseButton5'],
    ...Array.from({ length: 10 }, (_, i) => [String(i), ['Zero', 'One', 'Two', 'Three', 'Four', 'Five', 'Six', 'Seven', 'Eight', 'Nine'][i]]),
    ...Array.from({ length: 12 }, (_, i) => ['F' + (i + 1), 'F' + (i + 1)]),
    ['Space', 'Space'], ['Left Shift', 'LeftShift'], ['Right Shift', 'RightShift'], ['Left Ctrl', 'LeftControl'], ['Left Alt', 'LeftAlt'],
    ['Tab', 'Tab'], ['Caps Lock', 'CapsLock'], ['Up', 'Up'], ['Down', 'Down'], ['Left', 'Left'], ['Right', 'Right'],
  ];
  const COLORS = [
    ['red', 'Color3.fromRGB(255, 70, 70)'], ['green', 'Color3.fromRGB(61, 220, 132)'], ['blue', 'Color3.fromRGB(91, 140, 255)'],
    ['yellow', 'Color3.fromRGB(245, 200, 60)'], ['purple', 'Color3.fromRGB(155, 107, 255)'], ['white', 'Color3.fromRGB(255, 255, 255)'],
  ];

  // ------------------------------------------------------------------ block definitions (JSON) and their Lua
  // Each entry: [type, json, lua(block, gen) -> code or [code, order]]
  const defs = [];
  const def = (type, json, lua) => defs.push([type, json, lua]);
  const val = (b, g, name, fallback) => g.valueToCode(b, name, 99 /* ORDER_NONE */) || fallback;
  const body = (b, g, name = 'DO') => g.statementToCode(b, name);
  const ATOMIC = 0, HIGH = 1;
  const hat = (msg, args, colour, tooltip) => ({
    message0: msg + ' %' + (args.length + 1), args0: [...args, { type: 'input_statement', name: 'DO' }],
    colour, tooltip, hat: 'cap',
  });
  const stmt = (msg, args, colour, tooltip) => ({ message0: msg, args0: args, previousStatement: null, nextStatement: null, colour, tooltip });
  const value = (msg, args, output, colour, tooltip) => ({ message0: msg, args0: args, output, colour, tooltip });
  const num = (name, check = 'Number') => ({ type: 'input_value', name, check });
  const any = name => ({ type: 'input_value', name });
  const drop = (name, options) => ({ type: 'field_dropdown', name, options });
  const ind = s => s.replace(/^(?=.)/gm, '  ');
  // a name, a field, a call or a literal needs no parentheses around it
  function isAtom(c) {
    if (/^(-?\d+(\.\d+)?|"[^"\\]*"|'[^'\\]*'|nil|true|false)$/.test(c)) return true;
    const m = c.match(/^[A-Za-z_]\w*(\s*[.:]\s*[A-Za-z_]\w*)*/);
    if (!m) return false;
    let i = m[0].length;
    while (i < c.length) {
      if (c[i] !== '(' && c[i] !== '[') return false;
      const open = c[i], close = open === '(' ? ')' : ']';
      let depth = 0, q = null;
      for (; i < c.length; i++) {
        const ch = c[i];
        if (q) { if (ch === '\\') i++; else if (ch === q) q = null; continue; }
        if (ch === '"' || ch === "'") { q = ch; continue; }
        if (ch === open) depth++;
        else if (ch === close && --depth === 0) { i++; break; }
      }
      if (depth !== 0) return false;
      const rest = c.slice(i).match(/^([.:][A-Za-z_]\w*)*/);
      i += rest ? rest[0].length : 0;
    }
    return true;
  }

  // ---- events
  def('lc_on_start', hat('when the script starts', [], C.events, 'Runs once when the script starts (next to the other events, so a "forever" here does not stop them).'),
    (b, g) => '-- when the script starts\nServices.RunService.Spawn(function()\n' + body(b, g) + 'end)\n\n');
  def('lc_on_tick', hat('every tick (20 times a second)', [], C.events, 'Runs 20 times a second while you are in a world.'),
    (b, g) => 'Services.RunService.Heartbeat:Connect(function()\n  if not Services.PlayerService.InGame() then return end\n' + body(b, g) + 'end)\n\n');
  def('lc_every', hat('every %1 seconds', [num('SECONDS')], C.events, 'Repeats the blocks inside, waiting the given seconds each time.'),
    (b, g) => `Services.RunService.Spawn(function()\n  while true do\n    wait(${val(b, g, 'SECONDS', '1')})\n` + ind(body(b, g)) + '  end\nend)\n\n');
  def('lc_on_key', hat('when %1 is %2', [drop('KEY', KEYS), drop('MODE', [['pressed', 'Press'], ['held (repeats)', 'Hold'], ['toggled on', 'Toggle']])], C.events,
    'Runs when you press the key or mouse button in game. "held" repeats every tick while you hold it; "toggled on" repeats until you press it again.'),
    (b, g) => {
      const key = b.getFieldValue('KEY'), mode = b.getFieldValue('MODE');
      const field = mode === 'Press' ? 'bindstart' : 'whileactive';
      return `Services.BindService.CreateBind({\n  bind = Enum.KeyCode.${key},\n  bindtype = Enum.BindType.${mode},\n  ${field} = function()\n`
        + ind(body(b, g)) + '  end,\n})\n\n';
    });
  def('lc_on_command', hat('when I type the chat command / %1', [{ type: 'field_input', name: 'NAME', text: 'hello' }], C.events,
    'Typing /name in chat runs the blocks instead of sending it. "command words" holds what came after the name.'),
    (b, g) => `Services.ChatService.CreateCommand(${JSON.stringify(b.getFieldValue('NAME').replace(/^\//, ''))}, function(args, raw)\n` + body(b, g) + 'end)\n\n');
  def('lc_on_chat', hat('when a chat message arrives', [], C.events, 'Runs for every chat message. Use "chat message" to read it.'),
    (b, g) => 'Services.ChatService.MessageReceived:Connect(function(message, sender)\n' + body(b, g) + 'end)\n\n');
  def('lc_on_player', hat('when a player %1', [drop('WHAT', [['joins', 'PlayerAdded'], ['leaves', 'PlayerRemoving']])], C.events,
    'Runs when a player joins or leaves. Use "that player" to read who.'),
    (b, g) => `Services.Players.${b.getFieldValue('WHAT')}:Connect(function(player)\n` + body(b, g) + 'end)\n\n');
  def('lc_on_me', hat('when I %1', [drop('WHAT', [['take damage', 'OnDamage'], ['die', 'OnDeath'], ['respawn', 'OnRespawn'], ['jump', 'OnJump'], ['attack', 'OnAttack']])], C.events,
    'Runs when this happens to your player.'),
    (b, g) => `Services.PlayerService.${b.getFieldValue('WHAT')}:Connect(function(thing, event)\n` + body(b, g) + 'end)\n\n');
  def('lc_command_words', value('command words', [], 'Array', C.events, 'The words typed after the command name (a list). Only inside "when I type the chat command".'),
    () => ['(args or {})', ATOMIC]);
  def('lc_chat_message', value('chat message', [], 'String', C.events, 'The text of the message. Only inside "when a chat message arrives".'),
    () => ['tostring(message or "")', ATOMIC]);
  def('lc_event_player', value('that player', [], 'Entity', C.events, 'The player who joined or left.'), () => ['player', ATOMIC]);

  // ---- actions
  def('lc_print', stmt('print %1', [any('TEXT')], C.actions, 'Writes in the log (Right Shift → console) and in the launcher.'),
    (b, g) => `print(${val(b, g, 'TEXT', '""')})\n`);
  def('lc_show', stmt('show me %1', [any('TEXT')], C.actions, 'A chat line only you see.'),
    (b, g) => `Services.ChatService.Show(tostring(${val(b, g, 'TEXT', '""')}))\n`);
  def('lc_say', stmt('say in chat %1', [any('TEXT')], C.actions, 'Sends a chat message everyone sees (or a /command). At most once a second.'),
    (b, g) => `Services.ChatService.Send(tostring(${val(b, g, 'TEXT', '""')}))\n`);
  def('lc_wait', stmt('wait %1 seconds', [num('SECONDS')], C.actions, 'Waits, then goes on with the next block. 0.05 seconds = one tick.'),
    (b, g) => `wait(${val(b, g, 'SECONDS', '1')})\n`);
  def('lc_forever', { message0: 'forever %1', args0: [{ type: 'input_statement', name: 'DO' }], previousStatement: null, colour: C.actions,
    tooltip: 'Repeats the blocks inside until the script ends. Waits one tick each time round, so the game does not freeze.' },
  (b, g) => 'while true do\n' + body(b, g) + '  wait()\nend\n');
  def('lc_title', stmt('show title %1 subtitle %2', [any('TITLE'), any('SUB')], C.actions, 'A big title in the middle of the screen (only you see it).'),
    (b, g) => `Services.TitleService.Show(tostring(${val(b, g, 'TITLE', '""')}), tostring(${val(b, g, 'SUB', '""')}))\n`);

  // ---- player
  def('lc_jump', stmt('jump', [], C.player, 'Jumps once.'), () => 'Services.PlayerService.Jump()\n');
  def('lc_toggle', stmt('%1 %2', [drop('WHAT', [['fly', 'SetFly'], ['sneak', 'Sneak'], ['sprint', 'Sprint'], ['no fall damage', 'SetNoFall'], ['auto sprint', 'SetAutoSprint'], ['criticals', 'SetCriticals']]),
    drop('ON', [['on', 'true'], ['off', 'false']])], C.player, 'Turns a player feature on or off.'),
  b => `Services.PlayerService.${b.getFieldValue('WHAT')}(${b.getFieldValue('ON')})\n`);
  def('lc_speed', stmt('set walk speed ×%1', [num('MULT')], C.player, '1 = normal, 2 = twice as fast.'),
    (b, g) => `Services.PlayerService.SetSpeed(${val(b, g, 'MULT', '1')})\n`);
  def('lc_click', stmt('click %1', [drop('BUTTON', [['left (attack / mine)', 'Left'], ['right (use / place)', 'Right'], ['middle (pick block)', 'Middle']])], C.player,
    'A real mouse click.'), b => `Services.PlayerService.Click("${b.getFieldValue('BUTTON')}")\n`);
  def('lc_use_item', stmt('use the held item', [], C.player, 'Eat, throw, shoot... like a right click into the air.'), () => 'Services.PlayerService.UseItem()\n');
  def('lc_attack', stmt('attack %1', [{ type: 'input_value', name: 'TARGET', check: 'Entity' }], C.player, 'Hits that entity once (if it is in reach).'),
    (b, g) => `do local t = ${val(b, g, 'TARGET', 'nil')} if t then Services.EntityService.Attack(t) end end\n`);
  def('lc_select_slot', stmt('hold hotbar slot %1', [num('SLOT')], C.player, 'Selects slot 1-9 of the hotbar.'),
    (b, g) => `Services.InventoryService.SelectSlot(${val(b, g, 'SLOT', '1')})\n`);
  def('lc_command', stmt('run command / %1', [any('CMD')], C.player, 'Runs a Minecraft command, e.g. "time set day".'),
    (b, g) => `Services.ChatService.Send("/" .. tostring(${val(b, g, 'CMD', '""')}):gsub("^/", ""))\n`);

  // ---- camera
  def('lc_look', stmt('%1 look at %2', [drop('HOW', [['silently', 'silent'], ['smoothly (moves the camera)', 'camera']]), any('TARGET')], C.camera,
    'Silently: your player turns, your camera does not (others see you look). Smoothly: the camera turns.'),
  (b, g) => {
    const t = val(b, g, 'TARGET', 'nil');
    return b.getFieldValue('HOW') === 'silent'
      ? `do local t = ${t} if t then Services.CameraService.SilentLookAt(t) end end\n`
      : `do local t = ${t} if t then Services.CameraService.LookAt(t, 1) end end\n`;
  });
  def('lc_stop_look', stmt('stop looking (camera and player look the same way again)', [], C.camera, 'Ends a silent look.'),
    () => 'Services.CameraService.ClearSilentLook()\n');
  def('lc_highlight', stmt('highlight %1 in %2', [{ type: 'input_value', name: 'TARGET', check: 'Entity' }, drop('COLOR', COLORS)], C.camera,
    'Draws a coloured outline you see through walls.'),
  (b, g) => `do local t = ${val(b, g, 'TARGET', 'nil')} if t then Services.RenderService.Highlight(t, ${b.getFieldValue('COLOR')}) end end\n`);
  def('lc_clear_highlights', stmt('remove all highlights', [], C.camera, 'Removes the outlines this script drew.'),
    () => 'Services.RenderService.ClearHighlights()\n');
  def('lc_zoom', stmt('zoom %1 ×', [num('Z')], C.camera, '1 = normal, 4 = four times closer.'),
    (b, g) => `Services.CameraService.SetZoom(${val(b, g, 'Z', '1')})\n`);

  // ---- values
  def('lc_my_stat', value('my %1', [drop('WHAT', [['health', 'GetHealth'], ['max health', 'GetMaxHealth'], ['hunger', 'GetHunger'], ['armor', 'GetArmor'], ['XP level', 'GetXP'], ['fall distance', 'GetFallDistance']])],
    'Number', C.values, 'A number about your player.'), b => [`(Services.PlayerService.${b.getFieldValue('WHAT')}() or 0)`, ATOMIC]);
  def('lc_my_pos', value('my %1', [drop('AXIS', [['X', 'X'], ['Y', 'Y'], ['Z', 'Z']])], 'Number', C.values, 'Where you stand.'),
    b => [`Services.PlayerService.GetPosition().${b.getFieldValue('AXIS')}`, ATOMIC]);
  def('lc_am_i', value('I am %1', [drop('WHAT', [['on the ground', 'IsOnGround'], ['in the air', 'IsInAir'], ['in water', 'IsInWater'], ['in lava', 'IsInLava'], ['flying', 'IsFlying'], ['able to land a critical hit', 'CritPossible']])],
    'Boolean', C.values, 'true or false.'), b => [`(Services.PlayerService.${b.getFieldValue('WHAT')}() == true)`, ATOMIC]);
  def('lc_key_down', value('%1 is held down', [drop('KEY', KEYS)], 'Boolean', C.values, 'true while you hold that key or mouse button.'),
    b => [`Services.UserInputService.IsKeyDown(Enum.KeyCode.${b.getFieldValue('KEY')})`, ATOMIC]);
  def('lc_holding', value('I hold %1', [drop('WHAT', [['a sword', '_sword$'], ['an axe', '_axe$'], ['a pickaxe', '_pickaxe$'], ['a bow', ':bow$'], ['food', 'FOOD'], ['nothing', 'EMPTY']])],
    'Boolean', C.values, 'Checks the item in your main hand.'),
  b => {
    const w = b.getFieldValue('WHAT');
    if (w === 'EMPTY') return ['(function() local it = Services.ItemService.GetHeldItem() return it == nil or it.Empty end)()', ATOMIC];
    if (w === 'FOOD') return ['(function() local it = Services.ItemService.GetHeldItem() return it ~= nil and it.Food ~= nil end)()', ATOMIC];
    return [`(function() local it = Services.ItemService.GetHeldItem() return it ~= nil and not it.Empty and (it.Id or ""):match("${w}") ~= nil end)()`, ATOMIC];
  });
  def('lc_held_name', value('name of the held item', [], 'String', C.values, 'e.g. "Diamond Sword", or "" when your hand is empty.'),
    () => ['(function() local it = Services.ItemService.GetHeldItem() return it and not it.Empty and it.Name or "" end)()', ATOMIC]);
  def('lc_nearest', value('nearest %1 within %2 blocks', [drop('KIND', [['player', 'player'], ['mob', 'mob'], ['monster', 'Monster'], ['animal', 'Animal']]), num('RANGE')],
    'Entity', C.values, 'The closest one, or nothing (nil) when there is none. Use "exists" to check.'),
  (b, g) => {
    const r = val(b, g, 'RANGE', '5'), k = b.getFieldValue('KIND');
    if (k === 'player') return [`Services.Players.GetNearestPlayer(${r})`, ATOMIC];
    const cond = k === 'mob' ? 'e.TypeName ~= "Player"' : `e.TypeName == "${k}"`;
    return [`(function() local best for _, e in ipairs(Services.EntityService.GetLiving(${r})) do if ${cond} and (best == nil or e.Distance < best.Distance) then best = e end end return best end)()`, ATOMIC];
  });
  def('lc_looked_at', value('the entity I look at', [], 'Entity', C.values, 'The entity under your crosshair, or nothing (nil).'),
    () => ['Services.EntityService.GetTarget()', ATOMIC]);
  def('lc_players', value('all players', [], 'Array', C.values, 'A list of every player near you (use "for each item in list").'),
    () => ['Services.Players.GetPlayers()', ATOMIC]);
  def('lc_entity_prop', value('%1 of %2', [drop('PROP', [['name', 'Name'], ['health', 'Health'], ['distance', 'Distance'], ['X', 'X'], ['Y', 'Y'], ['Z', 'Z'], ['type', 'TypeName'], ['armor', 'ArmorValue']]),
    { type: 'input_value', name: 'TARGET' }], null, C.values, 'Reads something about an entity (nothing when it is nil).'),
  (b, g) => {
    const p = b.getFieldValue('PROP'), t = val(b, g, 'TARGET', 'nil');
    const field = ['X', 'Y', 'Z'].includes(p) ? `Position.${p}` : p;
    if (/^[A-Za-z_]\w*$/.test(t) && t !== 'nil') return [`(${t} and ${t}.${field})`, ATOMIC];
    return [`(function(e) if e == nil then return nil end return e.${field} end)(${t})`, ATOMIC];
  });
  def('lc_exists', value('%1 exists', [any('THING')], 'Boolean', C.values, 'true when it is something (not nil). Use it after "nearest ...".'),
    (b, g) => [`(${val(b, g, 'THING', 'nil')} ~= nil)`, ATOMIC]);
  def('lc_time', value('seconds since the script started', [], 'Number', C.values, 'A clock: 0.05 more every tick.'),
    () => ['(Services.RunService.GetTick() / 20)', ATOMIC]);

  // ---- plain Lua (what the language switch keeps when it has no block for it)
  def('lc_lua', stmt('Lua %1', [{ type: 'field_input', name: 'CODE', text: '-- Lua code' }], '#5b6478',
    'One line of Lua code, run as it is. Lines that follow each other make one piece of code (for example a function and its "end").'),
  b => b.getFieldValue('CODE') + '\n');
  def('lc_lua_expr', value('Lua %1', [{ type: 'field_input', name: 'CODE', text: 'nil' }], null, '#5b6478', 'A Lua expression, used as a value.'),
    b => { const c = (b.getFieldValue('CODE') || 'nil').trim(); return [isAtom(c) ? c : `(${c})`, ATOMIC]; });

  // ------------------------------------------------------------------ toolbox
  const blk = type => ({ kind: 'block', type });
  const withNum = (type, input, n) => ({ kind: 'block', type, inputs: { [input]: { shadow: { type: 'math_number', fields: { NUM: n } } } } });
  const withText = (type, input, t) => ({ kind: 'block', type, inputs: { [input]: { shadow: { type: 'text', fields: { TEXT: t } } } } });
  const toolbox = {
    kind: 'categoryToolbox',
    contents: [
      { kind: 'category', name: 'Events', colour: C.events, contents: [
        blk('lc_on_start'), blk('lc_on_tick'), withNum('lc_every', 'SECONDS', 1), blk('lc_on_key'), blk('lc_on_command'), blk('lc_command_words'),
        blk('lc_on_chat'), blk('lc_chat_message'), blk('lc_on_player'), blk('lc_event_player'), blk('lc_on_me')] },
      { kind: 'category', name: 'Actions', colour: C.actions, contents: [
        withText('lc_print', 'TEXT', 'Hello!'), withText('lc_show', 'TEXT', 'Only I see this'), withText('lc_say', 'TEXT', 'Hi everyone'),
        withNum('lc_wait', 'SECONDS', 1), blk('lc_forever'),
        { kind: 'block', type: 'lc_title', inputs: { TITLE: { shadow: { type: 'text', fields: { TEXT: 'Hello' } } }, SUB: { shadow: { type: 'text', fields: { TEXT: '' } } } } }] },
      { kind: 'category', name: 'Player', colour: C.player, contents: [
        blk('lc_jump'), blk('lc_toggle'), withNum('lc_speed', 'MULT', 2), blk('lc_click'), blk('lc_use_item'),
        { kind: 'block', type: 'lc_attack', inputs: { TARGET: { block: { type: 'lc_nearest', inputs: { RANGE: { shadow: { type: 'math_number', fields: { NUM: 4 } } } } } } } },
        withNum('lc_select_slot', 'SLOT', 1), withText('lc_command', 'CMD', 'time set day')] },
      { kind: 'category', name: 'Camera & ESP', colour: C.camera, contents: [
        { kind: 'block', type: 'lc_look', inputs: { TARGET: { block: { type: 'lc_nearest', inputs: { RANGE: { shadow: { type: 'math_number', fields: { NUM: 5 } } } } } } } },
        blk('lc_stop_look'), blk('lc_highlight'), blk('lc_clear_highlights'), withNum('lc_zoom', 'Z', 4)] },
      { kind: 'category', name: 'Game values', colour: C.values, contents: [
        blk('lc_my_stat'), blk('lc_my_pos'), blk('lc_am_i'), blk('lc_key_down'), blk('lc_holding'), blk('lc_held_name'),
        withNum('lc_nearest', 'RANGE', 5), blk('lc_looked_at'), blk('lc_players'), blk('lc_entity_prop'), blk('lc_exists'), blk('lc_time')] },
      { kind: 'category', name: 'Lua code', colour: '#5b6478', contents: [blk('lc_lua'), blk('lc_lua_expr')] },
      { kind: 'sep' },
      { kind: 'category', name: 'Logic', categorystyle: 'logic_category', contents: [
        blk('controls_if'), { kind: 'block', type: 'controls_if', extraState: { hasElse: true } }, blk('logic_compare'), blk('logic_operation'),
        blk('logic_negate'), blk('logic_boolean'), blk('logic_null'), blk('logic_ternary')] },
      { kind: 'category', name: 'Loops', categorystyle: 'loop_category', contents: [
        withNum('controls_repeat_ext', 'TIMES', 10), blk('controls_whileUntil'),
        { kind: 'block', type: 'controls_for', inputs: { FROM: { shadow: { type: 'math_number', fields: { NUM: 1 } } }, TO: { shadow: { type: 'math_number', fields: { NUM: 10 } } }, BY: { shadow: { type: 'math_number', fields: { NUM: 1 } } } } },
        blk('controls_forEach'), blk('controls_flow_statements')] },
      { kind: 'category', name: 'Math', categorystyle: 'math_category', contents: [
        blk('math_number'), blk('math_arithmetic'), blk('math_single'), blk('math_round'), blk('math_number_property'), blk('math_modulo'),
        { kind: 'block', type: 'math_random_int', inputs: { FROM: { shadow: { type: 'math_number', fields: { NUM: 1 } } }, TO: { shadow: { type: 'math_number', fields: { NUM: 10 } } } } },
        blk('math_random_float'), blk('math_constrain'), blk('math_on_list')] },
      { kind: 'category', name: 'Text', categorystyle: 'text_category', contents: [
        blk('text'), blk('text_join'), blk('text_append'), blk('text_length'), blk('text_isEmpty'), blk('text_indexOf'),
        blk('text_charAt'), blk('text_getSubstring'), blk('text_changeCase'), blk('text_trim'), blk('text_count'), blk('text_replace')] },
      { kind: 'category', name: 'Lists', categorystyle: 'list_category', contents: [
        blk('lists_create_with'), { kind: 'block', type: 'lists_create_with', extraState: { itemCount: 0 } }, blk('lists_length'), blk('lists_isEmpty'),
        blk('lists_indexOf'), blk('lists_getIndex'), blk('lists_setIndex'), blk('lists_getSublist'), blk('lists_sort'), blk('lists_split')] },
      { kind: 'category', name: 'Variables', categorystyle: 'variable_category', custom: 'VARIABLE' },
      { kind: 'category', name: 'Functions', categorystyle: 'procedure_category', custom: 'PROCEDURE' },
    ],
  };

  // ------------------------------------------------------------------ setup
  let ready = false, workspace = null, onChange = null;
  function setup() {
    if (ready) return true;
    if (!window.Blockly || !window.lua) return false;
    const B = window.Blockly, gen = window.lua.luaGenerator;
    for (const [type, json, lua] of defs) {
      B.Blocks[type] = { init() { this.jsonInit(json); } };
      gen.forBlock[type] = lua;
    }
    // Lua 5.1 has no goto: "continue" is not available there
    const flow = gen.forBlock.controls_flow_statements;
    gen.forBlock.controls_flow_statements = function (b, g) {
      if (b.getFieldValue('FLOW') === 'CONTINUE') return 'error("the \\"continue with next iteration\\" block does not work in Lua 5.1; use an if block instead")\n';
      return flow.call(this, b, g);
    };
    // Lua 5.1: math.log(x, 10) ignores the 10
    const single = gen.forBlock.math_single;
    gen.forBlock.math_single = function (b, g) {
      if (b.getFieldValue('OP') === 'LOG10') return [`math.log10(${g.valueToCode(b, 'NUM', 99) || '0'})`, HIGH];
      return single.call(this, b, g);
    };
    // no "Describe this function..." comment on new function blocks
    B.Msg.PROCEDURES_DEFNORETURN_COMMENT = '';
    B.Msg.PROCEDURES_DEFRETURN_COMMENT = '';
    B.Theme.defineTheme('luancher', {
      name: 'luancher', base: B.Themes.Classic,
      componentStyles: {
        workspaceBackgroundColour: '#0f1218', toolboxBackgroundColour: '#151922', toolboxForegroundColour: '#e8ebf2',
        flyoutBackgroundColour: '#1b2030', flyoutForegroundColour: '#e8ebf2', flyoutOpacity: 0.97, scrollbarColour: '#313a50',
        insertionMarkerColour: '#3ddc84', insertionMarkerOpacity: 0.4, scrollbarOpacity: 0.8, cursorColour: '#3ddc84',
      },
      fontStyle: { family: 'Segoe UI, system-ui, sans-serif', size: 11 },
    });
    ready = true;
    return true;
  }

  function mount(div, change) {
    if (!setup()) throw new Error('The block editor did not load');
    onChange = change;
    if (workspace) return workspace;
    workspace = window.Blockly.inject(div, {
      toolbox, theme: 'luancher', media: 'vendor/blockly/media/', renderer: 'zelos', trashcan: true, sounds: false,
      grid: { spacing: 24, length: 2, colour: '#1f2533', snap: true },
      zoom: { controls: true, wheel: true, startScale: 0.75, maxScale: 2, minScale: 0.3, scaleSpeed: 1.15 },
      move: { scrollbars: true, drag: true, wheel: false },
    });
    workspace.addChangeListener(e => { if (!e.isUiEvent && onChange) onChange(); });
    return workspace;
  }

  function header(name) {
    return `-- ${name}: made with ScratchCode blocks in the Luancher launcher (Scripts tab).\n`
      + '-- Edit the blocks there: this Lua is written again from the blocks every time you save.\n\n';
  }

  function toLua(name) {
    const gen = window.lua.luaGenerator;
    let code = gen.workspaceToCode(workspace).replace(/\n{3,}/g, '\n\n').trim();
    if (!code) code = '-- (no blocks yet: drag an event from "Events", then put blocks inside it)';
    const vars = workspace.getAllVariables().map(v => v.name);
    const decl = vars.length ? `-- variables: ${vars.join(', ')}\n` : '';
    return header(name) + decl + code + '\n';
  }

  function serialize(name) {
    const state = window.Blockly.serialization.workspaces.save(workspace);
    return toLua(name) + '\n' + MARK + '\n' + JSON.stringify(state) + '\n' + END + '\n';
  }

  // the blocks saved in a file, or null
  function blocksOf(text) {
    const i = (text || '').lastIndexOf(MARK);
    if (i < 0) return null;
    const j = text.indexOf(END, i);
    try { return JSON.parse(text.slice(i + MARK.length, j < 0 ? undefined : j)); } catch { return null; }
  }

  function load(text) {
    const state = blocksOf(text);
    window.Blockly.Events.disable();
    try {
      workspace.clear();
      if (state) window.Blockly.serialization.workspaces.load(state, workspace);
    } finally { window.Blockly.Events.enable(); }
    window.Blockly.svgResize(workspace);
    showStart();
  }

  const STARTER = {
    blocks: { languageVersion: 0, blocks: [
      { type: 'lc_on_start', x: 40, y: 40, inputs: { DO: { block: { type: 'lc_show', inputs: { TEXT: { shadow: { type: 'text', fields: { TEXT: 'My block script is running!' } } } } } } } },
      { type: 'lc_on_key', x: 40, y: 170, fields: { KEY: 'R', MODE: 'Press' }, inputs: { DO: { block: { type: 'controls_if',
        inputs: { IF0: { block: { type: 'lc_exists', inputs: { THING: { block: { type: 'lc_nearest', fields: { KIND: 'player' }, inputs: { RANGE: { shadow: { type: 'math_number', fields: { NUM: 6 } } } } } } } } },
          DO0: { block: { type: 'lc_show', inputs: { TEXT: { block: { type: 'text_join', extraState: { itemCount: 2 }, inputs: {
            ADD0: { block: { type: 'text', fields: { TEXT: 'Nearest player: ' } } },
            ADD1: { block: { type: 'lc_entity_prop', fields: { PROP: 'Name' }, inputs: { TARGET: { block: { type: 'lc_nearest', fields: { KIND: 'player' }, inputs: { RANGE: { shadow: { type: 'math_number', fields: { NUM: 6 } } } } } } } } } } } } } } } } } } } },
    ] },
  };

  function starterFile(name) {
    const tmp = new window.Blockly.Workspace();
    window.Blockly.serialization.workspaces.load(STARTER, tmp);
    const gen = window.lua.luaGenerator;
    const code = gen.workspaceToCode(tmp).replace(/\n{3,}/g, '\n\n').trim();
    tmp.dispose();
    return header(name) + code + '\n\n' + MARK + '\n' + JSON.stringify(STARTER) + '\n' + END + '\n';
  }

  // blocks made by the language switch: load them and tidy them into a column
  function loadState(state) {
    window.Blockly.Events.disable();
    try {
      workspace.clear();
      window.Blockly.serialization.workspaces.load(state, workspace);
      workspace.cleanUp();
    } finally { window.Blockly.Events.enable(); }
    window.Blockly.svgResize(workspace);
    showStart();
  }

  // show the first blocks at the top left (the middle of a big script is not a good start)
  function showStart() {
    const first = workspace.getTopBlocks(true)[0];
    if (!first) { workspace.scrollCenter(); return; }
    const xy = first.getRelativeToSurfaceXY();
    const s = workspace.scale;
    workspace.scroll(24 - xy.x * s, 24 - xy.y * s);
  }

  function resize() { if (workspace) window.Blockly.svgResize(workspace); }

  window.ScratchCode = {
    isBlockFile, blocksOf, mount, load, loadState, serialize, toLua: name => toLua(name), starterFile: name => { setup(); return starterFile(name); }, resize,
    available: () => setup(), meta: { keys: KEYS.map(k => k[1]), colors: COLORS },
  };
})();
