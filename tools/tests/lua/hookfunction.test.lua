-- The global hook functions: packets with a delay, Luancher functions and metamethods. No game.
native("packetTypes",function() return {{id="attack",dir="out",class="",phase="game"},{id="set_health",dir="in",class="",phase="game"}} end)
local rules,held,order,said={}, {}, {}, {}
native("hookPacket",function(id,dir,filter) rules[filter or "*"]=id end)
native("unhookPacket",function(id) for k,v in pairs(rules) do if v==id then rules[k]=nil end end end)
native("spyHold",function(id) held[id]=true end)
native("spyHeld",function(id,send)
  if not held[id] then return false end
  held[id]=nil
  if send then order[#order+1]=id end
  return true
end)
native("chatSend",function(text) said[#said+1]=text end)
boot("")
local seq=0
local function game(name,out)
  seq=seq+1
  return send("sync","packet",rules[name],seq,out~=false,name,false)~=false
end
-- Delay keeps the order and works for both directions.
local hook=hookfunction(Enum.Packet.Attack,function(packet) packet:Delay(0.5) end)
assert(not game("attack") and not game("attack") and #order==0)
tick(4) assert(#order==0,"too early")
tick(12) assert(#order==2 and order[1]==1 and order[2]==2,"delayed packets")
hook:Unhook()
hookfunction("set_health",function(packet) packet:Delay(0) end,"in")
assert(not game("set_health",false))
tick(3) assert(order[3]==3)
-- Hold waits for Send, which works once.
local kept
hookfunction("attack",function(packet) kept=packet:Hold() end)
assert(not game("attack") and #order==3)
assert(kept:Send()==true and kept:Send()==false and order[4]==4)
-- Cancel throws a held packet away.
hookfunction("attack",function(packet) kept=packet:Hold() end)
assert(not game("attack") and next(held)~=nil)
kept:Cancel()
assert(next(held)==nil and kept:Send()==false and #order==4)
-- Outside the hook there is nothing left to stop.
local late
hookfunction("attack",function(packet) late=packet end)
assert(game("attack"))
local ok,err=pcall(function() late:Delay(1) end)
assert(not ok and tostring(err):find("inside the hook",1,true),tostring(err))
for _,bad in ipairs({function() hookfunction("attack") end,function() hookfunction(5,noop) end,function() hookfunction(noop,noop) end}) do assert(not pcall(bad)) end
-- A Luancher function: the old one still works, with a dot or a colon.
local old
old=hookfunction(Services.ChatService.Send,function(text) if text~="secret" then return old(text.."!") end end)
Services.ChatService.Send("hi") Services.ChatService:Send("you") Services.ChatService.Send("secret")
assert(table.concat(said,",")=="hi!,you!")
hookfunction(Services.ChatService.Send,old)
Services.ChatService.Send("back")
assert(said[3]=="back")
-- Metamethods of an object kind.
local a,b=Vector3.new(1,2,3),Vector3.new(4,5,6)
local index
index=hookmetamethod(a,"__index",function(self,key) if key=="Magnitude" then return 99 end return index(self,key) end)
assert(a.Magnitude==99 and b.Magnitude==99 and a:Dot(b)==32)
hookmetamethod(a,"__index",index)
assert(b.Magnitude<10)
local calls={}
local call
call=hookmetamethod(a,"__namecall",function(self,...)
  calls[#calls+1]=getnamecallmethod()
  if getnamecallmethod()=="Dot" then return -1 end
  return call(self,...)
end)
assert(a:Dot(b)==-1 and a:Lerp(b,0).X==1 and calls[1]=="Dot" and calls[2]=="Lerp")
assert(getnamecallmethod()==nil)
