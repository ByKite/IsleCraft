package com.bykite.islecraft.spatial

import android.graphics.Bitmap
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
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.geometry.Rotation3D
import com.pico.spatial.ui.foundation.geometry.RotationAxis3D
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialScaleGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.geometry.Offset3D
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.WindowContainerScope
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import com.bykite.islecraft.audio.IsleSoundEngine

private const val TAG = "IsleCraft3D"
private const val PLAQUE_ATTACHMENT = "isle_plaque_badge"
private const val STAGE_BASE_SCALE = 1.56f
private const val STAGE_ORIGIN_Y = -0.10f

private fun uniform(v: Float) = Vector3(v, v, v)
private fun Rgb.toColor4(alpha: Float = 1f) = Color4(r, g, b, alpha)

/**
 * Generates a crisp 64x4 4-band procedural palette ramp texture (16 px per color stop).
 * Marked global via toGlobal() so switching styles never auto-closes cached textures.
 */
private fun buildPaletteTexture(palette: BucketPalette): TextureResource {
    val width = 64
    val height = 4
    val stops = palette.stops()
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
        val row = y * width
        for (x in 0 until width) {
            val stopIdx = (x / 16).coerceIn(0, 3)
            pixels[row + x] = stops[stopIdx].toArgbInt(255)
        }
    }
    val bmp = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    return try {
        TextureResource.create(bmp).apply { toGlobal() }
    } finally {
        bmp.recycle()
    }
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
 * Holds 7 persistent ModelEntity material buckets + 3 persistent ambient/cursor entities
 * (3D construction beacon, orbiting Oriental cloud ribbons, night-only rising sky lanterns).
 * Zero per-voxel or per-frame entity/mesh/texture creation or destruction.
 */
private class DioramaSceneHolder {
    var root: Entity? = null
    var plaque: Entity? = null

    private val entities = mutableListOf<Entity>()
    private val bucketEntities = LinkedHashMap<MaterialBucket, ModelEntity>()
    private val bucketMeshes = LinkedHashMap<MaterialBucket, MeshResource>()
    private val bucketMaterials = LinkedHashMap<MaterialBucket, PhysicallyBasedMaterial>()
    private val styleTextures = HashMap<Pair<IsleStyle, MaterialBucket>, TextureResource>()

    // 3 persistent auxiliary entities pre-allocated once in create(), freed in disposeAll()
    private var cursorBeaconEntity: ModelEntity? = null
    private var cursorBeaconMesh: MeshResource? = null
    private var cursorBeaconMat: UnlitMaterial? = null

    private var cloudRingEntity: ModelEntity? = null
    private var cloudRingMesh: MeshResource? = null
    private var cloudRingMat: PhysicallyBasedMaterial? = null

    private var skyLanternsEntity: ModelEntity? = null
    private var skyLanternsMesh: MeshResource? = null
    private var skyLanternsMat: UnlitMaterial? = null

    private var keyLight: Entity? = null
    private var rimLight: Entity? = null
    private var villageGlowLight: Entity? = null
    private var baseVillageGlowIntensity: Float = 0.35f
    private var collisionShape: ShapeResource? = null
    private var physicsMaterial: PhysicsMaterialResource? = null

    private val bounds = BoundingBox(Vector3(-0.55f, -0.45f, -0.55f), Vector3(0.55f, 0.55f, 0.55f))
    private val ambientBounds = BoundingBox(Vector3(-0.68f, -0.55f, -0.68f), Vector3(0.68f, 0.78f, 0.68f))

    var lastMeshRevision: Long = -1L
    var lastThemeRevision: Long = -1L
    var lastCameraRevision: Long = -1L
    var lastCursorRevision: Long = -1L
    var userRotated: Boolean = false

