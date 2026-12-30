local polls, releases, items = {}, {}, {}
for _, name in ipairs({"chatDeletions","advancementChanges","recipeChanges"}) do
  polls[name], releases[name] = 0, 0
  native(name,function(reset)
    if reset then releases[name]=releases[name]+1 items[name]=nil return end
    assert(online)
    polls[name]=polls[name]+1
    local delta=items[name]
    items[name]=nil
    return delta
  end)
end
native("registries",function(offset,limit)
  assert(online and offset==0 and limit==256)
  return {"minecraft:item","minecraft:worldgen/biome"}
end)
native("registryEntries",function(offset,limit,id)
  assert(online and id=="minecraft:item" and offset==1 and limit==2)
  return {"minecraft:stone","minecraft:sand"},3
end)
native("registryTagNames",function(offset,limit,id)
  if id=="missing" then return nil,"unknown_registry" end
  assert(offset==65535 and limit==1 and id=="block")
  return {"minecraft:logs"},nil,"scan_limit"
end)
native("registryTagPage",function(offset,limit,id,tag)
  assert(id=="minecraft:block" and offset==0 and limit==256)
  if tag=="absent" then return nil,"unknown_tag" end
  assert(tag=="minecraft:logs")
  return {"minecraft:oak_log"}
end)
native("disconnectReason",function() if not online then return "Server closed" end end)
boot("")
local W,A,B,C,G=Services.WorldService,Services.PlayerService,Services.CraftingService,Services.ChatService,Services.GameService
assert(not G.GetDisconnectReason() and #W:GetRegistries()==2)
local entries,cursor=W.GetRegistryEntries("minecraft:item",1,2)
assert(entries[2]=="minecraft:sand" and cursor==3)
local tags,last,reason=W:GetRegistryTags("block",65535,1)
assert(tags[1]=="minecraft:logs" and not last and reason=="scan_limit")
assert(W.GetRegistryTagMembers("minecraft:block","#minecraft:logs")[1]=="minecraft:oak_log")
assert(select(2,W.GetRegistryTagMembers("minecraft:block","absent"))=="unknown_tag")
assert(select(2,W.GetRegistryTags("missing"))=="unknown_registry")
assert(not pcall(W.GetRegistryTags,"bad id") and not pcall(W.GetRegistries,0,257))
assert(not pcall(W.GetRegistryTagMembers,"item",false))
tick(12)
local cases={
  {C.OnMessageDeleted,"chatDeletions",{Id="signature",Text="hello",AddedTick=8}},
  {A.OnAdvancementsChanged,"advancementChanges",{Added={"minecraft:test"},Updated={},Removed={}}},
  {B.OnRecipesChanged,"recipeChanges",{Added={1},Updated={},Removed={2}}}
}
for _,case in ipairs(cases) do
  local signal,key,delta=unpack(case)
  local function emit() items[key]=key=="chatDeletions" and {delta,delta} or delta end
  assert(polls[key]==0)
  local count=0
  local function listener(data) assert(data==delta) count=count+1 end
  signal:Once(listener)
  assert(polls[key]==1)
  emit()
  tick(12)
  assert(count==1 and releases[key]==1 and not signal:HasConnections())
  local stopped=polls[key]
  tick(12)
  assert(polls[key]==stopped)
  local one=signal:Connect(listener)
  local two=signal:Connect(listener)
  one:Disconnect()
  assert(releases[key]==1)
  emit()
  tick(12)
  assert(count==(key=="chatDeletions" and 3 or 2))
  local total=count
  online=false
  send("leave")
  tick(12)
  online=true
  send("join")
  tick(12)
  assert(count==total and releases[key]==2)
  two:Disconnect()
  assert(releases[key]==3)
end
online=false
assert(G:GetDisconnectReason()=="Server closed")
assert(not W.GetRegistries() and not W.GetRegistryEntries("item") and not W.GetRegistryTags("block"))
assert(not W.GetRegistryTagMembers("item","logs"))
