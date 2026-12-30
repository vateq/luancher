package dev.luancher.mod;

/** Geometry in GUI units. A constrained panel never changes the scale of the script HUD. */
final class ScreenLayout {
    enum Panel {
        EDITOR(560, 240), CONSOLE(420, 160), SETTINGS(290, 402);
        final int width, height;

        Panel(int width, int height) {
            this.width = width;
            this.height = height;
        }

        View fit(int guiWidth, int guiHeight, float requested) {
            int w = Math.max(1, guiWidth), h = Math.max(1, guiHeight);
            float scale = Math.min(requested, Math.min((float) w / width, (float) h / height));
            return new View(scale, Math.max(width, (int) (w / scale)), Math.max(height, (int) (h / scale)));
        }
    }

    record View(float scale, int width, int height) {}
    record Tabs(int first, int count, int width) {}

    static Tabs tabs(int available, int total, int active) {
        if (total == 0) return new Tabs(0, 0, 0);
        int count = Math.min(total, Math.max(1, (available + 2) / 62));
        int first = Math.clamp(active - count / 2, 0, total - count);
        return new Tabs(first, count, Math.min(130, (available + 2) / count - 2));
    }

    record Dropdown(int x, int y, int width, int row, int count) {
        int height() { return row * count; }

        int reveal(int first, int index, int total) {
            if (count == 0) return 0;
            return scroll(Math.clamp(first, index - count + 1, index), 0, total, count);
        }
    }

    static Dropdown dropdown(int vw, int vh, int x, int y, int w, int h, int total) {
        vw = Math.max(1, vw);
        vh = Math.max(1, vh);
        w = Math.clamp(w, 1, vw);
        int row = Math.min(vh, Math.max(14, h - 2));
        int bottom = Math.clamp((long) y + h + 1, 0, vh);
        int above = Math.clamp((long) y - 1, 0, vh);
        int below = vh - bottom;
        boolean up = above > below && below / row < total;
        int count = Math.min(total, Math.max(1, (up ? above : below) / row));
        int top = Math.clamp(up ? above - count * row : bottom, 0, vh - count * row);
        return new Dropdown(Math.clamp(x, 0, vw - w), top, w, row, count);
    }

    static int clampWindow(int pos, int size, int viewport) {
        return Math.clamp(pos, 0, Math.max(0, viewport - Math.max(0, size)));
    }

    static int cycle(int active, int delta, int total) {
        return total == 0 ? -1 : Math.floorMod(active + delta, total);
    }

    static int scroll(int current, int delta, int total, int visible) {
        return Math.clamp((long) current + delta, 0, Math.max(0, total - visible));
    }
}
