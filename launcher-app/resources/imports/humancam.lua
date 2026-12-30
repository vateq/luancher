-- Apply camera motion profiles to a point, block or entity.
-- Example
--   local Camera = require("humancam")
--   Camera.SetProfile("calm")
--   if not Services.RunService.IsInGame() then return end
--   local target = Services.Blocks.GetTargetBlock()
--   if target then Camera.LookAt(target) end

local cam = Services.CameraService
local HumanCam = {}
local generation = 0
local function duration(s, caller)
  assert(s == nil or type(s) == "number" and s >= 0 and s < math.huge, caller .. ": expected non-negative seconds")
end
local function validate(target, caller)
  local pos = type(target) == "table" and (target.Position or target)
  assert(type(pos) == "table" and type(pos.X) == "number" and type(pos.Y) == "number" and type(pos.Z) == "number",
    caller .. ": expected a position, block or entity")
end

local PROFILES = {
  calm   = { speed = 0.7, reactMin = 0.18, reactMax = 0.35, jitter = 0.28 },
  normal = { speed = 1.0, reactMin = 0.12, reactMax = 0.25, jitter = 0.22 },
  fast   = { speed = 1.6, reactMin = 0.06, reactMax = 0.14, jitter = 0.15 },
}
local profile = PROFILES.normal

function HumanCam.SetProfile(name)
  profile = PROFILES[name] or error("HumanCam.SetProfile: use calm, normal or fast", 2)
end

local function rand(a, b) return a + math.random() * (b - a) end

-- A point a person would aim at: somewhere on the block / body, not the exact center.
local function aimPoint(target)
  local j = profile.jitter
  if type(target) == "table" and target.EyePosition then
    local p = target.Position
    local h = (target.EyePosition.Y - p.Y)
    return Vector3.new(p.X + rand(-0.15, 0.15), p.Y + h * rand(0.55, 0.95), p.Z + rand(-0.15, 0.15))
  end
  if type(target) == "table" and target.Air ~= nil and target.X then
    return Vector3.new(target.X + 0.5 + rand(-j, j), target.Y + 0.5 + rand(-j, j), target.Z + 0.5 + rand(-j, j))
  end
  return target
end

-- LookAt(target, wait?): target = block, entity or Vector3. wait = true (default) blocks until the move ends.
function HumanCam.LookAt(target, waitForIt)
  validate(target, "HumanCam.LookAt")
  assert(waitForIt == nil or type(waitForIt) == "boolean", "HumanCam.LookAt: expected a boolean waitForIt")
  local id = generation
  wait(rand(profile.reactMin, profile.reactMax))
  if id ~= generation or not Services.RunService.IsInGame() then return end
  cam.LookAt(aimPoint(target), { Human = true, Speed = profile.speed })
  if waitForIt ~= false then cam.WaitForRotation(3) end
end

-- Glance(target, seconds): looks, waits, then turns back to where you looked before.
function HumanCam.Glance(target, seconds)
  validate(target, "HumanCam.Glance")
  duration(seconds, "HumanCam.Glance")
  if not Services.RunService.IsInGame() then return end
  local id = generation
  local yaw, pitch = cam.GetRotation()
  HumanCam.LookAt(target)
  if id ~= generation then return end
  wait(seconds or rand(0.4, 0.9))
  if id ~= generation or not Services.RunService.IsInGame() then return end
  cam.SetRotation(yaw + rand(-2, 2), pitch + rand(-1.5, 1.5), { Human = true, Speed = profile.speed })
  cam.WaitForRotation(3)
end

function HumanCam.Follow(entity) cam.Track(entity, profile.speed, true) end
function HumanCam.Stop()
  generation = generation + 1
  cam.StopTracking()
  cam.Cancel()
end

-- LookAround(seconds): a few small, slow moves around the current view with pauses in between.
function HumanCam.LookAround(seconds)
  duration(seconds, "HumanCam.LookAround")
  if not Services.RunService.IsInGame() then return end
  local id = generation
  local stopAt = os.clock() + (seconds or 3)
  local yaw0, pitch0 = cam.GetRotation()
  while id == generation and Services.RunService.IsInGame() and os.clock() < stopAt do
    cam.SetRotation(yaw0 + rand(-35, 35), math.max(-60, math.min(60, pitch0 + rand(-15, 12))), { Human = true, Speed = profile.speed * 0.6 })
    cam.WaitForRotation(3)
    wait(rand(0.3, 1.2))
  end
end

-- Turns humanize on for every LookAt / SetRotation the calling script makes.
function HumanCam.Enable() cam.SetHumanize(true) end
function HumanCam.Disable() cam.SetHumanize(false) end

return HumanCam
