-- Record UI properties and drive the public dispatcher, without constructing a game window.
local widgets, created, destroyed = {}, 0, 0
native("uiNew", function(cls)
  created = created + 1
  widgets[created] = { class = cls, id = created }
  return created
end)
native("uiParent", function(id, parent) widgets[id].parent = parent end)
native("uiSet", function(id, key, value) widgets[id][key] = value end)
native("uiSetOptions", function(id, s) widgets[id].options = s end)
native("uiSetUDim", function(id, field, xs, xo, ys, yo) widgets[id][field] = {xs,xo,ys,yo} end)
native("uiDestroy", function(id)
  assert(widgets[id])
  widgets[id] = nil
  destroyed = destroyed + 1
end)
local function widget(label)
  for _, w in pairs(widgets) do
    if w.Text == label or w.class == label then return w end
  end
  error("Missing widget: "..label)
end
local function click(label) send("ui", widget(label).id, "click", 1) end
local function selectOption(label, name) send("ui", widget(label).id, "select", name, 1) end
local function hasText(text)
  for _, w in pairs(widgets) do
    if type(w.Text) == "string" and w.Text:find(text,1,true) then return true end
  end
end

local function example()
  boot(TEST_CODE, VARIANT == "mpy" and "sample.mpy" or "sample.lua")
end
