-- Exercise the exact guide examples against deterministic native boundaries.
local function guideReads(name, variant, printed)
  local sent, samples, saved = 0, 0, {}
  native("screenOpen", function() return "ContainerScreen" end)
  local reads = 0
  native("signEditor", function()
    reads=reads+1
    if reads<4 or reads>=8 then return nil end
    return {X=5,Y=63,Z=9,Side="Front",MaxWidth=90,Lines={reads<6 and "Map" or "Atlas","","",""}}
  end)
  native("menuState", function(_, brief)
    assert(not brief)
    return {MenuId=7,StateId=45,Slots={{Count=9},{PlayerSlot=1,Count=3},{Empty=true}}}
  end)
  native("commandSuggestions", function(brief)
    assert(not brief)
    return {First=9,Selected=10,Items={{Text="wrong"},{Text="help",Tooltip="Guide"}}}
  end)
  native("actionContext", function() return 3, 5 end)
  native("containerInfo", function() return {id=7} end)
  native("stationInfo", function()
    if name == "lectern" then return {Type="Lectern",MenuId=7,Page=2,PageCount=4,Text="Map",Title="Atlas",Author="Sam"} end
  end)
  native("stationExtra", function() return {Type="Crafter",MenuId=7,Disabled={false},Grid={{Empty=true}}} end)
  native("lecternPage", function(menuId, page) assert(menuId==7 and page==3) sent=sent+1 return true end)
  native("recipeBook", function(start,limit)
    assert(limit==32 and (start==0 or start==32))
    if start==0 then return {{Id=1}},32 end
    return {{Id=2,Name="Stick"}}
  end)
  native("recipeDetails", function(id) assert(id==2) return {Station="crafting_table"} end)
  native("recipeGrid", function(id)
    if id==1 then return nil,"not_crafting" end
    assert(id==2)
    return {Id=2,Shaped=true,Width=1,Height=2,Slots={
      {Row=1,Column=1,Choices={"oak_planks","birch_planks"}},{Row=2,Column=1,Empty=true}}}
  end)
  native("equipmentIndex", function(offset,limit)
    assert(limit==32 and (offset==0 or offset==32))
    if offset==0 then return {},32 end
    local entry = {UUID="sheep",Equipment={head={Id="golden_helmet"}}}
    return {entry, table.deepclone(entry)}
  end)
  native("containerPlayerSlot", function(slot) assert(slot==1) return 37 end)
  native("bundleInfo", function(slot)
    assert(slot==37)
    return {Slot=37,MenuId=7,StateId=45,Selected=0,ComponentHash=100,Items={{Id="stone"}},SelectableCount=1}
  end)
  native("recipeBookState", function() return {Settings={CRAFTING={Open=true,Filtering=false}}} end)
  native("entityTarget", function()
    if variant=="entity" then return {entityId=82,uuid="uuid-a",type="minecraft:pig"} end
  end)
  native("blockTarget", function() return {x=-5,y=63,z=4,id="minecraft:stone"} end)
  local expected = {
    crafterSlot={7,1,false,false}, selectBundle={7,45,37,1,100,0}, recipeSettings={"CRAFTING",true,true,true,false},
    pickBlock={-5,63,4,"minecraft:stone",false}, pickEntity={82,"uuid-a",false},
  }
  for op,args in pairs(expected) do
    native(op, function(level,menu,...)
      assert(level==3 and menu==5 and select("#",...)==#args)
      for i,value in ipairs(args) do assert(select(i,...)==value,op.." arg "..i) end
      if variant:match("_changed$") then return false,variant end
      sent=sent+1
      return true
    end)
  end
  native("worldSaveId", function() return "world-1" end)
  native("serverInfo", function() return {address="",singleplayer=true,ping=17} end)
  native("storageGet", function(k)
    if k=="waypoints:single:minecraft:overworld" then return "{base={1,3,7}}" end
    return saved[k]
  end)
  native("storageSet", function(k,v) assert(k=="waypoints-local:world-1:minecraft:overworld") saved[k]=v end)
  example()
  tick(100)
  if variant:match("_changed$") then printed(variant) assert(sent==0) return end
  if name=="profile" then printed("Position") assert(#logs==5)
  elseif name=="screen" then printed("ContainerScreen 7 9")
  elseif name=="sign" then
    assert(#logs==4)
    printed("Front 90 Map")
    printed("Front 90 Atlas")
    assert(logs[1]=="Sign editor closed" and logs[4]==logs[1])
  elseif name=="popup" then printed("Suggestion help Guide")
  elseif name=="lectern" then printed("Atlas Sam 2 Map") printed("Page requested") assert(sent==1)
  elseif name=="grid" then printed("Stick 1 2 crafting_table") printed("1 1 oak_planks or birch_planks") printed("2 1 -")
  elseif name=="helmets" then printed("sheep golden_helmet") printed("Helmets 1")
  elseif name=="legacy" then
    printed("Shared points 1")
    if variant=="copy" then assert(next(saved)) printed("Copied base") else assert(not next(saved)) end
  else
    printed(assert(({crafter="Disable requested",bundle="stone Selection requested",filter="Filter requested",pick="Pick requested"})[name]))
    assert(sent==1)
  end
end