    fun create(state: IsleCraftUiState, addEntity: (Entity) -> Unit) {
        val sceneRoot = Entity().apply {
            components.set(
                TransformComponent(
                    Vector3(0f, STAGE_ORIGIN_Y, 0f),
                    EulerAngles(state.cameraPreset.pitchDeg, state.cameraPreset.yawDeg, 0f),
                    uniform(STAGE_BASE_SCALE),
                ),
            )
        }
        root = sceneRoot
        entities.add(sceneRoot)

        // Pre-create all 3 styles x 7 buckets tiny 64x4 textures once (~21 KB total)
        for (style in IsleStyle.entries) {
            val resolved = IsleThemeResolver.resolve(style, TimeOfDay.DAY)
            for (bucket in MaterialBucket.entries) {
                val tex = buildPaletteTexture(resolved.buckets.getValue(bucket))
                styleTextures[style to bucket] = tex
            }
        }

        // 1) Strictly 7 persistent ModelEntity material buckets (register before configuring so partial init never leaks)
        for (bucket in MaterialBucket.entries) {
            val data = state.renderBuildResult.bucket(bucket)
            val meshRes = MeshResource.createWithMeshModel(
                toSdkMeshModel(data),
                bounds,
                "isle_bucket_${bucket.id}",
            ).also { bucketMeshes[bucket] = it }
            meshRes.toGlobal()

            val mat = PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).also { bucketMaterials[bucket] = it }
            mat.toGlobal()
            mat.setCullingMode(MaterialCullingMode.NONE)

            val modelEntity = ModelEntity(meshRes, mat).also {
                entities.add(it)
                bucketEntities[bucket] = it
            }
            modelEntity.components.set(TransformComponent())
            modelEntity.components.get<ModelComponent>()?.isVisible = !data.isEmpty
            sceneRoot.addChild(modelEntity)
        }
        lastMeshRevision = state.meshRevision

        // 2) Persistent 3D Spatial Cursor Beacon (1 ModelEntity, transform + visibility only)
        val beaconData = IsleAmbientMeshes.buildCursorBeaconMesh()
        val beaconMesh = MeshResource.createWithMeshModel(
            toSdkMeshModel(beaconData),
            bounds,
            "isle_cursor_beacon",
        ).also { cursorBeaconMesh = it }
        beaconMesh.toGlobal()
        val beaconMat = UnlitMaterial.create(BlendingMode.OPAQUE).also { cursorBeaconMat = it }
        beaconMat.toGlobal()
        beaconMat.setCullingMode(MaterialCullingMode.NONE)
        beaconMat.setBaseColor(Color4(0.32f, 0.92f, 0.80f, 1.0f))
        val beaconEnt = ModelEntity(beaconMesh, beaconMat).also {
            entities.add(it)
            cursorBeaconEntity = it
        }
        beaconEnt.components.set(TransformComponent())
        beaconEnt.components.get<ModelComponent>()?.isVisible = false
        sceneRoot.addChild(beaconEnt)

