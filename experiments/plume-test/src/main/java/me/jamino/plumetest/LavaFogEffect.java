package me.jamino.plumetest;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.renderpearl.api.commands.RenderPass;
import org.joml.Vector3d;

import java.util.List;

/** The lava fog over the Roots of Corruption: marched, or by formula with its detail from a texture made once. */
final class LavaFogEffect extends BoxEffect {
    private static final Vector3d CENTER = new Vector3d(254, 67, -1300);
    private static final double RADIUS_X = 300;
    private static final double RADIUS_Z = 250;
    private static final double THICKNESS = 130;
    private static final double PERIOD = 640;

    private final Shader today = Shader.of("today/nether_fog", "uSceneDepth", "uNoise");
    private final Shader formula = Shader.of("lava_fog", "uSceneDepth", "uDetail");
    private final Gpu.Image detail = Noise.detailImage();

    LavaFogEffect() {
        super(new Vector3d(-RADIUS_X, 0, -RADIUS_Z).add(CENTER), new Vector3d(RADIUS_X, THICKNESS, RADIUS_Z).add(CENTER));
    }

    @Override public String name() { return "lava-fog"; }
    @Override public List<String> methods() { return List.of("today", "height formula, half", "height formula, quarter"); }
    /** The ground there is at about y 85, and at about y 68 in the test world. */
    @Override public double lift() { return -17; }

    @Override
    public List<View> views() {
        return List.of(new View("from the rim", new Vector3d(254, 190, -1640), new Vector3d(254, 95, -1300)),
                new View("from above, flying over", new Vector3d(160, 215, -1420), new Vector3d(300, 80, -1260), new Vector3d(20, 0, 10)),
                new View("inside", new Vector3d(230, 100, -1330), new Vector3d(342, 108, -1292)));
    }

    @Override protected Shader shader(int method) { return method == 0 ? today : formula; }
    @Override protected int scale(int method) { return method == 2 ? 4 : 2; }

    @Override
    protected void uniforms(Std140Builder data, int method, Frame frame) {
        Vector3d origin = new Vector3d(CENTER).sub(frame.camera());
        data.putVec3((float) origin.x, (float) origin.y, (float) origin.z)
                .putVec2((float) RADIUS_X, (float) RADIUS_Z).putVec2(140, 90).putFloat((float) THICKNESS)
                .putVec3(342 - 254, -1292 + 1300, 75).putFloat((float) (frame.seconds() * 1.2 / PERIOD % 1))
                .putVec3(Light.RED, Light.GREEN, Light.BLUE).putVec3(Light.SKY_RED, Light.SKY_GREEN, Light.SKY_BLUE)
                .putFloat(0.65f + 0.35f * Light.GLOW);
    }

    @Override
    protected void bind(RenderPass pass, int method) {
        if (method == 0) bindNoise(pass);
        else pass.setUniform("uDetail", detail.view(), Gpu.repeating());
    }
}
