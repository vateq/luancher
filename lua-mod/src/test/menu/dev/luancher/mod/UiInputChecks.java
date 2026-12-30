package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Exercise the Lua UI event handlers against in-memory elements and a counting renderer. */
final class UiInputChecks {
    @SuppressWarnings("unchecked")
    static <T> T get(String name) throws Exception {
        var field = UiApi.class.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(null);
    }

    private static void size(String name, int size) throws Exception {
        var field = UiApi.class.getDeclaredField(name);
        field.setAccessible(true);
        field.setInt(null, size);
    }

    static void run(Path file) throws Exception {
        Files.writeString(file, """
            local new = Services.InstanceService.Create
            root = new("LocalGui")
            win = new("Frame")
            win.Parent, win.Draggable = root, true
            win.Size = UDim2.fromOffset(150,90)
            box = new("TextBox")
            box.Parent, box.Text, box.TabIndex = win, "a\uD83D\uDE00bc", 1
            box.Tooltip = "Hint"
            toggle = new("Toggle")
            toggle.Parent, toggle.TabIndex = win, 2
            toggle.Position = UDim2.fromOffset(0,20)
            skip = new("TextButton")
            skip.Parent, skip.TabIndex = win, -1
            skip.Position = UDim2.fromOffset(0,40)
            box:SelectText(3,2)
            local a,c,s = box:GetSelection()
            assert(a==3 and c==2 and s=="\uD83D\uDE00")
            box:CaptureFocus()
            assert(box:IsFocused() and not toggle:IsFocused())
            """);
        var sc = new LuaScript("ui.lua", file, false);
        check(sc.start(), "UI start");
        var mc = Minecraft.getInstance();
        mc.input = new com.mojang.blaze3d.platform.TextInputManager();
        try {
            sc.tick();
            check(sc.lastError() == null && UiApi.hasFocusedTextBox(), "field focus: " + sc.lastError());
            Map<Integer,UiApi.El> elements = get("ELEMENTS");
            var root = elements.values().stream().filter(e -> e.owner == sc && e.cls.equals("ScreenGui")).findFirst().orElseThrow();
            var win = root.children.getFirst();
            var input = win.children.getFirst();
            root.w = 320;
            root.h = 180;
            size("viewWidth", root.w);
            size("viewHeight", root.h);
            var g = new GuiGraphicsExtractor();
            double[] cursor = {10, 8};
            List<UiApi.El> drawn = get("DRAWN");
            drawn.clear();
            UiApi.drawChildren(g, mc.font, root, true);
            int labels = g.labels;
            UiApi.drawTooltip(g, mc.font, cursor);
            check(g.labels > labels && g.clips == 0, "missing tooltip or scissor leak");
            sc.lua.run("box.ZIndex=4 skip.Parent=nil");
            drawn.clear();
            UiApi.drawChildren(g, mc.font, root, true);
            check(drawn.size() == 3 && drawn.getLast() == input, "stale draw order after reparent");
            sc.lua.run("skip.Parent=win box.ZIndex=1 box.LayoutOrder=99");
            drawn.clear();
            UiApi.drawChildren(g, mc.font, root, true);
            check(drawn.size() == 4 && drawn.getLast() == input, "layout order");
            sc.lua.run("box.LayoutOrder=0");
            drawn.clear();
            UiApi.drawChildren(g, mc.font, root, true);
            check(drawn.get(1) == input, "stale order after update");
            check(UiApi.typed("Z") && input.text.equals("aZbc"), "selection replacement");
            LayoutChecks.tabAndToggle();
            sc.tick();
            sc.lua.run("assert(toggle:IsFocused() and toggle.Value and box.Text=='aZbc' and box.CursorPosition==3)");
            check(mc.textInputManager().owner == null && !UiApi.typed("X"), "button took text input");
            sc.lua.run("box.ClearTextOnFocus=true");
            LayoutChecks.previousControl();
            check(input.text.isEmpty() && UiApi.hasFocusedTextBox(), "shift tab or clear on focus");
            UiApi.typed("abcdef");
            UiApi.mouseDown(9, 8, 1);
            UiApi.mouseDrag(19, 8);
            UiApi.mouseUp(19, 8, 1);
            check(input.edit.selection(input.text).equals("bc"), "dragged selection");
            UiApi.mouseDown(10, 80, 1);
            UiApi.mouseDrag(1000, -100);
            UiApi.mouseUp(1000, -100, 1);
            check(win.pxo == 170 && win.pyo == 0, "clamped drag before redraw");
            sc.tick();
            sc.lua.run("assert(win.Position.X.Offset==170 and not box:IsFocused()) box:CaptureFocus() win.Visible=false");
            check(!UiApi.hasFocus() && mc.textInputManager().owner == null, "hidden parent still focused");
            sc.lua.run("win.Visible=true box:CaptureFocus() skip:Destroy()");
            size("viewWidth", 70);
            size("viewHeight", 60);
            drawn.clear();
            UiApi.drawChildren(g, mc.font, root, true);
            check(win.x == 0 && win.y == 0 && drawn.size() == 3, "oversized window or stale child");
            UiApi.drawTooltip(g, mc.font, cursor);
            check(g.clips == 0, "clipped field after resize");
        } finally { sc.kill(null); }
        check(!UiApi.hasFocus() && mc.textInputManager().owner == null && !UiApi.owns(sc), "input leak");
        System.out.println("UI input checks passed: focus, Tab, selection, tooltips, drag and Clear");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
