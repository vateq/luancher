package dev.luancher.mod;

import party.iroiro.luajava.lua51.Lua51;

import java.nio.file.Files;
import java.nio.file.Path;

/** Runs the actual Lua 5.1 prelude and UI against inert natives. No game, GUI window or user scripts. */
final class LuaUiChecks {
    static void run() throws Exception {
        Path resources = Path.of(System.getProperty("checks.resources"));
        try (Lua51 lua = new Lua51()) {
            lua.openLibraries();
            for (String part : new String[]{"prelude", "enums", "services", "ui"}) {
                lua.push(Files.readString(resources.resolve(part + ".lua")));
                lua.setGlobal(part + "Source");
            }
            lua.run("""
                local resources = {enums=enumsSource, services=servicesSource, ui=uiSource}
                local failure, done, controls
                local widgets, store = {}, {}
                local N = {
                  resource=function(k) return true, resources[k] end,
                  memoryLimitKb=function() return 65536 end, over=function() return false end,
                  debugVersion=function() return true, 0 end, debugLines=function() return true end,
                  mluaVersion=function() return true, "offline" end, inGame=function() return true, false end,
                  log=function(level, msg)
                    if level == "ERROR" then failure = msg end
                    if msg == "rows checked" then done = true end
                    if msg == "controls checked" then controls = true end
                    return true
                  end,
                  uiNew=function(cls)
                    local row = { cls = cls }
                    widgets[#widgets+1] = row
                    return true, #widgets
                  end,
                  storageSet=function(k,v) store[k]=v return true end,
                  storageGet=function(k) return true,store[k] end,
                  uiSelection=function(id,anchor,cursor)
                    local w=widgets[id]
                    if anchor then w.a, w.c=anchor,cursor end
                    return true,w.a or 1,w.c or 1,""
                  end,
                  uiParent=function() return true end,
                  uiSetUDim=function(id, key, a,b,c,d)
                    assert(type(a)=="number" and type(b)=="number" and type(c)=="number" and type(d)=="number")
                    widgets[id][key] = {a,b,c,d}
                    return true
                  end,
                  uiSetOptions=function(id, text, count)
                    widgets[id].labels = text
                    widgets[id].count = count
                    return true
                  end,
                  uiSet=function(id, key, value)
                    assert(value ~= nil and type(value) ~= "table", key)
                    if key == "Value" then
                      assert(type(value) == (widgets[id].cls == "Slider" and "number" or "boolean"), "typed Value")
                    end
                    widgets[id][key] = value
                    return true
                  end,
                  uiAbsolute=function() return true, 0, 0, 100, 50, true end,
                  uiDestroy=function() return true end
                }
                local src = [[
                  local list = Services.InstanceService.Create("ScrollingFrame")
                  assert(list.CanvasHeight == 0)
                  list.CanvasHeight = 100000
                  local function range(count, from, to, margin)
                    local a,b = list:GetVisibleRows(10, count, margin)
                    assert(a == from and b == to, tostring(a) .. " - " .. tostring(b))
                  end
                  range(0, 1, 0)
                  range(10000, 1, 5)
                  range(10000, 1, 6, 1)
                  list.CanvasPosition = 99999
                  range(10000, 9996, 10000)
                  assert(not pcall(function() list:GetVisibleRows(0, 10) end))
                  assert(not pcall(function() list:GetVisibleRows(1, -1) end))
                  assert(not pcall(function() list:GetVisibleRows(1, 1, 0.5) end))
                  list:GetPropertyChangedSignal("CanvasPosition"):Once(function(y)
                    assert(y == 15)
                    range(10000, 2, 7)
                    range(10000, 1, 8, 1)
                    list:Destroy()
                    assert(list:IsDestroyed())
                    local button = Services.InstanceService.Create("TextButton")
                    local handles = {}
                    for i = 1, 2 do
                      handles[#handles+1] = button.Activated:Connect(function() end)
                      handles[#handles+1] = button:GetPropertyChangedSignal("Text"):Connect(function() end)
                    end
                    button:Destroy()
                    button:Destroy()
                    for _, handle in ipairs(handles) do
                      assert(not handle.Connected, "Destroy skipped a listener")
                    end
                    print("rows checked")
                  end)
                ]]
                local dispatch = assert(loadstring(preludeSource))(N, src, "rows.lua", false)
                dispatch("tick")
                dispatch("ui", 1, "scroll", 15)
                dispatch("tick")
                assert(not failure, failure)
                assert(done, "Missing CanvasPosition change")
                assert(not dispatch("busy"), "Destroyed UI kept Lua alive")
                assert(widgets[1].CanvasHeight == 100000)
                TestUiRows = widgets
                dispatch("eval", [[
                  local create = Services.InstanceService.Create
                  local parent = create("Frame")
                  local function invalid(o, k, v)
                    local old = o[k]
                    assert(not pcall(function() o[k] = v end), o.ClassName .. "." .. k)
                    assert(o[k] == old, "invalid mutation")
                  end
                  local classes = Services.InstanceService.GetClasses()
                  assert(#classes == 20)
                  for _, cls in ipairs(classes) do
                    local o = create(cls)
                    if o:IsA("Modifier") then o.Parent = parent end
                    local w = TestUiRows[o:IsA("Modifier") and 3 or #TestUiRows]
                    if o.Visible ~= nil then
                      o.Visible = false
                      assert(w.Visible == false and o.Visible == false, cls)
                      invalid(o, "Visible", 0)
                      invalid(o, "Visible", "")
                      invalid(o, "Visible", nil)
                      o.Visible = true
                    end
                    if o.TabIndex ~= nil then
                      o.TabIndex = -1
                      invalid(o, "TabIndex", 0.1)
                      o.TabIndex = 0
                      assert(w.TabIndex == 0)
                    end
                    if o.Position then
                      o.Tooltip = "Hint"
                      assert(w.Tooltip == "Hint")
                      o.Tooltip = nil
                      assert(w.Tooltip == "")
                      o.Position = UDim2.fromOffset(0,0)
                      assert(w.Position[2] == 0)
                      invalid(o, "Position", nil)
                      o.BackgroundColor = 0
                      o.BackgroundColor = Color3.fromRGB(0,0,0)
                      assert(w.BackgroundColor3 == 0)
                      invalid(o, "BackgroundColor", nil)
                    end
                    if o.Text ~= nil then
                      o.Text = 0
                      assert(w.Text == "0")
                      o.Text = false
                      assert(w.Text == "false")
                      o.Text = nil
                      assert(w.Text == "" and o.Text == "")
                      o.Text = ""
                      o.TextWrapped = false
                      assert(w.TextWrapped == false)
                    end
                    if o.AutoButtonColor ~= nil then
                      o.AutoButtonColor = false
                      assert(w.AutoButtonColor == false)
                    end
                    if cls == "LocalGui" or cls == "MinecraftGui" then
                      o.ShowOn = {Enum.ShowOn.MainMenu}
                      o.ShowOn = nil
                      assert(w.ShowOn == "game")
                      o.Enabled = false
                      assert(w.Enabled == false)
                    elseif cls == "WorldGui" then
                      o.Adornee = 0
                      assert(w.AdorneeEntity == 0)
                      invalid(o, "Adornee", {X=0/0,Y=1,Z=1})
                      o.Adornee = Vector3.new(0,0,0)
                      o.Adornee = nil
                      assert(w.AdorneeNone == 0)
                      o.StudsOffset = 0
                      o.StudsOffset = Vector3.new(1,2,3)
                      assert(w.StudsOffset == 2)
                    elseif cls == "Toggle" or cls == "Checkbox" then
                      o.Value = true
                      assert(w.Value == true)
                      o.Value = false
                      assert(w.Value == false and o.Value == false)
                      invalid(o, "Value", nil)
                      invalid(o, "Value", 0)
                      invalid(o, "Value", "")
                      local tween = Services.TweenService.Create(o, 0.1, {Value=true})
                      tween:Play()
                      assert(o.Value == false)
                      tween:Cancel()
                    elseif cls == "Slider" then
                      o.Value = 0
                      assert(w.Value == 0)
                      invalid(o, "Value", false)
                      invalid(o, "Value", nil)
                      invalid(o, "Value", 0/0)
                    elseif cls == "Dropdown" then
                      o.Options = {""}
                      assert(w.labels == "" and w.count == 1)
                      o.Options = nil
                      o.Selected = nil
                      assert(w.count == 0 and w.Selected == "")
                    elseif cls == "TextBox" then
                      o.ClearTextOnFocus = false
                      assert(w.ClearTextOnFocus == false)
                      o.Text = "abc"
                      o.CursorPosition = 3
                      assert(o.SelectionStart == 3)
                      o.SelectionStart = 1
                      assert(o.CursorPosition == 3 and o:GetProperties().SelectionStart == 1)
                      invalid(o, "CursorPosition", nil)
                      invalid(o, "SelectionStart", 0)
                      o:SelectText(2)
                      assert(o.CursorPosition == 2 and o.SelectionStart == 2)
                      o.PlaceholderText = nil
                      assert(w.PlaceholderText == "")
                    elseif cls == "ImageLabel" or cls == "ImageButton" then
                      o.Image = nil
                      assert(w.Image == "")
                    elseif cls == "ItemIcon" then
                      o.Item = nil
                      assert(w.Item == "")
                      o.Item = "stone"
                      assert(w.Item:find("stone"))
                    elseif cls == "ScrollingFrame" then
                      o.CanvasHeight = 0
                      assert(w.CanvasHeight == 0)
                    elseif cls == "ListLayout" then
                      o.Padding = 0
                      o.Padding = UDim.new(0,0)
                      assert(w.Padding == 0)
                    elseif cls == "Corner" then
                      o.CornerRadius = 0
                      o.CornerRadius = UDim.new(0,0)
                      assert(w.CornerRadius == 0)
                    elseif cls == "Stroke" then
                      o.Color = 0
                      o.Color = Color3.fromRGB(0,0,0)
                      invalid(o, "Color", nil)
                      assert(w.StrokeColor == 0)
                      o.Enabled = false
                      assert(w.StrokeThickness == 0)
                    elseif cls == "Gradient" then
                      o.StartColor = 0
                      invalid(o, "StartColor", false)
                      assert(w.GradientFrom == 0)
                      o.Enabled = false
                      assert(w.Gradient == false)
                    elseif cls == "Padding" then
                      o.PaddingTop = 0
                      o.PaddingTop = UDim.new(0,0)
                      assert(w.PaddingTop == 0)
                    end
                    o:Destroy()
                  end
                  parent:Destroy()
                  print("controls checked")
                ]])
                dispatch("tick")
                assert(not failure, failure)
                assert(controls and not dispatch("busy"), "UI control checks incomplete")
                dispatch("eval", [[
                  testWindow = Services.InstanceService.Create("Frame")
                  testWindow.RememberPosition = "tools"
                ]])
                dispatch("tick")
                dispatch("ui", #widgets, "moved", 0.1, 23, 0.2, 45)
                dispatch("tick")
                assert(store["ui.position.tools"] and not failure, failure)
                dispatch("eval", [[
                  testWindow:Destroy()
                  local copy = Services.InstanceService.Create("Frame")
                  copy.Name = "tools"
                  copy.RememberPosition = true
                  assert(copy.Position.X.Offset == 23 and copy.Position.Y.Scale == 0.2)
                  copy.RememberPosition = nil
                  assert(copy.RememberPosition == false)
                  copy:Destroy()
                ]])
                dispatch("tick")
                assert(not failure and not dispatch("busy"), failure)
                """);
        }
        System.out.println("Lua 5.1 UI checks passed");
    }
}
