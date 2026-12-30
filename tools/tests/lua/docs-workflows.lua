-- Each test boots a real 5.1 script, using a local replacement for each native call.
local function guideWorkflows(name, variant, printed)
  if name == "outcomes" then
    local problem, distance, failedMain
    native("camDistance", function(d) distance=d end)
    native("log", function(level, text, quiet, main)
      if level=="ERROR" then
        assert(not problem)
        problem, failedMain=text,main
      elseif level=="INFO" then logs[#logs+1]=text end
    end)
    example()
    tick(5)
    assert(distance==7)
    if variant=="" then assert(not problem) else
      local expected={main="Main failed", callback="Tick failed", spawn="Task failed"}
      assert(problem and problem:find(expected[variant],1,true),tostring(problem))
      assert(failedMain==(variant=="main"))
    end
    if failedMain then assert(#logs==0) else printed("Reached the end") end
  elseif name=="display" then
    local width=640
    native("displayInfo",function() return {Width=width, Height=480} end)
    example()
    tick(12)
    width=800
    tick(12)
    printed("Width 640 800")
  elseif name=="localsound" or name=="localparticles" or name=="hudframes" or name:match("^world") then
    local events={
      worldLevel={{Dimension="minecraft:overworld"},"Entered minecraft:overworld"},
      worldChunk={{ChunkX=3,ChunkZ=-2,Loaded=true},"3 -2 true"},
      worldEntity={{UUID="entity",Type="minecraft:pig",Loaded=false},"entity minecraft:pig false"},
      worldBlockEntity={{Type="minecraft:sign",X=1,Y=64,Z=2,Loaded=true},"minecraft:sign 1 64 2 true"},
      localsound={{Id="minecraft:bell",Volume=1,Distance=2},"minecraft:bell 1 2","soundListen"},
      localparticles={{{Id="minecraft:flame"}},"Spawns 1 Skipped 2","particleListen",2},
      hudframes={3,"HUD frames 3 0.5","hudFrames",0.5},
    }
    local event=assert(events[name])
    local enabled
    if event[3] then native(event[3],function(on) enabled=on end)
    else native("worldListen",function(key,on) assert(key==name) enabled=on end) end
    example()
    assert(enabled)
    send(name,event[1],event[4])
    tick()
    printed(event[2])
    assert(not enabled)
  elseif name=="actionStatus" then
    native("blockTarget",function() return {id="minecraft:chest",name="Chest",x=1,y=63,z=2} end)
    native("blockInteract",function(x,y,z) assert(capturing and x==1 and y==63 and z==2) return true end)
    native("spyStats",function() return {Recording=capturing, Generation=3, Cursor=cursor(90)} end)
    native("spyPage",function(g,c,t,n)
      assert(capturing and g==3 and c==90 and t==90 and n==128)
      return {Missed=0, HasMore=false, Reset=false, Packets={{Id=91, Class="ServerboundUseItemOnPacket",Direction="Outgoing"}}}
    end)
    native("spyField",function(id,path) assert((id==91 or id==92) and path=="sequence") return 7 end)
    native("spyList",function(since)
      assert(capturing and since==91)
      return {{Id=92,Class="ClientboundBlockChangedAckPacket",Direction="Incoming"}}
    end)
    example()
    tick(12)
    printed("Confirmed sequence_ack")
    assert(not capturing)
  elseif name=="signals" then
    online=variant~="menu"
    native("blockTarget",function() return {id="minecraft:stone",name="Stone",x=1,y=63,z=2} end)
    native("blockBoxes",function(x,y,z,kind)
      assert(x==1 and y==63 and z==2 and kind=="Outline")
      return {{MinX=1,MinY=63,MinZ=2,MaxX=2,MaxY=64,MaxZ=3}}
    end)
    native("blockFluid",function()
      return {Id="minecraft:water",Empty=false,Source=true,Amount=8,Height=1,FlowX=0,FlowY=0,FlowZ=0}
    end)
    native("blockSignals",function()
      if variant=="unloaded" then return nil end
      local power={}
      for _,side in ipairs({"north","south","west","east","up","down"}) do
        power[side]={Signal=side=="east" and 8 or 0,Direct=side=="east" and 6 or 0}
      end
      return power
    end)
    example()
    if not online then printed("Aim at a block first") else
      printed("minecraft:water false 1")
      printed(variant=="unloaded" and "Missing neighbors" or "east 8 6")
    end
  elseif name=="trace" then
    online=variant~="menu"
    native("worldTrace",function(x,y,z,dx,dy,dz,shape,fluid,entities)
      assert(x==1 and y==65 and z==2 and dx==0 and dy==-8 and dz==0)
      assert(shape=="Outline" and fluid=="Any" and entities=="None")
      if variant=="miss" then return nil,"miss" end
      return {Kind="Block",Type="minecraft:stone",Face="up",Inside=false,X=1,Y=64,Z=2,BlockX=1,BlockY=63,BlockZ=2,Distance=1}
    end)
    example()
    printed(variant=="menu" and "Join a world first" or variant=="miss" and "miss" or "Block 1")
  elseif name=="box" then
    online=variant~="menu"
    native("worldCollisions",function(x,y,z,a,b,c)
      assert(x==0.75 and y==64 and z==1.75 and a==1.25 and b==65 and c==2.25)
      if variant=="unloaded" then return nil,"unloaded" end
      return {}
    end)
    native("worldClipAxis",function(x,y,z,a,b,c,axis,distance)
      assert(variant=="reference" and axis=="X" and distance==2)
      return 0.75
    end)
    example()
    printed(variant=="menu" and "Join a world first" or variant=="unloaded" and "unloaded" or "Overlaps 0 Allowed travel 0.75")
  elseif name=="entityBoxes" then
    native("entityCollisions",function(x,y,z,a,b,c,mover)
      assert(x==-1 and y==64 and z==0 and a==3 and b==66 and c==4 and not mover)
      return {{Id=7,UUID="entity",Type="minecraft:boat",MinX=1,MinY=64,MinZ=2,MaxX=2,MaxY=65,MaxZ=3}}
    end)
    example()
    printed("Solid entities near you 1")
    printed("7 minecraft:boat")
  elseif name=="sections" then
    native("chunkSections",function(x,z)
      assert(x==0 and z==0)
      return {{SectionY=4,MinY=64,MaxY=79,HasFluid=true,OnlyAir=false,RandomBlockTicks=false,
        RandomFluidTicks=true,Biomes={"minecraft:plains","minecraft:river"}}}
    end)
    example()
    printed("64 79 true minecraft:plains, minecraft:river")
  elseif name=="modifiers" then
    native("modifierIndex",function(o,n)
      assert(o==0 and n==16)
      return {{Id=7,UUID="entity",Type="minecraft:pig",Modifiers={{Attribute="minecraft:max_health",Id="test:health",
        Amount=4,Operation="add_value"}}}},16
    end)
    example()
    printed("entity minecraft:max_health test:health 4 add_value")
    printed("Next offset 16")
  elseif name=="attributes" or name=="effects" then
    native("attributeIndex",function(o,n)
      assert(o==0 and n==16)
      return {{Id=7,UUID="entity",Type="minecraft:pig",Attributes={["minecraft:max_health"]={Base=20,Value=24}}}},16
    end)
    native("effectIndex",function(o,n)
      assert(o==0 and n==16)
      return {{Id=7,UUID="entity",Type="minecraft:pig",Effects={{id="minecraft:speed",name="Speed",level=2,ticks=40,
        seconds=2,color=255,visible=true,infinite=false,ambient=false,beneficial=true,category="beneficial"}}}},16
    end)
    example()
    printed(name=="attributes" and "entity 20 24" or "7 minecraft:speed 2")
  elseif name=="respawn" or name=="steps" then
    local changed=false
    native("respawnPoint",function()
      return {Dimension="minecraft:overworld",X=changed and 4 or 1,Y=64,Z=2,Yaw=90,Pitch=0}
    end)
    native("tickState",function() return {TickRate=20,Frozen=changed,RunsNormally=true,StepsRemaining=changed and 1 or 0} end)
    example()
    tick(12)
    changed=true
    tick(12)
    printed(name=="respawn" and "minecraft:overworld" or "false 0")
    printed(name=="respawn" and "World spawn changed" or "20 true true")
  elseif name=="damage" then
    native("lastDamageSource",function(id,age)
      assert(id==17 and age==40)
      return {Source="Client",EntityId=17,DamageType="minecraft:arrow",CauseId=3,DirectId=2}
    end)
    example()
    printed("minecraft:arrow 3 2")
  elseif name=="hurt" or name=="pickup" or name=="changesBatch" then
    local hooks={}
    native("hookPacket",function(id,dir,class) assert(dir=="in") hooks[class]=id end)
    local data={entityId=17,sourceDirectId=2,sourceCauseId=3,sourceType="minecraft:arrow",
      itemId=23,playerId=17,amount=4,pos={X=1,Y=63,Z=2}}
    native("spyHookField",function(id,field) assert(id==42) return data[field] end)
    native("blockGet",function(x,y,z)
      assert(x==1 and y==63 and z==2)
      return {id="minecraft:stone",name="Stone",x=x,y=y,z=z}
    end)
    example()
    local class=({hurt="DamageEvent",pickup="TakeItemEntity",changesBatch="BlockUpdate"})[name]
    local hook=assert(hooks["Clientbound"..class.."Packet"])
    send("sync","packet",hook,42,false,class)
    assert(#logs==0)
    tick()
    printed(({hurt="Victim 17 Attacker 3 Direct 2",pickup="Collector 17 Picked up entity 23 4",
      changesBatch="Current client block minecraft:stone"})[name])
  elseif name=="frame" or name=="reload" then
    local enabled
    native(name=="frame" and "renderFrames" or "resourceReloads",function(v) enabled=v end)
    example()
    assert(enabled)
    send("renderframe",.01)
    send("renderframe",.02)
    send("resourcesreloaded",7)
    tick()
    printed(name=="frame" and "Frame time (ms) 10" or "Resources ready 7")
    assert(#logs==1)
  elseif name=="clipList" then
    example()
    tick(90)
    printed("Spin 2.5")
    assert(unloads==1)
  elseif name=="clip" then
    local listening,started
    native("modelAnimationListen",function(id,on) assert(assets[id]) listening=on end)
    native("modelPlay",function(id,clip,loop)
      assert(assets[id] and listening and clip=="Spin" and loop==false)
      started=id
    end)
    native("modelAnimationProgress",function(id)
      assert(id==started)
      return {Name="Spin",Time=2.5,Duration=2.5,Progress=1,Speed=1,Loop=false,Playing=false,Finished=true}
    end)
    example()
    tick(5)
    assert(started)
    send("modelanimationend",started,"Spin")
    tick()
    printed("Spin 2.5 1")
    assert(unloads==1 and not listening)
  elseif name=="focus" or name=="selection" then
    local focused,anchor,cursor
    native("uiFocus",function(id,on) focused=on and id or nil end)
    native("uiFocused",function(id) return focused==id end)
    native("uiSelection",function(id,a,b)
      if a then assert(id==focused) anchor,cursor=a,b return end
      return anchor,cursor,"Blue"
    end)
    example()
    if name=="selection" then printed("true 1 5 Blue") else
      assert(focused)
      tick(105)
      assert(not focused)
    end
  elseif name == "commands" then
    native("commandChildren", function(offset, limit, path)
      assert(offset == 0)
      if path == "" then
        assert(limit == 32)
        return {{Name="help",Kind="Literal",Children=1}},32
      end
      assert(limit == 16 and path == "help")
      return {{Name="command",Kind="Argument",ArgumentType="brigadier:string",Executable=true}}
    end)
    example()
    printed("Branch help 1")
    printed("command Argument brigadier:string true")
  elseif name == "suggest" then
    local cancelled = false
    native("commandRequest", function(command)
      assert(command == "/he")
      if variant=="busy" then return nil,"busy" end
      return nil,"pending",4
    end)
    native("commandPoll", function(ticket, cancel)
      assert(ticket==4)
      if cancel then cancelled=true return end
      if variant=="timeout" then return nil,"pending" end
      return {Count=1,Items={{Text="help"}}}
    end)
    example()
    tick(42)
    assert(cancelled==(variant=="timeout"))
    printed(variant=="" and "help" or variant)
  elseif name == "catalog" then
    native("registries",function(o,n) assert(o==0 and n==32) return {"minecraft:item"} end)
    native("registryEntries",function(o,n,k)
      assert(o==0 and n==8 and k=="minecraft:block")
      return {"air"}
    end)
    native("registryTagNames",function(o,n,k)
      assert(o==0 and n==16 and k=="minecraft:block")
      return {"minecraft:logs"}
    end)
    native("registryTagPage",function(o,n,k,tag)
      assert(o==0 and n==16 and k=="minecraft:block" and tag=="minecraft:logs")
      if variant=="gone" then return nil,"unknown_tag" end
      return {"oak_log","birch_log"},16
    end)
    example()
    printed("First registry minecraft:item")
    printed("First block air")
    printed(variant=="gone" and "unknown_tag" or "minecraft:logs oak_log, birch_log 16")
  elseif name == "changes" then
    local records = {
      chatDeletions={{AddedTick=67,Id="signature",Text="removed"}},
      advancementChanges={Added={"a"},Updated={"b"},Removed={}},
      recipeChanges={Added={},Updated={45},Removed={90},Truncated=true}
    }
    for key in pairs(records) do
      native(key,function(reset)
        if reset then return end
        local data=records[key]
        records[key]=nil
        return data
      end)
    end
    example()
    tick(24)
    assert(#logs==4)
    printed("Signed line deleted 67")
    printed("Recipes 0 1 1")
    printed("Rescan Recipes")
    printed("Advancements 1 1 0")
  elseif name=="sound" then
    native("playSoundOn",function(id,entity,volume,pitch,loop)
      assert(id=="entity.player.levelup" and entity==17 and volume==0.5 and pitch==1 and not loop)
      return 23
    end)
    example()
    send("localsoundend",24,"removed")
    send("localsoundend",23,"finished")
    send("localsoundend",23,"removed")
    tick()
    printed("Playback ended finished")
    assert(#logs==1)
  elseif name=="particles" then
    local count=0
    native("simpleParticle",function(id,x,y,z,dx,dy,dz,color,scale,block,target)
      assert(x==1 and math.abs(y-66.2)<0.001 and z==2)
      if id=="minecraft:flame" then assert(dy==0.05)
      elseif id=="block" then assert(block=="minecraft:oak_planks")
      else assert(id=="dust_color_transition" and color==0x00C8FF and target==0xFF8800 and scale==1.5) end
      count=count+1
      return count
    end)
    example()
    assert(count==3)
  elseif name=="profileRows" then
    native("scriptProfile",function()
      return {MemoryKiB=82,Enabled=variant=="timed",Callbacks=variant=="timed" and
        {{Callback="heartbeat",Resumes=4,MeanMs=0.25,MaxMs=1}} or {}}
    end)
    example()
    tick(8)
    printed(variant=="timed" and "Profiling true 82" or "Profiling false 82")
    if variant=="timed" then printed("heartbeat 4 0.25 1") else assert(#logs==1) end
  elseif name=="remember" then
    native("storageGet",function(key) assert(key=="ui.position.notes") return "{0,50,0,45}" end)
    example()
    assert(widget("Frame").Position[2]==50)
  elseif name=="rename" then
    local focused,anchor,cursor
    native("storageGet",function(key)
      assert(key=="ui.position.rename-panel")
      if variant=="saved" then return "{0,50,0,45}" end
    end)
    native("uiFocus",function(id,on) assert(on) focused=id end)
    native("uiSelection",function(id,a,b)
      if a then assert(id==focused) anchor,cursor=a,b return end
      return anchor or 1,cursor or 1,"Blue"
    end)
    example()
    assert(widget("Frame").Position[2]==(variant=="saved" and 50 or 20))
    assert(widget("TextBox").Tooltip=="Select the color word")
    assert(widget("TextBox").TabIndex==1 and widget("Select color").TabIndex==2)
    click("Select color")
    tick()
    assert(focused==widget("TextBox").id and anchor==1 and cursor==5)
    printed("1 5 Blue")
  else error("Missing workflow " .. name) end
end
