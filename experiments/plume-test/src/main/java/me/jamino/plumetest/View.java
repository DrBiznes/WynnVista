package me.jamino.plumetest;

import org.joml.Vector3d;

/** Where an effect is timed from: a camera in the effect's own coordinates that looks at {@code target} and may move. */
record View(String name, Vector3d camera, Vector3d target, Vector3d velocity) {
    View(String name, Vector3d camera, Vector3d target) {
        this(name, camera, target, new Vector3d());
    }

    Vector3d cameraAt(double seconds) {
        return new Vector3d(velocity).mul(seconds).add(camera);
    }
}
