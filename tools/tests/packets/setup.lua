-- Load the shipped dispatcher. Only unrelated game calls and transport are substituted.
local resources, libs = {}, {}
for _, name in ipairs({"services", "enums", "ui"}) do
  local h = assert(io.open("lua-mod/src/main/resources/assets/luancher/lua/" .. name .. ".lua", "rb"))
  resources[name] = h:read("*a")
  h:close()
  for k in resources[name]:gmatch("native%.([%w_]+)") do libs[k] = function() return true end end
end
for k, fn in pairs(bridge) do libs[k] = fn end
-- FileService still handles path conversion. Back test files with the build's private temp folder.
local open = io.open
local known = {}
local function diskPath(path)
  assert(path:match("^[%w_%.%-]+%.jsonl$"), "invalid test file name")
  return "lua-mod/build/packet-tests/tmp/" .. path
end
libs.fileExists = function(path) return true, known[path] == true, false end
libs.fileWrite = function(path, data)
  local f = assert(open(diskPath(path), "wb"))
  assert(f:write(data))
  assert(f:close())
  known[path] = true
  return true
end
libs.fileRead = function(path)
  if not known[path] then return true, nil end
  local f = assert(open(diskPath(path), "rb"))
  local data = f:read("*a")
  f:close()
  return true, data
end
libs.resource = function(name) return true, resources[name] end
libs.over = function() return false end
libs.memoryLimitKb = function() return 65536 end
libs.debugVersion = function() return true, 0 end
libs.debugLines = function() return true, {} end
local printer = print
logs, warnings = {}, {}
libs.log = function(level, text)
  if level == "ERROR" then logs[#logs + 1] = text return end
  if level == "WARN" then warnings[#warnings + 1] = text end
  printer(level, text)
  return true
end
-- Replace transport before loading the sandbox. Never initiate a request in the offline suite.
libs.serverPing = function(address) return address == "example.invalid", "unexpected address" end
libs.serverPingPoll = function() return true, {Success = true, Ping = 18, Online = 2} end
libs.httpStart = function(url, method, body, headers, binary)
  lastRequest = {body = body, headers = headers, binary = binary}
  if url == "mock://http" then return true, nextHttpId end
  return false, "offline"
end
libs.httpPoll = function(id)
  if id == -1 then return false, "poll test error" end
  return bridge.httpPoll(id)
end
libs.spySeriesCheck = function(id)
  if not fakeSeries then return bridge.spySeriesCheck(id) end
  return id ~= 999, "invalid test packet"
end
replayed = {}
libs.spyProcess = function(id)
  if not fakeSeries then return false, "offline" end
  replayed[#replayed + 1] = id
  return true
end
libs.spySend = function(id) lastReplay = id return true end
dispatch = preludeChunk(libs, "", "checks", true)
ps, hooks = Services.PacketService, Services.HookService
