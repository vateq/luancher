-- One failing release must not strand the other keys or permanently lock playback.
local held,fail={},true
N.simInput=function(key,action)
  if action=="down" then held[key]=true
  elseif key=="w" and fail then fail=false return false,"failed release"
  else held[key]=nil end
  return true
end
boot("")
local macro=require("macro")
local ok,err=pcall(macro.Play,{Ticks=0,Events={{K="w",D=true,T=0},{K="a",D=true,T=0},{T=0,Slot=99}}})
assert(not ok and tostring(err):find("SelectSlot") and not macro.IsPlaying() and not next(held),"failed action left keys or playback active: "..tostring(err))
assert(macro.Play({Ticks=0,Events={}}))
