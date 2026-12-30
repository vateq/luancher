"""A single source for the in-app guide, VS Code and the AI handbook."""

CHAPTER = """## How the server sees it

In a private vanilla 26.3 world, run one example at a time. Watch F9, then Clear. A hook sees a packet before delivery. A name matches a fragment. `Move_Player_Pos` also catches `Move_Player_Pos_Rot`. Registering both can run your change twice. Check `p.Name` inside one hook for an exact match.

### Flight counts server ticks

A tick is one game step, usually 1/20 second. With normal gravity and flight disallowed, unsupported hovering can disconnect you after more than 80 server ticks. A drop of exactly 0.03125 blocks still counts as hovering. Support, flight permission and effects also matter. Jump and compare heights. These are client steps, not the server counter.

```lua
local last
hookfunction(Enum.Packet.Move_Player_Pos, function(p)
  local y = p:Get("y")
  if last then print("Vertical step", y - last) end
  last = y
end)
```

### Landing includes the last drop

Walk down a step. The server adds downward travel before checking the ground flag. By default, on a normal block, four blocks cost one health point. Claiming a landing mid-fall can apply damage immediately. A rotation can carry that flag too.

```lua
local last
hookfunction("move_player", function(p)
  local ground = p:Get("onGround")
  if ground ~= last then print("Ground flag", ground) end
  last = ground
end, "out")
```

### Mining starts with START

Mine dirt, then break a flower. START can break a block immediately. Otherwise the server tracks the position and progress. STOP for that position finishes at 70% progress or can schedule a later break. A new instant break needs a fresh START. Stay in reach. Other actions such as dropping an item also use this packet.

```lua
hookfunction(Enum.Packet.Player_Action, function(p)
  print("Dig action", p:Get("action"), p:Get("sequence"))
end)
```

### Lag can group client ticks

Several client steps can arrive in one server tick. A drop followed by a rise can leave the flight check seeing only the rise. Two positions before a client tick ends can disconnect you. Never hold or cancel tick markers. This counts the first three markers sent, not server ticks.

```lua
local n = 0
hookfunction(Enum.Packet.Client_Tick_End, function()
  n = n + 1
  if n <= 3 then print("Client tick", n) end
end)
```

### Prediction can be wrong

Place a block. Your game may draw it before the server decides. An acknowledgement covers actions through a sequence number. It does not prove success. Read the block again after updates. A delayed hit can miss if the target moves. A delayed chest click is ignored after that menu closes.

```lua
hookfunction(Enum.Packet.Block_Changed_Ack, function(p)
  print("Processed through", p:Get("sequence"))
end)
```"""
