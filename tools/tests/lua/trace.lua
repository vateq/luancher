-- Compare visible output and owned resources from each independent VM, including delivery of sample events.
local output, events, fields, step = {}, {}, {}, false
local function record(key, value)
  output[#output+1] = key .. "=" .. tostring(value)
end
local function prepareTranslation()
  if TEST_NAME=="scripts/meteor.lua" or TEST_NAME=="scripts/modmenu.lua" then
    native("storageGet",function(key)
      if key=="meteor" or key=="modmenu" then
        return '{["modules"]={["Timer"]={["on"]=true,["values"]={["speed"]=2.25}},["Flight"]={["on"]="false",["values"]=4}},["ui"]={["x"]="bad",["array"]=true}}'
      end
    end)
    native("playerSet",function(key,value) record(key,value) end)
    native("playerClear",function(key) record(key,"off") end)
  end
  if TEST_NAME=="example-ActionService.Try.lua" then
    native("blockTarget",function() return {x=1,y=64,z=3,id="minecraft:chest"} end)
    native("blockInteract",function() record("block","interact") return true,"success" end)
    native("spyPage",function()
      return {Missed=0,Packets={{Id=1,Class="ServerboundUseItemOnPacket",Direction="Outgoing"}}}
    end)
    native("spyField",function() return 11 end)
    native("spyList",function() return {{Id=2,Class="ClientboundBlockChangedAckPacket"}} end)
  end
  if TEST_NAME=="example-Inst.RememberPosition.lua" then
    native("storageGet",function(key)
      assert(key=="ui.position.notes",key)
      return "{0,23,0,31}"
    end)
  end
  native("renderFrames",function(on) record("frame",on) end)
  native("resourceReloads",function(on) record("reload",on) end)
  native("modelAnimations",function(id) assert(assets[id]) return {{Name="spin",Duration=1}} end)
  native("modelPlay",function(id,clip,loop)
    assert(assets[id] and clip=="spin" and loop==false)
    record("play",id)
  end)
  native("modelAnimationListen",function(id,on) assert(assets[id]) record("clip",on) end)
  native("modelAnimationProgress",function(id) assert(assets[id]) return {Name="spin",Time=1,Progress=1} end)
  native("hudText",function(id,text) record(id,text) end)
  native("hudRemove",function(id) record("remove",id) end)
  native("watchKey",function(key,on) record(on==false and "unsubscribe" or "subscribe",key) end)
  native("chatCommand",function(command,on) record("command",command) end)
  native("hookPacket",function(id,dir,class) events[class]=id end)
  native("unhookPacket",function(id) record("unhook",id) end)
  native("spyHookField",function(id,key) return fields[key] end)
  native("effectIndex",function() return {{Id=7,Effects={{id="speed",level=2,color=1}}}},1 end)
  native("modifierIndex",function() return {{UUID="mob",Modifiers={
    {Attribute="minecraft:max_health",Id="test:ring",Amount=20,Operation="ADD_VALUE"}}}},16 end)
  native("chunkSections",function() return {{MinY=-32,MaxY=-17,HasFluid=true,Biomes={"test:a","test:b"}}} end)
  native("entityCollisions",function() return {{Id=7,Type="minecraft:oak_boat",
    MinX=0,MinY=64,MinZ=1,MaxX=1,MaxY=65,MaxZ=2}} end)
  native("attributeIndex",function() return {{UUID="mob",Attributes={["minecraft:max_health"]={Base=20,Value=24}}}},32 end)
  native("respawnPoint",function() return {X=step and 2 or 1,Y=3,Z=4,Dimension="overworld"} end)
  native("tickState",function() return {TickRate=10,Frozen=step,StepsRemaining=0,RunsNormally=not step} end)
  native("lastDamageSource",function() return {DamageType="arrow",CauseId=5,DirectId=8} end)
end
local function compareTranslation(subscriptions,capture)
  if TEST_NAME=="example-packet-methods.lua" then
    local function dispatchPacket(name,id,values)
      fields=values
      return send("sync","packet",assert(events[name],name),id,true,name,false)
    end
    assert(dispatchPacket("set_carried_item",10,{slot=0})=='{"slot":1}',"lost slot zero")
    assert(dispatchPacket("set_carried_item",11,{slot=5})=='{"slot":6}',"wrong slot")
    assert(dispatchPacket("set_carried_item",12,{})==nil,"missing slot")
    assert(dispatchPacket("rename_item",13,{name=""})==false,"empty name must cancel")
    assert(dispatchPacket("rename_item",14,{})==nil,"missing name must pass")
    assert(dispatchPacket("attack",15,{})==false,"lost cancellation")
    assert(dispatchPacket("container_click",16,{containerId=0})==false,"zero is not missing")
    assert(dispatchPacket("container_click",17,{})==nil,"absent id must pass")
    record("packet","checked")
  elseif TEST_NAME=="example-Inst.RememberPosition.lua" then
    -- This example displays a window instead of printing. Check the key, restored position and hover text.
    local panel=assert(widget("Frame"))
    assert(panel.Draggable and panel.Position[2]==23 and panel.Position[4]==31,"missing restored position")
    assert(panel.Tooltip=="Drag to move. Execute again to restore the position.","missing tooltip")
  elseif TEST_NAME:find("example-",1,true) and online then
    send("renderframe",0.125)
    send("resourcesreloaded",42)
    send("modelanimationend",1,"spin")
    step=true
    for class,id in pairs(events) do
      fields={entityId=9,sourceCauseId=5,sourceDirectId=8,sourceType="arrow",itemId=2,playerId=1,amount=3,
        pos={X=1,Y=2,Z=3},sectionPos={x=1,y=2,z=3},positions={12,23}}
      send("sync","packet",id,42,false,class)
    end
    tick(12)
    assert(#logs>0,"example produced no output")
  end
  for i=1,created do
    local w=widgets[i]
    if w then
      record(w.class,table.concat({tostring(w.Text),tostring(w.Visible),tostring(w.Value),tostring(w.Selected)},"/"))
    end
  end
  for _,s in ipairs(logs) do
    -- Lua separates print arguments with two spaces. mPy uses one and Python spellings.
    if MPY_CODE then
      s = s:gsub("%f[%w]%w+%f[%W]", {True="true",False="false",None="nil"})
    else
      s = s:gsub("  ", " ")
    end
    record("print",(s:gsub("%.lua%.mpy",".lua")))
  end
  for _,s in ipairs(warnings) do record("warning",s) end
  for _,b in ipairs(Services.BindService.GetBinds()) do record("bind",b.Key.."/"..b.BindType) end
  local names={}
  for key in pairs(subscriptions) do names[#names+1]=key end
  table.sort(names)
  record("subscriptions",table.concat(names,","))
  record("capture",capture)
  record("busy",send("busy"))
  OBSERVED=table.concat(output,"\n")
end
