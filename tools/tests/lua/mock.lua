-- Common prelude host. Native functions on this boundary return (success, ...).
local io, rawload, report = io, loadstring, print
local function read(path)
  local f = assert(io.open((WORKTREE or "") .. path, "rb"))
  local data = f:read("*a")
  f:close()
  return data
end
local root = "lua-mod/src/main/resources/assets/luancher/lua/"
local errors, warnings, logs = {}, {}, {}
local N = { memoryLimitKb = function() return 65536 end, over = function() return false end }
local function native(k, fn) N[k] = function(...) return true, fn(...) end end
local function noop() end
local online = VARIANT ~= "menu" and VARIANT ~= "menuCancel"
local player = { entityId = 17, uuid = "local", name = "Test", x = 1, y = 64, z = 2,
  health = 20, maxHealth = 20, food = 20, saturation = 3, absorption = 0, xpLevel = 4, xpProgress = 0.1, gamemode = "survival" }
local world = { dimension = "minecraft:overworld", biome = "minecraft:plains", time = 6000, day = 1,
  raining = false, thundering = false, light = 14, playerCount = 1, fps = 60, server = "test", singleplayer = false }
native("resource", function(name) return read(root .. name .. ".lua") end)
native("readModule", function(name)
  local path = "launcher-app/resources/imports/" .. name .. ".lua"
  return read(path), path
end)
native("log", function(level, text)
  if level == "ERROR" then errors[#errors + 1] = text end
  if level == "INFO" then logs[#logs + 1] = text end
  if level == "WARN" then warnings[#warnings + 1] = text end
end)
native("debugVersion", function() return 0 end)
native("debugLines", noop)
native("mluaVersion", function() return "offline" end)
native("inGame", function() return online end)
native("playerInfo", function() assert(online) return table.clone(player) end)
native("worldInfo", function() assert(online) return table.clone(world) end)
native("themeGet", function() return 0x0088CC end)
native("storageGet", noop)
native("watchKey", noop)
native("watchAllKeys", noop)
native("eventListen", noop)
native("registryHas", function(kind, v) return "minecraft:" .. v:lower() end)
local dispatch
local function checkErrors()
  if #errors > 0 then error(table.concat(errors, "\n"), 0) end
end
local function send(...)
  local result = dispatch(...)
  checkErrors()
  return result
end
local function tick(n) for _ = 1, n or 1 do send("tick") end end
local function boot(code, name)
  dispatch = assert(rawload(read(root .. "prelude.lua"), "=prelude"))(N, code, name or "test.lua", false)
  tick()
end
local function finish()
  assert(dispatch, "test did not run")
  checkErrors()
end

-- ModelApi assigns IDs only after a successful import. Updates are partial and ownership is per state.
local assets, attached, jobs = {}, {}, {}
local loads, polls, detaches, unloads, nextHandle = 0, 0, 0, 0, 0
local detail = "OBJ line 812: " .. string.rep("invalid face index ", 20) .. "end of message"
local function publish(id, path)
  if path == "models/broken.obj" then return false, detail end
  assets[id] = path
  return true, { id = id, name = path:match("[^/]+$"), vertices = 18, triangles = 6,
    minX = -2, minY = 0, minZ = -1, maxX = 1, maxY = 3, maxZ = 0 }
end
N.modelLoad = function(path) loads = loads + 1 return publish(loads, path) end
if VARIANT ~= "fallback" then
  native("modelLoadAsync", function(path)
    loads = loads + 1
    jobs[loads] = { path = path, pending = true }
    return loads
  end)
  N.modelLoadPoll = function(id)
    polls = polls + 1
    local j = assert(jobs[id])
    if j.pending then j.pending = false return true, nil end
    jobs[id] = nil
    return publish(id, j.path)
  end
end
native("modelAttach", function(id, target, part, opts)
  assert(assets[id] and online and target == player.entityId)
  nextHandle = nextHandle + 1
  if opts.hideInFirstPerson == nil then opts.hideInFirstPerson = true end
  attached[nextHandle] = { id = id, part = part, opts = opts }
  return nextHandle
end)
native("modelUpdate", function(h, opts)
  local a = assert(attached[h])
  for k, v in pairs(opts) do a.opts[k] = v end
end)
native("modelDetach", function(h)
  if attached[h] then detaches = detaches + 1 attached[h] = nil end
end)
native("modelUnload", function(id)
  assert(assets[id])
  for _, a in pairs(attached) do assert(a.id ~= id) end
  assets[id] = nil
  unloads = unloads + 1
end)
