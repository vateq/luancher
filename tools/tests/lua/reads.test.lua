-- Client summaries must be lazy, stop at the last disconnect and never access a missing world.
local rev, calls, detailed = 1, 0, 0
local function readRevision()
  assert(online)
  calls = calls + 1
  return rev
end
native("containerInfo", function() return {id=7,ghost=false} end)
native("stationInfo", noop)
native("stationExtra", function()
  if rev == 1 then return {Type="Crafter", Powered=true, Grid={{Id="stone"}}, Disabled={true}} end
  return {Type="CartographyTable", Map={Id="filled_map"}, Additional={Id="paper"}, Result={Count=1}}
end)
native("menuState", function(id, brief)
  if id and id ~= 7 then return nil, "menu_changed" end
  local s = {MenuId=7, StateId=readRevision(), Carried={Count=rev}}
  if not brief then s.Slots={{Slot=1, PlayerSlot=41, CanPlaceCarried=true}} detailed=detailed+1 end
  return s
end)
native("entityIndex", function(start, limit)
  assert(online and limit == 256)
  if start == 0 then return {{Id=1,UUID="abc",Type="minecraft:pig"}}, 1 end
  assert(start==1)
  return {}, nil, "scan_limit"
end)
native("loadedChunks", function(start,limit)
  assert(online and start==0 and limit==1024)
  return {{ChunkX=-3,ChunkZ=9}}
end)
native("simulationDistance", readRevision)
native("onlinePlayers", function(start,limit)
  assert(online and start==0 and limit==256)
  return {{Name="Far",UUID="xyz",Listed=false,Gamemode="creative",Ping=80,Order=2}}
end)
native("rosterRevision", function() return {Count=1,Revision=readRevision()} end)
native("useState", function() return {Hand="Off",RemainingTicks=readRevision(),CooldownGroup="shield"} end)
native("recipeBook", function(start, limit)
  assert(online and start == 0 and limit == 128)
  return {{Id=0,Result="stick"}}
end)
native("recipeDetails", function(id)
  if id~=0 then return nil, "unknown_recipe" end
  return {Id=0, Ingredients={{"planks","bamboo"}},Truncated=true}
end)
native("recipeBookState", function() return {Count=1,Revision=readRevision(),Settings={CRAFTING={Open=true}}} end)
native("advancements", function(start,limit)
  assert(online and start==0 and limit==128)
  return {{Id="minecraft:story/root",Progress=0}}
end)
native("advancement", function(id, brief)
  if id~="minecraft:story/root" then return nil,"unknown_advancement" end
  if brief then return {Id=id,Progress=0,Revision=readRevision()} end
  detailed=detailed+1
  return {Id=id,Requirements={{"x","y"}},Criteria={x={Done=true, ObtainedAt=125}}}
end)
native("commandSuggestions", function(brief)
  if readRevision()==1 then return nil end
  local s = {Count=1,Selected=1,First=1,Revision=rev}
  if not brief then detailed=detailed+1 s.Items={{Text="help",Start=1,End=3}} end
  return s
end)
native("mapData", function(slot, brief)
  if slot==1 then return nil,"not_map" end
  if slot==2 then return nil,"unavailable" end
  assert(slot==41 or slot==nil)
  local s = {Id=2,Scale=0,Revision=readRevision()}
  if not brief then detailed=detailed+1 s.Colors={1} s.Palette={0,42} s.Decorations={{X=-10}} end
  return s
end)
online = false
boot([=[
local i, e, w, items = Services.InventoryService, Services.EntityService, Services.WorldService, Services.ItemService
local p, ps, b, chat = Services.PlayerService, Services.Players, Services.CraftingService, Services.ChatService
local id="minecraft:story/root"
assert(not i.GetMenuState() and not e.GetEntityIndex() and not w.GetLoadedChunks() and not items.GetUseState())
assert(not ps.GetOnlinePlayers() and not w.GetSimulationDistance() and not chat.GetCommandSuggestions())
assert(not b.GetRecipeBook() and not b.GetRecipeBookState() and not b.GetRecipeDetails(1))
assert(not p.GetAdvancements() and not p.GetAdvancement(id) and not items.GetMapData())
assert(not pcall(i.GetMenuState,-1) and not pcall(e.GetEntityIndex,0,1025) and not pcall(w.GetLoadedChunks,0,0))
assert(not pcall(ps.GetOnlinePlayers,65536) and not pcall(b.GetRecipeBook,0,129) and not pcall(b.GetRecipeDetails,1.5))
assert(not pcall(p.GetAdvancement,"BAD ID") and not pcall(p.GetAdvancements,0.5) and not pcall(p.GetAdvancementChangedSignal,""))
assert(not pcall(items.GetMapData,0) and not pcall(items.GetMapChangedSignal,false))
observed = {i.OnMenuStateChanged, items.OnUseStateChanged, w.OnSimulationDistanceChanged, ps.OnRosterChanged,
  b.OnRecipeBookChanged,p:GetAdvancementChangedSignal(id), items:GetMapChangedSignal(41), chat.OnCommandSuggestionsChanged}
waitTicks(1)
local menu=i:GetMenuState(7)
assert(menu.MenuId==7 and menu.Slots[1].PlayerSlot==true and menu.Slots[1].PlayerSlotIndex==41 and menu.Carried.Count==1)
assert(select(2,i.GetMenuState(6))=="menu_changed" and i:GetStation().Disabled[1])
local rows,offset=e:GetEntityIndex()
assert(rows[1].UUID=="abc" and offset==1 and select(3,e.GetEntityIndex(offset))=="scan_limit")
assert(w:GetLoadedChunks(0,1024)[1].ChunkX==-3 and w:GetSimulationDistance()==1)
assert(ps:GetOnlinePlayers()[1].Listed==false and items:GetUseState().Hand=="Off")
assert(b:GetRecipeBookState().Settings.CRAFTING.Open and b:GetRecipeBook()[1].Id==0)
assert(select(2,b.GetRecipeDetails(3))=="unknown_recipe" and b:GetRecipeDetails(0).Ingredients[1][2]=="bamboo")
assert(p:GetAdvancements()[1].Id==id and p:GetAdvancement(id).Criteria.x.ObtainedAt==125)
assert(select(2,p.GetAdvancement("missing"))=="unknown_advancement")
assert(select(2,items.GetMapData(1))=="not_map" and select(2,items.GetMapData(2))=="unavailable")
local map=items:GetMapData({Slot=41})
assert(map.Decorations[1].X==-10 and map.Palette[map.Colors[1]+1]==42 and not chat:GetCommandSuggestions())
]=])
online=true
send("join")
tick(3)
assert(not send("busy") and detailed==3)
local start=calls
tick(25)
assert(calls==start)
local fired={}
for index, signal in ipairs(observed) do
  local extra=signal:Connect(noop)
  signal:Once(function(before,after)
    if index==8 then assert(before==nil and after.Selected==1) else assert(before and after) end
    if index==1 then assert(not after.Slots and after.StateId==2) end
    if index==7 then assert(not after.Colors and after.Revision==2) end
    fired[index]=true
  end)
  extra:Disconnect()
end
assert(calls==start+#observed)
tick(21)
assert(not next(fired))
rev=2
tick(21)
assert(#fired==8 and detailed==3 and not send("busy"))
assert(Services.ChatService:GetCommandSuggestions().Items[1].Text=="help")
assert(Services.InventoryService.GetStation().Additional.Id=="paper")
for _,signal in ipairs(observed) do
  local c=signal:Connect(noop)
  c:Disconnect()
end
start=calls
tick(22)
assert(not send("busy") and calls==start)
