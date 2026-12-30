local counts, calls={},{}
native("watchKey",function(key,on)
  local sign=on==false and -1 or 1
  counts[key]=(counts[key] or 0)+sign
  assert(counts[key]>=0)
  calls[#calls+1]={key,sign}
end)
boot([=[
local binds=Services.BindService
local a=binds.CreateBind({bind="k",name="first"})
local b=binds.CreateBind({bind="k",name="second"})
a:SetKey("j")
a:SetKey("j")
waitTicks(1)
b:Delete()
b:Delete()
assert(not pcall(b.SetKey,"j"))
waitTicks(1)
binds.CreateBind({bind="j",name="third"})
binds:DeleteBind(Enum.KeyCode.J)
binds.CreateBind({bind="g"})
binds.ClearBinds()
]=])
local k,j=calls[1][1],calls[3][1]
assert(k~=j and #calls==4 and calls[4][1]==k and counts[k]==1 and counts[j]==1,"SetKey leaked the old key")
tick()
assert(counts[k]==0 and counts[j]==1 and #calls==5)
tick()
assert(#calls==10 and not send("busy"))
for _,count in pairs(counts) do assert(count==0) end
