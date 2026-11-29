package dev.luancher.mod;

/** Mouse buttons 1-8 (1 left, 2 middle, 3 right, 4 and 5 the side buttons), as the user presses them. */
public final class MouseButtons {
    private MouseButtons() {}

    private static final boolean[] DOWN = new boolean[16];

    public static void set(int button, boolean down) {
        if (button >= 0 && button < DOWN.length) DOWN[button] = down;
    }

    /** n = 1 left, 2 right, 3 middle, 4, 5... (the Luancher numbering, as in mouse1 / mouse2 / mouse3). */
    static boolean isDown(int n) {
        int b = switch (n) { case 1 -> 1; case 2 -> 3; case 3 -> 2; default -> n; };
        return b >= 0 && b < DOWN.length && DOWN[b];
    }
}
