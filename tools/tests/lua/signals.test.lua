local state={sign="hello", precip="RAIN", team="red", display="sidebar", score=3}
local reads = 0
local function check(x,y,z)
  reads=reads+1
  assert(online and x==-2 and y==64 and z==3)
end
native("blockEntityAt",function(x,y,z)
  check(x,y,z)
  if state.sign then return {Front={Lines={state.sign}}} end
  return nil,"none"
end)
native("weatherAt",function(x,y,z)
  check(x,y,z)
  if state.precip then return {Precipitation=state.precip, Rain=1, Thunder=0, GameTime=reads} end
end)
native("sbTeams",function() assert(online) return {{Players={"a"}, Name=state.team}} end)
native("sbObjectives",function() assert(online) return {{Name="game",Slots={state.display}}} end)
native("sbScores",function(name)
  assert(online and name=="game")
  if state.score then return {{Owner="a",Score=state.score}} end
end)
boot([=[
local b, w, s = Services.Blocks, Services.WorldService, Services.ScoreboardService
local p={X=-1.1,Y=64,Z=3}
local signs=b:GetBlockEntityChangedSignal(p)
local weather=w.GetPrecipitationChangedSignal(p)
p.X=100
assert(not pcall(s.GetScoresChangedSignal,nil))
signs:Connect(function(a,b)
  if not b then unloaded=a.Front.Lines[1] else changed=b.Front.Lines[1] b.Front.Lines[1]="wrong" end
end)
weather:Once(function(a,b) old=a.Precipitation assert(not b) end)
s.OnTeamsChanged:Once(function(a,b) assert(a[1].Name=="red") team=b[1].Name end)
s.OnObjectivesChanged:Once(function(a,b) display=b[1].Slots[1] end)
local scores=s:GetScoresChangedSignal("game")
scores:Connect(function(a,b) if b then score=b[1].Score else last=a[1].Score end end)
waitTicks(18)
scores:DisconnectAll()
signs:DisconnectAll()
]=])
tick(5)
assert(not old and not changed and not score)
state.sign,state.team,state.display,state.score="new","blue","list",5
tick(5)
assert(changed=="new" and not old and team=="blue" and display=="list" and score==5)
state.sign,state.precip,state.score=nil,nil,nil
tick(5)
assert(old=="RAIN" and unloaded=="new" and last==5)
online=false
tick(4)
local prev=reads
online=true
tick(8)
assert(reads==prev and not send("busy"))
