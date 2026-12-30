-- A yielding whileactive keeps the failing frame. It must not kill the next activation.
boot([[
local function fail()
  error("inside whileactive")
end
local b = Services.BindService.CreateBind({name="test", bind="k", bindtype="toggle",
  whileactive=function(self, dt)
    assert(dt == 0.05)
    self:SetActive(false)
    if retried then self:Delete() return end
    retried = true
    waitTicks(1)
    self:SetActive(true)
    fail()
  end})
b:SetActive(true)
]], "bind.lua")
dispatch("tick")
assert(#errors == 1 and errors[1]:find("Bind test: bind.lua:2: inside whileactive",1,true)
  and errors[1]:find("stack traceback:",1,true) and errors[1]:find("bind.lua:12:",1,true), errors[1])
errors[1]=nil
tick()
assert(not send("busy"))
