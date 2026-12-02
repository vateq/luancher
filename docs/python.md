# Python scripts (PyCode)

PyCode lets you write Luancher scripts in Python. A `.py` script uses the same services, events and Enums as Lua
(`Services.PlayerService`, `Enum.KeyCode.R`, ...). When it starts, Luancher translates it to Lua and runs that.

This page is a step-by-step guide. The full API reference is in [LUA-API.md](LUA-API.md). Everything there works in
Python too, with the small changes listed in [section 3](#3-from-lua-to-python).

## 1. Turn it on

1. In the launcher, open your instance and go to the **Addons** tab.
2. Turn on **PyCode**. The setting is saved in `<instance>/config/luancher-addons.json` (`{"pycode": true}`).
3. You don't need to restart. `.py` files now show up in the launcher, in the game's script panel (Right Shift), and in
   the VS Code side bar.

## 2. Your first Python script

Create `hello.py`. Use **New script** in the launcher, **+ File** in game, or any editor in `<instance>/scripts`.

```python
# hello.py
ps = Services.PlayerService

print(f"Hello {ps.GetName()}, you have {ps.GetHealth():.0f} HP")

def on_tick():
    if ps.InGame() and ps.GetHealth() < 6:
        Services.ActionBarService.Show("Low health!")

Services.RunService.Heartbeat.Connect(on_tick)
```

Click **▶ Run** (F5). Errors name the line of your `.py` file, for example `hello.py:7: ...`. The log is in the console
(F9 in game), in the launcher, and in VS Code's "Luancher" output panel.

## 3. From Lua to Python

| Lua | Python |
|---|---|
| `Services.PlayerService.SetSpeed(2)` | `Services.PlayerService.SetSpeed(2)` (the same) |
| `signal:Connect(fn)` | `signal.Connect(fn)` (a dot: methods get `self` by themselves) |
| `entity:Attack()`, `block:Break()` | `entity.Attack()`, `block.Break()` |
| `CreateBind({ bind = Enum.KeyCode.R, bindstart = fn })` | `CreateBind(bind=Enum.KeyCode.R, bindstart=fn)` |
| `nil`, `true`, `false`, `~=`, `..` | `None`, `True`, `False`, `!=`, `+` or f-strings |
| `wait(0.5)`, `spawn(fn)` | `wait(0.5)`, `spawn(fn)` (the same globals) |
| `local t = {1, 2, 3}; t[1]` | `t = [1, 2, 3]; t[0]` (lists count from **0**, `t[-1]` is the last) |
| `for i = 1, 10 do ... end` | `for i in range(1, 11):` |
| `for _, e in ipairs(list) do` | `for e in list:` |
| `for k, v in pairs(t) do` | `for k, v in d.items():` |
| `pcall(fn)` | `try: ... except Exception as e: ...` |
| `require("pathing")` | `import pathing` or `pathing = require("pathing")` |

Keyword arguments become the option table, so these two are the same:

```python
Services.CameraService.SetFreecam(True, Speed=2, Rotate=True)
Services.CameraService.SetFreecam(True, {"Speed": 2, "Rotate": True})
```

## 4. Events with decorators

A decorator connects a function to a signal:

```python
@Services.RunService.Heartbeat.Connect
def every_tick():
    pass

@Services.EventService.OnDamage.Connect
def hurt(amount, event):
    print(f"-{amount:.1f} HP, now {event.Health:.1f}")

@Services.ChatService.MessageReceived.Connect
def chat(text, sender, message):
    if "hello" in text.lower():
        Services.ChatService.Send(f"Hi {sender}!")
```

## 5. Keys and toggles

```python
enabled = False

def toggle(bind=None, state=None):
    global enabled
    enabled = not enabled
    Services.NotificationService.Notify(title="Auto jump", text="on" if enabled else "off")

Services.BindService.CreateBind(bind=Enum.KeyCode.G, bindstart=toggle)

@Services.RunService.Heartbeat.Connect
def tick():
    if enabled and Services.PlayerService.IsOnGround():
        Services.ActionService.Jump()
```

## 6. Classes and lists

```python
# crit_aura.py: hold R to hit the nearest monster, only when the hit would be a critical
ps = Services.PlayerService

class Aura:
    def __init__(self, reach, players=False):
        self.reach = reach
        self.players = players
        self.hits = 0

    def target(self):
        wanted = [e for e in Services.EntityService.GetEntities(self.reach)
                  if e.TypeName == "Monster" or (self.players and e.IsPlayer)]
        return min(wanted, key=lambda e: e.Distance) if wanted else None

    def tick(self, bind=None, dt=None):
        t = self.target()
        if t and ps.CritPossible():
            t.Attack()
            self.hits += 1

aura = Aura(4.5)
Services.BindService.CreateBind(bind=Enum.KeyCode.R, bindtype=Enum.BindType.Hold, whileactive=aura.tick,
                                bindend=lambda b, s: print(f"{aura.hits} hits so far"))
```

Lists from services work like Python lists:

```python
players = Services.Players.GetPlayers()
names = sorted(p.Name for p in players if p.Name != Services.PlayerService.GetName())
print(f"{len(names)} players near you: {', '.join(names) or 'nobody'}")
```

## 7. What Python features work

**Works:**

* `def` (default values, `*args`, keyword arguments), `lambda`, `class` (one base class, `__init__`, `super()`,
  `__str__`, `__eq__`, `__add__` and other operators).
* `if` / `elif` / `else`, `while`, `for` (over `range`, lists, dicts, strings, `enumerate`, `zip`, `.items()`), `break`,
  `continue`, `return`, `global`, `nonlocal`.
* `try` / `except` / `else` / `finally`, `raise`, `assert`, `del`, `pass`, `import` (Lua modules; `math`, `random` and
  `time` are built in).
* Lists, dicts, tuples, slices (`s[1:3]`, `s[::-1]`), list and dict comprehensions.
* f-strings with format specs (`f"{x:.2f}"`, `f"{n:>5}"`), `"%d" % n`, `"{}".format(x)`, `x if c else y`, chained
  comparisons, `in`, `is`, `**`, `//`.
* The common builtins (`len`, `str`, `int`, `range`, `min`, `max`, `sorted`, `enumerate`, `zip`, `map`, `filter`, `any`,
  `all`, `round`, `isinstance`, `print`, ...), and string, list and dict methods.

**Not supported:** `with`, generators (`yield`), `async`, set literals, bitwise operators, `**kwargs`, the walrus
operator, and the standard library beyond `math`, `random` and `time`. Numbers follow Lua: `7 / 2` is `3.5`, and
`str(5.0)` is `"5"`.

## 8. Switching languages

The **mPy** button (top right of the editor, in the launcher and in game) translates a Lua or block script to Python.
**mLua** goes back to Lua.

* `aura.lua` becomes `aura.py`. In the launcher, the old file goes to the Recycle Bin and **Undo** brings it back. In
  game, the old file is kept in `scripts/.old`.
* The result reads like a person wrote it: f-strings, `for x in list`, 0-based indexes, and functions passed to signals
  become named `def`s. Read it over, because a translator cannot know every intention.

## 9. Python in VS Code

The Luancher VS Code extension works with `.py` files in an instance's `scripts` folder:

* Completions, hovers and signatures for `Services.X`, `Enum.X` and the rest of the API.
* **F5** runs the file in game, and **Ctrl+Enter** runs the selection (it is translated to Lua first).
* **Luancher: Translate this script to Python** / **to Lua** (right-click menu or the command palette) writes
  `name.py` / `name.lua` next to the open file and opens it beside it.
