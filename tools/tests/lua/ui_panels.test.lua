boot([=[
local P, C = require("panels"), require("charts")
window=P.Window("Test")
window:BindCursor(Enum.KeyCode.K)
window:BindCursor(Enum.KeyCode.G)
assert(window:CloseButton()==window:CloseButton())
assert(not pcall(window.Every,window,0,print))
refreshes={}
refresh=window:Every(2,function(tick)
  refreshes[#refreshes+1]=tick
  if tick==1 then waitTicks(3) end
end)
one=window:Tab("Files")
two=window:Tab("Data")
local names = {"A","B","C","D","E","F","A[7]","H"}
view=window:Search(one,names,function(value,index) selected=value originalIndex=index end)
assert(not pcall(window.Tab,window,"Files"))
chart=C.Bars(two,0,0,160,50,5)
assert(not pcall(chart.Push,chart,-1) and not pcall(chart.Push,chart,0/0))
for i=1,3 do chart:Push(i) end
assert(one.Visible and not two.Visible)
]=])
local initial=created
tick(5)
assert(#refreshes==3 and refreshes[1]==1 and refreshes[2]==4 and refreshes[3]==6)
assert(not pcall(window.Search,window,one,{1},print) and initial==created)
click(">")
view:SetItems({"A","B","C","D","E","F","A[7]","H"},true)
assert(hasText("2 / 2"))
click("A[7]")
assert(selected=="A[7]" and originalIndex==7)
send("ui",widget("TextBox").id,"text","[")
click("A[7]")
assert(hasText("1 / 1") and originalIndex==7)
send("ui",widget("TextBox").id,"text","not found")
assert(hasText("No matches"))
click("Data")
assert(two.Visible and not one.Visible)
for i=1,50 do chart:Push(i) end
chart:Reset()
chart:Push(0)
chart:Push(0.25)
local full=false
for _,w in pairs(widgets) do
  if w.class=="Frame" and w.Visible and w.Size and w.Size[4]==50 then full=true end
end
assert(full,"the largest fraction should fill the chart")
view:SetItems({"not found yet"})
assert(initial==created and hasText("not found yet"))
click("X")
tick(3)
assert(not refresh.Connected and #refreshes==3)
assert(not pcall(window.Tab,window,"More") and not pcall(view.SetItems,view,{}))
window:Destroy()
assert(window.Closed and created==destroyed and not send("busy"))

local P=require("panels")
local win=P.Window("Monitor")
local label=P.Place(win:Tab("Live"),"TextLabel",0,0,180,18,"")
local refreshed
win:CloseButton()
local conn=win:Every(10,function(t)
  label.Text="Tick "..t
  waitTicks(2)
  if win.Closed then return end
  refreshed=true
end)
tick()
assert(hasText("Tick "))
click("X")
tick(3)
assert(not conn.Connected and not refreshed and created==destroyed and not send("busy"))
