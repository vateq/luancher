-- Disconnected reads must not reach Java routines requiring player(), level or board().
online = false
native("selectedSlot",noop)
native("playerName",noop)
native("playerOnGround",noop)
local firstUUID="00000000-0000-0000-0000-000000000001"
local secondUUID="00000000-0000-0000-0000-000000000002"
local reads=0
native("entityState",function(id)
  reads=reads+1
  assert(online and id==player.uuid)
  return {UUID=id,Health=player.health}
end)
native("entityDetails",function(id) assert(online and id==17) return {Variants={coat="orange"}} end)
native("effectList", function() return {{id="minecraft:speed", level=2, ticks=40, color=0x323232}} end)
native("sbTeams",function() return {{Name="Red"}} end)
native("sbScores",function(name) assert(name=="score") return {{Score=4}} end)
native("sbObjectives",function() return {{Name="score"}} end)
native("craftInfo",function() return {Type="crafting_table"} end)
native("itemCooldown",function(slot) assert(slot==1) return 0.1 end)
boot([=[
local p,w,e,b,i=Services.PlayerService,Services.WorldService,Services.EntityService,Services.Blocks,Services.ItemService
local me,s,c=Services.Players.LocalPlayer,Services.ScoreboardService,Services.CraftingService
local function disconnected()
  for service,names in pairs({
    [p]="Info GetPosition GetBlockPosition GetVelocity GetMaxHealth GetHealth GetHunger GetSaturation GetArmor GetXP GetGamemode IsFlying IsInAir GetFallDistance IsInWater IsInLava IsClimbing IsSwimming CritPossible GetCritState MacePossible GetHealthStats GetAbsorption GetFood IsHungry GetTarget GetTargetEntity GetTargetBlock",
    [i]="GetHeldItem GetAttackCharge GetCooldown GetMiningSpeed CanHarvest GetItemData GetNbt GetNbtTable",
    [w]="GetTime GetDay IsDay IsNight IsRaining IsThundering GetDimension GetBiome GetLight CanMobsSpawn GetInfo",
    [s]="GetObjective GetDisplayed GetScores GetScore GetTeam",
    [c]="GetGrid",
    [b]="GetTarget GetTargetBlock",
    [Services.CameraService]="GetRotation GetMatrices"
  }) do
    for name in names:gmatch("%S+") do
      local f=assert(service[name],name)
      assert(f()==nil and f(service)==nil,name)
    end
  end
  assert(not w:GetExplosionDamage(Vector3.new(0,0,0)))
  assert(#i:GetEnchantmentList()==0 and #Services.EnchantService:GetOptions()==0 and not Services.EnchantService:IsTableOpen())
  local route,reached=Services.ActionService.Pathfind(0,64,0)
  assert(#route==0 and reached==false)
  assert(not game.World:GetInfo() and not game.World:Raycast())
  assert(not me:GetPosition() and not p:HasEffect("speed") and #p:GetEffects()==0)
  assert(#s:GetObjectives()==0 and #s:GetTeams()==0 and not s:IsTeammate("Other"))
  assert(#c:GetRecipes()==0 and not c.IsTableOpen() and not c.CanCraft("stick"))
  assert(not e.GetVariants(me) and not e:GetAttributes(me) and not e.GetState(me))
  assert(not i.CompareSlots(1,2) and not i:GetComponents(1))
  assert(not Services.InventoryService:GetStation() and not b.GetSignEditor())
end
disconnected()
local signal=e.GetStateChangedSignal(me,1)
local conn=signal:Connect(function(a,b) last=b.UUID count=(count or 0)+1 end)
waitTicks(3)
assert(p:GetHealth()==18 and p.GetHealthStats().Health==18 and w:GetDay()==1)
assert(e:GetVariants(me).coat=="orange" and me:GetEffects()[1].Id=="minecraft:speed")
assert(s:GetTeams()[1].Name=="Red" and s.GetScores("score")[1].Score==4)
assert(c:IsTableOpen() and i:GetCooldown(1)==.1)
local level,progress=p:GetXP()
assert(level==4 and progress==.1 and not w.IsRaining() and w.IsRaining()~=nil)
waitTicks(1)
disconnected()
waitTicks(4)
conn:Disconnect()
]=])
assert(reads==0 and send("busy"))
online,player.uuid=true,firstUUID
send("join")
tick()
player.health=18
tick(2)
assert(count==1 and last==firstUUID)
online=false
send("leave")
tick()
online,player.uuid=true,secondUUID
send("join")
tick()
player.health=17
tick(3)
assert(count==2 and last==secondUUID and not send("busy"))
