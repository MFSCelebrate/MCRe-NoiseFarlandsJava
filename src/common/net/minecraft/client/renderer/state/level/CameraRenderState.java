package net.minecraft.client.renderer.state.level;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

@OnlyIn(Dist.CLIENT)
public class CameraRenderState {
    public BlockPos blockPos = BlockPos.ZERO;
    public Vec3 pos = new Vec3(0.0, 0.0, 0.0);
    // 🔧 MCRe 帧架构：摄像机位置的帧表示——实体渲染/gizmo 的相对定位走帧相对（2^53 处不再被 ULP 吞）。
    //    非帧摄像机锚点为 0、局部 = pos 投影 → 帧相对公式退化为原版相减。
    public long frameAnchorX;
    public long frameAnchorY;
    public long frameAnchorZ;
    public double frameLocalX;
    public double frameLocalY;
    public double frameLocalZ;
    public float xRot;
    public float yRot;
    public boolean initialized;
    public boolean isPanoramicMode;
    public boolean isFrustumCaptured;
    public boolean smartCull;
    public Quaternionf orientation = new Quaternionf();
    public Frustum cullFrustum = new Frustum(new Matrix4f(), new Matrix4f());
    public FogType fogType = FogType.NONE;
    public FogData fogData = new FogData();
    public float hudFov;
    public float depthFar;
    public Matrix4f projectionMatrix = new Matrix4f();
    public Matrix4f viewRotationMatrix = new Matrix4f();
    public CameraEntityRenderState entityRenderState = new CameraEntityRenderState();
}