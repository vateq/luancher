'use strict';
const SCRIPT_RE = /\.(blocks\.lua|mblock|block|mlua|lua|mpy|py)$/i;
const TEMPLATES = [
  { label: '$(file) Empty script', lang: 'lua', body: n => `-- ${n}\n\n` },
  { label: '$(sync) Every tick', lang: 'lua', detail: 'RunService.Heartbeat', body: n => `-- ${n}\nlocal ps = Services.PlayerService\n\nServices.RunService.Heartbeat:Connect(function()\n  if not ps.InGame() then return end\n  -- runs every tick\nend)\n` },
  { label: '$(keyboard) Toggle with a key', lang: 'lua', detail: 'BindService + notification', body: n => `-- ${n}\nlocal enabled = false\n\nServices.BindService.CreateBind({ bind = Enum.KeyCode.R, name = "Feature", bindstart = function()\n  enabled = not enabled\n  Services.NotificationService.Notify({ title = "Feature", text = enabled and "On" or "Off" })\nend })\n\nServices.RunService.Heartbeat:Connect(function()\n  if not enabled then return end\n  -- what the feature does\nend)\n` },
  { label: '$(comment) Chat command', lang: 'lua', detail: 'ChatService.CreateCommand', body: n => `-- ${n}\nlocal chat = Services.ChatService\n\nchat.CreateCommand("hello", function(args)\n  chat.Show("Hello, " .. (args[1] or "world") .. "!")\nend, "Says hello")\n` },
  { label: '$(window) GUI window', lang: 'lua', detail: 'A draggable window with a button and an image', body: n => `-- ${n}\nlocal Create = Services.InstanceService.Create\n\nlocal gui = Create("LocalGui")\nlocal frame = Create("Frame", gui)\nframe.Size = UDim2.fromOffset(180, 110)\nframe.Position = UDim2.new(0, 20, 0, 40)\nframe.Draggable = true\nCreate("Corner", frame).CornerRadius = UDim.new(0, 8)\nCreate("ListLayout", frame).Padding = UDim.new(0, 4)\n\nlocal logo = Create("ImageLabel", frame)\nlogo.Size = UDim2.fromOffset(32, 32)\nlogo.Image = "luancher:logo"\n\nlocal button = Create("TextButton", frame)\nbutton.Size = UDim2.new(1, 0, 0, 20)\nbutton.Text = "Click me"\nlocal clicks = 0\nbutton.MouseButton1Click:Connect(function()\n  clicks = clicks + 1\n  button.Text = "Clicked " .. clicks .. "x"\nend)\nServices.CursorService.Unlock()\n` },
  { label: '$(zap) Events', lang: 'lua', detail: 'EventService: see and cancel actions', body: n => `-- ${n}\nlocal E = Services.EventService\n\nE.OnAttack:Connect(function(entity, event)\n  print("hit", entity.Name)\n  -- E.CancelEvent(event) stops the hit\nend)\n\nE.OnBreak:Connect(function(block, event)\n  print("breaking", block)\nend)\n` },
  { label: '$(graph) Session stats', lang: 'lua', detail: 'the stats library in the sidebar', body: n => `-- ${n}\nlocal Stats = require("stats")\nStats.ShowSidebar()\n` },
  { label: '$(record) Macro', lang: 'lua', detail: 'F6 records, F7 plays (macro library)', body: n => `-- ${n}\nlocal Macro = require("macro")\nMacro.Bind(Enum.KeyCode.F6, Enum.KeyCode.F7, "my_macro")\n` },
  { label: '$(tools) Builder', lang: 'lua', detail: '/build chat commands (build library)', body: n => `-- ${n}\nlocal Build = require("build")\nBuild.RegisterCommands()   -- /build box 5 3 5 cobblestone hollow, /build copy ..., /build paste name\n` },
  { label: '$(library) Library module', lang: 'lua', folder: 'libraries', detail: 'require("name") gives this table', body: n => `-- ${n}: use it with  local M = require("${n.replace(SCRIPT_RE, '')}")\nlocal M = {}\n\nfunction M.hello(who)\n  print("Hello, " .. tostring(who))\nend\n\nreturn M\n` },
  { label: '$(symbol-misc) Python script (mPy)', lang: 'py', detail: 'needs the PyCode addon', body: n => `# ${n}\nps = Services.PlayerService\n\ndef on_tick(dt, n):\n    if not ps.InGame():\n        return\n\nServices.RunService.Heartbeat.Connect(on_tick)\n` },
  { label: '$(extensions) Block script (mBlock)', lang: 'block', detail: 'opens in the block editor; needs the ScratchCode addon', body: () => '' },
];

// Untitled palette examples and named templates share the exact Docs snippets.
function learningTemplates(entries = [], lessons = false) {
  const comment = text => '-- ' + text.replace(/\r?\n/g, '\n-- ') + '\n';
  return entries.map((entry, i) => ({
    label: (lessons ? '$(book) ' : '$(beaker) ') + entry.title,
    description: lessons ? 'Learn ' + (i + 1) + ' / ' + entries.length : 'Recipe',
    detail: entry.text,
    lang: 'lua',
    body: () => comment(entry.title) + comment(entry.text) + '\n' + entry.example + '\n' +
      (lessons ? '\n' + comment(entry.result) + comment('Try it. ' + entry.task) +
        comment('Solution. Replace ' + entry.original + ' with ' + entry.answer + '.') : ''),
  }));
}

function templates(lessons, recipes) {
  return TEMPLATES.concat(learningTemplates(lessons, true), learningTemplates(recipes));
}

module.exports = { SCRIPT_RE, templates, learningTemplates };
