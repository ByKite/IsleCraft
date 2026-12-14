package com.bykite.islecraft.spatial

import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bykite.islecraft.*
import com.bykite.islecraft.islecore.*
import com.bykite.islecraft.ui.*
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.windows.Toolbar
import com.pico.spatial.ui.design.windows.ToolbarDefaults
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialScaleGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.geometry.Offset3D
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.WindowContainerScope
import kotlinx.coroutines.delay
import java.nio.ByteOrder
import java.util.EnumMap
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val TAG = "IsleCraft3D"
private const val PLAQUE_ATTACHMENT = "isle_plaque_badge"
private const val STAGE_BASE_SCALE = 1.92f
private const val STAGE_ORIGIN_Y = -0.11f
private const val MAX_UPLOAD_RETRIES = 3

private fun uniform(v: Float) = Vector3(v, v, v)
private fun Rgb.toColor4(alpha: Float = 1f) = Color4(r, g, b, alpha)

private fun normalizeAngleDelta(targetDeg: Float, currentDeg: Float): Float {
    var d = (targetDeg - currentDeg) % 360f
    if (d > 180f) d -= 360f
    if (d < -180f) d += 360f
    return d
}

private fun toSdkMeshModel(data: BucketMeshData): MeshModel {
    val pos = data.safePositions()
    val norm = data.safeNormals()
    val uv = data.safeUvs()
    val idx = data.safeTriangleIndices()
    return MeshModel(
        positions = Vector3.fromFloatArray(pos),
        triangleIndices = idx.toList(),
        normals = Vector3.fromFloatArray(norm),
        uv0 = Vector2.fromFloatArray(uv),
    )
}

/**
 * Zero-GC interleaved RawMesh builder (52-byte stride: POSITION@0, NORMAL@12, TANGENT@24, UV0@40, COLOR@48)
 * using UNSIGNED_SHORT indices whenever vertexCount <= 65535.
 */
private fun buildRawMesh(data: BucketMeshData, bounds: BoundingBox): RawMesh {
    val pos = data.safePositions()
    val norm = data.safeNormals()
    val uv = data.safeUvs()
    val idx = data.safeTriangleIndices()
    val vCount = pos.size / 3
    val iCount = idx.size
    val useShortIdx = vCount <= 65535
    val descriptor = RawMeshDescriptorBuilder().use { b ->
        b.streamLayout(RawMeshStreamLayout(0, 0, 52))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.NORMAL, MeshVertexAttributeType.FLOAT3, false, 12, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.TANGENT, MeshVertexAttributeType.FLOAT4, false, 24, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, false, 40, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 48, 0))
            .vertexCount(vCount)
            .indexCount(iCount)
            .indexType(if (useShortIdx) MeshIndexSizeType.UNSIGNED_SHORT else MeshIndexSizeType.UNSIGNED_INT)
            .boundingBox(bounds)
            .addSubMesh(0, iCount, 0, "main", PrimitiveType.TRIANGLES)
            .build()
    }
    return descriptor.use { desc ->
        val raw = RawMesh.create(desc)
        try {
            val vOk = raw.populateVertexBuffer(0) { buf ->
                buf.order(ByteOrder.LITTLE_ENDIAN)
                var p = 0
                var u = 0
                for (i in 0 until vCount) {
                    buf.putFloat(pos[p])
                    buf.putFloat(pos[p + 1])
                    buf.putFloat(pos[p + 2])
                    val nx = norm[p]
                    val ny = norm[p + 1]
                    val nz = norm[p + 2]
                    buf.putFloat(nx)
                    buf.putFloat(ny)
                    buf.putFloat(nz)
                    // Compute orthonormal tangent perpendicular to normal with handedness +1
                    val tx: Float
                    val ty: Float
                    val tz: Float
                    if (abs(ny) < 0.9f) {
                        val inv = 1f / kotlin.math.hypot(nz.toDouble(), nx.toDouble()).toFloat().coerceAtLeast(1e-6f)
                        tx = nz * inv
                        ty = 0f
                        tz = -nx * inv
                    } else {
                        val inv = 1f / kotlin.math.hypot(ny.toDouble(), nz.toDouble()).toFloat().coerceAtLeast(1e-6f)
                        tx = 0f
                        ty = -nz * inv
                        tz = ny * inv
                    }
                    buf.putFloat(tx)
                    buf.putFloat(ty)
                    buf.putFloat(tz)
                    buf.putFloat(1f)
                    buf.putFloat(uv[u])
                    buf.putFloat(uv[u + 1])
                    buf.putInt(-1) // UBYTE4 normalized (255,255,255,255) = opaque white
                    p += 3
                    u += 2
                }
                true
            }
            val iOk = raw.populateIndicesBuffer { buf ->
                buf.order(ByteOrder.LITTLE_ENDIAN)
                if (useShortIdx) {
                    for (k in 0 until iCount) buf.putShort(idx[k].toShort())
                } else {
                    for (k in 0 until iCount) buf.putInt(idx[k])
                }
                true
            }
            if (!vOk || !iOk) {
                raw.close()
                throw IllegalStateException("RawMesh buffer population returned false (vOk=$vOk iOk=$iOk)")
            }
            raw
        } catch (t: Throwable) {
            raw.close()
            throw t
        }
    }
}

private data class PendingSpatialTap(
    val position: Offset3D,
    val hitEntity: Entity?,
)

/**
 * Persistent 7-bucket architectural ECS stage + living ambient VFX + studio 4-light rig +
 * 0-parallax per-layer spatial tap collider + roll-locked turntable inertia.
 * Zero per-voxel entity allocation and zero 20 Hz Compose recomposition.
 */
private class DioramaSceneHolder {
    var root: Entity? = null
    var plaque: Entity? = null
    var layerPlaneEntity: Entity? = null
    var orbitBackdropEntity: Entity? = null

    private val entities = mutableListOf<Entity>()
    private val bucketEntities = EnumMap<MaterialBucket, ModelEntity>(MaterialBucket::class.java)
    private val bucketMeshes = EnumMap<MaterialBucket, MeshResource>(MaterialBucket::class.java)
    private val bucketMaterials = EnumMap<MaterialBucket, PhysicallyBasedMaterial>(MaterialBucket::class.java)
    private val uploadedBuckets = EnumMap<MaterialBucket, BucketMeshData>(MaterialBucket::class.java)
    private val textures = IsleProceduralTextures()

    // Persistent auxiliary visual entities (pre-allocated once in create(), closed cleanly in disposeAll())
    private var cursorBeaconEntity: ModelEntity? = null
    private var cursorBeaconMesh: MeshResource? = null
    private var cursorBeaconMat: UnlitMaterial? = null

    private var cursorSpireEntity: ModelEntity? = null
    private var cursorSpireMesh: MeshResource? = null
    private var cursorSpireMat: UnlitMaterial? = null

    private var mistRibbonEntity: ModelEntity? = null
    private var mistRibbonMesh: MeshResource? = null
    private var mistRibbonMat: UnlitMaterial? = null

    private var skyLanternsEntity: ModelEntity? = null
    private var skyLanternsMesh: MeshResource? = null
    private var skyLanternsMat: UnlitMaterial? = null

    private var impactRippleEntity: ModelEntity? = null
    private var impactRippleMesh: MeshResource? = null
    private var impactRippleMat: UnlitMaterial? = null

    private var lanternHaloEntity: ModelEntity? = null
    private var lanternHaloMesh: MeshResource? = null
    private var lanternHaloMat: UnlitMaterial? = null

    private var petalsEntity: ModelEntity? = null
    private var petalsMesh: MeshResource? = null
    private var petalsMat: UnlitMaterial? = null

    private var cutawayRingEntity: ModelEntity? = null
    private var cutawayRingMesh: MeshResource? = null
    private var cutawayRingMat: UnlitMaterial? = null

    private var layerGridEntity: ModelEntity? = null
    private var layerGridMesh: MeshResource? = null
    private var layerGridMat: UnlitMaterial? = null

