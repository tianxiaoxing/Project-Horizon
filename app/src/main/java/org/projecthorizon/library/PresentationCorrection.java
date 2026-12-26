package org.projecthorizon.library;

/** An opt-in presentation transform. Coordinates are Android pixel-edge coordinates. */
public enum PresentationCorrection {
    NORMAL(false, false), MIRROR_X(true, false), MIRROR_Y(false, true), ROTATE_180(true, true);
    public final boolean flipX;
    public final boolean flipY;
    PresentationCorrection(boolean x, boolean y) { flipX = x; flipY = y; }
    public static PresentationCorrection parse(String name) {
        for (PresentationCorrection c : values()) if (c.name().equals(name)) return c;
        return NORMAL;
    }
    public float guestX(float x, int width) { return reflect(x, width, flipX); }
    public float guestY(float y, int height) { return reflect(y, height, flipY); }
    private static float reflect(float value, int size, boolean flip) {
        if (!flip || size <= 0) return value;
        return Math.max(0f, Math.min(Math.nextDown((float) size), size - value));
    }
}
