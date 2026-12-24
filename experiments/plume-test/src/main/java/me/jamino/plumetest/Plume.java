package me.jamino.plumetest;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Shape of the plume and the level-of-detail rules of WynnVista 2.3.0, all relative to the vent. */
final class Plume {
    static final float HEIGHT = 520;
    static final float VENT_RADIUS = 14;
    static final float TOP_RADIUS = 170;
    static final float DRIFT_X = 150;
    static final float DRIFT_Z = 70;
    static final double RISE_SPEED = 4.8;
    static final double SCROLL_PERIOD = 1280;
    static final int STEPS = 64;

    /** Where a saved picture's plane stands: about the middle of the smoke. */
    static final Vector3d MIDDLE = new Vector3d(DRIFT_X * 0.36, HEIGHT * 0.6, DRIFT_Z * 0.36);

    private static final int RINGS = 16;
    private static final int RING_POINTS = 12;
    private static final float NEAR = 0.05f;

    private Plume() {}

    /** Pixels of a view, the upper bounds exclusive. */
    record Rect(int x0, int y0, int x1, int y1) {
        int width() { return x1 - x0; }
        int height() { return y1 - y0; }
        long area() { return (long) width() * height(); }

        /** The same part of a view that is {@code scale} times smaller, with room for the upsampling. */
        Rect shrink(int scale, int targetWidth, int targetHeight) {
            return new Rect(Math.max(0, x0 / scale - 2), Math.max(0, y0 / scale - 2),
                    Math.min(targetWidth, (x1 + scale - 1) / scale + 2), Math.min(targetHeight, (y1 + scale - 1) / scale + 2));
        }
    }

    static int steps(float coveredPixels) {
        return Math.max(20, Math.min(STEPS, Math.round(coveredPixels / 3)));
    }

    static int octaves(double distance, float projectionScaleY, int viewHeight) {
        double blocksPerPixel = distance * 2 / (projectionScaleY * viewHeight);
        return blocksPerPixel > 8 ? 2 : blocksPerPixel > 3 ? 3 : 4;
    }

    static float scroll(double seconds) {
        return (float) ((seconds * RISE_SPEED) % SCROLL_PERIOD);
    }

    /** The part of the view the plume's box can touch, or null when it is out of view. */
    static Rect project(Matrix4fc viewProjection, Vector3d camera, int width, int height) {
        Vector3d low = new Vector3d(-TOP_RADIUS, 0, -TOP_RADIUS).sub(camera);
        return project(viewProjection, low, new Vector3d(DRIFT_X + 2 * TOP_RADIUS, HEIGHT, DRIFT_Z + 2 * TOP_RADIUS).add(low), width, height);
    }

    /** The part of the view a camera-relative box can touch, or null when it is out of view. */
    static Rect project(Matrix4fc viewProjection, Vector3d low, Vector3d high, int width, int height) {
        Vector4f[] corners = new Vector4f[8];
        for (int corner = 0; corner < 8; corner++) {
            corners[corner] = new Vector4f((float) ((corner & 1) == 0 ? low.x : high.x), (float) ((corner & 2) == 0 ? low.y : high.y),
                    (float) ((corner & 4) == 0 ? low.z : high.z), 1).mul(viewProjection);
        }
        float[] bounds = {Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (int corner = 0; corner < 8; corner++) {
            Vector4f from = corners[corner];
            if (from.w > NEAR) include(bounds, from.x / from.w, from.y / from.w);
            for (int axis = 1; axis < 8; axis <<= 1) {
                if ((corner & axis) != 0) continue;
                Vector4f to = corners[corner | axis];
                if (from.w > NEAR == to.w > NEAR) continue;
                float t = (NEAR - from.w) / (to.w - from.w);
                include(bounds, (from.x + (to.x - from.x) * t) / NEAR, (from.y + (to.y - from.y) * t) / NEAR);
            }
        }
        if (bounds[0] > 1 || bounds[1] > 1 || bounds[2] < -1 || bounds[3] < -1) return null;
        Rect rect = new Rect(Math.max(0, (int) Math.floor(unit(bounds[0]) * width) - 1),
                Math.max(0, (int) Math.floor(unit(bounds[1]) * height) - 1),
                Math.min(width, (int) Math.ceil(unit(bounds[2]) * width) + 1),
                Math.min(height, (int) Math.ceil(unit(bounds[3]) * height) + 1));
        return rect.width() <= 0 || rect.height() <= 0 ? null : rect;
    }

    /** Blocks from the camera to the surface of the column, 0 or less inside it. */
    static double clearance(Vector3d camera) {
        double nearest = Double.MAX_VALUE;
        for (int ring = 0; ring <= RINGS; ring++) {
            double u = (double) ring / RINGS;
            double across = Math.hypot(camera.x - DRIFT_X * u * u, camera.z - DRIFT_Z * u * u) - radius(u);
            double above = camera.y - HEIGHT * u;
            nearest = Math.min(nearest, across <= 0 && Math.abs(above) <= HEIGHT / (2.0 * RINGS) ? 0
                    : Math.hypot(Math.max(across, 0), above));
        }
        return nearest;
    }

    /**
     * Projection and rotation that frame the whole column as closely as they can from a point outside it.
     * Only x, y and w of the result are used.
     */
    static Matrix4f frame(Vector3d camera) {
        Vector3f towards = new Vector3f((float) (MIDDLE.x - camera.x), (float) (MIDDLE.y - camera.y), (float) (MIDDLE.z - camera.z));
        Vector3f up = Math.abs(towards.y) > 0.99f * towards.length() ? new Vector3f(1, 0, 0) : new Vector3f(0, 1, 0);
        Matrix4f view = new Matrix4f().lookAt(new Vector3f(), towards, up);
        float[] bounds = {Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        Vector3f point = new Vector3f();
        for (int ring = 0; ring <= RINGS; ring++) {
            double u = (double) ring / RINGS;
            for (int i = 0; i < RING_POINTS; i++) {
                double angle = Math.PI * 2 * i / RING_POINTS;
                double reach = radius(u) / Math.cos(Math.PI / RING_POINTS);
                view.transformPosition(point.set((float) (DRIFT_X * u * u + Math.cos(angle) * reach - camera.x),
                        (float) (HEIGHT * u - camera.y), (float) (DRIFT_Z * u * u + Math.sin(angle) * reach - camera.z)));
                float depth = Math.max(-point.z, 1);
                include(bounds, point.x / depth, point.y / depth);
            }
        }
        float margin = 0.01f * Math.max(bounds[2] - bounds[0], bounds[3] - bounds[1]);
        for (int i = 0; i < 4; i++) bounds[i] = Math.max(-4, Math.min(4, bounds[i] + (i < 2 ? -margin : margin)));
        return new Matrix4f().frustum(bounds[0], bounds[2], bounds[1], bounds[3], 1, 10_000).mul(view);
    }

    private static double radius(double u) {
        return VENT_RADIUS + (TOP_RADIUS - VENT_RADIUS) * Math.pow(u, 0.85);
    }

    private static void include(float[] bounds, float x, float y) {
        bounds[0] = Math.min(bounds[0], x);
        bounds[1] = Math.min(bounds[1], y);
        bounds[2] = Math.max(bounds[2], x);
        bounds[3] = Math.max(bounds[3], y);
    }

    private static float unit(float ndc) {
        return Math.max(0, Math.min(1, ndc * 0.5f + 0.5f));
    }
}
