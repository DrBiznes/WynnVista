package me.jamino.plumetest;

import com.mojang.blaze3d.pipeline.RenderTarget;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector4f;

/** What an effect needs of a frame. The camera is in the effect's own coordinates. */
record Frame(RenderTarget world, Matrix4f viewProjection, float projectionScaleY, Vector3d camera, double seconds, Vector4f fogColor) {}
