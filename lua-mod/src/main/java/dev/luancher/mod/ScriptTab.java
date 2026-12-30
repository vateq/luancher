package dev.luancher.mod;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/** One open file in the script panel: the text editor ({@link CodeEditor}) or the block editor ({@link BlockEditor}). */
abstract class ScriptTab {
    String fileName;

    abstract void setBounds(int x, int y, int w, int h);

    abstract boolean modified();

    long executions() { return ScriptManager.runningCount(fileName); }

    LuaScript script() { return ScriptManager.last(fileName); }

    abstract void render(GuiGraphicsExtractor g, int mx, int my);

    abstract boolean keyPressed(KeyEvent e);

    abstract boolean charTyped(CharacterEvent e);

    abstract boolean mouseClicked(MouseButtonEvent e);

    abstract boolean mouseDragged(MouseButtonEvent e);

    abstract boolean mouseReleased(MouseButtonEvent e);

    abstract boolean mouseScrolled(double mx, double my, double sy);

    abstract boolean save();

    abstract void run();

    String profileReport() {
        LuaScript sc = script();
        if (sc == null) return "Run this script first (Shift+F5 to profile)";
        ScriptDiagnostics.print(sc);
        return "Lua memory and timings in F9";
    }

    /** The file's text as it is in the editor (block editor: the whole .blocks.lua file). */
    abstract String code();

    static boolean isBlockFile(String name) { return ScriptKinds.isBlocks(name); }

    static ScriptTab open(String rel) { return isBlockFile(rel) ? new BlockEditor(rel) : new CodeEditor(rel); }
}
