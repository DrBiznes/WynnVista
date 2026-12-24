package me.jamino.plumetest;

import java.util.List;

/** An effect that can be drawn in several ways, to compare them. */
interface TestEffect {
    String name();

    /** The ways of drawing it, today's first. */
    List<String> methods();

    List<View> views();

    /** The flight that is filmed: 8 seconds of it. */
    default View flight() {
        return views().stream().filter(view -> view.velocity().lengthSquared() > 0).findFirst().orElse(views().getFirst());
    }

    /** Height of the player in the world less the camera's in the effect's coordinates: what puts the ground where the effect has it. */
    double lift();

    /** Forgets what earlier frames have left, as after a jump of the camera. */
    void reset();

    /**
     * @param repeats how many times to do all of the GPU work, to make a small cost measurable; more than one
     *                draws the effect too thickly
     * @param timer   told where the GPU work begins and ends
     */
    void draw(int method, Frame frame, int repeats, GpuTimer timer);

    /** How the last frame was drawn, for the results. */
    String detail();
}
