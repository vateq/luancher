-- Small packet backend for the documentation examples. No server or packet sending.
capturing, sequence = false, 90
local function cursor(n) return {Generation=3, Cost=n, Total=n} end
native("spyStart", function() assert(not capturing) capturing = true return 90 end)
native("spyStop", function() assert(capturing) capturing = false end)
native("spyStats", function() return {Budget=500, Recording=capturing, Cursor=cursor(90)} end)
local rules, held, nextPacket = {}, {}, 0
local values, changes, received = {}, {}, {}
packetsSent = {}
if CASE == "Global.hookfunction" or CASE:find("^Vanilla") or CASE:find("Packet") or CASE:find("^Guide%.") then native("packetTypes", function()
  local list = {}
  for name, dir, cls, phase in read("tools/packet-names.txt"):gmatch("([%w_]+)|(%w+)|([^|\r\n]+)|(%w+)") do
    list[#list+1] = {id=name,dir=dir,class=cls,phase=phase}
  end
  assert(#list>200)
  return list
end) end
native("hookPacket", function(id, dir, filter) rules[id] = {filter or "*",dir} end)
native("unhookPacket", function(id) rules[id] = nil end)
native("spyHold", function(id) held[id] = true end)
native("spyHeld", function(id, sending)
  if not held[id] then return false end
  held[id] = nil
  if sending then packetsSent[#packetsSent+1] = id received[id] = true end
  return true
end)
native("spyFields", function() return {slotNum=3} end)
native("spyHookField", function(_, field) return values[field] end)
native("spyText", function(id) return "packet " .. id end)
-- Pretend the game sends (or receives) one packet. Returns true when it goes on.
function gamePacket(name, incoming, fields)
  values, changes = fields or {}, {}
  nextPacket = nextPacket + 1
  local id = nextPacket
  local order={}
  for id in pairs(rules) do order[#order+1]=id end
  table.sort(order)
  for _,rule in ipairs(order) do
    local filter=rules[rule]
    if filter and (filter[2] == "both" or filter[2] == (incoming and "in" or "out"))
        and (filter[1] == "*" or name:find(filter[1],1,true)) then
      local decision = send("sync", "packet", rule, id, not incoming, name, false)
      if decision == false then return false end
      if type(decision) == "string" then
        for k,v in pairs(Services.HttpService.JSONDecode(decision)) do
          values[k],changes[k]=v,v
        end
      end
    end
  end
  packetsSent[#packetsSent+1] = id
  return true
end
native("spyCreate", function(name, json, dir)
  assert(name == "set_carried_item" and dir == "out" and json:match('"slot"%s*:%s*0'))
  return 7
end)
native("spyInfo", function(id) return {Id=id, Name="set_carried_item", Direction="Outgoing"} end)
native("spySend", function(id) packetsSent[#packetsSent+1] = id end)

-- Vanilla 26.3, ServerGamePacketListenerImpl.handleMovePlayer / handleClientTickEnd / tickPlayer.
-- Test normal gravity, no exemptions, no support. Several client ticks may share a server tick.
local function airTrace()
  local y, distance, damage, air, position, floating = 100,0,0,78,false,true
  local function move(to,ground,rot)
    if position then return false end
    position = true
    assert(gamePacket(rot and "move_player_pos_rot" or "move_player_pos",false,{y=to,onGround=ground}))
    if changes.onGround ~= nil then ground = changes.onGround end
    local dy = to - y
    floating, y = dy >= -0.03125, to
    if dy < 0 then distance = distance - dy end
    if ground then
      damage = damage + math.max(0,math.floor(distance+1e-6-3))
      distance = 0
    end
    if dy > 0 then distance = 0 end
    return true
  end
  local function boundary() assert(gamePacket("client_tick_end")) position = false end
  local function serverTick() air = floating and air+1 or 0 return air<=80 end
  assert(move(99.96,false) and not move(100,false), "two positions before ClientTickEnd")
  boundary()
  assert(move(100,false,true))
  boundary()
  serverTick()
  assert(air==79, "a drop followed by a rise in one server tick still counts as floating")
  distance=5 -- hook installed while falling
  assert(move(98,false,true))
  assert(damage==0,"a forged landing dealt damage before touching the ground")
  boundary()
  serverTick()
  assert(air==0)
  assert(move(97,true))
  assert(damage==5,"a landing must include the final drop")
  boundary()
  assert(move(97-0.03125,false))
  for _=1,80 do assert(serverTick()) end
  assert(not serverTick(), "still floating after 80 ticks")
end

local function vanillaCase(key, run, printed)
  local attacked, sent = 0, nil
  local mob = {entityId=22,name="Cow",health=8,distance=2}
  local target = CASE:find("/valid") and mob or {entityId=23,name="Stick",typeName="Item",distance=2}
  native("entityTarget", function() return table.clone(target) end)
  native("entityAttack",function(id)
    assert(id==22, "handleAttack disconnects for a dropped item")
    attacked=attacked+1
  end)
  native("entities",function(radius,kind)
    assert(radius<=4 and kind=="living")
    return {table.clone(mob)}
  end)
  local slot, placed, velocity = 8,false,nil
  native("selectedSlot",function() return slot end)
  native("setSelectedSlot",function(n) assert(n>=1 and n<=9) slot=n end)
  native("invItem",function(n)
    if not CASE:find("/empty") then return {slot=n,id="minecraft:cobblestone",count=2,name="Cobblestone"} end
  end)
  native("blockPlace",function(x,y,z,face,offhand)
    assert(not CASE:find("/empty"), "no placement with an empty hand")
    assert(x==2 and y==64 and z==2 and not offhand)
    placed=true
    return true
  end)
  native("cameraInfo",function() return {x=1,y=64,z=2,lx=0,ly=0,lz=1} end)
  native("playerVelocity",function(x,y,z,add) velocity={x,y,z,add} end)
  native("attackCharge",function() return 1 end)
  native("critState",function() return {fall=1,charge=1,sprinting=key=="PlayerService.GetCritState"} end)
  native("playerOnGround",function() return key~="PacketService.MovementPackets" end)
  native("packetSend",function(name,...) sent={name,...} end)
  native("serverInfo",function() return {singleplayer=true} end)
  native("actionContext",function() return 1,4 end)
  native("playerHealth",function() return player.health,20 end)
  local block={id="minecraft:dirt",name="Dirt",x=1,y=64,z=3}
  local ticks, start, gone, stops = CASE:find("/instant") and 1 or 5,nil,false,0
  native("blockTarget",function() return table.clone(block) end)
  native("blockGet",function(x,y,z)
    if key=="Block:Place" then return {id="minecraft:air",x=x,y=y,z=z,air=true} end
    return gone and {id="minecraft:air",air=true} or block
  end)
  native("blockBreakTicks",function() return ticks end)
  local clock=0
  native("blockBreakStep",function(x,y,z,first)
    if first then start=clock end
    assert(start and z==3)
    return clock-start>=ticks
  end)
  native("blockPacketMine",function(x,y,z,stage)
    assert(x==1 and y==64 and z==3)
    if stage=="start" then
      if ticks==1 then gone=true else start=clock end
    elseif stage=="stop" then
      stops=stops+1
      -- A short STOP can enter delayed destruction. Require the sample to allow time for progress.
      if start and (clock-start+1)/ticks>=0.7 then gone=true end
    elseif stage=="abort" then start=nil end
  end)
  run()
  if key=="Packet:Set" then
    airTrace()
    assert(gamePacket("move_player_rot",false,{yRot=31.5}))
    assert(changes.yRot==30)
  elseif key=="Packet:Delay" then
    assert(gamePacket("attack"), "a delayed attack can miss when the target leaves reach")
    assert(not gamePacket("punch"))
    tick(12)
    assert(received[2])
  elseif key=="PlayerService.Attack" then
    assert(attacked==(target==mob and 1 or 0))
  elseif key=="PlayerService.Walk" then
    -- Do not use the key simulation bridge. The player supplies the movement.
    player.z=3
    tick(25)
    printed("Displacement in blocks 1")
  elseif key=="PlayerService.SetVelocity" or key=="PlayerService.AddVelocity" then
    assert(velocity and velocity[4]==(key=="PlayerService.AddVelocity"))
    local y,vy,peak=0,velocity[2],0
    repeat
      y=math.max(0,y+vy)
      peak=math.max(peak,y)
      vy=(vy-0.08)*0.98
    until y==0
    assert(peak>0 and peak<4, "flat ground example should not cause fall damage")
  elseif key=="Block:Break" then
    for i=1,10 do clock=i tick() end
    printed("Saw air")
  elseif key=="Entity:Attack" or key=="EntityService.Attack" then
    assert(attacked==1)
  elseif key=="Block:Place" then
    assert(placed==not CASE:find("/empty"))
  elseif key=="PacketService.Send" then
    assert(sent and sent[1]=="set_carried_item" and sent[2]==3)
    assert(slot==sent[2],"server got a held slot but the local selection did not change")
  elseif key=="PacketService.MovementPackets" then
    assert(sent and sent[1]=="rotation" and sent[4]==false, "rotation must not fake a landing")
  elseif key=="Block:PacketMine" then
    for i=1,20 do clock=i tick() end
    assert(gone and (ticks==1 or stops>0), "preview never started mining")
  elseif key=="PlayerService.GetCritState" then printed("crit now: false")
  else
    tick(2)
    assert(attacked==0)
    target=mob
    tick(25)
    assert(attacked>0, "valid target was never attacked")
  end
end