    // Studio 4-light + Environment rig
    private var envLightEntity: Entity? = null
    private var keyLight: Entity? = null
    private var fillLight: Entity? = null
    private var rimLight: Entity? = null
    private var villageGlowLight: Entity? = null
    private var baseVillageGlowIntensity: Float = 0.28f

    // Dual collision resources (0-parallax active layer plane + generous rear orbit backdrop)
    private var layerBoxShape: ShapeResource? = null
    private var backdropBoxShape: ShapeResource? = null
    private var physicsMaterial: PhysicsMaterialResource? = null

    private val bounds = BoundingBox(Vector3(-0.58f, -0.48f, -0.58f), Vector3(0.58f, 0.58f, 0.58f))
    private val ambientBounds = BoundingBox(Vector3(-0.72f, -0.58f, -0.72f), Vector3(0.72f, 0.82f, 0.72f))

    var rawMeshSupported: Boolean = true
    var lastPreferRawMesh: Boolean = true
    var lastMeshRevision: Long = -1L
    var uploadRetryCount: Int = 0
    var lastThemeRevision: Long = -1L
    var lastCameraRevision: Long = -1L
    var lastLayerSynced: Int = -1
    var lastImpactRevision: Long = 0L
    var impactStartUptimeMs: Long = 0L
    var impactActive: Boolean = false
    private var lastBeaconColorKey: Int = -1

    // Roll-locked turntable state (driven directly on Main thread without Compose recomposition)
    var stageYawDeg: Float = DioramaCameraPreset.HERO_ISO.yawDeg
    var stagePitchDeg: Float = DioramaCameraPreset.HERO_ISO.pitchDeg
    var userScale: Float = 1f
    var yawVelocity: Float = 0f
    var pitchVelocity: Float = 0f
    var dragging: Boolean = false
    var scaling: Boolean = false

    // Smooth 280 ms camera preset lerp
    private var camLerpActive: Boolean = false
    private var camLerpStartMs: Long = 0L
    private var camStartYaw: Float = 0f
    private var camStartPitch: Float = 0f
    private var camStartScale: Float = 1f
    private var camTargetYaw: Float = 0f
    private var camTargetPitch: Float = 0f

    private fun createMeshResource(data: BucketMeshData, meshBounds: BoundingBox, name: String, useRaw: Boolean): MeshResource {
        if (useRaw && rawMeshSupported) {
            try {
                return buildRawMesh(data, meshBounds).use { raw ->
                    MeshResource.createWithRawMesh(raw, name)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "RawMesh create failed for $name, falling back to MeshModel: ${t.message}")
                rawMeshSupported = false
            }
        }
        return MeshResource.createWithMeshModel(toSdkMeshModel(data), meshBounds, name)
    }

    private fun replaceMeshResource(meshRes: MeshResource, data: BucketMeshData, useRaw: Boolean): Boolean {
        if (useRaw && rawMeshSupported) {
            try {
                return buildRawMesh(data, bounds).use { raw ->
                    meshRes.replaceWithRawMesh(raw)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "RawMesh replace failed, falling back to MeshModel: ${t.message}")
                rawMeshSupported = false
            }
        }
        return meshRes.replaceWithMeshModel(toSdkMeshModel(data), bounds)
    }

    fun create(state: IsleCraftUiState, addEntity: (Entity) -> Unit) {
        stageYawDeg = state.cameraPreset.yawDeg
        stagePitchDeg = state.cameraPreset.pitchDeg
        userScale = 1f
        lastPreferRawMesh = state.preferRawMesh

        val sceneRoot = Entity().apply {
            components.set(
                TransformComponent(
                    Vector3(0f, STAGE_ORIGIN_Y, 0f),
                    EulerAngles(stagePitchDeg, stageYawDeg, 0f),
                    uniform(STAGE_BASE_SCALE),
                ),
            )
        }
        root = sceneRoot
        entities.add(sceneRoot)

        // Generate active style's 7 procedural 128x64 PBR atlases + 5 alpha-feathered FX textures on startup (other styles lazy-cached)
        textures.initAll(state.style)

        // 1) 7 persistent ModelEntity material buckets (WATER uses translucent alpha blending)
        for (bucket in MaterialBucket.entries) {
            val data = state.renderBuildResult.bucket(bucket)
            val meshRes = createMeshResource(data, bounds, "isle_bucket_${bucket.id}", state.preferRawMesh).also {
                bucketMeshes[bucket] = it
            }
            meshRes.toGlobal()
            uploadedBuckets[bucket] = data

            val isWater = bucket == MaterialBucket.WATER
            val mat = PhysicallyBasedMaterial.create(
                if (isWater) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE,
            ).also { bucketMaterials[bucket] = it }
            mat.toGlobal()
            mat.setCullingMode(MaterialCullingMode.NONE)
            if (isWater) {
                mat.setOpacity(0.80f)
                mat.setDepthWrite(false)
            }

            val modelEntity = ModelEntity(meshRes, mat).also {
                entities.add(it)
                bucketEntities[bucket] = it
            }
            modelEntity.components.set(TransformComponent())
            modelEntity.components.get<ModelComponent>()?.isVisible = !data.isEmpty
            sceneRoot.addChild(modelEntity)
        }
        lastMeshRevision = state.meshRevision
        uploadRetryCount = 0

        // 2) Persistent 3D Spatial Cursor Wireframe Cube
        val beaconMesh = createMeshResource(IsleAmbientMeshes.buildCursorBeaconMesh(), bounds, "isle_cursor_beacon", state.preferRawMesh)
            .also { cursorBeaconMesh = it; it.toGlobal() }
        val beaconMat = UnlitMaterial.create(BlendingMode.OPAQUE).also {
            cursorBeaconMat = it; it.toGlobal()
            it.setCullingMode(MaterialCullingMode.NONE)
            it.setBaseColor(Color4(0.32f, 0.92f, 0.80f, 1.0f))
        }
        cursorBeaconEntity = ModelEntity(beaconMesh, beaconMat).also {
            entities.add(it)
            it.components.set(TransformComponent())
            it.components.get<ModelComponent>()?.isVisible = false
            sceneRoot.addChild(it)
        }

        // 3) Persistent Depth-Test-Off Golden Guide/Focus Spire
        val spireMesh = createMeshResource(IsleAmbientMeshes.buildCursorSpireMesh(), ambientBounds, "isle_cursor_spire", state.preferRawMesh)
            .also { cursorSpireMesh = it; it.toGlobal() }
        val spireMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).also {
            cursorSpireMat = it; it.toGlobal()
            it.setCullingMode(MaterialCullingMode.NONE)
            it.setDepthTest(false)
            it.setDepthWrite(false)
            it.setOpacity(0.88f)
            it.setBaseColor(Color4(1.0f, 0.80f, 0.30f, 0.90f))
        }
        cursorSpireEntity = ModelEntity(spireMesh, spireMat).also {
            entities.add(it)
            it.components.set(TransformComponent())
            it.components.get<ModelComponent>()?.isVisible = false
            sceneRoot.addChild(it)
        }

