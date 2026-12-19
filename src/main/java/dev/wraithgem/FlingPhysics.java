package dev.wraithgem;

/**
 * Works out how fast to throw someone so they land about N blocks away.
 * Uses Minecraft's own movement: gravity 0.08, vertical drag 0.98, horizontal air drag 0.91, per tick.
 * Pure math (no server classes) so it can be tested on its own.
 */
final class FlingPhysics {

    private static final double GRAVITY = 0.08;
    private static final double VERTICAL_DRAG = 0.98;
    private static final double HORIZONTAL_DRAG = 0.91;
    /** The most speed one axis of a velocity packet can carry. */
    static final double MAX_SPEED = 3.5;

    private FlingPhysics() { }

    /** Horizontal distance covered from launch until landing back at the launch height. */
    static double range(double horizontalSpeed, double verticalSpeed) {
        double x = 0;
        double y = 0;
        double vh = horizontalSpeed;
        double vy = verticalSpeed;
        for (int tick = 0; tick < 400; tick++) {
            x += vh;
            y += vy;
            vy = (vy - GRAVITY) * VERTICAL_DRAG;
            vh *= HORIZONTAL_DRAG;
            if (y <= 0 && vy < 0) {
                break;
            }
        }
        return x;
    }

    /** The horizontal launch speed that lands about {@code distance} blocks away. */
    static double speedFor(double distance, double verticalSpeed) {
        double lo = 0;
        double hi = MAX_SPEED;
        if (range(hi, verticalSpeed) <= distance) {
            return hi; // can't go that far, throw as hard as possible
        }
        for (int i = 0; i < 40; i++) {
            double mid = (lo + hi) / 2;
            if (range(mid, verticalSpeed) < distance) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return (lo + hi) / 2;
    }
}
