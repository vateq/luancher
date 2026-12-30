local actions, menu, ghost, sign = {}, nil, false, nil
native("invIsOpen", function() return menu ~= nil and menu.Type ~= "Lectern" end)
native("containerInfo", function()
  return { id = menu and menu.MenuId or 0, isPlayerInventory = not menu, slots = 40, ghost = ghost }
end)
native("stationInfo", function() return table.deepclone(menu) end)
for _, name in ipairs({"stationChoose", "stationRename", "stationBeacon", "lecternPage", "signSubmit"}) do
  native(name, function(...) actions[#actions+1] = {name,...} return true end)
end
native("blockEntityAt", function(x,y,z)
  assert(x == -2 and y == 80 and z == 7)
  return { Type="minecraft:sign", Front={Lines={"hello"},Color="red"}, Waxed=false }
end)
native("signEditor", function() return table.deepclone(sign) end)
native("registryTags", function(kind, id)
  assert(kind == "Item" and id == "minecraft:oak_log")
  return {"minecraft:logs"}
end)
native("registryMembers", function(kind, tag)
  assert(kind == "Block")
  if tag == "#minecraft:logs" then return {"minecraft:oak_log"} end
  return nil, "unknown_tag"
end)
native("itemComponents", function(slot)
  if slot == 1 then return {food={value=4}}, {"transient"} end
end)
native("itemCompare", function(a,b) assert(a==1 and b==41) return true,false,false end)
online = false
boot([=[
local w, b, i, inv = Services.WorldService, Services.Blocks, Services.ItemService, Services.InventoryService
local p = Vector3.new(-1.1,80,7)
assert(not inv:GetStation() and not b:GetSignEditor() and not i:GetComponents(1) and not i.CompareSlots(1,2))
assert(select(2,w:GetTagMembers("Fluid","water"))=="no_world")
assert(select(2,inv.ChooseStationOption({Type="Loom",MenuId=8},1))=="menu_changed")
assert(select(2,inv.RenameAnvilItem({Type="Anvil",MenuId=8},"Item"))=="menu_changed")
assert(select(2,inv.SetBeaconEffects({Type="Beacon",MenuId=8},"speed"))=="menu_changed")
assert(select(2,inv.SetLecternPage({Type="Lectern",MenuId=8},2))=="menu_changed")
assert(select(2,b.SubmitSign({Side="Front"}))=="editor_changed")
assert(select(2,w:GetTags("Item","stone"))=="no_world" and select(2,b.GetBlockEntity(p))=="no_world")
menus, stations, editors = 0, {}, {}
local a = inv.OnStationChanged:Connect(function(before,after)
  stations[#stations+1]={before,after}
  if after then after.Progress = "mutated" end
end)
local c = inv.OnContainerChanged:Connect(function() menus = menus+1 end)
local d = b.OnSignEditorChanged:Connect(function(before, after)
  editors[#editors+1] = {before,after}
end)
waitTicks(4)
assert(w.GetTags("item", {Id="minecraft:oak_log"})[1]=="minecraft:logs")
assert(w:GetTagMembers("Block","#minecraft:logs")[1]=="minecraft:oak_log")
assert(select(2,w.GetTagMembers("Block","missing"))=="unknown_tag" and not pcall(w.GetTags,"bad","stone"))
local data, missing = i:GetComponents({Slot=1})
assert(data.food.value == 4 and missing[1] == "transient" and not i.GetComponents(2))
local t, equal, exact = i.CompareSlots(1,41)
assert(t and equal == false and exact == false and not pcall(i.CompareSlots,1,42))
assert(not pcall(i.GetComponents, {Slot=2,PlayerSlot=true}))
assert(b:GetBlockEntity(p).Front.Lines[1] == "hello")
waitTicks(4)
local e = b.GetSignEditor()
assert(e.Position==Vector3.new(-2,80,7) and e.Side=="Back")
assert(not pcall(b.SubmitSign,e,{"short"}) and not pcall(b.SubmitSign,e,{"A","B","\n",""}))
e.Lines[1]="new"
assert(b:SubmitSign(e))
waitTicks(4)
local st = inv:GetStation()
assert(st.Selected==0 and not pcall(inv.ChooseStationOption,st,0) and not pcall(inv.ChooseStationOption,st,2))
assert(inv:ChooseStationOption(st,1))
waitTicks(1)
assert(select(2,inv.ChooseStationOption(st,1))=="choice_changed")
waitTicks(1)
assert(select(2,inv.ChooseStationOption(st,1))=="menu_changed")
assert(inv.ChooseStationOption(inv.GetStation(),1))
waitTicks(1)
assert(inv.RenameAnvilItem(inv.GetStation(),"New name"))
waitTicks(1)
assert(inv:SetBeaconEffects(inv.GetStation(),"minecraft:speed","minecraft:regeneration"))
waitTicks(1)
local lectern = inv.GetStation()
assert(lectern.Text=="hello" and not pcall(inv.SetLecternPage,lectern,4))
assert(inv.SetLecternPage(lectern,2))
waitTicks(1)
assert(not inv.GetStation() and not inv.SetLecternPage(lectern,2))
waitTicks(1)
assert(not inv.SetLecternPage(lectern,2) and not b.SubmitSign(e))
a:Disconnect()
c:Disconnect()
d:Disconnect()
finished=true
]=])
online = true
send("join")
tick(4)
menu = {Type="Furnace", MenuId=8, Progress=0.1}
sign = {X=-2,Y=80,Z=7,Side="Back",Lines={"original","","",""}}
tick(4)
assert(#stations==1 and #editors==1 and menus==1)
menu,sign = {Type="Loom",MenuId=9,Choices={"first"},Selected=0},nil
tick(4)
assert(stations[2][1].Progress==0.1 and #editors==2)
menu.Choices[1] = "changed"
tick()
menu = {Type="Stonecutter", MenuId=10, Choices={{Id="stone"}}}
tick()
menu = {Type="Anvil", MenuId=11}
tick()
menu = {Type="Beacon", MenuId=12}
tick()
menu = {Type="Lectern", MenuId=13, PageCount=3, Text="hello"}
tick()
ghost = true
tick()
ghost = false
send("leave")
send("join")
tick()
assert(finished and #actions==6 and not send("busy"))
assert(actions[1][1]=="signSubmit" and actions[1][5]=="Back" and actions[1][6]=="new")
assert(actions[2][3]=="Loom" and actions[2][4]==1 and actions[3][3]=="Stonecutter")
assert(actions[4][3]=="New name" and actions[5][3]=="minecraft:speed" and actions[5][4]=="minecraft:regeneration" and actions[6][3]==2)
assert(actions[1][2]==-2 and actions[1][3]==80 and actions[1][4]==7 and #actions[1]==9)
for i=2,6 do assert(actions[i][2]==i+7,"wrong menu id") end
