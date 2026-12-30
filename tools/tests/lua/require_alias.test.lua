local reads=0
native("readModule",function(name)
  reads=reads+1
  if name=="recursive" or name=="recursive.lua" then
    return 'attempts=attempts+1 return require("recursive.lua")',"libraries/recursive.lua"
  elseif name=="fail" or name=="fail.lua" then
    return 'tries=tries+1 if tries==1 then error("temporary") end return false',"lib/fail.lua"
  elseif name=="other" then
    return "return 7","other/x.lua"
  end
  return 'loads=loads+1 return {requested=(...)}',"libraries/x.lua"
end)
boot([=[
loads,attempts,tries=0,0,0
local x=require("x")
assert(x==require("x.lua") and x==require("libraries/x") and loads==1,"alias executed a module again")
assert(require("x")==x and require("x.lua")==x and x.requested=="x")
assert(require("other")==7)
local ok,err=pcall(require,"recursive")
assert(not ok and err:find("circular require") and attempts==1)
assert(not pcall(require,"fail"))
assert(require("fail.lua")==false and require("fail")==false and tries==2)
]=])
assert(reads==8 and not send("busy"))
