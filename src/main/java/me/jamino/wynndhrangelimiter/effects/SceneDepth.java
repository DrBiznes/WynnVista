package me.jamino.wynndhrangelimiter.effects;

import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL30C;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;

/**
 * The vanilla depth the world effects read, and what is needed to see them through glass.
 *
 * <p>The depth is the game's own depth buffer, except in a frame where the game clears it before the effects
 * run: the end of the main pass, {@code executeAlwaysOnTop}, clears the depth so that gizmos marked "always on top"
 * are drawn over everything, and any mod may submit such a gizmo, as is seen for the outline of a targeted
 * resource node. With the depth cleared the effects would find no terrain in front of them and be drawn over
 * the whole view, so the depth is copied just before that clear and the copy is read for the rest of the frame.
 *
 * <p>Translucent blocks write depth like any other, so an effect seen through a window stopped at the glass
 * and was not drawn. The depth is therefore also copied just before and just after the game draws its
 * translucent blocks; where the two differ and nothing was drawn nearer since, the pixel is a translucent
 * block, and the effects are marched on to what is behind it (see {@code see_through.fsh}).
 *
 * <p>The state touched here is read back from the driver and put back exactly, leaving the game's cache of it
 * valid.
 *
 * <p>Minecraft draws with a reversed depth (the far plane at 0, cleared to 0) and, where the driver can,
 * stores NDC z directly; {@link #convention} keeps how this frame's depth is to be read.
 */
public final class SceneDepth {
    private static final Logger LOGGER = LoggerFactory.getLogger("wynnvista-effects");

    private static final Copy CLEARED = new Copy();
    private static final Copy BEFORE_TRANSLUCENT = new Copy();
    private static final Copy AFTER_TRANSLUCENT = new Copy();
    private static int readFramebuffer;
    private static boolean failed;
    private static boolean translucentFailed;
    private static boolean reversed = true;
    private static boolean zeroToOne;

    private SceneDepth() {}

    /** Notes how the depth of the world drawn with this projection is stored. */
    static void convention(Matrix4fc projection) {
        reversed = ndcZ(projection, 1) > ndcZ(projection, 100);
        zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
    }

    private static float ndcZ(Matrix4fc projection, float distance) {
        Vector4f clip = projection.transform(new Vector4f(0, 0, -distance, 1));
        return clip.z / clip.w;
    }

    /** The vanilla depth at the far plane, which is also its clear value: 0 for Minecraft's reversed depth. */
    public static float farDepth() {
        return reversed ? 0 : 1;
    }

    /** Whether the vanilla depth is NDC z directly, rather than {@code (z + 1) / 2}. */
    static boolean zeroToOne() {
        return zeroToOne;
    }

    /** Called before the world is rendered. */
    static void beginFrame() {
        CLEARED.kept = false;
        BEFORE_TRANSLUCENT.kept = false;
        AFTER_TRANSLUCENT.kept = false;
    }

    /** The texture holding this frame's vanilla depth, given the game's own depth texture. */
    static int texture(int gameDepth) {
        return CLEARED.kept ? CLEARED.texture : gameDepth;
    }

    /**
     * The depth from just before and just after the game drew its translucent blocks this frame, or null when
     * either was not kept: no effect was in view last frame, or the game drew them elsewhere.
     */
    static int[] translucentPair() {
        return BEFORE_TRANSLUCENT.kept && AFTER_TRANSLUCENT.kept
                ? new int[] {BEFORE_TRANSLUCENT.texture, AFTER_TRANSLUCENT.texture} : null;
    }

    /** Called just before the game clears {@code gameDepth}, its depth texture, while the world image is not yet complete. */
    public static void keep(int gameDepth) {
        if (failed || !WorldEffects.active() || gameDepth <= 0) return;
        try {
            CLEARED.kept = copy(gameDepth, CLEARED);
        } catch (RuntimeException e) {
            failed = true;
            LOGGER.error("The world's depth could not be kept; world effects will be drawn over the view while "
                    + "something is drawn on top of the world", e);
        }
    }

    /** Called just before the game draws its translucent blocks into {@code gameDepth}. */
    public static void keepBeforeTranslucent(int gameDepth) {
        keepTranslucent(gameDepth, BEFORE_TRANSLUCENT);
    }

    /** Called just after the game has drawn its translucent blocks into {@code gameDepth}. */
    public static void keepAfterTranslucent(int gameDepth) {
        keepTranslucent(gameDepth, AFTER_TRANSLUCENT);
    }

