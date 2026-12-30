-- Inspect the real prelude from the host only. No instrumentation is visible to the script.
local upvalue, create, collect = debug.getupvalue, coroutine.create, collectgarbage
local threads = setmetatable({}, {__mode="k"})
coroutine.create = function(fn)
  local co = create(fn)
  threads[co] = true
  return co
end
local function up(fn,key)
  for i=1,100 do
    local name,v=upvalue(fn,i)
    if name==key then return v end
    if not name then error("missing upvalue "..key) end
  end
end
local subscriptions, count, frames, changes, delayed, reads = {}, 0, 0, 0, 0, 0
local function listen(id,on)
  assert((not subscriptions[id])==on, tostring(id))
  subscriptions[id]=on or nil
  count=count+(on and 1 or -1)
end
native("watchKey",function(k,on) listen(k,on~=false) end)
native("watchAllKeys",function(on) listen("input",on) end)
native("renderFrames",function(on) listen("frame",on) end)
native("eventListen",listen)
native("modelAnimationListen",listen)
native("itemCooldown",function(slot) reads=reads+1 return frames%3/3 end)
native("selectedSlot",function() reads=reads+1 return frames%9+1 end)
native("menuState",function() reads=reads+1 return {MenuId=1,StateId=frames%8,Carried={Count=1}} end)
native("useState",function() reads=reads+1 return {RemainingTicks=frames%12} end)
native("entityIndex",function() reads=reads+1 return {{Id=1, UUID="one", Type="test"}} end)
boot("")
local busy=up(dispatch,"busy")
local handlers=up(up(dispatch,"fire"),"handlers")
local tasks=up(dispatch,"tasks")
local live=up(busy,"live")
local function handlerCount()
  local n=0
  for _,list in pairs(handlers) do n=n+#list end
  return n
end
local function measure()
  collect("collect")
  collect("collect")
  local n=0
  for co in pairs(threads) do n=n+1 end
  return collect("count"),n
end
local baseline=handlerCount()
local function changed() changes=changes+1 end
local function heartbeat()
  if frames%25==0 then
    assert(#Services.EntityService.GetEntityIndex()==1)
    local button=Services.InstanceService.Create("TextButton")
    button.Activated:Connect(function() button.Text="pressed" end)
    button:Destroy()
    assert(not pcall(error,"expected"))
    local co=coroutine.create(function() coroutine.yield() end)
    assert(coroutine.resume(co) and coroutine.resume(co))
    assert(pcall(function() waitTicks(1) delayed=delayed+1 end))
  end
end
local function cycle()
  local connections={}
  local function listenTo(s,fn) connections[#connections+1]=s:Connect(fn or changed) end
  listenTo(Services.RunService.Heartbeat,heartbeat)
  listenTo(Services.RunService.OnFrame)
  listenTo(Services.WorldService.OnWeatherChanged)
  listenTo(Services.PlayerService.OnHealthChanged)
  listenTo(Services.UserInputService.InputBegan)
  listenTo(Services.InventoryService.OnSelectedSlotChanged)
  listenTo(Services.InventoryService.OnMenuStateChanged)
  listenTo(Services.ItemService.OnUseStateChanged)
  listenTo(Services.ItemService.GetCooldownChangedSignal(1))
  listenTo(Services.EventService.OnJump)
  local bind=Services.BindService.CreateBind({bind="k",bindtype="toggle",whileactive=changed})
  bind:SetActive(true)
  local model=Services.ModelService.Load("bird.glb")
  model:GetAnimationEndedSignal():Once(changed)
  send("modelanimationend",model._id,"wing")
  local expected,nHandlers=live.n,handlerCount()
  for i=1,1000 do
    frames=frames+1
    if i%50==1 then
      world.raining=not world.raining
      player.health=21-player.health
      Services.EventService.OnJump:Once(changed)
      send("sync","event","jump",7,true,false,{})
      Services.RunService.Heartbeat:Once(changed)
    end
    send("renderframe",.05)
    tick()
    assert(#tasks==(i%25==0 and 1 or 0) and count==4 and live.n==expected and handlerCount()==nHandlers)
  end
  for _,c in ipairs(connections) do c:Disconnect() end
  bind:Delete()
  model:Unload()
  local n=reads
  tick()
  assert(n==reads and not send("busy") and live.n==0 and #tasks==0 and handlerCount()==baseline)
  assert(not next(assets) and not next(widgets) and count==0 and not next(subscriptions))
end
local low,high
for i=1,300 do
  cycle()
  if i==10 or i%50==0 then
    local kb,n=measure()
    low,high=math.min(low or kb,kb),math.max(high or kb,kb)
    report(("soak %d ticks: %.1f KiB, %d live threads, %d extra handlers, %d active tasks, %d native subscriptions")
      :format(frames,kb,n,handlerCount()-baseline,#tasks,count))
    assert(n<=16 and high-low<128, "retained state after collection")
  end
end
assert(delayed==12000 and created==12000 and destroyed==created and changes>=frames*5)
report(("soak: %d callbacks, %d resumed, %d reads, %.1f KiB drift"):format(changes,delayed,reads,high-low))
