-- humancam.lua (addon): human-looking camera moves on top of CameraService.
--   local HumanCam = require("humancam")
--   HumanCam.LookAt(block)            -- reaction delay, then a curved, eased move with a small overshoot
--   HumanCam.Glance(pos, 0.6)         -- look at something for 0.6 s and come back
--   HumanCam.Follow(entity)           -- keep aiming at an entity until HumanCam.Stop()
--   HumanCam.LookAround(3)            -- casual looking around for 3 s (idle / "AFK" behaviour)
--   HumanCam.SetProfile("calm")       -- "calm", "normal" or "fast"
-- The camera code itself is in the mod (minimum-jerk motion, tremor, mouse steps). This module only adds
-- timing that looks like a person: reaction time, pauses, random targets inside the block instead of its exact center.
local cam = Services.CameraService
local HumanCam = {}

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
  wait(rand(profile.reactMin, profile.reactMax))
  cam.LookAt(aimPoint(target), { Human = true, Speed = profile.speed })
  if waitForIt ~= false then cam.WaitForRotation(3) end
end

-- Glance(target, seconds): looks, waits, then turns back to where you looked before.
function HumanCam.Glance(target, seconds)
  local yaw, pitch = cam.GetRotation()
  HumanCam.LookAt(target)
  wait(seconds or rand(0.4, 0.9))
  cam.SetRotation(yaw + rand(-2, 2), pitch + rand(-1.5, 1.5), { Human = true, Speed = profile.speed })
  cam.WaitForRotation(3)
end

function HumanCam.Follow(entity) cam.Track(entity, profile.speed, true) end
function HumanCam.Stop() cam.StopTracking() cam.Cancel() end

-- LookAround(seconds): a few small, slow moves around the current view with pauses in between.
function HumanCam.LookAround(seconds)
  local stopAt = os.clock() + (seconds or 3)
  local yaw0, pitch0 = cam.GetRotation()
  while os.clock() < stopAt do
    cam.SetRotation(yaw0 + rand(-35, 35), math.max(-60, math.min(60, pitch0 + rand(-15, 12))), { Human = true, Speed = profile.speed * 0.6 })
    cam.WaitForRotation(3)
    wait(rand(0.3, 1.2))
  end
end

-- Turns humanize on for every LookAt / SetRotation the calling script makes.
function HumanCam.Enable() cam.SetHumanize(true) end
function HumanCam.Disable() cam.SetHumanize(false) end

return HumanCam