    private static void keepTranslucent(int gameDepth, Copy target) {
        if (translucentFailed || !WorldEffects.active() || gameDepth <= 0) return;
        try {
            target.kept = copy(gameDepth, target);
        } catch (RuntimeException e) {
            translucentFailed = true;
            BEFORE_TRANSLUCENT.kept = false;
            AFTER_TRANSLUCENT.kept = false;
            LOGGER.error("The world's depth around translucent blocks could not be kept; world effects will "
                    + "not be seen through glass", e);
        }
    }

    /** A depth texture in the game's own format, kept from frame to frame. */
    private static final class Copy {
        int framebuffer;
        int texture;
        int width;
        int height;
        int format;
        boolean kept;
    }

    private static boolean copy(int gameDepth, Copy target) {
        int draw = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
        int read = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
        int boundTexture = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        int unpackBuffer = GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING);
        boolean scissor = GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST);
        boolean depthMask = GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK);
        try {
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, gameDepth);
            int gameWidth = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_WIDTH);
            int gameHeight = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_HEIGHT);
            int gameFormat = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_INTERNAL_FORMAT);
            if (gameWidth <= 0 || gameHeight <= 0 || pixelFormat(gameFormat) == 0) return false;
            if (readFramebuffer == 0) readFramebuffer = GL30C.glGenFramebuffers();
            if (target.framebuffer == 0) {
                target.framebuffer = GL30C.glGenFramebuffers();
                target.texture = GL11C.glGenTextures();
            }
            GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, target.framebuffer);
            if (gameWidth != target.width || gameHeight != target.height || gameFormat != target.format) {
                // The game's own format, so that a depth blit between the two is allowed.
                target.width = 0;
                GL21C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
                GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, target.texture);
                GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
                GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
                GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
                GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, gameFormat, gameWidth, gameHeight, 0,
                        pixelFormat(gameFormat), pixelType(gameFormat), (ByteBuffer) null);
                GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT,
                        GL11C.GL_TEXTURE_2D, target.texture, 0);
                GL11C.glDrawBuffer(GL11C.GL_NONE);
                if (GL30C.glCheckFramebufferStatus(GL30C.GL_DRAW_FRAMEBUFFER) != GL30C.GL_FRAMEBUFFER_COMPLETE) {
                    throw new IllegalStateException("Scene depth copy buffer is incomplete");
                }
                target.width = gameWidth;
                target.height = gameHeight;
                target.format = gameFormat;
            }
            // Attached anew every time: the game recreates its depth texture when the view is resized.
            GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, readFramebuffer);
            GL30C.glFramebufferTexture2D(GL30C.GL_READ_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT,
                    GL11C.GL_TEXTURE_2D, gameDepth, 0);
            GL11C.glReadBuffer(GL11C.GL_NONE);
            if (GL30C.glCheckFramebufferStatus(GL30C.GL_READ_FRAMEBUFFER) != GL30C.GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("Scene depth read buffer is incomplete");
            }
            GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
            GL11C.glDepthMask(true);
            GL30C.glBlitFramebuffer(0, 0, target.width, target.height, 0, 0, target.width, target.height,
                    GL11C.GL_DEPTH_BUFFER_BIT, GL11C.GL_NEAREST);
            return true;
        } finally {
            GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, read);
            GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, draw);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, boundTexture);
            GL21C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
            GL11C.glDepthMask(depthMask);
            if (scissor) GL11C.glEnable(GL11C.GL_SCISSOR_TEST);
            else GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        }
    }

    /** The pixel format to allocate a depth texture of this internal format with; 0 for anything else. */
    private static int pixelFormat(int internalFormat) {
        return switch (internalFormat) {
            case GL11C.GL_DEPTH_COMPONENT, GL14C.GL_DEPTH_COMPONENT16, GL14C.GL_DEPTH_COMPONENT24,
                 GL14C.GL_DEPTH_COMPONENT32, GL30C.GL_DEPTH_COMPONENT32F -> GL11C.GL_DEPTH_COMPONENT;
            case GL30C.GL_DEPTH24_STENCIL8, GL30C.GL_DEPTH32F_STENCIL8 -> GL30C.GL_DEPTH_STENCIL;
            default -> 0;
        };
    }

    private static int pixelType(int internalFormat) {
        return switch (internalFormat) {
            case GL30C.GL_DEPTH24_STENCIL8 -> GL30C.GL_UNSIGNED_INT_24_8;
            case GL30C.GL_DEPTH32F_STENCIL8 -> GL30C.GL_FLOAT_32_UNSIGNED_INT_24_8_REV;
            default -> GL11C.GL_FLOAT;
        };
    }
}