        // 3) Persistent Oriental Cloud Ribbons (1 batched ModelEntity for 2 negative-space cloud bands)
        val cloudData = IsleAmbientMeshes.buildCloudRingMesh()
        val cloudMesh = MeshResource.createWithMeshModel(
            toSdkMeshModel(cloudData),
            ambientBounds,
            "isle_cloud_ring",
        ).also { cloudRingMesh = it }
        cloudMesh.toGlobal()
        val cloudMat = PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).also { cloudRingMat = it }
        cloudMat.toGlobal()
        cloudMat.setCullingMode(MaterialCullingMode.NONE)
        cloudMat.setRoughness(0.86f)
        cloudMat.setMetallic(0f)
        val cloudEnt = ModelEntity(cloudMesh, cloudMat).also {
            entities.add(it)
            cloudRingEntity = it
        }
        cloudEnt.components.set(TransformComponent())
        cloudEnt.components.get<ModelComponent>()?.isVisible = true
        sceneRoot.addChild(cloudEnt)

        // 4) Persistent Night-Exclusive Rising Kongming Sky Lanterns (1 batched ModelEntity for 5 lanterns)
        val lanternData = IsleAmbientMeshes.buildSkyLanternsMesh()
        val lanternMesh = MeshResource.createWithMeshModel(
            toSdkMeshModel(lanternData),
            ambientBounds,
            "isle_sky_lanterns",
        ).also { skyLanternsMesh = it }
        lanternMesh.toGlobal()
        val lanternMat = UnlitMaterial.create(BlendingMode.OPAQUE).also { skyLanternsMat = it }
        lanternMat.toGlobal()
        lanternMat.setCullingMode(MaterialCullingMode.NONE)
        lanternMat.setBaseColor(Color4(1.0f, 0.79f, 0.36f, 1.0f))
        val lanternEnt = ModelEntity(lanternMesh, lanternMat).also {
            entities.add(it)
            skyLanternsEntity = it
        }
        lanternEnt.components.set(TransformComponent())
        lanternEnt.components.get<ModelComponent>()?.isVisible = (state.timeOfDay == TimeOfDay.NIGHT)
        sceneRoot.addChild(lanternEnt)

        // 3 persistent atmospheric lights (register before adding so partial init always disposes cleanly)
        val key = Entity().also { keyLight = it; entities.add(it) }.apply {
            components.set(TransformComponent(Vector3(0.75f, 0.95f, 0.85f), EulerAngles(-46f, 34f, 0f), uniform(1f)))
            components.set(DirectionalLightComponent(Color4(1f, 0.97f, 0.90f, 1f), 1.48f))
        }
        val rim = Entity().also { rimLight = it; entities.add(it) }.apply {
            components.set(TransformComponent(Vector3(-0.75f, 0.55f, -0.75f), EulerAngles(0f, 0f, 0f), uniform(1f)))
            components.set(PointLightComponent(Color4(0.62f, 0.86f, 1f, 1f), 0.95f, 2.8f))
        }
        val glow = Entity().also { villageGlowLight = it; entities.add(it) }.apply {
            components.set(TransformComponent(Vector3(0f, 0.14f, 0.08f), EulerAngles(0f, 0f, 0f), uniform(1f)))
            components.set(PointLightComponent(Color4(1f, 0.68f, 0.28f, 1f), 0.35f, 2.0f))
        }
        addEntity(key)
        addEntity(rim)
        addEntity(glow)

        // Interactable collision sphere for smooth spatial drag, pinch scale & direct island tap
        val shape = ShapeResource.createSphere(0.46f).also { collisionShape = it }
        val phys = PhysicsMaterialResource().also { physicsMaterial = it }
        sceneRoot.components.set(InteractableComponent())
        sceneRoot.components.set(CollisionComponent(collisionShape = listOf(shape), physicsMaterial = phys))
        addEntity(sceneRoot)

        applyTheme(state.style, state.timeOfDay)
        lastThemeRevision = state.themeRevision
        lastCameraRevision = state.cameraRevision
    }

    fun syncMeshIfNeeded(state: IsleCraftUiState) {
        if (lastMeshRevision == state.meshRevision) return
        val uploadStartNs = java.lang.System.nanoTime()
        var allUploaded = true
        for (bucket in MaterialBucket.entries) {
            val data = state.renderBuildResult.bucket(bucket)
            val meshRes = bucketMeshes[bucket] ?: continue
            val entity = bucketEntities[bucket] ?: continue
            val uploaded = meshRes.replaceWithMeshModel(toSdkMeshModel(data), bounds)
            if (!uploaded) {
                allUploaded = false
                Log.e(TAG, "replaceWithMeshModel returned false for bucket=${bucket.id}")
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
        if (allUploaded) {
            lastMeshRevision = state.meshRevision
        }
        Log.i(
            TAG,
            String.format(
                Locale.US,
                "event=mesh_sync rev=%d tris=%d kotlin_rebuild_ms=%.3f sdk_upload_ms=%.3f e2e_update_ms=%.3f cutaway=%b timelapse=%b",
                state.meshRevision,
                state.renderBuildResult.metrics.totalTriangles,
                kotlinRebuildMs,
                sdkUploadMs,
                e2eUpdateMs,
                state.cutawayEnabled,
                state.timelapseActive,
            ),
        )
        IsleCraftStore.recordMeshUploadTelemetry(sdkUploadMs, e2eUpdateMs)
    }

    fun syncThemeIfNeeded(state: IsleCraftUiState) {
        if (lastThemeRevision == state.themeRevision) return
        applyTheme(state.style, state.timeOfDay)
        lastThemeRevision = state.themeRevision
    }

    fun syncCursor(cursor: SpatialCursorState?, visible: Boolean, animSec: Float) {
        val ent = cursorBeaconEntity ?: return
        val model = ent.components.get<ModelComponent>()
        if (cursor == null || !visible) {
            model?.isVisible = false
            return
        }
        val s = IsleSpec.CELL_SIZE
        val cx = (cursor.x - 4.5f) * s
        val cy = cursor.y * s
        val cz = (cursor.z - 4.5f) * s
        val pulse = 1.0f + 0.045f * sin(animSec * 6.5f)
        ent.components.get<TransformComponent>()?.apply {
            setPosition(Vector3(cx, cy, cz))
            setScaleVector(uniform(pulse))
        }
        val color = when {
            cursor.isErase -> Color4(0.95f, 0.38f, 0.30f, 0.92f)
            cursor.isLayerFocus -> Color4(1.0f, 0.78f, 0.36f, 0.88f)
            else -> Color4(0.32f, 0.88f, 0.76f, 0.92f)
        }
        cursorBeaconMat?.setBaseColor(color)
        model?.isVisible = true
    }

    fun animateLivingAtmosphere(timeOfDay: TimeOfDay, animSec: Float) {
        // Gentle drifting Oriental cloud ribbons around the floating rock base
        cloudRingEntity?.components?.get<TransformComponent>()?.apply {
            val yawDeg = (animSec * 5.5f) % 360f
            val bobY = 0.008f * sin(animSec * 0.75f)
            setPosition(Vector3(0f, bobY, 0f))
            setEulerAngles(EulerAngles(0f, yawDeg, 0f))
        }

        // Night-exclusive rising Kongming sky lanterns + gentle warm lantern breathing light
        val isNight = timeOfDay == TimeOfDay.NIGHT
        skyLanternsEntity?.components?.get<ModelComponent>()?.isVisible = isNight
        if (isNight) {
            val cycle = (animSec * 0.075f) % 1.0f
            val riseY = -0.02f + cycle * 0.14f
            val swayX = 0.008f * sin(animSec * 0.9f)
            val swayZ = 0.008f * sin(animSec * 0.7f + 1.2f)
            val yawDeg = (animSec * 7.2f) % 360f
            skyLanternsEntity?.components?.get<TransformComponent>()?.apply {
                setPosition(Vector3(swayX, riseY, swayZ))
                setEulerAngles(EulerAngles(0f, yawDeg, 0f))
            }
            val breath = 0.90f + 0.14f * sin(animSec * 1.8f)
            villageGlowLight?.components?.get<PointLightComponent>()?.intensity = baseVillageGlowIntensity * breath
        }
    }

    private fun applyTheme(style: IsleStyle, timeOfDay: TimeOfDay) {
        val resolved = IsleThemeResolver.resolve(style, timeOfDay)
        for (bucket in MaterialBucket.entries) {
            val mat = bucketMaterials[bucket] ?: continue
            val palette = resolved.buckets.getValue(bucket)
            val tex = styleTextures[style to bucket]
            mat.setBaseColor(palette.baseTint.toColor4(1f))
            if (tex != null) {
                mat.setBaseColorTexture(tex)
                mat.setEmissiveTexture(tex)
            }
            mat.setEmissiveColor(palette.emissiveTint.toColor4(1f))
            mat.setRoughness(palette.roughness)
            mat.setMetallic(palette.metallic)
        }

        // Cloud ribbon palette shifts cleanly across Day (misty ivory) / Dusk (amber gold) / Night (moonlight silver-blue)
        cloudRingMat?.apply {
            when (timeOfDay) {
                TimeOfDay.DAY -> {
                    setBaseColor(Color4(0.94f, 0.97f, 1.0f, 1.0f))
                    setEmissiveColor(Color4(0.55f, 0.62f, 0.68f, 1.0f))
                }
                TimeOfDay.DUSK -> {
                    setBaseColor(Color4(1.0f, 0.78f, 0.54f, 1.0f))
                    setEmissiveColor(Color4(0.62f, 0.36f, 0.18f, 1.0f))
                }
                TimeOfDay.NIGHT -> {
                    setBaseColor(Color4(0.58f, 0.72f, 0.94f, 1.0f))
                    setEmissiveColor(Color4(0.24f, 0.36f, 0.58f, 1.0f))
                }
            }
        }
        skyLanternsEntity?.components?.get<ModelComponent>()?.isVisible = (timeOfDay == TimeOfDay.NIGHT)

        val l = resolved.lights
        baseVillageGlowIntensity = l.villageGlowIntensity
        keyLight?.components?.get<TransformComponent>()?.setEulerAngles(EulerAngles(l.keyPitchDeg, l.keyYawDeg, 0f))
        keyLight?.components?.set(DirectionalLightComponent(l.keyColor.toColor4(1f), l.keyIntensity))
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
        root = null
        for (e in entities.asReversed()) safe {
            if (e.valid) {
                e.removeFromParent()
                e.destroy()
            }
        }
        entities.clear()
        bucketEntities.clear()
        cursorBeaconEntity = null
        cloudRingEntity = null
        skyLanternsEntity = null
        for (m in bucketMeshes.values) safe { if (m.valid) m.close() }
        bucketMeshes.clear()
        for (mat in bucketMaterials.values) safe { if (mat.valid) mat.close() }
        bucketMaterials.clear()
        for (tex in styleTextures.values) safe { if (tex.valid) tex.close() }
        styleTextures.clear()
        safe { cursorBeaconMesh?.takeIf { it.valid }?.close() }; cursorBeaconMesh = null
        safe { cursorBeaconMat?.takeIf { it.valid }?.close() }; cursorBeaconMat = null
        safe { cloudRingMesh?.takeIf { it.valid }?.close() }; cloudRingMesh = null
        safe { cloudRingMat?.takeIf { it.valid }?.close() }; cloudRingMat = null
        safe { skyLanternsMesh?.takeIf { it.valid }?.close() }; skyLanternsMesh = null
        safe { skyLanternsMat?.takeIf { it.valid }?.close() }; skyLanternsMat = null
        safe { collisionShape?.takeIf { it.valid }?.close() }; collisionShape = null
        safe { physicsMaterial?.takeIf { it.valid }?.close() }; physicsMaterial = null
    }
}

@Composable
fun WindowContainerScope.IsleDioramaStage(modifier: Modifier = Modifier) {
    val state by IsleCraftStore.uiState.collectAsState()
    val context = LocalContext.current
    val navigator = LocalSpatialNavigator.current
    val holder = remember { DioramaSceneHolder() }

    var userScale by remember { mutableFloatStateOf(1f) }
    var scaleDirty by remember { mutableStateOf(false) }
    var dragDelta by remember { mutableStateOf(Offset3D.Zero) }
    var dragging by remember { mutableStateOf(false) }
    var lastGestureEndMs by remember { mutableLongStateOf(0L) }
    var pendingTapPos by remember { mutableStateOf<Offset3D?>(null) }
    var scaling by remember { mutableStateOf(false) }
    var animTick by remember { mutableLongStateOf(0L) }
    var lastAnimTick by remember { mutableLongStateOf(0L) }
    var rootEntity by remember { mutableStateOf<Entity?>(null) }
    var toastVisible by remember { mutableStateOf(false) }
    var cursorVisible by remember { mutableStateOf(false) }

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

    // 2.6s auto-fading 3D Spatial Cursor Beacon linked to left-window layer/grid or center tap
    LaunchedEffect(state.cursorRevision) {
        if (state.cursorRevision > 0L && state.cursor != null) {
            cursorVisible = true
            delay(2600L)
            cursorVisible = false
        } else {
            cursorVisible = false
        }
    }

    // Single lightweight 20 Hz ambient ticker driving auto-rotate, cloud orbit, night lanterns & glow breathing
    LaunchedEffect(Unit) {
        while (true) {
            delay(50L)
            animTick++
        }
    }

    DisposableEffect(holder) {
        onDispose {
            Log.i(TAG, "IsleDioramaStage disposing 7-bucket + 3-ambient ECS scene")
            IsleCraftStore.stopTimelapseIfRunning()
            IsleSoundEngine.release()
            rootEntity = null
            holder.disposeAll()
        }
    }

    val showPlaqueToast = state.timelapseActive || (toastVisible && state.evolutionToast != null)

    Box(modifier) {
        SpatialView(
            modifier = Modifier
                .pointerInput(rootEntity) {
                    detectSpatialDragGesture(
                        targetedToEntity = rootEntity?.let { TargetEntity.hit(it) },
                        context = context,
                        onDragEnd = {
                            dragging = false
                            lastGestureEndMs = SystemClock.uptimeMillis()
                        },
                        onDrag = {
                            if (!scaling) {
                                dragging = true
                                pendingTapPos = null
                                dragDelta += it.dragAmount
                            }
                        },
                    )
                }
                .pointerInput(rootEntity) {
                    detectSpatialScaleGesture(
                        targetedToEntity = rootEntity?.let { TargetEntity.hit(it) },
                        context = context,
                        onScaleStart = {
                            scaling = true
                            dragging = false
                            pendingTapPos = null
                            dragDelta = Offset3D.Zero
                        },
                        onScaleEnd = {
                            scaling = false
                            lastGestureEndMs = SystemClock.uptimeMillis()
                        },
                        onScale = {
                            userScale = (userScale * it.scaleValue).coerceIn(0.60f, 1.60f)
                            scaleDirty = true
                        },
                    )
                }
                .pointerInput(rootEntity) {
                    detectSpatialTapGesture(
                        context,
                        rootEntity?.let { TargetEntity.hit(it) },
                    ) { tap ->
                        if (!scaling && !dragging && SystemClock.uptimeMillis() - lastGestureEndMs > 120L) {
                            pendingTapPos = tap.position
                        }
                    }
                },
            initial = { content, attachments ->
                try {
                    holder.create(state) { content.addEntity(it) }
                    rootEntity = holder.root
                    holder.plaque = attachments.entity(PLAQUE_ATTACHMENT)?.apply {
                        components.get<TransformComponent>()?.apply {
                            setPosition(Vector3(0f, 0.425f, 0.34f))
                            setScaleVector(uniform(1.14f))
                        }
                        content.addEntity(this)
                    }
                    Log.i(
                        TAG,
                        "Diorama initialized: buckets=7 ambient=3 verts=${state.renderBuildResult.metrics.totalVertices} tris=${state.renderBuildResult.metrics.totalTriangles}",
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

                    val tapPos = pendingTapPos
                    if (tapPos != null) {
                        pendingTapPos = null
                        val hitScene = content.convertPosition(
                            Vector3(tapPos.x, tapPos.y, tapPos.z),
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
                        val totalScale = (STAGE_BASE_SCALE * userScale).coerceAtLeast(0.1f)
                        val invScale = 1f / totalScale
                        // Project hit from sphere surface along view ray (-Z) onto selected construction layer plane
                        val viewDirLocal = invRot.rotateVector(Vector3(0f, 0f, -1f))
                        val localHitX: Float
                        val localHitZ: Float
                        val targetLocalY = (state.selectedLayer + 0.5f) * IsleSpec.CELL_SIZE
                        val hitLocalX0 = unrot.x * invScale
                        val hitLocalY0 = unrot.y * invScale
                        val hitLocalZ0 = unrot.z * invScale
                        if (abs(viewDirLocal.y) > 0.18f) {
                            val t = (targetLocalY - hitLocalY0) / viewDirLocal.y
                            if (abs(t) <= 0.70f) {
                                localHitX = hitLocalX0 + viewDirLocal.x * t
                                localHitZ = hitLocalZ0 + viewDirLocal.z * t
                            } else {
                                localHitX = hitLocalX0
                                localHitZ = hitLocalZ0
                            }
                        } else {
                            localHitX = hitLocalX0
                            localHitZ = hitLocalZ0
                        }
                        val rawGx = (localHitX / IsleSpec.CELL_SIZE + 4.5f).roundToInt()
                        val rawGz = (localHitZ / IsleSpec.CELL_SIZE + 4.5f).roundToInt()
                        if (state.centerTapMode == CenterTapMode.CYCLE_TIME) {
                            val cx = rawGx.coerceIn(0, IsleSpec.GRID_W - 1)
                            val cz = rawGz.coerceIn(0, IsleSpec.GRID_D - 1)
                            Log.i(TAG, "event=spatial_tap mode=cycle_time cell=($cx,${state.selectedLayer},$cz)")
                            IsleCraftStore.onSpatialIslandTap(cx, cz)
                        } else if (rawGx in 0 until IsleSpec.GRID_W && rawGz in 0 until IsleSpec.GRID_D) {
                            Log.i(TAG, "event=spatial_tap mode=build cell=($rawGx,${state.selectedLayer},$rawGz)")
                            IsleCraftStore.onSpatialIslandTap(rawGx, rawGz)
                        } else {
                            Log.i(TAG, "event=spatial_tap_miss raw=($rawGx,$rawGz) layer=${state.selectedLayer}")
                        }
                    }

                    if (holder.lastCameraRevision != state.cameraRevision) {
                        holder.lastCameraRevision = state.cameraRevision
                        holder.userRotated = false
                        tx.setEulerAngles(EulerAngles(state.cameraPreset.pitchDeg, state.cameraPreset.yawDeg, 0f))
                        tx.setPosition(Vector3(0f, STAGE_ORIGIN_Y, 0f))
                        userScale = 1f
                        tx.setScaleVector(uniform(STAGE_BASE_SCALE))
                        dragDelta = Offset3D.Zero
                        scaleDirty = false
                    }

                    if (dragDelta != Offset3D.Zero) {
                        val d = Vector3(dragDelta.x, dragDelta.y, dragDelta.z)
                        dragDelta = Offset3D.Zero
                        val len = hypot(d.x, d.y)
                        if (len > 1e-4f) {
                            val rot = Rotation3D(
                                degree = (len * 95f).coerceAtMost(12f),
                                axis = RotationAxis3D(-d.y / len, d.x / len, 0f),
                                pivot = NormalizedPoint3D.Center,
                            ).toQuaternion()
                            tx.quaternion = content.convertRotation(
                                rotation = rot,
                                from = ViewCoordinateSpace.Global,
                                to = content.localSpatialCoordinateSpace,
                            ) * tx.quaternion
                            holder.userRotated = true
                        }
                    }

                    val animSec = animTick * 0.05f
                    if (animTick != lastAnimTick) {
                        lastAnimTick = animTick
                        holder.animateLivingAtmosphere(state.timeOfDay, animSec)
                        if (state.autoRotate && !scaling) {
                            val stepRot = Rotation3D(
                                degree = 0.80f,
                                axis = RotationAxis3D(0f, 1f, 0f),
                                pivot = NormalizedPoint3D.Center,
                            ).toQuaternion()
                            tx.quaternion = tx.quaternion * stepRot
                        }
                    }
                    val guideBeaconActive = state.firstBridgeGuide.active &&
                        !state.timelapseActive &&
                        state.selectedLayer == state.firstBridgeGuide.targetY &&
                        state.cursor?.x == state.firstBridgeGuide.targetX &&
                        state.cursor?.y == state.firstBridgeGuide.targetY &&
                        state.cursor?.z == state.firstBridgeGuide.targetZ
                    holder.syncCursor(state.cursor, cursorVisible || guideBeaconActive, animSec)

                    if (scaleDirty) {
                        tx.setScaleVector(uniform(STAGE_BASE_SCALE * userScale))
                        scaleDirty = false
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

        Toolbar(
            contentConfiguration = ToolbarDefaults.contentConfiguration(
                enableMaterial = false,
                backgroundColor = GardenPalette.panelBg,
                cornerSize = 18.dp,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
            ),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                // Row 1: Atmosphere (Day/Dusk/Night) + Style + Undo/Redo + Sound Mute Toggle
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TimeOfDay.entries.forEach { t ->
                        GardenChip(
                            label = t.titleZh,
                            active = state.timeOfDay == t,
                            accent = GardenPalette.amber,
                            accentFill = GardenPalette.amberDeep,
                            compact = true,
                        ) { IsleCraftStore.setTimeOfDay(t) }
                    }
                    Spacer(Modifier.width(4.dp))
                    IsleStyle.entries.forEach { s ->
                        val shortStyle = when (s) {
                            IsleStyle.JIANGNAN -> "江南"
                            IsleStyle.MOUNTAIN_TOWN -> "山城"
                            IsleStyle.AZURE_ISLE -> "碧海"
                        }
                        GardenChip(
                            label = shortStyle,
                            active = state.style == s,
                            accent = GardenPalette.jade,
                            accentFill = GardenPalette.jadeDeep,
                            compact = true,
                        ) { IsleCraftStore.setStyle(s) }
                    }
                    Spacer(Modifier.width(4.dp))
                    GardenChip(
                        label = "撤销",
                        enabled = state.canUndo,
                        compact = true,
                    ) { IsleCraftStore.undo() }
                    GardenChip(
                        label = "重做",
                        enabled = state.canRedo,
                        compact = true,
                    ) { IsleCraftStore.redo() }
                    Spacer(Modifier.width(4.dp))
                    GardenChip(
                        label = if (state.soundMuted) "静音" else "五声",
                        active = !state.soundMuted,
                        accent = GardenPalette.jade,
                        accentFill = GardenPalette.jadeDeep,
                        compact = true,
                    ) { IsleCraftStore.toggleMute() }
                }

                // Row 2: Camera views + Auto-rotate + Cutaway + Build-Up Timelapse + Center Tap Mode + Companion Windows
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DioramaCameraPreset.entries.forEach { cam ->
                        GardenChip(
                            label = cam.titleZh,
                            active = !holder.userRotated && state.cameraPreset == cam && !state.autoRotate,
                            compact = true,
                        ) { IsleCraftStore.setCameraPreset(cam) }
                    }
                    GardenChip(
                        label = if (state.autoRotate) "暂停自转" else "360°自转",
                        active = state.autoRotate,
                        accent = GardenPalette.amber,
                        accentFill = GardenPalette.amberDeep,
                        compact = true,
                    ) { IsleCraftStore.toggleAutoRotate() }
                    GardenChip(
                        label = if (state.cutawayEnabled) "退出剖面" else "剖面透视",
                        active = state.cutawayEnabled,
                        accent = GardenPalette.amber,
                        accentFill = GardenPalette.amberDeep,
                        compact = true,
                    ) { IsleCraftStore.toggleCutaway() }
                    GardenChip(
                        label = if (state.timelapseActive) "停止演进" else "筑境演进",
                        active = state.timelapseActive,
                        accent = GardenPalette.vermilion,
                        accentFill = GardenPalette.vermilionDeep,
                        compact = true,
                    ) { IsleCraftStore.startOrStopTimelapse() }
                    GardenChip(
                        label = state.centerTapMode.labelZh,
                        active = state.centerTapMode == CenterTapMode.BUILD,
                        accent = GardenPalette.jade,
                        accentFill = GardenPalette.jadeDeep,
                        compact = true,
                    ) { IsleCraftStore.toggleCenterTapMode() }
                    Spacer(Modifier.width(4.dp))
                    GardenChip(
                        label = IsleWindow.BUILDER.titleZh,
                        active = IsleWindow.BUILDER.mounted,
                        compact = true,
                    ) { IsleWindow.BUILDER.toggle(navigator) }
                    GardenChip(
                        label = IsleWindow.GALLERY.titleZh,
                        active = IsleWindow.GALLERY.mounted,
                        compact = true,
                    ) { IsleWindow.GALLERY.toggle(navigator) }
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
    val showGuidePill = !(showToast && toast != null) && state.firstBridgeGuide.active && !state.timelapseActive
    Column(
        modifier = Modifier
            .clip(CardShape)
            .background(GardenPalette.panelBg)
            .border(
                1.dp,
                if ((showToast && toast != null) || showGuidePill) GardenPalette.amber else GardenPalette.borderSubtle,
                CardShape,
            )
            .padding(horizontal = 16.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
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
                "${m.archBridgeCount} 拱桥 · ${m.evolvedPavilionCount} 亭阁 · ${m.lanternCount} 灯笼 · ${state.renderBuildResult.metrics.totalTriangles} 面",
                color = GardenPalette.inkSoft,
                size = 13.sp,
            )
            GardenText("印章 $unlocked/8", color = GardenPalette.inkPrimary, size = 13.sp, bold = true)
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
        } else if (showGuidePill) {
            Row(
                modifier = Modifier
                    .clip(PillShape)
                    .background(GardenPalette.amberDeep)
                    .border(1.dp, GardenPalette.amber, PillShape)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GardenText("首步引导", color = GardenPalette.amber, size = 12.sp, bold = true)
                GardenText("「在水道上落一格青石」", color = GardenPalette.inkPrimary, size = 14.sp, bold = true)
                GardenText("轻点左窗 L1 亮框「桥+」格 · 遇水成桥", color = GardenPalette.inkSoft, size = 12.sp)
            }
        }
    }
}