        // 4) Persistent Feathered Oriental Mist Ribbons (compact radius, soft alpha edge)
        val mistMesh = createMeshResource(IsleAmbientMeshes.buildMistRibbonMesh(), ambientBounds, "isle_mist_ribbon", state.preferRawMesh)
            .also { mistRibbonMesh = it; it.toGlobal() }
        val mistMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).also {
            mistRibbonMat = it; it.toGlobal()
            it.setCullingMode(MaterialCullingMode.NONE)
            it.setDepthWrite(false)
            it.setOpacity(0.68f)
            textures.mistTexture?.let { tex ->
                it.setBaseColorTextureParameter(MaterialTextureParameter(tex, textures.clampSampler, 0))
            }
        }
        mistRibbonEntity = ModelEntity(mistMesh, mistMat).also {
            entities.add(it)
            it.components.set(TransformComponent())
            it.components.get<ModelComponent>()?.isVisible = true
            sceneRoot.addChild(it)
        }

        // 5) Persistent Night-Exclusive Miniature Kongming Sky Lanterns (warm red-gold silk gradient)
        val lanternMesh = createMeshResource(IsleAmbientMeshes.buildSkyLanternsMesh(), ambientBounds, "isle_sky_lanterns", state.preferRawMesh)
            .also { skyLanternsMesh = it; it.toGlobal() }
        val lanternMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).also {
            skyLanternsMat = it; it.toGlobal()
            it.setCullingMode(MaterialCullingMode.NONE)
            it.setDepthWrite(false)
            it.setOpacity(0.95f)
            it.setBaseColor(Color4(1.0f, 0.95f, 0.88f, 1.0f))
            textures.skyLanternTexture?.let { tex ->
                it.setBaseColorTextureParameter(MaterialTextureParameter(tex, textures.clampSampler, 0))
            }
        }
        skyLanternsEntity = ModelEntity(lanternMesh, lanternMat).also {
            entities.add(it)
            it.components.set(TransformComponent())
            it.components.get<ModelComponent>()?.isVisible = (state.timeOfDay == TimeOfDay.NIGHT)
            sceneRoot.addChild(it)
        }

        // 6) Persistent Lotus Impact Ripple Ring (320 ms tactile feedback on placement, zero scene shake)
        val rippleMesh = createMeshResource(IsleAmbientMeshes.buildImpactRippleMesh(), bounds, "isle_impact_ripple", state.preferRawMesh)
            .also { impactRippleMesh = it; it.toGlobal() }
        val rippleMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).also {
            impactRippleMat = it; it.toGlobal()
            it.setCullingMode(MaterialCullingMode.NONE)
            it.setDepthWrite(false)
            it.setOpacity(0f)
            it.setBaseColor(Color4(0.36f, 0.95f, 0.84f, 1.0f))
            textures.lotusRippleTexture?.let { tex ->
                it.setBaseColorTextureParameter(MaterialTextureParameter(tex, textures.clampSampler, 0))
            }
        }
        impactRippleEntity = ModelEntity(rippleMesh, rippleMat).also {
            entities.add(it)
            it.components.set(TransformComponent())
            it.components.get<ModelComponent>()?.isVisible = false
            sceneRoot.addChild(it)
        }

        // 7) Persistent Lantern Warm Halo Glow Cards (Dusk/Night bloom aura)
        val haloMesh = createMeshResource(IsleAmbientMeshes.buildLanternHaloMesh(), ambientBounds, "isle_lantern_halo", state.preferRawMesh)
            .also { lanternHaloMesh = it; it.toGlobal() }
        val haloMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).also {
            lanternHaloMat = it; it.toGlobal()
            it.setCullingMode(MaterialCullingMode.NONE)
            it.setDepthWrite(false)
            it.setOpacity(0.45f)
            it.setBaseColor(Color4(1.0f, 0.72f, 0.30f, 1.0f))
            textures.radialGlowTexture?.let { tex ->
                it.setBaseColorTextureParameter(MaterialTextureParameter(tex, textures.clampSampler, 0))
            }
        }
        lanternHaloEntity = ModelEntity(haloMesh, haloMat).also {
            entities.add(it)
            it.components.set(TransformComponent())
            it.components.get<ModelComponent>()?.isVisible = (state.timeOfDay != TimeOfDay.DAY)
            sceneRoot.addChild(it)
        }

        // 8) Persistent Orbiting Petals (Day) / Fireflies (Night)
        val pMesh = createMeshResource(IsleAmbientMeshes.buildPetalsFirefliesMesh(), ambientBounds, "isle_petals_fireflies", state.preferRawMesh)
            .also { petalsMesh = it; it.toGlobal() }
        val pMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).also {
            petalsMat = it; it.toGlobal()
            it.setCullingMode(MaterialCullingMode.NONE)
            it.setDepthWrite(false)
            it.setOpacity(0.55f)
            textures.radialGlowTexture?.let { tex ->
                it.setBaseColorTextureParameter(MaterialTextureParameter(tex, textures.clampSampler, 0))
            }
        }
        petalsEntity = ModelEntity(pMesh, pMat).also {
            entities.add(it)
            it.components.set(TransformComponent())
            it.components.get<ModelComponent>()?.isVisible = true
            sceneRoot.addChild(it)
        }

        // 9) Persistent Cutaway Section Plane Ring
        val cutMesh = createMeshResource(IsleAmbientMeshes.buildCutawayRingMesh(), ambientBounds, "isle_cutaway_ring", state.preferRawMesh)
            .also { cutawayRingMesh = it; it.toGlobal() }
        val cutMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).also {
            cutawayRingMat = it; it.toGlobal()
            it.setCullingMode(MaterialCullingMode.NONE)
            it.setDepthWrite(false)
            it.setOpacity(0.86f)
            it.setBaseColor(Color4(1.0f, 0.78f, 0.36f, 1.0f))
        }
        cutawayRingEntity = ModelEntity(cutMesh, cutMat).also {
            entities.add(it)
            it.components.set(TransformComponent())
            it.components.get<ModelComponent>()?.isVisible = state.cutawayEnabled
            sceneRoot.addChild(it)
        }

        // 10) Persistent Translucent 10x10 Active Layer Construction Grid Sheet
        val gridMesh = createMeshResource(IsleAmbientMeshes.buildLayerGridSheetMesh(), bounds, "isle_layer_grid", state.preferRawMesh)
            .also { layerGridMesh = it; it.toGlobal() }
        val gridMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).also {
            layerGridMat = it; it.toGlobal()
            it.setCullingMode(MaterialCullingMode.NONE)
            it.setDepthWrite(false)
            it.setOpacity(0.58f)
            it.setBaseColor(Color4(0.42f, 0.92f, 0.82f, 1.0f))
            textures.layerGridTexture?.let { tex ->
                it.setBaseColorTextureParameter(MaterialTextureParameter(tex, textures.clampSampler, 0))
            }
        }
        layerGridEntity = ModelEntity(gridMesh, gridMat).also {
            entities.add(it)
            it.components.set(TransformComponent())
            it.components.get<ModelComponent>()?.isVisible = false
            sceneRoot.addChild(it)
        }

        // Studio 4-Light + Environment Lighting Rig
        val env = Entity().also { envLightEntity = it; entities.add(it) }.apply {
            components.set(EnvironmentLightingSettingsComponent(1.38f))
        }
        val key = Entity().also { keyLight = it; entities.add(it) }.apply {
            components.set(TransformComponent(Vector3(0.75f, 0.95f, 0.85f), EulerAngles(-44f, 36f, 0f), uniform(1f)))
            components.set(DirectionalLightComponent(Color4(1f, 0.97f, 0.90f, 1f), 2.45f, false))
        }
        val fill = Entity().also { fillLight = it; entities.add(it) }.apply {
            components.set(TransformComponent(Vector3(-0.85f, 0.65f, 0.72f), EulerAngles(-24f, -48f, 0f), uniform(1f)))
            components.set(DirectionalLightComponent(Color4(0.86f, 0.93f, 1.0f, 1f), 1.18f, false))
        }
        val rim = Entity().also { rimLight = it; entities.add(it) }.apply {
            components.set(TransformComponent(Vector3(-0.75f, 0.55f, -0.75f), EulerAngles(0f, 0f, 0f), uniform(1f)))
            components.set(PointLightComponent(Color4(0.72f, 0.90f, 1f, 1f), 1.15f, 2.8f))
        }
        val glow = Entity().also { villageGlowLight = it; entities.add(it) }.apply {
            components.set(TransformComponent(Vector3(0f, 0.14f, 0.08f), EulerAngles(0f, 0f, 0f), uniform(1f)))
            components.set(PointLightComponent(Color4(1f, 0.72f, 0.30f, 1f), 0.28f, 1.45f))
        }
        addEntity(env)
        addEntity(key)
        addEntity(fill)
        addEntity(rim)
        addEntity(glow)

        // 0-Parallax Active Construction Layer Collider (child of sceneRoot) + Rear Orbit Backdrop
        val phys = PhysicsMaterialResource().also { physicsMaterial = it }
        val layerShape = ShapeResource.createBox(Vector3(0.68f, 0.014f, 0.68f)).also { layerBoxShape = it }
        val layerPlane = Entity().also {
            layerPlaneEntity = it
            entities.add(it)
        }.apply {
            components.set(TransformComponent(Vector3(0f, (state.selectedLayer + 0.5f) * IsleSpec.CELL_SIZE, 0f), EulerAngles(0f, 0f, 0f), uniform(1f)))
            components.set(InteractableComponent())
            components.set(CollisionComponent(collisionShape = listOf(layerShape), physicsMaterial = phys))
        }
        sceneRoot.addChild(layerPlane)
        lastLayerSynced = state.selectedLayer

        val bgShape = ShapeResource.createBox(Vector3(1.15f, 1.00f, 0.02f)).also { backdropBoxShape = it }
        val backdrop = Entity().also {
            orbitBackdropEntity = it
            entities.add(it)
        }.apply {
            components.set(TransformComponent(Vector3(0f, -0.05f, -0.45f), EulerAngles(0f, 0f, 0f), uniform(1f)))
            components.set(InteractableComponent())
            components.set(CollisionComponent(collisionShape = listOf(bgShape), physicsMaterial = phys))
        }

        addEntity(sceneRoot)
        addEntity(backdrop)

        applyTheme(state.style, state.timeOfDay)
        lastThemeRevision = state.themeRevision
        lastCameraRevision = state.cameraRevision
    }

    fun syncLayerPlaneIfNeeded(selectedLayer: Int, cutawayEnabled: Boolean, showGrid: Boolean) {
        if (lastLayerSynced != selectedLayer) {
            lastLayerSynced = selectedLayer
            val targetLocalY = (selectedLayer + 0.5f) * IsleSpec.CELL_SIZE
            layerPlaneEntity?.components?.get<TransformComponent>()?.setPosition(Vector3(0f, targetLocalY, 0f))
        }
        cutawayRingEntity?.let { ring ->
            ring.components.get<ModelComponent>()?.isVisible = cutawayEnabled
            if (cutawayEnabled) {
                ring.components.get<TransformComponent>()?.setPosition(
                    Vector3(0f, (selectedLayer + 1) * IsleSpec.CELL_SIZE, 0f),
                )
            }
        }
        layerGridEntity?.let { gridEnt ->
            val visible = cutawayEnabled || showGrid
            gridEnt.components.get<ModelComponent>()?.isVisible = visible
            if (visible) {
                gridEnt.components.get<TransformComponent>()?.setPosition(
                    Vector3(0f, selectedLayer * IsleSpec.CELL_SIZE + 0.002f, 0f),
                )
            }
        }
    }

    fun syncMeshIfNeeded(state: IsleCraftUiState) {
        val modeChanged = lastPreferRawMesh != state.preferRawMesh
        if (lastMeshRevision == state.meshRevision && !modeChanged) return
        if (lastMeshRevision != state.meshRevision) {
            uploadRetryCount = 0
        }
        val useRaw = state.preferRawMesh && rawMeshSupported
        val uploadStartNs = java.lang.System.nanoTime()
        var allUploaded = true
        var dirtyCount = 0

        for (bucket in MaterialBucket.entries) {
            val data = state.renderBuildResult.bucket(bucket)
            val meshRes = bucketMeshes[bucket] ?: continue
            val entity = bucketEntities[bucket] ?: continue
            val prevUploaded = uploadedBuckets[bucket]

            if (!modeChanged && prevUploaded != null && prevUploaded.sameContentAs(data)) {
                entity.components.get<ModelComponent>()?.isVisible = !data.isEmpty
                continue
            }

            dirtyCount++
            val uploaded = replaceMeshResource(meshRes, data, useRaw)
            if (uploaded) {
                uploadedBuckets[bucket] = data
            } else {
                allUploaded = false
                Log.e(TAG, "Mesh upload returned false for bucket=${bucket.id} mode=${if (useRaw) "raw_mesh" else "mesh_model"}")
            }
            entity.components.get<ModelComponent>()?.isVisible = !data.isEmpty
        }

        val uploadEndNs = java.lang.System.nanoTime()
        val sdkUploadMs = (uploadEndNs - uploadStartNs) / 1_000_000.0
        val kotlinRebuildMs = state.renderBuildResult.metrics.buildTimeMs
        val e2eUpdateMs = if (state.meshQueuedNanoTime > 0L) {
            ((uploadEndNs - state.meshQueuedNanoTime) / 1_000_000.0).coerceAtLeast(kotlinRebuildMs + sdkUploadMs)
        } else {
            kotlinRebuildMs + sdkUploadMs
        }
        val uploaderLabel = if (state.preferRawMesh && rawMeshSupported) "raw_mesh" else "mesh_model"

        if (allUploaded) {
            lastMeshRevision = state.meshRevision
            lastPreferRawMesh = state.preferRawMesh
            uploadRetryCount = 0
        } else {
            uploadRetryCount++
            if (uploadRetryCount >= MAX_UPLOAD_RETRIES) {
                Log.e(TAG, "Aborting retry for rev=${state.meshRevision} after $uploadRetryCount failures")
                lastMeshRevision = state.meshRevision
                lastPreferRawMesh = state.preferRawMesh
            }
        }

        Log.i(
            TAG,
            String.format(
                Locale.US,
                "event=mesh_sync rev=%d uploader=%s dirty=%d/7 tris=%d kotlin_rebuild_ms=%.3f sdk_upload_ms=%.3f e2e_update_ms=%.3f cutaway=%b timelapse=%b",
                state.meshRevision,
                uploaderLabel,
                dirtyCount,
                state.renderBuildResult.metrics.totalTriangles,
                kotlinRebuildMs,
                sdkUploadMs,
                e2eUpdateMs,
                state.cutawayEnabled,
                state.timelapseActive,
            ),
        )
        IsleCraftStore.recordMeshUploadTelemetry(
            kotlinRebuildMs = kotlinRebuildMs,
            sdkUploadMs = sdkUploadMs,
            e2eUpdateMs = e2eUpdateMs,
            dirtyBuckets = dirtyCount,
            uploaderMode = uploaderLabel,
        )
    }

    fun syncThemeIfNeeded(state: IsleCraftUiState) {
        if (lastThemeRevision == state.themeRevision) return
        applyTheme(state.style, state.timeOfDay)
        lastThemeRevision = state.themeRevision
    }

    fun startCameraLerp(preset: DioramaCameraPreset) {
        camLerpActive = true
        camLerpStartMs = SystemClock.uptimeMillis()
        camStartYaw = stageYawDeg
        camStartPitch = stagePitchDeg
        camStartScale = userScale
        camTargetYaw = preset.yawDeg
        camTargetPitch = preset.pitchDeg
        yawVelocity = 0f
        pitchVelocity = 0f
    }

    fun applyUserDrag(dx: Float, dy: Float) {
        camLerpActive = false
        val dYaw = (dx * 145f).coerceIn(-16f, 16f)
        val dPitch = (-dy * 125f).coerceIn(-12f, 12f)
        stageYawDeg = (stageYawDeg + dYaw) % 360f
        stagePitchDeg = (stagePitchDeg + dPitch).coerceIn(-55f, 75f)
        yawVelocity = yawVelocity * 0.45f + dYaw * 0.55f
        pitchVelocity = pitchVelocity * 0.45f + dPitch * 0.55f
        applyRootTransform()
    }

    fun applyUserScale(scaleFactor: Float) {
        camLerpActive = false
        userScale = (userScale * scaleFactor).coerceIn(0.60f, 1.55f)
        applyRootTransform()
    }

    fun needsFastTick(state: IsleCraftUiState): Boolean =
        camLerpActive || dragging || scaling || impactActive || state.autoRotate ||
            abs(yawVelocity) > 0.04f || abs(pitchVelocity) > 0.04f
    private fun applyRootTransform() {
        root?.components?.get<TransformComponent>()?.apply {
            setPosition(Vector3(0f, STAGE_ORIGIN_Y, 0f))
            setEulerAngles(EulerAngles(stagePitchDeg, stageYawDeg, 0f))
            setScaleVector(uniform(STAGE_BASE_SCALE * userScale))
        }
    }

    fun triggerImpactRippleIfNeeded(state: IsleCraftUiState) {
        if (state.impactRevision == lastImpactRevision) return
        lastImpactRevision = state.impactRevision
        val cell = state.impactCell ?: return
        val s = IsleSpec.CELL_SIZE
        val cx = (cell.x - 4.5f) * s
        val cy = cell.y * s + 0.004f
        val cz = (cell.z - 4.5f) * s
        impactRippleEntity?.components?.get<TransformComponent>()?.apply {
            setPosition(Vector3(cx, cy, cz))
            setScaleVector(uniform(0.35f))
        }
        impactRippleMat?.setBaseColor(
            if (cell.isErase) Color4(0.95f, 0.45f, 0.34f, 1.0f) else Color4(0.42f, 0.96f, 0.85f, 1.0f),
        )
        impactStartUptimeMs = SystemClock.uptimeMillis()
        impactActive = true
    }

    /**
     * Pure Main-thread ECS animation tick (~30 Hz) — zero Compose state mutation or recomposition.
     */
    fun tickFrame(state: IsleCraftUiState, animSec: Float, nowMs: Long, cursorVisible: Boolean) {
        var rootDirty = false

        // 1) Smooth 280 ms camera preset interpolation
        if (camLerpActive) {
            val rawT = ((nowMs - camLerpStartMs) / 280f).coerceIn(0f, 1f)
            val ease = 1f - (1f - rawT) * (1f - rawT) * (1f - rawT) // cubic ease-out
            stageYawDeg = camStartYaw + normalizeAngleDelta(camTargetYaw, camStartYaw) * ease
            stagePitchDeg = camStartPitch + (camTargetPitch - camStartPitch) * ease
            userScale = camStartScale + (1f - camStartScale) * ease
            rootDirty = true
            if (rawT >= 1f) {
                stageYawDeg = camTargetYaw
                stagePitchDeg = camTargetPitch
                userScale = 1f
                camLerpActive = false
            }
        } else if (!dragging && !scaling) {
            // 2) Turntable inertial glide damping
            if (abs(yawVelocity) > 0.04f || abs(pitchVelocity) > 0.04f) {
                stageYawDeg = (stageYawDeg + yawVelocity) % 360f
                stagePitchDeg = (stagePitchDeg + pitchVelocity).coerceIn(-55f, 75f)
                yawVelocity *= 0.86f
                pitchVelocity *= 0.82f
                rootDirty = true
            } else {
                yawVelocity = 0f
                pitchVelocity = 0f
            }
            // 3) Optional gentle 360° showcase auto-rotate
            if (state.autoRotate) {
                stageYawDeg = (stageYawDeg + 0.48f) % 360f
                rootDirty = true
            }
        }
        if (rootDirty) applyRootTransform()

        // 4) Soft feathered mist ribbons gently orbiting below the cliff spire
        mistRibbonEntity?.components?.get<TransformComponent>()?.apply {
            val yawDeg = (animSec * 4.4f) % 360f
            val bobY = 0.006f * sin(animSec * 0.65f)
            setPosition(Vector3(0f, bobY, 0f))
            setEulerAngles(EulerAngles(0f, yawDeg, 0f))
        }

        // 5) Orbiting peach petals (Day) / golden fireflies (Night)
        petalsEntity?.components?.get<TransformComponent>()?.apply {
            val yawDeg = (animSec * if (state.timeOfDay == TimeOfDay.NIGHT) 8.5f else -6.2f) % 360f
            val bobY = 0.012f * sin(animSec * 1.1f)
            setPosition(Vector3(0f, bobY, 0f))
            setEulerAngles(EulerAngles(0f, yawDeg, 0f))
        }

        // 6) Night-exclusive Kongming sky lanterns: smooth continuous float + spiral (NO modulo jump!)
        val isNight = state.timeOfDay == TimeOfDay.NIGHT
        skyLanternsEntity?.components?.get<ModelComponent>()?.isVisible = isNight
        if (isNight) {
            val floatY = 0.035f + 0.032f * sin(animSec * 0.55f)
            val swayX = 0.010f * sin(animSec * 0.82f)
            val swayZ = 0.010f * cos(animSec * 0.68f)
            val yawDeg = (animSec * 6.5f) % 360f
            skyLanternsEntity?.components?.get<TransformComponent>()?.apply {
                setPosition(Vector3(swayX, floatY, swayZ))
                setEulerAngles(EulerAngles(0f, yawDeg, 0f))
            }
            val breath = 0.90f + 0.14f * sin(animSec * 1.85f)
            villageGlowLight?.components?.get<PointLightComponent>()?.intensity = baseVillageGlowIntensity * breath
            lanternHaloMat?.setOpacity(0.42f + 0.12f * sin(animSec * 1.85f))
        }

        // 7) 320 ms Lotus Impact Ripple expansion + smooth fade-out
        if (impactActive) {
            val t = ((nowMs - impactStartUptimeMs) / 320f).coerceIn(0f, 1f)
            if (t >= 1f) {
                impactActive = false
                impactRippleEntity?.components?.get<ModelComponent>()?.isVisible = false
            } else {
                val ease = 1f - (1f - t) * (1f - t)
                impactRippleEntity?.components?.get<ModelComponent>()?.isVisible = true
                impactRippleEntity?.components?.get<TransformComponent>()?.setScaleVector(uniform(0.35f + 1.45f * ease))
                impactRippleMat?.setOpacity((1f - t) * 0.92f)
            }
        }

        // 8) 3D Spatial Cursor Wireframe + Depth-Test-Off Golden Spire Beacon
        val cursor = state.cursor
        val hintBeaconActive = !state.timelapseActive && (
            (state.firstBridgeGuide.active &&
                state.selectedLayer == state.firstBridgeGuide.targetY &&
                cursor?.x == state.firstBridgeGuide.targetX &&
                cursor.y == state.firstBridgeGuide.targetY &&
                cursor.z == state.firstBridgeGuide.targetZ) ||
                (cursor?.isHintBeacon == true)
            )
        val showBeacon = cursor != null && (cursorVisible || hintBeaconActive || cursor.isHover)
        val beaconModel = cursorBeaconEntity?.components?.get<ModelComponent>()
        val spireModel = cursorSpireEntity?.components?.get<ModelComponent>()

        if (!showBeacon) {
            beaconModel?.isVisible = false
            spireModel?.isVisible = false
        } else {
            val activeCursor = cursor ?: return
            val s = IsleSpec.CELL_SIZE
            val cx = (activeCursor.x - 4.5f) * s
            val cy = activeCursor.y * s
            val cz = (activeCursor.z - 4.5f) * s
            val pulse = 1.0f + 0.045f * sin(animSec * 6.0f)
            cursorBeaconEntity?.components?.get<TransformComponent>()?.apply {
                setPosition(Vector3(cx, cy, cz))
                setScaleVector(uniform(pulse))
            }
            val colorKey = when {
                activeCursor.isErase -> 1
                hintBeaconActive || activeCursor.isLayerFocus -> 2
                else -> 3
            }
            if (lastBeaconColorKey != colorKey) {
                lastBeaconColorKey = colorKey
                val color = when (colorKey) {
                    1 -> Color4(0.95f, 0.38f, 0.30f, 0.94f)
                    2 -> Color4(1.0f, 0.80f, 0.34f, 0.92f)
                    else -> Color4(0.34f, 0.92f, 0.80f, 0.94f)
                }
                cursorBeaconMat?.setBaseColor(color)
            }
            beaconModel?.isVisible = true

            // Depth-test-off golden spire shows clearly during guidance / inspiration focus even behind roofs
            val showSpire = hintBeaconActive
            spireModel?.isVisible = showSpire
            if (showSpire) {
                val bob = 0.008f * sin(animSec * 4.5f)
                cursorSpireEntity?.components?.get<TransformComponent>()?.apply {
                    setPosition(Vector3(cx, cy + bob, cz))
                    setEulerAngles(EulerAngles(0f, (animSec * 45f) % 360f, 0f))
                }
                cursorSpireMat?.setOpacity(0.76f + 0.16f * sin(animSec * 4.5f))
            }
        }
    }

    private fun applyTheme(style: IsleStyle, timeOfDay: TimeOfDay) {
        val resolved = IsleThemeResolver.resolve(style, timeOfDay)
        for (bucket in MaterialBucket.entries) {
            val mat = bucketMaterials[bucket] ?: continue
            val palette = resolved.buckets.getValue(bucket)
            val param = textures.bucketParam(style, bucket)
            mat.setBaseColor(palette.baseTint.toColor4(1f))
            if (param != null) {
                mat.setBaseColorTextureParameter(param)
                mat.setEmissiveTextureParameter(param)
            }
            mat.setEmissiveColor(palette.emissiveTint.toColor4(1f))
            mat.setRoughness(palette.roughness)
            mat.setMetallic(palette.metallic)
            if (bucket == MaterialBucket.WATER) {
                mat.setOpacity(palette.opacity)
            }
        }

        // Mist ribbon tint across Day / Dusk / Night
        mistRibbonMat?.apply {
            when (timeOfDay) {
                TimeOfDay.DAY -> {
                    setBaseColor(Color4(0.95f, 0.98f, 1.0f, 1.0f))
                    setOpacity(0.58f)
                }
                TimeOfDay.DUSK -> {
                    setBaseColor(Color4(1.0f, 0.78f, 0.54f, 1.0f))
                    setOpacity(0.64f)
                }
                TimeOfDay.NIGHT -> {
                    setBaseColor(Color4(0.56f, 0.72f, 0.96f, 1.0f))
                    setOpacity(0.48f)
                }
            }
        }

        // Petals (Day) / Amber motes (Dusk) / Golden fireflies (Night)
        petalsMat?.apply {
            when (timeOfDay) {
                TimeOfDay.DAY -> {
                    setBaseColor(Color4(1.0f, 0.78f, 0.84f, 1.0f))
                    setOpacity(0.55f)
                }
                TimeOfDay.DUSK -> {
                    setBaseColor(Color4(1.0f, 0.82f, 0.52f, 1.0f))
                    setOpacity(0.50f)
                }
                TimeOfDay.NIGHT -> {
                    setBaseColor(Color4(1.0f, 0.90f, 0.44f, 1.0f))
                    setOpacity(0.84f)
                }
            }
        }

        // Lantern halo & sky lanterns visibility
        val isNight = timeOfDay == TimeOfDay.NIGHT
        skyLanternsEntity?.components?.get<ModelComponent>()?.isVisible = isNight
        lanternHaloEntity?.components?.get<ModelComponent>()?.isVisible = (timeOfDay != TimeOfDay.DAY)
        lanternHaloMat?.setOpacity(if (isNight) 0.48f else 0.24f)

        // Studio 4-Light + Environment Lighting
        val l = resolved.lights
        baseVillageGlowIntensity = l.villageGlowIntensity
        envLightEntity?.components?.set(EnvironmentLightingSettingsComponent(l.envLightScale))
        keyLight?.components?.get<TransformComponent>()?.setEulerAngles(EulerAngles(l.keyPitchDeg, l.keyYawDeg, 0f))
        keyLight?.components?.set(DirectionalLightComponent(l.keyColor.toColor4(1f), l.keyIntensity, false))
        fillLight?.components?.set(DirectionalLightComponent(l.fillColor.toColor4(1f), l.fillIntensity, false))
        rimLight?.components?.set(PointLightComponent(l.rimColor.toColor4(1f), l.rimIntensity, 2.8f))
        villageGlowLight?.components?.set(
            PointLightComponent(l.villageGlowColor.toColor4(1f), l.villageGlowIntensity, l.villageGlowRadius),
        )
    }

    fun disposeAll() {
        fun safe(block: () -> Unit) {
            try {
                block()
            } catch (e: Exception) {
                Log.e(TAG, "Error releasing diorama ECS resource", e)
            }
        }
        safe { plaque?.removeFromParent() }
        plaque = null
        root = null
        layerPlaneEntity = null
        orbitBackdropEntity = null

        for (e in entities.asReversed()) safe {
            if (e.valid) {
                e.removeFromParent()
                e.destroy()
            }
        }
        entities.clear()
        bucketEntities.clear()
        uploadedBuckets.clear()
        cursorBeaconEntity = null
        cursorSpireEntity = null
        mistRibbonEntity = null
        skyLanternsEntity = null
        impactRippleEntity = null
        lanternHaloEntity = null
        petalsEntity = null
        cutawayRingEntity = null
        layerGridEntity = null
        envLightEntity = null
        keyLight = null
        fillLight = null
        rimLight = null
        villageGlowLight = null

        for (m in bucketMeshes.values) safe { if (m.valid) m.close() }
        bucketMeshes.clear()
        for (mat in bucketMaterials.values) safe { if (mat.valid) mat.close() }
        bucketMaterials.clear()
        textures.disposeAll()

        safe { cursorBeaconMesh?.takeIf { it.valid }?.close() }; cursorBeaconMesh = null
        safe { cursorBeaconMat?.takeIf { it.valid }?.close() }; cursorBeaconMat = null
        safe { cursorSpireMesh?.takeIf { it.valid }?.close() }; cursorSpireMesh = null
        safe { cursorSpireMat?.takeIf { it.valid }?.close() }; cursorSpireMat = null
        safe { mistRibbonMesh?.takeIf { it.valid }?.close() }; mistRibbonMesh = null
        safe { mistRibbonMat?.takeIf { it.valid }?.close() }; mistRibbonMat = null
        safe { skyLanternsMesh?.takeIf { it.valid }?.close() }; skyLanternsMesh = null
        safe { skyLanternsMat?.takeIf { it.valid }?.close() }; skyLanternsMat = null
        safe { impactRippleMesh?.takeIf { it.valid }?.close() }; impactRippleMesh = null
        safe { impactRippleMat?.takeIf { it.valid }?.close() }; impactRippleMat = null
        safe { lanternHaloMesh?.takeIf { it.valid }?.close() }; lanternHaloMesh = null
        safe { lanternHaloMat?.takeIf { it.valid }?.close() }; lanternHaloMat = null
        safe { petalsMesh?.takeIf { it.valid }?.close() }; petalsMesh = null
        safe { petalsMat?.takeIf { it.valid }?.close() }; petalsMat = null
        safe { cutawayRingMesh?.takeIf { it.valid }?.close() }; cutawayRingMesh = null
        safe { cutawayRingMat?.takeIf { it.valid }?.close() }; cutawayRingMat = null
        safe { layerGridMesh?.takeIf { it.valid }?.close() }; layerGridMesh = null
        safe { layerGridMat?.takeIf { it.valid }?.close() }; layerGridMat = null
        safe { layerBoxShape?.takeIf { it.valid }?.close() }; layerBoxShape = null
        safe { backdropBoxShape?.takeIf { it.valid }?.close() }; backdropBoxShape = null
        safe { physicsMaterial?.takeIf { it.valid }?.close() }; physicsMaterial = null
    }
}

