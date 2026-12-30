package dev.luancher.mod;

/**
 * The fall distance the server counts, followed from the position packets we send. A landing hurts from
 * 4 blocks (3 are safe, the rest is rounded down). Two things clear the count: a packet that says "on ground"
 * (whatever was counted before it hurts) and any step up, even a tiny one (never hurts).
 */
final class NoFall {
    private static final double SAFE = 2.9, HURTS = 3.99;
    private double x, y = Double.NaN, z, fallen;

    double x() { return x; }
    double y() { return y; }
    double z() { return z; }

    void reset() {
        y = Double.NaN;
        fallen = 0;
    }

    /** The next position is where the server put the player, not a step. */
    void teleported() { reset(); }

    /** A position that was sent without a check. */
    void moved(double nx, double ny, double nz) {
        fallen = ny > y ? 0 : fallen + drop(ny);
        x = nx;
        y = ny;
        z = nz;
    }

    private double drop(double ny) { return ny < y ? y - ny : 0; }

    /** True when landing at height ny would hurt: send a tiny step up from the last position first. */
    boolean needsStepUp(double ny) { return !Double.isNaN(y) && fallen > 0 && fallen + drop(ny) >= HURTS; }

    /** Bound the first descent after a skipped position, with a margin for float rounding. */
    double limitDrop(double ny) { return drop(ny) >= HURTS ? y - (HURTS - .01) : ny; }

    /** Preview only. A Lua hook can still cancel this move or change its coordinates. */
    boolean shouldLand(double ny) {
        double step = drop(ny);
        return step > 0 && fallen + 2 * step + 0.1 >= SAFE;
    }

    /**
     * Follows one move packet. True when it must say "on ground": the next step down (a bit longer than this
     * one) would no longer be safe. Waiting until the limit is passed is too late in a fast fall.
     */
    boolean sent(double nx, double ny, double nz, boolean onGround, boolean active) {
        boolean say = active && !onGround && shouldLand(ny);
        moved(nx, ny, nz);
        if (onGround || say) fallen = 0;
        return say;
    }
}
