package com.bykite.islecraft.spatial

import android.graphics.Bitmap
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
import com.pico.spatial.ui.geometry.Offset3D
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.WindowContainerScope
import kotlinx.coroutines.delay
import kotlin.math.hypot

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
 * Holds strictly 7 persistent ModelEntity material buckets updated via replaceWithMeshModel.
 * Zero per-voxel entity creation or destruction.
 */
private class DioramaSceneHolder {
    var root: Entity? = null
    var plaque: Entity? = null

    private val entities = mutableListOf<Entity>()
    private val bucketEntities = LinkedHashMap<MaterialBucket, ModelEntity>()
    private val bucketMeshes = LinkedHashMap<MaterialBucket, MeshResource>()
    private val bucketMaterials = LinkedHashMap<MaterialBucket, PhysicallyBasedMaterial>()
    private val styleTextures = HashMap<Pair<IsleStyle, MaterialBucket>, TextureResource>()

    private var keyLight: Entity? = null
    private var rimLight: Entity? = null
    private var villageGlowLight: Entity? = null
    private var collisionShape: ShapeResource? = null
    private var physicsMaterial: PhysicsMaterialResource? = null

    private val bounds = BoundingBox(Vector3(-0.55f, -0.45f, -0.55f), Vector3(0.55f, 0.55f, 0.55f))

    var lastMeshRevision: Long = -1L
    var lastThemeRevision: Long = -1L
    var lastCameraRevision: Long = -1L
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

        // Create strictly 7 persistent ModelEntity buckets backed by global MeshResources
        for (bucket in MaterialBucket.entries) {
            val data = state.buildResult.bucket(bucket)
            val meshRes = MeshResource.createWithMeshModel(
                toSdkMeshModel(data),
                bounds,
                "isle_bucket_${bucket.id}",
            ).apply {
                toGlobal()
            }
            bucketMeshes[bucket] = meshRes

            val mat = PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
                toGlobal()
                setCullingMode(MaterialCullingMode.NONE)
            }
            bucketMaterials[bucket] = mat