@Composable
fun WindowContainerScope.IsleDioramaStage(modifier: Modifier = Modifier) {
    val state by IsleCraftStore.uiState.collectAsState()
    val context = LocalContext.current
    val navigator = LocalSpatialNavigator.current
    val holder = remember { DioramaSceneHolder() }

    var sceneReadyKey by remember { mutableIntStateOf(0) }
    var lastGestureEndMs by remember { mutableLongStateOf(0L) }
    var pendingTap by remember { mutableStateOf<PendingSpatialTap?>(null) }
    var toastVisible by remember { mutableStateOf(false) }
    var cursorVisible by remember { mutableStateOf(false) }
    var zenInitialized by remember { mutableStateOf(false) }

    LaunchedEffect(state.zenMode) {
        if (!zenInitialized) {
            zenInitialized = true
            return@LaunchedEffect
        }
        if (state.zenMode) {
            if (IsleWindow.BUILDER.mounted) IsleWindow.BUILDER.toggle(navigator)
            if (IsleWindow.GALLERY.mounted) IsleWindow.GALLERY.toggle(navigator)
        } else {
            if (!IsleWindow.BUILDER.mounted) IsleWindow.BUILDER.toggle(navigator)
            if (!IsleWindow.GALLERY.mounted) IsleWindow.GALLERY.toggle(navigator)
        }
    }

    // 2.5s auto-dismissing Oriental seal EvolutionToast on the 3D floating plaque
    LaunchedEffect(state.evolutionToastRevision) {
        val rev = state.evolutionToastRevision
        if (rev > 0L && state.evolutionToast != null) {
            toastVisible = true
            delay(2500L)
            toastVisible = false
            IsleCraftStore.dismissEvolutionToast(rev)
        } else {
            toastVisible = false
        }
    }

    // 2.6s auto-fading 3D Spatial Cursor Beacon
    LaunchedEffect(state.cursorRevision) {
        if (state.cursorRevision > 0L && state.cursor != null) {
            cursorVisible = true
            delay(2600L)
            cursorVisible = false
        } else {
            cursorVisible = false
        }
    }

    // Zero-recomposition adaptive ECS animation, inertia & camera lerp driver on Main thread
    // (30 Hz during camera lerp/inertia/rotate/ripple; 15 Hz calm ambient drift to cut idle IPC overhead)
    LaunchedEffect(holder) {
        val startMs = SystemClock.uptimeMillis()
        while (true) {
            val s = IsleCraftStore.uiState.value
            delay(if (holder.needsFastTick(s)) 33L else 66L)
            val nowMs = SystemClock.uptimeMillis()
            val animSec = (nowMs - startMs) * 0.001f
            if (holder.root != null) {
                holder.tickFrame(
                    state = IsleCraftStore.uiState.value,
                    animSec = animSec,
                    nowMs = nowMs,
                    cursorVisible = cursorVisible,
                )
            }
        }
    }

    DisposableEffect(holder) {
        onDispose {
            Log.i(TAG, "IsleDioramaStage disposing V1.1 7-bucket + living VFX ECS scene")
            IsleCraftStore.stopTimelapseIfRunning()
            holder.disposeAll()
        }
    }

    val showPlaqueToast = state.timelapseActive || (toastVisible && state.evolutionToast != null)
    val interactiveTarget = remember(sceneReadyKey) {
        val lp = holder.layerPlaneEntity
        val bg = holder.orbitBackdropEntity
        val rt = holder.root
        if (lp == null && bg == null && rt == null) null
        else TargetEntity.any { e -> e == lp || e == bg || e == rt }
    }

    val bothSideClosed = !IsleWindow.BUILDER.mounted && !IsleWindow.GALLERY.mounted

    Box(modifier) {
        SpatialView(
            modifier = Modifier
                .pointerInput(sceneReadyKey) {
                    detectSpatialDragGesture(
                        targetedToEntity = interactiveTarget,
                        context = context,
                        onDragEnd = {
                            holder.dragging = false
                            lastGestureEndMs = SystemClock.uptimeMillis()
                        },
                        onDrag = {
                            if (!holder.scaling) {
                                holder.dragging = true
                                pendingTap = null
                                holder.applyUserDrag(it.dragAmount.x, it.dragAmount.y)
                            }
                        },
                    )
                }
                .pointerInput(sceneReadyKey) {
                    detectSpatialScaleGesture(
                        targetedToEntity = interactiveTarget,
                        context = context,
                        onScaleStart = {
                            holder.scaling = true
                            holder.dragging = false
                            pendingTap = null
                        },
                        onScaleEnd = {
                            holder.scaling = false
                            lastGestureEndMs = SystemClock.uptimeMillis()
                        },
                        onScale = {
                            holder.applyUserScale(it.scaleValue)
                        },
                    )
                }
                .pointerInput(sceneReadyKey) {
                    detectSpatialTapGesture(
                        context,
                        interactiveTarget,
                    ) { tap ->
                        if (!holder.scaling && !holder.dragging && SystemClock.uptimeMillis() - lastGestureEndMs > 120L) {
                            pendingTap = PendingSpatialTap(tap.position, tap.targetEntity)
                        }
                    }
                },
            initial = { content, attachments ->
                try {
                    holder.create(state) { content.addEntity(it) }
                    sceneReadyKey++
                    holder.plaque = attachments.entity(PLAQUE_ATTACHMENT)?.apply {
                        components.get<TransformComponent>()?.apply {
                            setPosition(Vector3(0f, 0.382f, 0.34f))
                            setScaleVector(uniform(1.12f))
                        }
                        content.addEntity(this)
                    }
                    Log.i(
                        TAG,
                        "Diorama V1.1 initialized: buckets=7 vfx=9 lights=4+env rawMesh=${holder.rawMeshSupported} verts=${state.renderBuildResult.metrics.totalVertices} tris=${state.renderBuildResult.metrics.totalTriangles}",
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "FATAL initializing IsleDioramaStage", e)
                    holder.disposeAll()
                }
            },
            update = { content, _ ->
                try {
                    val tx = holder.root?.components?.get(TransformComponent::class.java) ?: return@SpatialView
                    holder.syncMeshIfNeeded(state)
                    holder.syncThemeIfNeeded(state)
                    holder.triggerImpactRippleIfNeeded(state)
                    holder.syncLayerPlaneIfNeeded(
                        selectedLayer = state.selectedLayer,
                        cutawayEnabled = state.cutawayEnabled,
                        showGrid = (state.cursor?.isHover == true) || cursorVisible,
                    )

                    if (holder.lastCameraRevision != state.cameraRevision) {
                        holder.lastCameraRevision = state.cameraRevision
                        holder.startCameraLerp(state.cameraPreset)
                    }

                    val tap = pendingTap
                    if (tap != null) {
                        pendingTap = null
                        val hitScene = content.convertPosition(
                            Vector3(tap.position.x, tap.position.y, tap.position.z),
                            ViewCoordinateSpace.Global,
                            content.localSpatialCoordinateSpace,
                        )
                        val delta = Vector3(
                            hitScene.x - tx.position.x,
                            hitScene.y - tx.position.y,
                            hitScene.z - tx.position.z,
                        )
                        val invRot = tx.quaternion.normalize().conjugate()
                        val unrot = invRot.rotateVector(delta)
                        val totalScale = (STAGE_BASE_SCALE * holder.userScale).coerceAtLeast(0.1f)
                        val invScale = 1f / totalScale
                        val hitLocalX = unrot.x * invScale
                        val hitLocalY = unrot.y * invScale
                        val hitLocalZ = unrot.z * invScale

                        // Direct 0-parallax hit on the active horizontal layer plane collider!
                        val hitLayerPlane = (tap.hitEntity == holder.layerPlaneEntity)
                        val finalX: Float
                        val finalZ: Float
                        if (hitLayerPlane) {
                            finalX = hitLocalX
                            finalZ = hitLocalZ
                        } else {
                            // Backdrop hit fallback: project along view ray onto active layer plane
                            val viewDirLocal = invRot.rotateVector(Vector3(0f, 0f, -1f))
                            val targetLocalY = (state.selectedLayer + 0.5f) * IsleSpec.CELL_SIZE
                            if (abs(viewDirLocal.y) > 0.16f) {
                                val t = (targetLocalY - hitLocalY) / viewDirLocal.y
                                if (abs(t) <= 0.85f) {
                                    finalX = hitLocalX + viewDirLocal.x * t
                                    finalZ = hitLocalZ + viewDirLocal.z * t
                                } else {
                                    finalX = hitLocalX
                                    finalZ = hitLocalZ
                                }
                            } else {
                                finalX = hitLocalX
                                finalZ = hitLocalZ
                            }
                        }

                        val rawGx = (finalX / IsleSpec.CELL_SIZE + 4.5f).roundToInt()
                        val rawGz = (finalZ / IsleSpec.CELL_SIZE + 4.5f).roundToInt()
                        if (state.centerTapMode == CenterTapMode.CYCLE_TIME) {
                            val cx = rawGx.coerceIn(0, IsleSpec.GRID_W - 1)
                            val cz = rawGz.coerceIn(0, IsleSpec.GRID_D - 1)
                            Log.i(TAG, "event=spatial_tap mode=cycle_time directPlane=$hitLayerPlane cell=($cx,${state.selectedLayer},$cz)")
                            IsleCraftStore.onSpatialIslandTap(cx, cz)
                        } else if (rawGx in 0 until IsleSpec.GRID_W && rawGz in 0 until IsleSpec.GRID_D) {
                            Log.i(TAG, "event=spatial_tap mode=build directPlane=$hitLayerPlane cell=($rawGx,${state.selectedLayer},$rawGz)")
                            IsleCraftStore.onSpatialIslandTap(rawGx, rawGz)
                        } else {
                            Log.i(TAG, "event=spatial_tap_miss directPlane=$hitLayerPlane raw=($rawGx,$rawGz) layer=${state.selectedLayer}")
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error updating IsleDioramaStage", e)
                }
            },
            attachments = {
                AttachmentPanel(id = PLAQUE_ATTACHMENT) {
                    DioramaTopPlaque(state = state, showToast = showPlaqueToast)
                }
            },
        )

        // Sleek V1.1 Single-Row 8-Button Center Toolbar (plus contextual L0-L5 stepper ONLY when Cutaway is active)
        Toolbar(
            contentConfiguration = ToolbarDefaults.contentConfiguration(
                enableMaterial = false,
                backgroundColor = GardenPalette.panelBg,
                cornerSize = 18.dp,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            ),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.cutawayEnabled) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GardenText("剖面切层", color = GardenPalette.amber, size = 13.sp, bold = true)
                        for (y in 0 until IsleSpec.GRID_H) {
                            GardenChip(
                                label = "L$y",
                                active = state.selectedLayer == y,
                                accent = GardenPalette.amber,
                                accentFill = GardenPalette.amberDeep,
                                compact = true,
                            ) { IsleCraftStore.setLayer(y) }
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GardenChip(
                        label = "天光·${state.timeOfDay.titleZh}",
                        active = state.timeOfDay != TimeOfDay.DAY,
                        accent = GardenPalette.amber,
                        accentFill = GardenPalette.amberDeep,
                    ) { IsleCraftStore.cycleTimeOfDay() }

                    GardenChip(
                        label = "视角·${state.cameraPreset.titleZh}",
                        active = false,
                    ) { IsleCraftStore.cycleCameraPreset() }

                    GardenChip(
                        label = if (state.autoRotate) "暂停自转" else "360°自转",
                        active = state.autoRotate,
                        accent = GardenPalette.amber,
                        accentFill = GardenPalette.amberDeep,
                    ) { IsleCraftStore.toggleAutoRotate() }

                    GardenChip(
                        label = if (state.cutawayEnabled) "退出剖面" else "剖面透视",
                        active = state.cutawayEnabled,
                        accent = GardenPalette.amber,
                        accentFill = GardenPalette.amberDeep,
                    ) { IsleCraftStore.toggleCutaway() }

                    GardenChip(
                        label = if (state.timelapseActive) "停止演进" else "筑境演进",
                        active = state.timelapseActive,
                        accent = GardenPalette.vermilion,
                        accentFill = GardenPalette.vermilionDeep,
                    ) { IsleCraftStore.startOrStopTimelapse() }

                    GardenChip(
                        label = "灵感一笔",
                        active = state.discoveryHint != null && state.firstBridgeGuide.active,
                        accent = GardenPalette.jade,
                        accentFill = GardenPalette.jadeDeep,
                    ) { IsleCraftStore.triggerInspirationSpark() }

                    GardenChip(
                        label = if (state.soundMuted) "静音" else "五声",
                        active = !state.soundMuted,
                        accent = GardenPalette.jade,
                        accentFill = GardenPalette.jadeDeep,
                    ) { IsleCraftStore.toggleMute() }

                    GardenChip(
                        label = if (bothSideClosed) "展开侧窗" else "纯享",
                        active = bothSideClosed,
                        accent = GardenPalette.jade,
                        accentFill = GardenPalette.jadeDeep,
                    ) {
                        IsleCraftStore.toggleZenMode(!bothSideClosed)
                    }
                }
            }
        }
    }
}

