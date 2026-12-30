'use strict';
// ScratchCode blocks: what each block looks like (Blockly JSON) and the Lua it makes. Shared by the launcher's block
// editor (Blockly), the language switch and the in-game block editor (the game runs this file with Rhino), so a block
// script turns into the same Lua everywhere.
(function (root) {
  const T = root.CodeTranslate = root.CodeTranslate || {};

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
  // Preserve the supplied signed step. Blockly's standard counter reverses direction for an empty range.
  def('lc_numeric_for', stmt('for %1 from %2 to %3 step %4 %5', [
    { type: 'field_variable', name: 'VAR', variable: 'i' }, num('FROM'), num('TO'), num('BY'),
    { type: 'input_statement', name: 'DO' },
  ], '#5ba55b', 'Lua numeric loop. Use a negative step to count down. A range in the opposite direction skips the loop.'),
  (b, g) => {
    const name = g.getVariableName(b.getFieldValue('VAR'));
    const step = val(b, g, 'BY', '1');
    return 'for ' + name + ' = ' + val(b, g, 'FROM', '1') + ', ' + val(b, g, 'TO', '0')
      + (step === '1' ? '' : ', ' + step) + ' do\n' + body(b, g) + 'end\n';
  });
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


  // ---- every service function and signal (tools/gen_blocks.py writes T.API_BLOCKS from the API docs)
  const API_HUES = [205, 160, 270, 20, 330, 45, 185, 100, 240, 0, 300, 75];
  const hsv = (h, s, v) => {
    const f = (n, k = (n + h / 60) % 6) => v - v * s * Math.max(Math.min(k, 4 - k, 1), 0);
    const x = n => Math.round(f(n) * 255).toString(16).padStart(2, '0');
    return '#' + x(5) + x(3) + x(1);
  };
  const apiCategories = [];
  const apiIndex = Object.create(null);   // "Services.X.Fn" -> block info
  (T.API_BLOCKS || []).forEach((svc, si) => {
    const colour = hsv(API_HUES[si % API_HUES.length], 0.45, 0.62);
    const short = svc.name.replace(/Service$/, '') || svc.name;
    const types = [];
    for (const it of svc.blocks) {
      const type = (it.kind === 'event' ? 'svc_ev_' : 'svc_') + svc.name + '_' + it.fn.replace(/\W/g, '_');
      types.push(type);
      apiIndex[it.call.replace(/:/g, '.')] = Object.assign({ type, service: svc.name }, it);
      if (it.kind === 'event') {
        def(type, hat(`when ${short}.${it.fn} (${it.params.join(', ')})`, [], colour, it.tip),
          (b, g) => `${it.call}:Connect(function(${it.params.join(', ')})\n` + body(b, g) + 'end)\n\n');
        continue;
      }
      let msg = `${short}: ${it.label}`;
      const args = [];
      it.params.forEach((p, i) => { msg += ` ${p.label} %${i + 1}`; args.push(any(p.name)); });
      const json = it.kind === 'value' ? value(msg, args, null, colour, it.tip) : stmt(msg, args, colour, it.tip);
      json.inputsInline = true;
      def(type, json, (b, g) => {
        const vals = it.params.map(p => g.valueToCode(b, p.name, 99));
        while (vals.length && !vals[vals.length - 1] && it.params[vals.length - 1].optional) vals.pop();
        const code = `${it.call}(${vals.map(v => v || 'nil').join(', ')})`;
        return it.kind === 'value' ? [code, HIGH] : code + '\n';
      });
    }
    apiCategories.push({ name: svc.name, colour, types });
  });
  def('lc_event_value', value('event value %1', [{ type: 'field_input', name: 'NAME', text: 'a' }], null, C.events,
    'A value the event gives (its name is in the event block, for example "player").'),
  b => [String(b.getFieldValue('NAME') || 'nil').replace(/[^\w]/g, '') || 'nil', ATOMIC]);
  def('lc_call', stmt('do %1', [any('VALUE')], C.actions, 'Runs a function block that gives back a value, and ignores the value.'),
    (b, g) => { const v = g.valueToCode(b, 'VALUE', 99); return v ? v + '\n' : ''; });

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
        blk('lc_numeric_for'), blk('controls_forEach'), blk('controls_flow_statements')] },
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


  toolbox.contents.splice(toolbox.contents.findIndex(c => c.name === 'Lua code'), 0, {
    kind: 'category', name: 'All services', colour: '#4f7fbf',
    contents: [
      { kind: 'label', text: 'Every function of the API. Round blocks give back a value; use "do" to just run one.' },
      blk('lc_call'), blk('lc_event_value'),
      ...apiCategories.map(c => ({ kind: 'category', name: c.name, colour: c.colour, contents: c.types.map(blk) })),
    ],
  });

  // Blockly's own blocks, changed for Lua 5.1 (both the launcher and the game use these)
  function patchGenerator(gen) {
    const flow = gen.forBlock.controls_flow_statements;
    gen.forBlock.controls_flow_statements = function (b, g) {
      if (b.getFieldValue('FLOW') === 'CONTINUE') return 'error("the \\"continue with next iteration\\" block does not work in Lua 5.1; use an if block instead")\n';
      return flow.call(this, b, g);
    };
    const single = gen.forBlock.math_single;
    gen.forBlock.math_single = function (b, g) {
      if (b.getFieldValue('OP') === 'LOG10') return [`math.log10(${g.valueToCode(b, 'NUM', 99) || '0'})`, HIGH];
      return single.call(this, b, g);
    };
    for (const [type, , lua] of defs) gen.forBlock[type] = lua;
  }

  // The variables become locals of the script (one "local a, b" line on top) instead of globals.
  function localsLine(code, names) {
    const used = names.filter(n => new RegExp('(^|[^\\w.:])' + n + '(?![\\w])', 'm').test(code));
    if (!used.length || used.length > 150) return '';
    return 'local ' + used.join(', ') + '\n';
  }

  const header = name => `-- ${name}: made with ScratchCode blocks in Luancher (the launcher's Scripts tab, or the game's script panel).\n`
    + '-- Edit the blocks there: this Lua is written again from the blocks every time you save.\n\n';

  // Blockly's own blocks that give a value (the rest are statements)
  T.BUILTIN_VALUE_TYPES = ('logic_compare,logic_operation,logic_negate,logic_boolean,logic_null,logic_ternary,math_number,math_arithmetic,'
    + 'math_single,math_trig,math_constant,math_number_property,math_round,math_on_list,math_modulo,math_constrain,math_random_int,'
    + 'math_random_float,math_atan2,text,text_multiline,text_join,text_length,text_isEmpty,text_indexOf,text_charAt,text_getSubstring,'
    + 'text_changeCase,text_trim,text_count,text_replace,text_reverse,text_prompt_ext,text_prompt,lists_create_empty,lists_create_with,'
    + 'lists_repeat,lists_length,lists_isEmpty,lists_indexOf,lists_getIndex,lists_getSublist,lists_split,lists_sort,lists_reverse,'
    + 'variables_get,procedures_callreturn,colour_picker,colour_random,colour_rgb,colour_blend').split(',');


  // ---- what Blockly's own blocks look like, for the in-game block editor (the game draws them itself)
  const CAT = { logic: '#5b80a5', loops: '#5ba55b', math: '#5b67a5', text: '#5ba58c', lists: '#745ba5', variables: '#a55b80', procedures: '#995ba5' };
  const dd = (name, opts) => ({ type: 'field_dropdown', name, options: opts.map(o => (Array.isArray(o) ? o : [o, o])) });
  const vin = (name, check) => (check ? { type: 'input_value', name, check } : { type: 'input_value', name });
  const sin = name => ({ type: 'input_statement', name });
  const fvar = name => ({ type: 'field_variable', name });
  const WHERE = [['#', 'FROM_START'], ['# from end', 'FROM_END'], ['first', 'FIRST'], ['last', 'LAST'], ['random', 'RANDOM']];
  const shape = (msg, args, o) => Object.assign({ message0: msg, args0: args }, o);
  const V = (colour, check) => ({ output: check === undefined ? null : check, colour, inputsInline: true });
  const S = (colour, last) => (last ? { previousStatement: null, colour, inputsInline: true } : { previousStatement: null, nextStatement: null, colour, inputsInline: true });
  T.BUILTIN_SHAPES = {
    controls_if: { special: 'if', previousStatement: null, nextStatement: null, colour: CAT.logic },
    logic_compare: shape('%1 %2 %3', [vin('A'), dd('OP', [['=', 'EQ'], ['≠', 'NEQ'], ['<', 'LT'], ['≤', 'LTE'], ['>', 'GT'], ['≥', 'GTE']]), vin('B')], V(CAT.logic, 'Boolean')),
    logic_operation: shape('%1 %2 %3', [vin('A', 'Boolean'), dd('OP', [['and', 'AND'], ['or', 'OR']]), vin('B', 'Boolean')], V(CAT.logic, 'Boolean')),
    logic_negate: shape('not %1', [vin('BOOL', 'Boolean')], V(CAT.logic, 'Boolean')),
    logic_boolean: shape('%1', [dd('BOOL', [['true', 'TRUE'], ['false', 'FALSE']])], V(CAT.logic, 'Boolean')),
    logic_null: shape('null', [], V(CAT.logic)),
    logic_ternary: shape('test %1 if true %2 if false %3', [vin('IF', 'Boolean'), vin('THEN'), vin('ELSE')], V(CAT.logic)),
    controls_repeat_ext: shape('repeat %1 times %2', [vin('TIMES', 'Number'), sin('DO')], S(CAT.loops)),
    controls_repeat: shape('repeat %1 times %2', [{ type: 'field_number', name: 'TIMES' }, sin('DO')], S(CAT.loops)),
    controls_whileUntil: shape('repeat %1 %2 %3', [dd('MODE', [['while', 'WHILE'], ['until', 'UNTIL']]), vin('BOOL', 'Boolean'), sin('DO')], S(CAT.loops)),
    controls_for: shape('count with %1 from %2 to %3 by %4 %5', [fvar('VAR'), vin('FROM', 'Number'), vin('TO', 'Number'), vin('BY', 'Number'), sin('DO')], S(CAT.loops)),
    controls_forEach: shape('for each item %1 in list %2 %3', [fvar('VAR'), vin('LIST', 'Array'), sin('DO')], S(CAT.loops)),
    controls_flow_statements: shape('%1 of loop', [dd('FLOW', [['break out', 'BREAK'], ['continue with next iteration', 'CONTINUE']])], S(CAT.loops, true)),
    math_number: shape('%1', [{ type: 'field_number', name: 'NUM' }], V(CAT.math, 'Number')),
    math_arithmetic: shape('%1 %2 %3', [vin('A', 'Number'), dd('OP', [['+', 'ADD'], ['-', 'MINUS'], ['×', 'MULTIPLY'], ['÷', 'DIVIDE'], ['^', 'POWER']]), vin('B', 'Number')], V(CAT.math, 'Number')),
    math_single: shape('%1 %2', [dd('OP', [['square root', 'ROOT'], ['absolute', 'ABS'], ['-', 'NEG'], ['ln', 'LN'], ['log10', 'LOG10'], ['e^', 'EXP'], ['10^', 'POW10']]), vin('NUM', 'Number')], V(CAT.math, 'Number')),
    math_trig: shape('%1 %2', [dd('OP', [['sin', 'SIN'], ['cos', 'COS'], ['tan', 'TAN'], ['asin', 'ASIN'], ['acos', 'ACOS'], ['atan', 'ATAN']]), vin('NUM', 'Number')], V(CAT.math, 'Number')),
    math_round: shape('%1 %2', [dd('OP', [['round', 'ROUND'], ['round up', 'ROUNDUP'], ['round down', 'ROUNDDOWN']]), vin('NUM', 'Number')], V(CAT.math, 'Number')),
    math_number_property: shape('%1 is %2', [vin('NUMBER_TO_CHECK', 'Number'), dd('PROPERTY', [['even', 'EVEN'], ['odd', 'ODD'], ['prime', 'PRIME'], ['whole', 'WHOLE'], ['positive', 'POSITIVE'], ['negative', 'NEGATIVE']])], V(CAT.math, 'Boolean')),
    math_on_list: shape('%1 of list %2', [dd('OP', [['sum', 'SUM'], ['min', 'MIN'], ['max', 'MAX'], ['average', 'AVERAGE'], ['median', 'MEDIAN'], ['modes', 'MODE'], ['standard deviation', 'STD_DEV'], ['random item', 'RANDOM']]), vin('LIST', 'Array')], V(CAT.math)),
    math_modulo: shape('remainder of %1 ÷ %2', [vin('DIVIDEND', 'Number'), vin('DIVISOR', 'Number')], V(CAT.math, 'Number')),
    math_constrain: shape('constrain %1 low %2 high %3', [vin('VALUE', 'Number'), vin('LOW', 'Number'), vin('HIGH', 'Number')], V(CAT.math, 'Number')),
    math_random_int: shape('random integer from %1 to %2', [vin('FROM', 'Number'), vin('TO', 'Number')], V(CAT.math, 'Number')),
    math_random_float: shape('random fraction', [], V(CAT.math, 'Number')),
    math_change: shape('change %1 by %2', [fvar('VAR'), vin('DELTA', 'Number')], S(CAT.variables)),
    text: shape('" %1 "', [{ type: 'field_input', name: 'TEXT' }], V(CAT.text, 'String')),
    text_join: { special: 'join', output: 'String', colour: CAT.text },
    text_append: shape('to %1 append text %2', [fvar('VAR'), vin('TEXT')], S(CAT.text)),
    text_length: shape('length of %1', [vin('VALUE', ['String', 'Array'])], V(CAT.text, 'Number')),
    text_isEmpty: shape('%1 is empty', [vin('VALUE', ['String', 'Array'])], V(CAT.text, 'Boolean')),
    text_indexOf: shape('in text %1 find %2 occurrence of text %3', [vin('VALUE', 'String'), dd('END', [['first', 'FIRST'], ['last', 'LAST']]), vin('FIND', 'String')], V(CAT.text, 'Number')),
    text_charAt: shape('in text %1 get letter %2 %3', [vin('VALUE', 'String'), dd('WHERE', WHERE), vin('AT', 'Number')], V(CAT.text, 'String')),
    text_getSubstring: shape('in text %1 get substring from %2 %3 to %4 %5', [vin('STRING', 'String'), dd('WHERE1', WHERE.slice(0, 3)), vin('AT1', 'Number'), dd('WHERE2', [WHERE[0], WHERE[1], ['last', 'LAST']]), vin('AT2', 'Number')], V(CAT.text, 'String')),
    text_changeCase: shape('to %1 %2', [dd('CASE', [['UPPER CASE', 'UPPERCASE'], ['lower case', 'LOWERCASE'], ['Title Case', 'TITLECASE']]), vin('TEXT', 'String')], V(CAT.text, 'String')),
    text_trim: shape('trim spaces from %1 of %2', [dd('MODE', [['both sides', 'BOTH'], ['left side', 'LEFT'], ['right side', 'RIGHT']]), vin('TEXT', 'String')], V(CAT.text, 'String')),
    text_count: shape('count %1 in %2', [vin('SUB', 'String'), vin('TEXT', 'String')], V(CAT.text, 'Number')),
    text_replace: shape('replace %1 with %2 in %3', [vin('FROM', 'String'), vin('TO', 'String'), vin('TEXT', 'String')], V(CAT.text, 'String')),
    text_reverse: shape('reverse %1', [vin('TEXT', 'String')], V(CAT.text, 'String')),
    lists_create_with: { special: 'list', output: 'Array', colour: CAT.lists },
    lists_create_empty: shape('create empty list', [], V(CAT.lists, 'Array')),
    lists_repeat: shape('create list with item %1 repeated %2 times', [vin('ITEM'), vin('NUM', 'Number')], V(CAT.lists, 'Array')),
    lists_length: shape('length of %1', [vin('VALUE', ['String', 'Array'])], V(CAT.lists, 'Number')),
    lists_isEmpty: shape('%1 is empty', [vin('VALUE', ['String', 'Array'])], V(CAT.lists, 'Boolean')),
    lists_reverse: shape('reverse %1', [vin('LIST', 'Array')], V(CAT.lists, 'Array')),
    lists_indexOf: shape('in list %1 find %2 occurrence of item %3', [vin('VALUE', 'Array'), dd('END', [['first', 'FIRST'], ['last', 'LAST']]), vin('FIND')], V(CAT.lists, 'Number')),
    lists_getIndex: shape('in list %1 %2 %3 %4', [vin('VALUE', 'Array'), dd('MODE', [['get', 'GET'], ['get and remove', 'GET_REMOVE']]), dd('WHERE', WHERE), vin('AT', 'Number')], V(CAT.lists)),
    lists_setIndex: shape('in list %1 %2 %3 %4 as %5', [vin('LIST', 'Array'), dd('MODE', [['set', 'SET'], ['insert at', 'INSERT']]), dd('WHERE', WHERE), vin('AT', 'Number'), vin('TO')], S(CAT.lists)),
    lists_getSublist: shape('in list %1 get sub-list from %2 %3 to %4 %5', [vin('LIST', 'Array'), dd('WHERE1', WHERE.slice(0, 3)), vin('AT1', 'Number'), dd('WHERE2', [WHERE[0], WHERE[1], ['last', 'LAST']]), vin('AT2', 'Number')], V(CAT.lists, 'Array')),
    lists_split: shape('make %1 %2 with delimiter %3', [dd('MODE', [['list from text', 'SPLIT'], ['text from list', 'JOIN']]), vin('INPUT'), vin('DELIM', 'String')], V(CAT.lists)),
    lists_sort: shape('sort %1 %2 %3', [dd('TYPE', [['numeric', 'NUMERIC'], ['alphabetic', 'TEXT'], ['alphabetic, ignore case', 'IGNORE_CASE']]), dd('DIRECTION', [['ascending', '1'], ['descending', '-1']]), vin('LIST', 'Array')], V(CAT.lists, 'Array')),
    variables_get: shape('%1', [fvar('VAR')], V(CAT.variables)),
    variables_set: shape('set %1 to %2', [fvar('VAR'), vin('VALUE')], S(CAT.variables)),
    procedures_defnoreturn: { special: 'def', colour: CAT.procedures },
    procedures_defreturn: { special: 'def', colour: CAT.procedures, returns: true },
    procedures_callnoreturn: { special: 'call', previousStatement: null, nextStatement: null, colour: CAT.procedures },
    procedures_callreturn: { special: 'call', output: null, colour: CAT.procedures },
    procedures_ifreturn: shape('if %1 return %2', [vin('CONDITION', 'Boolean'), vin('VALUE')], S(CAT.procedures)),
  };

  // everything the in-game editor needs: every block's look, and the toolbox as plain categories
  T.gameBlockDefs = function () {
    const defsOut = {};
    for (const [type, json] of defs) defsOut[type] = json;
    for (const type of Object.keys(T.BUILTIN_SHAPES)) defsOut[type] = T.BUILTIN_SHAPES[type];
    const styleColour = { logic_category: CAT.logic, loop_category: CAT.loops, math_category: CAT.math, text_category: CAT.text,
      list_category: CAT.lists, variable_category: CAT.variables, procedure_category: CAT.procedures };
    const cat = c => {
      const out = { name: c.name, colour: c.colour || styleColour[c.categorystyle] || '#888888', blocks: [], sub: [] };
      if (c.custom) out.custom = c.custom;
      for (const it of c.contents || []) {
        if (it.kind === 'block') out.blocks.push(Object.assign({}, it, { kind: undefined }));
        else if (it.kind === 'category') out.sub.push(cat(it));
        else if (it.kind === 'label') out.label = it.text;
      }
      return out;
    };
    return { defs: defsOut, categories: toolbox.contents.filter(c => c.kind === 'category').map(cat), mark: T.BLOCKS.MARK, end: T.BLOCKS.END };
  };

  T.BLOCKS = {
    C, KEYS, COLORS, defs, toolbox, apiIndex, apiCategories, patchGenerator, localsLine, header, isAtom,
    MARK: '--[==[SCRATCHCODE', END: ']==]',
  };
})(typeof window !== 'undefined' ? window : globalThis);
