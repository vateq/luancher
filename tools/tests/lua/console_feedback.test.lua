-- Mirror LuaLog.add. Errors remain visible but quiet lines must not re-enter the broadcast queue.
local queue, visible, fatal = {}, {}, 0
native("log",function(level,text,quiet,main)
  if main then fatal=fatal+1 end
  visible[#visible+1]={level,text,quiet}
  if not quiet then queue[#queue+1]=text end
end)
boot("")
local signal = Services.Luancher.OnConsoleLog
local counts = {}
for i,delay in ipairs({0,1}) do
  local called = 0
  local connection = signal:Connect(function()
    called=called+1
    if delay>0 then waitTicks(delay) end
    error("console probe")
  end)
  send("consolelog","one","print","probe")
  for k=1,5 do
    local batch=queue
    queue={}
    for _,text in ipairs(batch) do send("consolelog",text,"error","probe") end
    tick()
  end
  counts[i]=called
  connection:Disconnect()
  queue={}
end
assert(counts[1]==1 and counts[2]==1, "console errors repeated: immediate="..counts[1].." delayed="..counts[2])
assert(#visible==2 and visible[1][1]=="ERROR" and visible[2][2]:find("console probe") and fatal==0)
signal:Once(function()
  warn("quiet")
  spawn(function() waitTicks(1) error("child") end)
  pcall(function() print("protected") end)
end)
send("consolelog","two","print","probe")
tick(3)
assert(#queue==0 and #visible==5 and visible[5][2]:find("child") and fatal==0)
spawn(function() error("outside") end)
assert(#queue==1 and queue[1]:find("outside") and not send("busy") and fatal==0)