@Composable
private fun DioramaTopPlaque(state: IsleCraftUiState, showToast: Boolean) {
    val m = state.buildResult.metrics
    val unlocked = state.cardStatuses.count { it.completed }
    val toast = state.evolutionToast
    val activeHint = state.discoveryHint
    val showHintPill = !(showToast && toast != null) && activeHint != null && !state.timelapseActive

    Column(
        modifier = Modifier
            .clip(CardShape)
            .background(GardenPalette.panelBg)
            .border(
                1.dp,
                if ((showToast && toast != null) || showHintPill) GardenPalette.amber else GardenPalette.borderSubtle,
                CardShape,
            )
            .padding(horizontal = 16.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GardenText("浮岛筑境 · ${state.islandName}", color = GardenPalette.jade, size = 16.sp, bold = true)
            GardenText("${state.style.titleZh} · ${state.timeOfDay.titleZh}", color = GardenPalette.amber, size = 14.sp, bold = true)
            if (state.cutawayEnabled) {
                Box(
                    modifier = Modifier
                        .clip(PillShape)
                        .background(GardenPalette.amberDeep)
                        .border(1.dp, GardenPalette.amber, PillShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    GardenText("剖面 L0–L${state.selectedLayer}", color = GardenPalette.amber, size = 12.sp, bold = true)
                }
            }
            GardenText(
                "${m.archBridgeCount} 拱桥 · ${m.evolvedPavilionCount} 亭阁 · 印章 $unlocked/8",
                color = GardenPalette.inkPrimary,
                size = 13.sp,
                bold = true,
            )
        }

        if (showToast && toast != null) {
            val isSeal = toast.isCardUnlock || state.timelapseActive
            Row(
                modifier = Modifier
                    .clip(PillShape)
                    .background(if (isSeal) GardenPalette.vermilionDeep else GardenPalette.jadeDeep)
                    .border(
                        1.dp,
                        if (isSeal) GardenPalette.vermilion else GardenPalette.jade,
                        PillShape,
                    )
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GardenText(
                    toast.badgeZh,
                    color = if (isSeal) GardenPalette.amber else GardenPalette.jade,
                    size = 12.sp,
                    bold = true,
                )
                GardenText(
                    toast.headlineZh,
                    color = GardenPalette.inkPrimary,
                    size = 14.sp,
                    bold = true,
                )
                GardenText(
                    toast.detailZh,
                    color = GardenPalette.inkSoft,
                    size = 12.sp,
                )
            }
        } else if (showHintPill) {
            val hint = activeHint ?: return@Column
            Row(
                modifier = Modifier
                    .clip(PillShape)
                    .background(GardenPalette.amberDeep)
                    .border(1.dp, GardenPalette.amber, PillShape)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GardenText(hint.badgeZh, color = GardenPalette.amber, size = 12.sp, bold = true)
                GardenText("「${hint.titleZh}」", color = GardenPalette.inkPrimary, size = 14.sp, bold = true)
                GardenText(hint.instructionZh, color = GardenPalette.inkSoft, size = 12.sp)
            }
        }
    }
}
