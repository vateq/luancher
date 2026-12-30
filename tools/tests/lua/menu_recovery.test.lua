-- Exercise the bundled modules before the menu is created. Replace only the game-dependent queries.
local failures = 0
native("log",function(level,text)
  if level=="ERROR" and text:find("failed action") then failures=failures+1 else error(text) end
end)
boot("")
for i,file in ipairs({"meteor","modmenu"}) do
  local source=read("launcher-app/resources/scripts/"..file..".lua")
  local prefix=assert(source:match("^(.-)local function menu%("))
  local modules,state=assert(rawload(prefix..[=[
    local state={slot=7}
    every=function() return true end
    blocks.GetBlocksInRadius=function()
      return {{Id="minecraft:wheat",State={age=7},Position=Vector3.new(9,1,1),Break=function() return true end}}
    end
    items.HasItem=function(id)
      if id=="minecraft:wheat_seeds" then error("failed action") end
      return true
    end
    world.GetDimension=function() return "minecraft:overworld" end
    eye=function() return Vector3.new(0,1.62,0) end
    auraTarget=function() return {Position=Vector3.new(2,1,0), GetExplosionDamage=function() return 20 end} end
    isAir=function(_,y) return y>0 end
    world.GetExplosionDamage=function() return 0 end
    withItem=function() end
    blocks.GetBlock=function(p) if p.X==9 then return {Air=true} end return {Id="minecraft:respawn_anchor",State={charges=1},Interact=function() error("failed action") end} end
    items.GetSelectedSlot=function() return state.slot end
    items.GetItem=function() return {Empty=true} end
    items.SelectSlot=function(slot) state.slot=slot end
    ps.GetHealth=function() return 5 end
    ps.GetHunger=function() return 3 end
    items.FindItem=function() return {Id="minecraft:apple"} end
    items.CountItem=function()
      if state.held then waitTicks(1) error("failed action") end
      return 1
    end
    items.InteractStart=function() state.held=true state.slot=1 return "item" end
    items.InteractStop=function() state.held=false end
    return byName,state
  ]=]))()
  local farm,anchor=modules.AutoFarm,modules.AnchorAura
  farm.onTick(farm)
  anchor.onTick(anchor)
  assert(farm.busy and anchor.busy)
  tick(5)
  assert(not farm.busy and not anchor.busy and state.slot==7,file.." leaked slot or busy flag")
  for _,mod in ipairs({modules.AutoEat,modules.AutoGap}) do
    mod.onTick(mod)
    assert(state.held)
    tick(2)
    assert(not mod.eating and not mod.busy and not state.held and state.slot==7,file.." left an item in use")
  end
  assert(failures==4*i)
end