            val modelEntity = ModelEntity(meshRes, mat).apply {
                components.set(TransformComponent())
                components.get<ModelComponent>()?.isVisible = !data.isEmpty
            }
            sceneRoot.addChild(modelEntity)
            entities.add(modelEntity)
            bucketEntities[bucket] = modelEntity
        }
        lastMeshRevision = state.meshRevision

        // Create 3 persistent atmospheric lights (key sun/moon, sky rim, central village lantern glow)
        val key = Entity().apply {
            components.set(TransformComponent(Vector3(0.75f, 0.95f, 0.85f), EulerAngles(-46f, 34f, 0f), uniform(1f)))
            components.set(DirectionalLightComponent(Color4(1f, 0.97f, 0.90f, 1f), 1.48f))
        }
        val rim = Entity().apply {
            components.set(TransformComponent(Vector3(-0.75f, 0.55f, -0.75f), EulerAngles(0f, 0f, 0f), uniform(1f)))
            components.set(PointLightComponent(Color4(0.62f, 0.86f, 1f, 1f), 0.95f, 2.8f))
        }
        val glow = Entity().apply {
            components.set(TransformComponent(Vector3(0f, 0.14f, 0.08f), EulerAngles(0f, 0f, 0f), uniform(1f)))
            components.set(PointLightComponent(Color4(1f, 0.68f, 0.28f, 1f), 0.35f, 2.0f))
        }
        keyLight = key
        rimLight = rim
        villageGlowLight = glow
        entities.add(key)
        entities.add(rim)
        entities.add(glow)
        addEntity(key)
        addEntity(rim)
        addEntity(glow)

        // Interactable collision sphere for smooth spatial drag & pinch scale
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
        var allUploaded = true
        for (bucket in MaterialBucket.entries) {
            val data = state.buildResult.bucket(bucket)
            val meshRes = bucketMeshes[bucket] ?: continue
            val entity = bucketEntities[bucket] ?: continue
            val uploaded = meshRes.replaceWithMeshModel(toSdkMeshModel(data), bounds)
            if (!uploaded) {
                allUploaded = false
                Log.e(TAG, "replaceWithMeshModel returned false for bucket=${bucket.id}")
            }
            entity.components.get<ModelComponent>()?.isVisible = !data.isEmpty
        }
        if (allUploaded) {
            lastMeshRevision = state.meshRevision
        }
    }

    fun syncThemeIfNeeded(state: IsleCraftUiState) {
        if (lastThemeRevision == state.themeRevision) return
        applyTheme(state.style, state.timeOfDay)
        lastThemeRevision = state.themeRevision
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

        val l = resolved.lights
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
        for (m in bucketMeshes.values) safe { if (m.valid) m.close() }
        bucketMeshes.clear()
        for (mat in bucketMaterials.values) safe { if (mat.valid) mat.close() }
        bucketMaterials.clear()
        for (tex in styleTextures.values) safe { if (tex.valid) tex.close() }
        styleTextures.clear()
        safe { collisionShape?.takeIf { it.valid }?.close() }
        safe { physicsMaterial?.takeIf { it.valid }?.close() }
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
    var scaling by remember { mutableStateOf(false) }
    var spinTick by remember { mutableLongStateOf(0L) }
    var lastSpinTick by remember { mutableLongStateOf(0L) }
    var rootEntity by remember { mutableStateOf<Entity?>(null) }

    LaunchedEffect(state.autoRotate) {
        while (state.autoRotate) {
            delay(33L)
            spinTick++
        }
    }

    DisposableEffect(holder) {
        onDispose {
            Log.i(TAG, "IsleDioramaStage disposing 7-bucket ECS scene")
            rootEntity = null
            holder.disposeAll()
        }
    }

    Box(modifier) {
        SpatialView(
            modifier = Modifier
                .pointerInput(rootEntity) {
                    detectSpatialDragGesture(
                        targetedToEntity = rootEntity?.let { TargetEntity.hit(it) },
                        context = context,
                        onDragEnd = {},
                        onDrag = { if (!scaling) dragDelta += it.dragAmount },
                    )
                }
                .pointerInput(rootEntity) {
                    detectSpatialScaleGesture(
                        targetedToEntity = rootEntity?.let { TargetEntity.hit(it) },
                        context = context,
                        onScaleStart = {
                            scaling = true
                            dragDelta = Offset3D.Zero
                        },
                        onScaleEnd = { scaling = false },
                        onScale = {
                            userScale = (userScale * it.scaleValue).coerceIn(0.60f, 1.60f)
                            scaleDirty = true
                        },
                    )
                },
            initial = { content, attachments ->
                try {
                    holder.create(state) { content.addEntity(it) }
                    rootEntity = holder.root
                    holder.plaque = attachments.entity(PLAQUE_ATTACHMENT)?.apply {
                        components.get<TransformComponent>()?.apply {
                            setPosition(Vector3(0f, 0.405f, 0.34f))
                            setScaleVector(uniform(1.18f))
                        }
                        content.addEntity(this)
                    }
                    Log.i(
                        TAG,
                        "Diorama initialized: buckets=7 verts=${state.buildResult.metrics.totalVertices} tris=${state.buildResult.metrics.totalTriangles}",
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

                    if (spinTick != lastSpinTick) {
                        lastSpinTick = spinTick
                        if (state.autoRotate && !scaling) {
                            val stepRot = Rotation3D(
                                degree = 0.55f,
                                axis = RotationAxis3D(0f, 1f, 0f),
                                pivot = NormalizedPoint3D.Center,
                            ).toQuaternion()
                            tx.quaternion = tx.quaternion * stepRot
                        }
                    }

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
                    DioramaTopPlaque(state)
                }
            },
        )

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
                // Row 1: Atmosphere (Day/Dusk/Night) + Style (Jiangnan/Mountain/Azure)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TimeOfDay.entries.forEach { t ->
                        GardenChip(
                            label = t.titleZh,
                            active = state.timeOfDay == t,
                            accent = GardenPalette.amber,
                            accentFill = GardenPalette.amberDeep,
                        ) { IsleCraftStore.setTimeOfDay(t) }
                    }
                    Spacer(Modifier.width(6.dp))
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
                        ) { IsleCraftStore.setStyle(s) }
                    }
                    Spacer(Modifier.width(6.dp))
                    GardenChip(
                        label = "撤销",
                        enabled = state.canUndo,
                    ) { IsleCraftStore.undo() }
                    GardenChip(
                        label = "重做",
                        enabled = state.canRedo,
                    ) { IsleCraftStore.redo() }
                }

                // Row 2: Camera views + Auto-rotate + Companion Window Toggles
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DioramaCameraPreset.entries.forEach { cam ->
                        GardenChip(
                            label = cam.titleZh,
                            active = !holder.userRotated && state.cameraPreset == cam && !state.autoRotate,
                        ) { IsleCraftStore.setCameraPreset(cam) }
                    }
                    GardenChip(
                        label = if (state.autoRotate) "暂停自转" else "360°自转",
                        active = state.autoRotate,
                        accent = GardenPalette.amber,
                        accentFill = GardenPalette.amberDeep,
                    ) { IsleCraftStore.toggleAutoRotate() }
                    Spacer(Modifier.width(6.dp))
                    GardenChip(
                        label = IsleWindow.BUILDER.titleZh,
                        active = IsleWindow.BUILDER.mounted,
                    ) { IsleWindow.BUILDER.toggle(navigator) }
                    GardenChip(
                        label = IsleWindow.GALLERY.titleZh,
                        active = IsleWindow.GALLERY.mounted,
                    ) { IsleWindow.GALLERY.toggle(navigator) }
                }
            }
        }
    }
}

@Composable
private fun DioramaTopPlaque(state: IsleCraftUiState) {
    val m = state.buildResult.metrics
    val unlocked = state.cardStatuses.count { it.completed }
    Row(
        modifier = Modifier
            .clip(CardShape)
            .background(GardenPalette.panelBg)
            .border(1.dp, GardenPalette.borderSubtle, CardShape)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GardenText("浮岛筑境 · ${state.islandName}", color = GardenPalette.jade, size = 16.sp, bold = true)
        GardenText("${state.style.titleZh} · ${state.timeOfDay.titleZh}", color = GardenPalette.amber, size = 14.sp, bold = true)
        GardenText(
            "${m.archBridgeCount} 拱桥 · ${m.evolvedPavilionCount} 亭阁 · ${m.lanternCount} 灯笼 · ${m.totalTriangles} 面",
            color = GardenPalette.inkSoft,
            size = 13.sp,
        )
        GardenText("印章 $unlocked/8", color = GardenPalette.inkPrimary, size = 13.sp, bold = true)
    }
}
