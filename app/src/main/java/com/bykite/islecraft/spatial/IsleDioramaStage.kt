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
import com.bykite.islecraft.audio.IsleSoundEngine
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
 * Batched interleaved RawMesh builder (52-byte stride: POSITION@0, NORMAL@12, TANGENT@24, UV0@40, COLOR@48)
 * using UNSIGNED_SHORT indices whenever vertexCount <= 65535.
 */
private fun MeshPacking.buildRawMesh(data: BucketMeshData, bounds: BoundingBox): RawMesh {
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
                vertices(buf, pos, norm, uv)
                true
            }
            val iOk = raw.populateIndicesBuffer { buf ->
                indices(buf, idx, useShortIdx)
                true
            }
            if (!vOk || !iOk) {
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
private class DioramaSceneHolder(private val scope: CoroutineScope) {
    private val packing = MeshPacking()
    var root: Entity? = null
    var plaque: Entity? = null
    var layerPlaneEntity: Entity? = null
    var orbitBackdropEntity: Entity? = null

    private val canalResources = mutableListOf<MeshResource>()
    private lateinit var boatRoot: Entity
    private lateinit var walkerRoot: Entity
    private var boat = emptyList<ModelEntity>()
    var handle: ModelEntity? = null
    var focus: Moor? = null
    private var handleShape: ShapeResource? = null
    private var preview: ModelEntity? = null
    private var light: ModelEntity? = null
    private var litGrid: IsleGrid? = null
    private lateinit var lightMesh: MeshResource
    private lateinit var previewMesh: MeshResource
    private var crossing: Crossing? = null
    private var sailing = 0L
    private var sailStart = 0L
    private var underway = false
    private var shown = false
    private var walker = emptyList<ModelEntity>()
    private var street = emptyList<Moor>()
    private var walkGrid: IsleGrid? = null
    private var walkStart = 0L
    private lateinit var wake: ModelEntity
    private var wakeVisible = false
    private lateinit var fish: ModelEntity
    private var pond: Moor? = null
    private var dive = 0f
    private lateinit var sheen: ModelEntity
    private lateinit var sheenMesh: MeshResource
    private var waterData: BucketMeshData? = null
    private lateinit var previewInk: UnlitMaterial
    private lateinit var shade: ModelEntity
    private lateinit var shadeMesh: MeshResource
    private lateinit var shadeInk: UnlitMaterial
    private var haloReady = true
    private var beaconVisible = false

    private fun createCanal(sceneRoot: Entity, phys: PhysicsMaterialResource, raw: Boolean) {
        fun group() = Entity().also {
            it.components.set(TransformComponent())
            sceneRoot.addChild(it)
            entities.add(it)
        }
        fun part(data: BucketMeshData, ink: UnlitMaterial? = null, parent: Entity = sceneRoot): ModelEntity {
            val mesh = createMeshResource(data, bounds, "canal_${canalResources.size}", raw)
            mesh.toGlobal()
            canalResources.add(mesh)
            return ModelEntity(mesh, ink ?: bucketMaterials.getValue(data.bucket)).also {
                entities.add(it)
                it.components.set(TransformComponent())
                it.components.get<ModelComponent>()?.isVisible = false
                parent.addChild(it)
            }
        }
        boatRoot = group()
        boat = IsleGrammarEngine.boatMeshes().map { part(it, parent = boatRoot) }
        val lantern = IsleAmbientMeshes.lanternHandle()
        light = part(lantern)
        lightMesh = canalResources.last()
        handle = part(lantern).apply {
            // Leave clearance above the layer collider while covering the moving lantern.
            val shape = ShapeResource.createBox(Vector3(0.064f, 0.040f, 0.064f))
            handleShape = shape
            components.set(InteractableComponent())
            components.set(CollisionComponent(collisionShape = listOf(shape), physicsMaterial = phys))
        }
        walkerRoot = group()
        walker = IsleAmbientMeshes.walker().map { part(it, parent = walkerRoot) }
        for (i in 3..4) {
            val s = IsleSpec.CELL_SIZE
            walker[i].components.get<TransformComponent>()?.setPosition(
                Vector3((i - 3.5f)*0.052f*s, 0.10f*s, 0f))
        }
        wake = part(IsleAmbientMeshes.wake(), parent = boatRoot)
        fish = part(IsleAmbientMeshes.koi())
        sheen = part(IsleAmbientMeshes.wake())
        sheenMesh = canalResources.last()
        shadeInk = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            toGlobal()
            setCullingMode(MaterialCullingMode.NONE)
            setDepthWrite(false)
            setBaseColor(Color4(0.046f, 0.063f, 0.12f, 1f))
            setOpacity(0.68f)
            textures.radialGlowTexture?.let { tex ->
                setBaseColorTextureParameter(MaterialTextureParameter(tex, textures.clampSampler, 0))
            }
        }
        shade = part(lantern, shadeInk)
        shadeMesh = canalResources.last()
        previewInk = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            toGlobal()
            setCullingMode(MaterialCullingMode.NONE)
        }
        preview = part(lantern, previewInk)
        previewMesh = canalResources.last()
        handle?.components?.get<TransformComponent>()?.setPosition(Vector3(0f, -4f, 0f))
    }

    private fun tickStreet(state: IsleCraftUiState, now: Long, seconds: Float) {
        val grid = state.grid.takeIf { shown }
        val spansChanged = grid !== walkGrid && grid?.canal?.bridges?.keys != walkGrid?.canal?.bridges?.keys
        if (grid !== walkGrid) {
            walkGrid = grid
            // Keep walking across the original span if another bridge is built elsewhere.
            if (grid == null || Promenade.pose(grid, street, now-walkStart) == null) {
                walkStart = now
                street = grid?.let(Promenade::route).orEmpty()
                for (part in walker) part.components.get<ModelComponent>()?.isVisible = street.isNotEmpty()
            }
        }
        val data = grid?.let { state.renderBuildResult.fixed[MaterialBucket.WATER] }
        if (data !== waterData) {
            val ready = grid != null && data != null && !data.isEmpty &&
                replaceMeshResource(sheenMesh, IsleAmbientMeshes.sheen(grid), state.preferRawMesh)
            sheen.components.get<ModelComponent>()?.isVisible = ready
            pond = grid?.let(IsleAmbientMeshes::pond)
            fish.components.get<ModelComponent>()?.isVisible = pond != null
        }
        if (data !== waterData || spansChanged) {
            val lighting = grid?.let(IsleAmbientMeshes::streetLighting)
            val shadows = lighting?.first
            shade.components.get<ModelComponent>()?.isVisible = shadows != null &&
                !shadows.isEmpty && replaceMeshResource(shadeMesh, shadows, state.preferRawMesh)
            val halos = lighting?.second ?: IsleAmbientMeshes.buildLanternHaloMesh()
            haloReady = !halos.isEmpty && replaceMeshResource(requireNotNull(lanternHaloMesh), halos, state.preferRawMesh)
            lanternHaloEntity?.components?.get<ModelComponent>()?.isVisible = haloReady && state.timeOfDay != TimeOfDay.DAY
            waterData = data
        }
        if (grid == null) return
        val s = IsleSpec.CELL_SIZE
        sheen.components.get<TransformComponent>()?.setPosition(Vector3(
            s*0.065f*sin(seconds*1.7f), 0f, s*0.038f*sin(seconds*2.4f)))
        val elapsed = now - walkStart
        val p = Promenade.pose(grid, street, elapsed) ?: return
        val phase = if (p.walking) sin(elapsed*0.01208f) else 0f
        val look = if (p.walking) 0f else 12f*sin(elapsed*0.002f)
        walkerRoot.components.get<TransformComponent>()?.apply {
            setPosition(Vector3((p.x-4.5f)*s, (p.height+0.009f*abs(phase))*s, (p.z-4.5f)*s))
            setEulerAngles(EulerAngles(0f, p.yaw + look, phase*1.4f))
        }
        for (i in 3..4) walker[i].components.get<TransformComponent>()?.setEulerAngles(
            EulerAngles(phase*(i-3.5f)*56f, 0f, 0f))
    }

    private fun tickCanal(state: IsleCraftUiState, seconds: Float, now: Long) {
        if (lastMeshRevision != state.meshRevision) return
        val canal = state.grid.canal?.takeUnless { state.timelapseActive }
        if (shown != (canal != null)) {
            shown = canal != null
            for (part in boat) part.components.get<ModelComponent>()?.isVisible = shown
        }
        val s = IsleSpec.CELL_SIZE
        fun position(p: Moor, h: Float) = Vector3((p.x - 4.5f)*s, h*s, (p.z - 4.5f)*s)
        tickStreet(state, now, seconds)
        // Once clear, leave the sight line to the next pair of landing steps unobstructed.
        val target = canal?.bridges?.entries?.firstOrNull { it.value < 2 }?.key
        val at = target?.takeIf { state.tool == CanalTool.BRIDGE }
        if (focus != at) {
            focus = at
            handle?.components?.get<ModelComponent>()?.isVisible = at != null
            // Invisible models still receive pointer events, so park the inactive collider offstage.
            if (at == null) handle?.components?.get<TransformComponent>()?.setPosition(Vector3(0f, -4f, 0f))
        }
        if (at != null) {
            val rise = draft?.handleRise(at) ?: Waterways.rise(canal.bridges.getValue(at))
            val bob = if (draft == null) 0.044f*sin(seconds*3.4f) else 0f
            handle?.components?.get<TransformComponent>()?.setPosition(position(at, 0.95f + rise + bob))
        }
        if (wakeVisible && canal == null) {
            wakeVisible = false
            wake.components.get<ModelComponent>()?.isVisible = false
        }
        if (canal == null) {
            if (litGrid != null) light?.components?.get<ModelComponent>()?.isVisible = false
            litGrid = null
            crossing = null
            underway = false
            return
        }
        val changed = crossing?.path.orEmpty() != state.route
        if (changed || sailing != state.sailing) {
            if (changed) {
                crossing = state.route.takeIf { it.size >= 2 }?.let { Crossing(it, now) }
                litGrid = null
                light?.components?.get<ModelComponent>()?.isVisible = false
            } else {
                crossing?.reverse(now)
                litGrid = null
                light?.components?.get<ModelComponent>()?.isVisible = false
            }
            sailing = state.sailing
            sailStart = now
            underway = crossing != null
            if (underway) Log.i(TAG, "event=sail cells=${state.route.size} returning=${crossing?.returning}")
        }
        val pose = crossing?.at(now)
        val x = pose?.x ?: canal.start.x.toFloat()
        val z = pose?.z ?: canal.start.z.toFloat()
        pond?.let {
            val cx = it.x + 0.5f
            val cz = it.z + 0.5f
            val passing = underway && (cx-x)*(cx-x) + (cz-z)*(cz-z) < 1.35f
            dive += ((if (passing) 1f else 0f) - dive) * (if (passing) 0.24f else 0.055f)
            fish.components.get<TransformComponent>()?.apply {
                setPosition(Vector3((cx-4.5f)*s, (0.349f+0.009f*sin(seconds*2f)-0.132f*dive)*s, (cz-4.5f)*s))
                setEulerAngles(EulerAngles(0f, (-seconds*53f+7f*sin(seconds*2.1f)-18f*dive)%360f, 0f))
            }
        }
        val location = Vector3((x - 4.5f)*s, (0.39f + 0.009f*sin(seconds*3f))*s, (z - 4.5f)*s)
        boatRoot.components.get<TransformComponent>()?.apply {
            setPosition(location)
            setEulerAngles(EulerAngles(0f, pose?.yaw ?: 180f, 1.6f*sin(seconds*2.4f)))
        }
        val moving = underway && pose?.arrived == false
        if (wakeVisible != moving) {
            wakeVisible = moving
            wake.components.get<ModelComponent>()?.isVisible = moving
        }
        if (moving) wake.components.get<TransformComponent>()?.apply {
            setScaleVector(Vector3(1f + 0.09f*sin(seconds*8f), 1f, 1f + 0.10f*cos(seconds*8f)))
        }
        if (pose?.arrived == true && underway) {
            IsleSoundEngine.play(SoundCue.WATER_DROP)
            underway = false
            Log.i(TAG, "event=arrive elapsedMs=${now - sailStart} returning=${crossing?.returning}")
        }
        if (pose?.arrived == true && crossing?.returning == false && litGrid !== state.grid) {
            val panes = IsleGrammarEngine.dockLights(state.grid)
            light?.components?.get<ModelComponent>()?.isVisible =
                !panes.isEmpty && replaceMeshResource(lightMesh, panes, state.preferRawMesh)
            litGrid = state.grid
            Log.i(TAG, "event=dock_lights windows=${panes.triangleCount / 8}")
        }
    }

    var scenePosition: ((Vector3) -> Vector3)? = null

    fun hit(position: Vector3, direct: Boolean, lampOnly: Boolean = false): Moor? {
        val tx = root?.components?.get<TransformComponent>() ?: return null
        val scene = scenePosition?.invoke(position) ?: return null
        val d = Vector3(scene.x - tx.position.x, scene.y - tx.position.y, scene.z - tx.position.z)
        val inv = tx.quaternion.normalize().conjugate()
        val p = inv.rotateVector(d)
        val local = Vec3(p.x, p.y, p.z) * (1f / (STAGE_BASE_SCALE * userScale))
        if (!local.x.isFinite() || !local.y.isFinite() || !local.z.isFinite()) return null
        val ray = if (direct) null else inv.rotateVector(Vector3(0f, 0f, -1f)).let { Vec3(it.x, it.y, it.z) }
        if (lampOnly) {
            val lamp = handle?.components?.get<TransformComponent>()?.position ?: return null
            return focus?.takeIf { ray != null && GripIntent.near(local, ray, Vec3(lamp.x, lamp.y, lamp.z)) }
        }
        return Waterways.pick(local, ray, IsleCraftStore.uiState.value.selectedLayer)
    }

    private var origin: IsleCraftUiState? = null
    private var dragPos = Vector3(0f, 0f, 0f)
    private var startPos = dragPos
    private var startScene = dragPos
    private var pendingGrip: GripIntent? = null
    private var snappedSpan: GripIntent.Span? = null
    private var draft: CanalStroke? = null
    private var preparing: Job? = null
    private var prepared: PreparedRiver? = null
    private var previewTarget: IsleGrid? = null
    private var stagingRevision = -1L

    private fun cancelPreview() {
        preparing?.cancel()
        preparing = null
        prepared = null
        previewTarget = null
    }

    fun trimCaches() {
        cancelPreview()
        val idle = spareMeshes.values.toList()
        spareMeshes.clear()
        Log.i(TAG, "event=trim_spares count=${idle.size}")
        for ((mesh, _) in idle) {
            try {
                if (mesh.valid) mesh.close()
            } catch (e: Exception) {
                Log.w(TAG, "Cannot release spare mesh", e)
            }
        }
    }

    private fun planRiver(state: IsleCraftUiState, stroke: CanalStroke) {
        val next = stroke.riverPreview
        if (next === previewTarget) return
        cancelPreview()
        if (next == null || state.cutawayEnabled) return
        previewTarget = next
        preparing = scope.launch {
            delay(stroke.preparationDelayMs())
            val plan = withContext(Dispatchers.Default) {
                PreparedRiver.build(state.grid, state.buildResult, next)
            }
            if (draft?.riverPreview !== next || lastMeshRevision != state.meshRevision) return@launch
            prepared = plan
            stageTerrain(state, plan.result)
        }
    }

    suspend fun prepareRiverTool() {
        // Allocate empty backups once, during the overhead camera move, never on cold start.
        for ((i, type) in MaterialBucket.entries.withIndex()) {
            if (spareMeshes.containsKey(i)) continue
            withFrameNanos { }
            if (root == null || dragging || IsleCraftStore.uiState.value.tool != CanalTool.RIVER) return
            if (spareMeshes.containsKey(i)) continue
            val blank = BucketMeshBuilder(type).build()
            try {
                val mesh = createMeshResource(blank, bounds, "isle_bank_$i", lastPreferRawMesh)
                mesh.toGlobal()
                spareMeshes[i] = SpareMesh(mesh, blank)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Skipped optional river reserve", e)
                return
            }
        }
    }

    // Work on detached resources only. Swapping the complete set stays on the scene thread.
    private suspend fun stageTerrain(state: IsleCraftUiState, result: IsleBuildResult) {
        if (state.grid.canal == null || state.timelapseActive || state.cutawayEnabled ||
            uploadedBuckets[MaterialBucket.WATER.ordinal].sameContentAs(result.fixed[MaterialBucket.WATER]) ||
            state.preferRawMesh != lastPreferRawMesh || !rawMeshSupported) return
        var count = 0
        var peak = 0L
        var total = 0L
        for (i in result.batches.indices) {
            if (i in MaterialBucket.entries.size until result.spanStart) continue
            val data = result.batches[i]
            val active = uploadedBuckets[i]
            if (active.sameContentAs(data) || data.isEmpty || active.isEmpty ||
                maxOf(data.vertexCount, active.vertexCount) > 6000 ||
                spareMeshes[i]?.data?.sameContentAs(data) == true) continue
            withFrameNanos { }
            if (root == null || IsleCraftStore.uiState.value.meshRevision != state.meshRevision) return
            val start = java.lang.System.nanoTime()
            val spare = spareMeshes.remove(i)
            try {
                val mesh = if (spare == null) {
                    createMeshResource(data, bounds, "isle_undo_$i", state.preferRawMesh).also { it.toGlobal() }
                } else {
                    check(replaceMeshResource(spare.mesh, data, state.preferRawMesh))
                    spare.mesh
                }
                spareMeshes[i] = SpareMesh(mesh, data)
            } catch (e: Exception) {
                spare?.mesh?.close()
                if (e is CancellationException) throw e
                Log.w(TAG, "Terrain preparation skipped", e)
                return
            }
            val cost = java.lang.System.nanoTime() - start
            total += cost
            peak = maxOf(peak, cost)
            count++
        }
        if (count > 0) Log.i(TAG, "event=terrain_stage batches=$count total_us=${total/1000} peak_us=${peak/1000}")
    }


    fun beginDrag(pos: Offset3D, entity: Entity?) {
        if (dragging) finishDrag(false)
        if (scaling || !pos.x.isFinite() || !pos.y.isFinite() || !pos.z.isFinite()) return
        dragging = true
        val st = IsleCraftStore.uiState.value
        val canal = st.grid.canal ?: return
        if (st.tool == CanalTool.BUILD || st.timelapseActive) return
        dragPos = Vector3(pos.x, pos.y, pos.z)
        startPos = dragPos
        startScene = scenePosition?.invoke(dragPos) ?: return
        val directHandle = entity != null && entity == handle && st.tool == CanalTool.BRIDGE &&
            focus?.let { it in canal.bridges } == true
        val at = (if (directHandle) focus else hit(dragPos, entity == layerPlaneEntity)) ?: return
        if (st.tool == CanalTool.RIVER && !st.grid.inBounds(at.x, 0, at.z)) return
        origin = st
        camLerpActive = false
        yawVelocity = 0f
        pitchVelocity = 0f
        if (st.tool == CanalTool.BRIDGE && at !in canal.bridges) {
            val tx = root?.components?.get<TransformComponent>() ?: return finishDrag(false)
            val right = tx.quaternion.normalize().conjugate().rotateVector(Vector3(1f, 0f, 0f))
            pendingGrip = GripIntent(st.grid, at, focus, hit(dragPos, false, lampOnly = true) != null,
                Vec3(right.x, right.y, right.z))
        } else {
            startStroke(st, at, if (directHandle) "handle" else "cell")
        }
    }

    private fun startStroke(st: IsleCraftUiState, at: Moor, source: String) {
        val edit = CanalStroke(st.grid, at, st.tool == CanalTool.RIVER)
        draft = edit
        Log.i(TAG, "event=grab tool=${st.tool} at=$at lift=${edit.lifting} y=${startScene.y} source=$source")
    }

    fun drag(delta: Offset3D, entity: Entity?) {
        if (!dragging || scaling) return
        if (!delta.x.isFinite() || !delta.y.isFinite() || !delta.z.isFinite()) return finishDrag(false)
        val st = origin ?: return applyUserDrag(delta.x, delta.y)
        val cur = IsleCraftStore.uiState.value
        if (cur.grid !== st.grid || cur.tool != st.tool || cur.cameraRevision != st.cameraRevision ||
            cur.selectedLayer != st.selectedLayer || cur.timelapseActive) {
            finishDrag(false)
            return
        }
        dragPos = Vector3(dragPos.x + delta.x, dragPos.y + delta.y, dragPos.z + delta.z)
        val scene = if (pendingGrip != null || draft?.lifting == true || snappedSpan != null) {
            scenePosition?.invoke(dragPos) ?: return finishDrag(false)
        } else startScene
        if (!scene.x.isFinite() || !scene.y.isFinite() || !scene.z.isFinite()) return finishDrag(false)
        val height = (scene.y - startScene.y) / userScale
        pendingGrip?.let { grip ->
            val corrected = grip.handle != null && grip.handle == focus &&
                ((entity != null && entity == handle) || hit(dragPos, false, lampOnly = true) == grip.handle)
            val dx = (scene.x - startScene.x) / userScale
            val dz = (scene.z - startScene.z) / userScale
            when (grip.choose(dx, height, corrected, dz)) {
                GripIntent.Choice.WAIT -> return
                GripIntent.Choice.LIFT -> startStroke(st, checkNotNull(grip.handle), if (grip.dockLift) "dock" else "snap")
                GripIntent.Choice.BANK -> {
                    val span = grip.span
                    snappedSpan = span
                    startStroke(st, span?.from ?: grip.start, if (span == null) "bank" else "bank_snap")
                }
                GripIntent.Choice.ORBIT -> {
                    pendingGrip = null
                    origin = null
                    Log.i(TAG, "event=grip_orbit at=${grip.start}")
                    return applyUserDrag(dragPos.x - startPos.x, dragPos.y - startPos.y)
                }
            }
            pendingGrip = null
        }
        val edit = draft ?: return
        val raw = if (edit.lifting) null else hit(dragPos, false)
        val span = snappedSpan
        val at = if (span == null) raw else {
            val travel = (scene.x - startScene.x) / (userScale * STAGE_BASE_SCALE * IsleSpec.CELL_SIZE)
            span.landing(raw, travel)
        }
        if (!edit.update(at, height)) return
        if (edit.river) planRiver(st, edit)
        if (edit.lifting) IsleSoundEngine.play(SoundCue.STONE_TAP)
        previewInk.setBaseColor(when {
            edit.blocked -> Color4(1f, 0.085f, 0.04f, 1f)
            edit.river -> Color4(0.26f, 1f, 0.86f, 1f)
            else -> Color4(1f, 0.74f, 0.22f, 1f)
        })
        val data = edit.preview()
        preview?.components?.get<ModelComponent>()?.isVisible =
            data != null && replaceMeshResource(previewMesh, data, st.preferRawMesh)
    }

    fun finishDrag(commit: Boolean) {
        val st = origin
        val current = IsleCraftStore.uiState.value
        val allowed = commit && dragging && !scaling && st != null && st.tool == current.tool &&
            st.cameraRevision == current.cameraRevision && st.selectedLayer == current.selectedLayer && !current.timelapseActive
        val grid = draft?.release(current.grid, allowed)
        if (!commit) {
            yawVelocity = 0f
            pitchVelocity = 0f
        }
        if (grid == null && draft?.river == true) Log.i(TAG, "event=river_cancel commit=$commit allowed=$allowed")
        if (grid != null) {
            Log.i(TAG, "event=drop tool=${current.tool} bridges=${grid.canal?.bridges}")
            if (current.tool == CanalTool.RIVER) IsleCraftStore.editCanal(grid, "river", prepared)
            else if (grid !== current.grid) IsleCraftStore.editCanal(grid, "bridge_drag")
        }
        cancelPreview()
        origin = null
        pendingGrip = null
        snappedSpan = null
        dragging = false
        draft = null
        preview?.components?.get<ModelComponent>()?.isVisible = false
    }

    private val entities = mutableListOf<Entity>()
    private val bucketEntities = mutableListOf<ModelEntity>()
    private val bucketMeshes = mutableListOf<MeshResource>()
    private val bucketMaterials = EnumMap<MaterialBucket, PhysicallyBasedMaterial>(MaterialBucket::class.java)
    private data class SpareMesh(val mesh: MeshResource, val data: BucketMeshData)
    private val spareMeshes = mutableMapOf<Int, SpareMesh>()
    private val uploadedBuckets = mutableListOf<BucketMeshData>()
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
    private var uploadRetryCount = 0
    private var attemptedRevision = -1L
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
    private var camTargetScale = 1f
    // Leave room for the rear pavilion finial inside the volumetric window.
    private fun framing(preset: DioramaCameraPreset) = when (preset) {
        DioramaCameraPreset.TOP_CANAL -> 0.84f
        DioramaCameraPreset.HERO_ISO -> if (IsleCraftStore.uiState.value.grid.canal != null) 0.88f else 1f
        else -> 1f
    }
    private var camTargetYaw: Float = 0f
    private var camTargetPitch: Float = 0f

    private fun createMeshResource(data: BucketMeshData, meshBounds: BoundingBox, name: String, useRaw: Boolean): MeshResource {
        if (useRaw && rawMeshSupported) {
            try {
                return packing.buildRawMesh(data, meshBounds).use { raw ->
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
                return packing.buildRawMesh(data, bounds).use { raw ->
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
        userScale = framing(state.cameraPreset)
        lastPreferRawMesh = state.preferRawMesh

        val sceneRoot = Entity().apply {
            components.set(
                TransformComponent(
                    Vector3(0f, STAGE_ORIGIN_Y, 0f),
                    EulerAngles(stagePitchDeg, stageYawDeg, 0f),
                    uniform(STAGE_BASE_SCALE * userScale),
                ),
            )
        }
        root = sceneRoot
        entities.add(sceneRoot)

        // Generate active style's 7 procedural 128x64 PBR atlases + 5 alpha-feathered FX textures on startup (other styles lazy-cached)
        textures.initAll(state.style)

        // Seven shared materials across the terrain, skyline and editable bridge spans.
        for (bucket in MaterialBucket.entries) {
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

        }
        for ((index, data) in state.renderBuildResult.batches.withIndex()) {
            val meshRes = createMeshResource(data, bounds, "isle_bucket_$index", state.preferRawMesh)
            bucketMeshes.add(meshRes)
            meshRes.toGlobal()
            uploadedBuckets.add(data)
            val modelEntity = ModelEntity(meshRes, bucketMaterials.getValue(data.bucket)).also {
                entities.add(it)
                bucketEntities.add(it)
            }
            modelEntity.components.set(TransformComponent())
            if (data.bucket != MaterialBucket.GLOW) {
                modelEntity.components.set(DynamicShadowComponent(data.bucket != MaterialBucket.WATER, true, false))
            }
            modelEntity.components.get<ModelComponent>()?.isVisible = !data.isEmpty
            sceneRoot.addChild(modelEntity)
        }
        if (!state.cutawayEnabled && !state.timelapseActive) {
            val raised = IsleGrammarEngine.firstLift(state.grid)
            for ((i, type) in IsleBuildResult.spanMaterials.withIndex()) {
                val data = raised[type] ?: continue
                val index = state.renderBuildResult.spanStart + i
                val mesh = createMeshResource(data, bounds, "isle_span_$index", state.preferRawMesh)
                mesh.toGlobal()
                spareMeshes[index] = SpareMesh(mesh, data)
            }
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
            components.set(DirectionalLightComponent(Color4(1f, 0.97f, 0.90f, 1f), 2.45f, true))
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
        createCanal(sceneRoot, phys, state.preferRawMesh)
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

    suspend fun publishMesh(state: IsleCraftUiState) {
        if (lastMeshRevision == state.meshRevision || root == null) return
        stagingRevision = state.meshRevision
        try {
            stageTerrain(state, state.renderBuildResult)
            if (root != null && IsleCraftStore.uiState.value.meshRevision == state.meshRevision) {
                syncMeshIfNeeded(state)
            }
        } finally {
            stagingRevision = -1L
        }
    }

    private fun syncMeshIfNeeded(state: IsleCraftUiState) {
        val modeChanged = lastPreferRawMesh != state.preferRawMesh
        if (lastMeshRevision == state.meshRevision && !modeChanged) return
        if (attemptedRevision != state.meshRevision) {
            attemptedRevision = state.meshRevision
            uploadRetryCount = 0
        }
        try {
            uploadMeshes(state, modeChanged)
        } catch (e: Exception) {
            Log.e(TAG, "Cannot update mesh revision ${state.meshRevision}", e)
            retryUpload(state)
        }
    }

    private fun retryUpload(state: IsleCraftUiState) {
        if (++uploadRetryCount >= MAX_UPLOAD_RETRIES) {
            Log.e(TAG, "Aborting retry for rev=${state.meshRevision} after $uploadRetryCount failures")
            lastMeshRevision = state.meshRevision
            lastPreferRawMesh = state.preferRawMesh
        }
    }

    private fun uploadMeshes(state: IsleCraftUiState, modeChanged: Boolean) {
        val useRaw = state.preferRawMesh && rawMeshSupported
        val uploadStartNs = java.lang.System.nanoTime()
        var allUploaded = true
        val dirty = mutableSetOf<MaterialBucket>()
        var sentVertices = 0
        var reused = 0
        for ((index, data) in state.renderBuildResult.batches.withIndex()) {
            val bucket = data.bucket
            val meshRes = bucketMeshes[index]
            val entity = bucketEntities[index]
            val prevUploaded = uploadedBuckets[index]

            if (!modeChanged && prevUploaded.sameContentAs(data)) continue
            dirty.add(bucket)
            // Bound terrain undo storage to one previous small mesh per ground material.
            val terrain = index < MaterialBucket.entries.size && state.grid.canal != null &&
                !state.timelapseActive && !state.cutawayEnabled && maxOf(data.vertexCount, prevUploaded.vertexCount) <= 6000
            val spare = spareMeshes[index]
            val uploaded = if ((terrain || index >= state.renderBuildResult.spanStart) && !modeChanged &&
                !data.isEmpty && !prevUploaded.isEmpty) {
                val match = spare?.data?.sameContentAs(data) == true
                val nextMesh = when {
                    spare == null -> createMeshResource(data, bounds, "isle_span_$index", useRaw).also { it.toGlobal() }
                    match -> spare.mesh
                    replaceMeshResource(spare.mesh, data, useRaw) -> spare.mesh
                    else -> null
                }
                if (nextMesh != null) {
                    try {
                        requireNotNull(entity.components.get<ModelComponent>()).mesh = nextMesh
                    } catch (e: Exception) {
                        spareMeshes.remove(index)
                        nextMesh.close()
                        throw e
                    }
                    spareMeshes[index] = SpareMesh(meshRes, prevUploaded)
                    bucketMeshes[index] = nextMesh
                    if (match) reused++ else sentVertices += data.vertexCount
                }
                nextMesh != null
            } else {
                if (modeChanged) spareMeshes.remove(index)?.mesh?.close()
                sentVertices += data.vertexCount
                replaceMeshResource(meshRes, data, useRaw)
            }
            if (uploaded) {
                uploadedBuckets[index] = data
                if (prevUploaded.isEmpty != data.isEmpty) {
                    entity.components.get<ModelComponent>()?.isVisible = !data.isEmpty
                }
            } else {
                allUploaded = false
                Log.e(TAG, "Mesh upload returned false for bucket=${bucket.id} mode=${if (useRaw) "raw_mesh" else "mesh_model"}")
            }
        }

        val uploadEndNs = java.lang.System.nanoTime()
        val sdkUploadMs = (uploadEndNs - uploadStartNs) / 1_000_000.0
        val kotlinRebuildMs = state.renderBuildResult.metrics.buildTimeMs
        val e2eUpdateMs = if (state.meshQueuedNanoTime > 0L) {
            ((uploadEndNs - state.meshQueuedNanoTime) / 1_000_000.0).coerceAtLeast(sdkUploadMs)
        } else {
            kotlinRebuildMs + sdkUploadMs
        }
        val uploaderLabel = if (state.preferRawMesh && rawMeshSupported) "raw_mesh" else "mesh_model"

        if (allUploaded) {
            lastMeshRevision = state.meshRevision
            lastPreferRawMesh = state.preferRawMesh
            uploadRetryCount = 0
        } else {
            retryUpload(state)
        }

        Log.i(
            TAG,
            String.format(
                Locale.US,
                "event=mesh_sync rev=%d uploader=%s dirty=%d/7 sent_vertices=%d tris=%d kotlin_rebuild_ms=%.3f sdk_upload_ms=%.3f e2e_update_ms=%.3f cutaway=%b timelapse=%b reused=%d",
                state.meshRevision,
                uploaderLabel,
                dirty.size, sentVertices,
                state.renderBuildResult.metrics.totalTriangles,
                kotlinRebuildMs,
                sdkUploadMs,
                e2eUpdateMs,
                state.cutawayEnabled,
                state.timelapseActive, reused,
            ),
        )
        IsleCraftStore.recordMeshUploadTelemetry(
            kotlinRebuildMs = kotlinRebuildMs,
            sdkUploadMs = sdkUploadMs,
            e2eUpdateMs = e2eUpdateMs,
            dirtyBuckets = dirty.size,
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
        camTargetScale = framing(preset)
        yawVelocity = 0f
        pitchVelocity = 0f
    }

    fun applyUserDrag(dx: Float, dy: Float) {
        camLerpActive = false
        val dYaw = (dx * 132f).coerceIn(-16f, 16f)
        val dPitch = (-dy * 106f).coerceIn(-12f, 12f)
        stageYawDeg = (stageYawDeg + dYaw) % 360f
        stagePitchDeg = (stagePitchDeg + dPitch).coerceIn(-55f, 75f)
        yawVelocity = yawVelocity * 0.56f + dYaw * 0.24f
        pitchVelocity = pitchVelocity * 0.56f + dPitch * 0.20f
        applyRootTransform()
    }

    fun applyUserScale(scaleFactor: Float) {
        camLerpActive = false
        userScale = (userScale * scaleFactor).coerceIn(0.60f, 1.55f)
        applyRootTransform()
    }

    fun needsFastTick(state: IsleCraftUiState): Boolean =
        underway || camLerpActive || dragging || scaling || impactActive || state.autoRotate ||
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
        if (stagingRevision != state.meshRevision) syncMeshIfNeeded(state)
        var rootDirty = false

        // 1) Smooth 280 ms camera preset interpolation
        if (camLerpActive) {
            val rawT = ((nowMs - camLerpStartMs) / 280f).coerceIn(0f, 1f)
            val ease = 1f - (1f - rawT) * (1f - rawT) * (1f - rawT) // cubic ease-out
            stageYawDeg = camStartYaw + normalizeAngleDelta(camTargetYaw, camStartYaw) * ease
            stagePitchDeg = camStartPitch + (camTargetPitch - camStartPitch) * ease
            userScale = camStartScale + (camTargetScale - camStartScale) * ease
            rootDirty = true
            if (rawT >= 1f) {
                stageYawDeg = camTargetYaw
                stagePitchDeg = camTargetPitch
                userScale = camTargetScale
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
        tickCanal(state, animSec, nowMs)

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
            lanternHaloMat?.setOpacity(0.58f + 0.07f * sin(animSec * 1.85f))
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
        if (!showBeacon && !beaconVisible) return
        beaconVisible = showBeacon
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
        lanternHaloEntity?.components?.get<ModelComponent>()?.isVisible = haloReady && timeOfDay != TimeOfDay.DAY
        lanternHaloMat?.setOpacity(if (isNight) 0.58f else 0.38f)

        // Studio 4-Light + Environment Lighting
        val l = resolved.lights
        baseVillageGlowIntensity = l.villageGlowIntensity
        envLightEntity?.components?.set(EnvironmentLightingSettingsComponent(l.envLightScale))
        keyLight?.components?.get<TransformComponent>()?.setEulerAngles(EulerAngles(l.keyPitchDeg, l.keyYawDeg, 0f))
        keyLight?.components?.set(DirectionalLightComponent(l.keyColor.toColor4(1f), l.keyIntensity, true))
        fillLight?.components?.set(DirectionalLightComponent(l.fillColor.toColor4(1f), l.fillIntensity, false))
        rimLight?.components?.set(PointLightComponent(l.rimColor.toColor4(1f), l.rimIntensity, 2.8f))
        villageGlowLight?.components?.set(
            PointLightComponent(l.villageGlowColor.toColor4(1f), l.villageGlowIntensity, l.villageGlowRadius),
        )
    }

    fun disposeAll() {
        cancelPreview()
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

        scenePosition = null
        handle = null
        focus = null
        shown = false
        crossing = null
        underway = false
        litGrid = null
        boat = emptyList()
        light = null
        preview = null
        safe { handleShape?.takeIf { it.valid }?.close() }
        handleShape = null
        for (m in canalResources) safe { if (m.valid) m.close() }
        canalResources.clear()
        safe { if (::shadeInk.isInitialized && shadeInk.valid) shadeInk.close() }
        haloReady = true
        beaconVisible = false
        safe { if (::previewInk.isInitialized && previewInk.valid) previewInk.close() }
        walker = emptyList()
        street = emptyList()
        walkGrid = null
        waterData = null
        pond = null
        dive = 0f
        wakeVisible = false
        for (m in bucketMeshes) safe { if (m.valid) m.close() }
        bucketMeshes.clear()
        for ((mesh, _) in spareMeshes.values) safe { if (mesh.valid) mesh.close() }
        spareMeshes.clear()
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
    val scope = rememberCoroutineScope()
    val holder = remember(scope) { DioramaSceneHolder(scope) }

    var sceneReadyKey by remember { mutableIntStateOf(0) }
    var lastGestureEndMs by remember { mutableLongStateOf(0L) }
    var pendingTap by remember { mutableStateOf<PendingSpatialTap?>(null) }
    var toastVisible by remember { mutableStateOf(false) }
    var cursorVisible by remember { mutableStateOf(false) }
    var zenInitialized by remember { mutableStateOf(false) }

    val bothSideClosed = !IsleWindow.BUILDER.mounted && !IsleWindow.GALLERY.mounted
    fun togglePanels() {
        if (bothSideClosed && !IsleCraftStore.uiState.value.zenMode) {
            IsleWindow.BUILDER.toggle(navigator)
            IsleWindow.GALLERY.toggle(navigator)
        } else {
            IsleCraftStore.toggleZenMode(!bothSideClosed)
        }
    }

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

    LaunchedEffect(holder, state.tool) {
        if (state.tool == CanalTool.RIVER) holder.prepareRiverTool()
    }

    // Submit edits on Main as soon as the store publishes them, independent of panel layout.
    LaunchedEffect(holder) {
        IsleCraftStore.uiState.collect { state ->
            holder.publishMesh(state)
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
        val trim = holder::trimCaches
        IsleCraftStore.renderCacheTrimmers.add(trim)
        onDispose {
            IsleCraftStore.renderCacheTrimmers.remove(trim)
            Log.i(TAG, "IsleDioramaStage disposing V2.0 7-bucket + living VFX ECS scene")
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
        else TargetEntity.any { e -> e == lp || e == bg || e == rt || e == holder.handle }
    }


    Box(modifier) {
        SpatialView(
            modifier = Modifier
                .pointerInput(sceneReadyKey) {
                    detectSpatialDragGesture(
                        targetedToEntity = interactiveTarget,
                        context = context,
                        onDragStart = { pos, value ->
                            pendingTap = null
                            holder.beginDrag(pos, value.targetEntity)
                        },
                        onDragCancel = {
                            holder.finishDrag(false)
                            lastGestureEndMs = SystemClock.uptimeMillis()
                        },
                        onDragEnd = {
                            holder.finishDrag(true)
                            lastGestureEndMs = SystemClock.uptimeMillis()
                        },
                        onDrag = {
                            if (!holder.scaling) {
                                pendingTap = null
                                holder.drag(it.dragAmount, it.targetEntity)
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
                            holder.finishDrag(false)
                            pendingTap = null
                        },
                        onScaleEnd = {
                            holder.scaling = false
                            lastGestureEndMs = SystemClock.uptimeMillis()
                        },
                        onScaleCancel = {
                            holder.scaling = false
                            lastGestureEndMs = SystemClock.uptimeMillis()
                        },
                        onScale = {
                            if (holder.scaling && it.scaleValue.isFinite() && it.scaleValue > 0f) {
                                holder.applyUserScale(it.scaleValue)
                            }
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
                            setPosition(Vector3(0f, 0.423f, 0.34f))
                            setScaleVector(uniform(1.12f))
                        }
                        content.addEntity(this)
                    }
                    Log.i(
                        TAG,
                        "Diorama V2.0.1 initialized: buckets=7 vfx=9 lights=4+env rawMesh=${holder.rawMeshSupported} verts=${state.renderBuildResult.metrics.totalVertices} tris=${state.renderBuildResult.metrics.totalTriangles}",
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "FATAL initializing IsleDioramaStage", e)
                    holder.disposeAll()
                }
            },
            update = { content, _ ->
                try {
                    if (holder.root == null) return@SpatialView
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

                    holder.scenePosition = { position ->
                        content.convertPosition(position, ViewCoordinateSpace.Global, content.localSpatialCoordinateSpace)
                    }
                    val tap = pendingTap
                    if (tap != null) {
                        pendingTap = null
                        val hitLayerPlane = tap.hitEntity == holder.layerPlaneEntity
                        val p = tap.position
                        val (rawGx, rawGz) = (if (tap.hitEntity == holder.handle) holder.focus else
                            holder.hit(Vector3(p.x, p.y, p.z), hitLayerPlane)) ?: return@SpatialView
                        if (state.grid.canal == null && state.centerTapMode == CenterTapMode.CYCLE_TIME) {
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
                if (state.grid.canal != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        for (tool in CanalTool.entries) {
                            GardenChip(tool.title, active = state.tool == tool) {
                                IsleCraftStore.chooseTool(tool)
                                if (tool == CanalTool.BUILD && bothSideClosed) togglePanels()
                            }
                        }
                        GardenChip("折返", enabled = state.route.isNotEmpty(), active = state.route.isNotEmpty(),
                            accent = GardenPalette.amber, accentFill = GardenPalette.amberDeep) { IsleCraftStore.sailAgain() }
                        GardenChip("撤销", enabled = state.canUndo) { IsleCraftStore.undo() }
                        GardenChip(state.timeOfDay.titleZh) { IsleCraftStore.cycleTimeOfDay() }
                        GardenChip("视角") { IsleCraftStore.cycleCameraPreset() }
                        GardenChip(if (bothSideClosed) "图纸" else "收起") { togglePanels() }
                    }
                    return@Column
                }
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
                        togglePanels()
                    }
                }
            }
        }
    }
}

@Composable
private fun DioramaTopPlaque(state: IsleCraftUiState, showToast: Boolean) {
    if (state.grid.canal != null) {
        val hint = when {
            state.tool == CanalTool.BUILD -> "第${state.selectedLayer + 1}层 · ${state.selectedBrush.titleZh}   轻点落笔"
            state.lastActionNote.startsWith("请保留") || state.lastActionNote.startsWith("桥位") -> state.lastActionNote
            state.tool == CanalTool.RIVER && state.route.isNotEmpty() -> "水路已通 · 继续划河，或让船折返"
            state.tool == CanalTool.RIVER -> "沿青石划出水路，松手开河"
            state.route.isEmpty() && state.grid.canal.bridges.values.none { it < 2 } -> "水路中断 · 沿岸开河，接通两处渡口"
            state.route.isEmpty() && state.grid.canal?.let { canal ->
                val low = canal.bridges.entries.singleOrNull { it.value < 2 }?.key
                low != null && GripIntent.canLiftFromDock(state.grid, canal.start, low)
            } == true -> "看向金灯或渡口，捏住上提放舟"
            state.route.isEmpty() -> "看向金色桥心，捏住上提放舟"
            else -> "水路已通 · 从一岸拖向对岸，再造一桥"
        }
        GardenText("${state.islandName}   ·   $hint", color = GardenPalette.amber, size = 18.sp, bold = true,
            modifier = Modifier.clip(CardShape).background(GardenPalette.panelBg).padding(horizontal = 20.dp, vertical = 10.dp))
        return
    }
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
