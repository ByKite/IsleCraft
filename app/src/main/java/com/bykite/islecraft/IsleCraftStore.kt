package com.bykite.islecraft

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.bykite.islecraft.audio.IsleSoundEngine
import com.bykite.islecraft.islecore.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.util.Locale

enum class DioramaCameraPreset(
    val id: String,
    val titleZh: String,
    val pitchDeg: Float,
    val yawDeg: Float,
) {
    HERO_ISO("hero_iso", "全景", 26f, -16f),
    EYE_BRIDGE("eye_bridge", "平视水巷", 5f, -4f),
    TOP_CANAL("top_canal", "俯瞰运河", 56f, -15f),
    LOW_CLIFF("low_cliff", "仰观浮岩", -16f, 26f),
}

enum class ExportFormat(val ext: String, val labelZh: String) {
    OBJ("obj", "OBJ+MTL 彩模"),
    STL("stl", "STL 渲染网"),
    JSON("isle.json", "JSON 蓝图"),
}

enum class CenterTapMode(val id: String, val labelZh: String) {
    BUILD("build", "点岛:筑境"),
    CYCLE_TIME("time", "点岛:天光"),
}

sealed interface RenderMode {
    data object Normal : RenderMode
    data class Cutaway(val maxLayer: Int) : RenderMode
    data class Timelapse(val step: Int, val total: Int, val labelZh: String, val maxLayer: Int) : RenderMode
}

data class SpatialCursorState(
    val x: Int,
    val y: Int,
    val z: Int,
    val isErase: Boolean = false,
    val isLayerFocus: Boolean = false,
    val isHover: Boolean = false,
    val isHintBeacon: Boolean = false,
)

data class MeshUploadTelemetry(
    val lastKotlinRebuildMs: Double = 0.0,
    val lastSdkUploadMs: Double = 0.0,
    val lastE2eUpdateMs: Double = 0.0,
    val lastDirtyBuckets: Int = 7,
    val lastUploaderMode: String = "raw_mesh",
)

enum class CanalTool(val title: String) {
    BRIDGE("提桥"), RIVER("开河"), BUILD("筑境")
}

data class IsleCraftUiState(
    val tool: CanalTool = CanalTool.BRIDGE,
    val sailing: Long = 0,
    val route: List<Moor> = emptyList(),
    val islandName: String,
    val activePresetId: String,
    val grid: IsleGrid,
    val buildResult: IsleBuildResult,
    val renderBuildResult: IsleBuildResult,
    val renderMode: RenderMode,
    val meshRevision: Long,
    val meshQueuedNanoTime: Long,
    val themeRevision: Long,
    val style: IsleStyle,
    val timeOfDay: TimeOfDay,
    val selectedLayer: Int,
    val selectedBrush: CellType,
    val cutawayEnabled: Boolean,
    val timelapseActive: Boolean,
    val timelapseStep: Int,
    val timelapseTotal: Int,
    val timelapseLabelZh: String?,
    val guidedTourActive: Boolean,
    val zenMode: Boolean,
    val evolutionToast: EvolutionToast?,
    val evolutionToastRevision: Long,
    val firstBridgeGuide: FirstBridgeGuideState,
    val completedDiscoveryStrokes: Set<DiscoveryStroke>,
    val discoveryHint: DiscoveryHint?,
    val cursor: SpatialCursorState?,
    val cursorRevision: Long,
    val impactCell: SpatialCursorState?,
    val impactRevision: Long,
    val soundMuted: Boolean,
    val centerTapMode: CenterTapMode,
    val newlyLitRules: Set<EvolutionRule>,
    val cardStatuses: List<PoeticCardStatus>,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val undoDepth: Int,
    val autoRotate: Boolean,
    val cameraPreset: DioramaCameraPreset,
    val cameraRevision: Long,
    val lastActionNote: String,
    val exportInFlight: Boolean,
    val lastExportSummary: String?,
    val lastExportReport: ExportHealthReport?,
    val lastJsonPath: String?,
    val hasAutoDraft: Boolean,
    val preferRawMesh: Boolean,
)

object IsleCraftStore {
    private const val TAG = "IsleCraft"

    internal val renderCacheTrimmers = mutableSetOf<() -> Unit>()

    fun trimRenderCaches() {
        renderCacheTrimmers.toList().forEach { it() }
    }

    private val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var timelapseJob: Job? = null
    private var guidedTourJob: Job? = null
    private var autoDraftJob: Job? = null
    @Volatile private var appBaseDir: File? = null

    private var lastBuildSoundMs = 0L
    private var buildComboStep = 0

    private val initialPreset = IslePresets.LANTERN_REACH
    private val initialSnapshot = IsleSnapshot(
        grid = initialPreset.grid,
        activePresetId = initialPreset.id,
        islandName = initialPreset.titleZh,
        style = initialPreset.recommendedStyle,
        timeOfDay = initialPreset.recommendedTime,
    )
    private val history = IsleSnapshotHistory(initialSnapshot)
    private val initialBuild = IsleGrammarEngine.build(initialPreset.grid)
    private val initialHint = IsleInspirationAdvisor.nextJiangnanStroke(
        grid = initialPreset.grid,
        style = initialPreset.recommendedStyle,
        timeOfDay = initialPreset.recommendedTime,
        completedStrokes = emptySet(),
        activePresetId = initialPreset.id,
    )

    private val _telemetryState = MutableStateFlow(
        MeshUploadTelemetry(lastKotlinRebuildMs = initialBuild.metrics.buildTimeMs),
    )
    val telemetryState: StateFlow<MeshUploadTelemetry> = _telemetryState.asStateFlow()

    private val _uiState = MutableStateFlow(
        IsleCraftUiState(
            islandName = initialPreset.titleZh,
            activePresetId = initialPreset.id,
            grid = initialPreset.grid,
            buildResult = initialBuild,
            renderBuildResult = initialBuild,
            renderMode = RenderMode.Normal,
            meshRevision = 1L,
            meshQueuedNanoTime = System.nanoTime(),
            themeRevision = 1L,
            style = initialPreset.recommendedStyle,
            timeOfDay = initialPreset.recommendedTime,
            selectedLayer = 0,
            selectedBrush = CellType.STONE,
            cutawayEnabled = false,
            timelapseActive = false,
            timelapseStep = 0,
            timelapseTotal = 0,
            timelapseLabelZh = null,
            guidedTourActive = false,
            zenMode = true,
            evolutionToast = null,
            evolutionToastRevision = 0L,
            firstBridgeGuide = FirstBridgeGuideState.initial().onDismissed(),
            completedDiscoveryStrokes = emptySet(),
            discoveryHint = initialHint,
            cursor = null,
            cursorRevision = 0L,
            impactCell = null,
            impactRevision = 0L,
            soundMuted = false,
            centerTapMode = CenterTapMode.BUILD,
            newlyLitRules = emptySet(),
            cardStatuses = PoeticCards.evaluateAll(initialBuild.metrics),
            canUndo = false,
            canRedo = false,
            undoDepth = 0,
            autoRotate = false,
            cameraPreset = DioramaCameraPreset.HERO_ISO,
            cameraRevision = 1L,
            lastActionNote = "看向金灯，轻点或捏住上提",
            exportInFlight = false,
            lastExportSummary = null,
            lastExportReport = null,
            lastJsonPath = null,
            hasAutoDraft = false,
            preferRawMesh = true,
        ),
    )

    val uiState: StateFlow<IsleCraftUiState> = _uiState.asStateFlow()

    init {
        logSnapshot("init", initialBuild.metrics, initialPreset.recommendedStyle, initialPreset.recommendedTime)
    }

    fun initStorage(context: Context) {
        val base = context.applicationContext.getExternalFilesDir(null) ?: context.applicationContext.filesDir
        appBaseDir = base
        storeScope.launch(Dispatchers.IO) {
            val hasDraft = IsleBlueprintStorage.loadAutoDraft(base).isSuccess
            if (hasDraft) {
                _uiState.update { it.copy(hasAutoDraft = true) }
            }
        }
    }

    private fun scheduleAutoDraftSave(snapshot: IsleSnapshot) {
        val base = appBaseDir ?: return
        autoDraftJob?.cancel()
        autoDraftJob = storeScope.launch(Dispatchers.IO) {
            delay(500L)
            try {
                val bp = IsleBlueprint(
                    name = snapshot.islandName,
                    style = snapshot.style,
                    timeOfDay = snapshot.timeOfDay,
                    grid = snapshot.grid,
                )
                IsleBlueprintStorage.saveAutoDraft(base, snapshot.activePresetId, bp)
            } catch (e: Exception) {
                Log.w(TAG, "Auto-draft save skipped: ${e.message}")
            }
        }
    }

    fun restoreAutoDraft(context: Context) {
        val base = appBaseDir ?: context.getExternalFilesDir(null) ?: context.filesDir
        storeScope.launch(Dispatchers.IO) {
            val loaded = IsleBlueprintStorage.loadAutoDraft(base)
            withContext(Dispatchers.Main.immediate) {
                loaded.onSuccess { res ->
                    val bp = res.blueprint
                    val snap = IsleSnapshot(
                        grid = bp.grid,
                        activePresetId = bp.name.takeIf { it.isNotBlank() }?.let { _uiState.value.activePresetId } ?: "custom_isle",
                        islandName = bp.name,
                        style = bp.style,
                        timeOfDay = bp.timeOfDay,
                    )
                    history.commit(snap)
                    _uiState.update { it.copy(hasAutoDraft = false) }
                    applySnapshot(snap, "restore_draft", recordHistory = false, playAudio = true) { _, m, _ ->
                        "已恢复上次自动草稿「${bp.name}」（${m.totalOccupied} 格）"
                    }
                }.onFailure {
                    _uiState.update { it.copy(hasAutoDraft = false, lastActionNote = "暂无可恢复的自动草稿") }
                }
            }
        }
    }

    fun dismissAutoDraftBanner(context: Context? = null) {
        val base = appBaseDir ?: context?.let { it.getExternalFilesDir(null) ?: it.filesDir }
        _uiState.update { it.copy(hasAutoDraft = false) }
        if (base != null) {
            storeScope.launch(Dispatchers.IO) { IsleBlueprintStorage.clearAutoDraft(base) }
        }
    }

    private fun logSnapshot(event: String, m: IsleMetrics, style: IsleStyle, time: TimeOfDay) {
        Log.i(
            TAG,
            String.format(
                Locale.US,
                "event=%s style=%s time=%s cells=%d bridges=%d pavilions=%d gables=%d falls=%d lanterns=%d rules=%d/%d tris=%d buildMs=%.2f",
                event, style.id, time.id, m.totalOccupied, m.archBridgeCount,
                m.evolvedPavilionCount, m.horseHeadGableCount, m.waterfallCount, m.lanternCount,
                m.activeRules.size, EvolutionRule.entries.size, m.totalTriangles, m.buildTimeMs,
            ),
        )
    }

    private fun buildRenderResult(
        grid: IsleGrid,
        fullBuild: IsleBuildResult,
        cutaway: Boolean,
        layer: Int,
    ): IsleBuildResult =
        if (!cutaway || layer >= IsleSpec.GRID_H - 1) {
            fullBuild
        } else {
            IsleGrammarEngine.build(grid, maxLayer = layer, preserveUpperAdjacency = true)
        }

    private fun hasSameRenderGeometry(a: IsleBuildResult, b: IsleBuildResult): Boolean =
        a.batches.size == b.batches.size && a.batches.indices.all { a.batches[it].sameContentAs(b.batches[it]) }

    private fun nextComboStep(isEdit: Boolean): Int {
        if (!isEdit) return 0
        val now = SystemClock.uptimeMillis()
        buildComboStep = if (now - lastBuildSoundMs <= 1800L) (buildComboStep + 1) % 8 else 0
        lastBuildSoundMs = now
        return buildComboStep
    }

    private fun cancelGuidedTourIfRunning() {
        val job = guidedTourJob
        guidedTourJob = null
        job?.cancel()
        if (_uiState.value.guidedTourActive) {
            _uiState.update { it.copy(guidedTourActive = false) }
        }
    }

    private fun cancelTimelapseLocked(restoreMesh: Boolean) {
        val wasActive = timelapseJob != null || _uiState.value.timelapseActive
        val job = timelapseJob
        timelapseJob = null
        job?.cancel()
        if (!wasActive) return
        val prev = _uiState.value
        val restoredRender = if (restoreMesh) {
            buildRenderResult(prev.grid, prev.buildResult, prev.cutawayEnabled, prev.selectedLayer)
        } else {
            prev.renderBuildResult
        }
        val needsUpload = restoreMesh && !hasSameRenderGeometry(prev.renderBuildResult, restoredRender)
        val nextMode = if (prev.cutawayEnabled) RenderMode.Cutaway(prev.selectedLayer) else RenderMode.Normal
        _uiState.update { cur ->
            cur.copy(
                renderMode = nextMode,
                timelapseActive = false,
                timelapseStep = 0,
                timelapseTotal = 0,
                timelapseLabelZh = null,
                renderBuildResult = restoredRender,
                meshRevision = if (needsUpload) cur.meshRevision + 1L else cur.meshRevision,
                meshQueuedNanoTime = if (needsUpload) System.nanoTime() else cur.meshQueuedNanoTime,
                evolutionToast = null,
                evolutionToastRevision = cur.evolutionToastRevision + 1L,
            )
        }
    }

    fun dismissEvolutionToast(revision: Long) {
        _uiState.update { cur ->
            if (cur.evolutionToastRevision == revision && cur.evolutionToast != null) {
                cur.copy(evolutionToast = null)
            } else {
                cur
            }
        }
    }

    fun stopTimelapseIfRunning() {
        cancelGuidedTourIfRunning()
        cancelTimelapseLocked(restoreMesh = true)
    }

    fun setPreferRawMesh(enabled: Boolean) {
        _uiState.update {
            it.copy(
                preferRawMesh = enabled,
                meshRevision = it.meshRevision + 1L,
                meshQueuedNanoTime = System.nanoTime(),
            )
        }
        Log.i(TAG, "event=raw_mesh_toggle enabled=$enabled")
    }

    private fun applySnapshot(
        snapshot: IsleSnapshot,
        eventName: String,
        recordHistory: Boolean = true,
        placedCell: CellType? = null,
        cursor: SpatialCursorState? = null,
        emitDiffToast: Boolean = false,
        playAudio: Boolean = false,
        isUserVoxelEdit: Boolean = false,
        prepared: PreparedRiver? = null,
        noteBuilder: (prev: IsleMetrics, next: IsleMetrics, diff: GrammarDiffSummary) -> String,
    ) {
        cancelGuidedTourIfRunning()
        if (recordHistory && !history.commit(snapshot)) {
            cancelTimelapseLocked(restoreMesh = true)
            return
        }
        cancelTimelapseLocked(restoreMesh = false)
        val prevState = _uiState.value

        val queuedAt = System.nanoTime()
        val rebuilt = prepared?.match(prevState.grid, prevState.buildResult, snapshot.grid)
            ?: IsleGrammarEngine.update(prevState.grid, prevState.buildResult, snapshot.grid)
        val enteringCanal = snapshot.grid.canal != null && prevState.grid.canal == null
        val layer = if (enteringCanal) 0 else prevState.selectedLayer
        val renderRebuilt = buildRenderResult(snapshot.grid, rebuilt, prevState.cutawayEnabled, layer)
        val cards = PoeticCards.evaluateAll(rebuilt.metrics)
        val diff = IsleEvolutionDiff.diff(
            before = prevState.buildResult.metrics,
            after = rebuilt.metrics,
            beforeCards = prevState.cardStatuses,
            afterCards = cards,
            placedCell = placedCell,
        )
        val note = noteBuilder(prevState.buildResult.metrics, rebuilt.metrics, diff)
        val themeChanged = prevState.style != snapshot.style || prevState.timeOfDay != snapshot.timeOfDay
        val toast = if (emitDiffToast) diff.primaryToast else null
        val meshActuallyChanged = !hasSameRenderGeometry(prevState.renderBuildResult, renderRebuilt)

        if (playAudio) {
            val combo = nextComboStep(isUserVoxelEdit)
            val layerY = cursor?.y ?: prevState.selectedLayer
            val isCritical = diff.primaryCue == SoundCue.CARD_UNLOCK_CHORD || diff.primaryCue == SoundCue.BRIDGE_CHORD
            IsleSoundEngine.play(diff.primaryCue, layerY = layerY, comboStep = combo, critical = isCritical)
        }
        if (toast != null) {
            Log.i(TAG, "event=evolution_toast badge=${toast.badgeZh} headline=${toast.headlineZh} cue=${toast.soundCue.name}")
        }

        val toastChanged = toast != null || prevState.evolutionToast != null
        val prevGuide = prevState.firstBridgeGuide
        // Only mark first bridge guide built on genuine user voxel edits in Misty Jiangnan (never on preset switch / undo!)
        val nextGuide = when {
            !prevGuide.active -> prevGuide
            isUserVoxelEdit &&
                snapshot.activePresetId == FirstBridgeGuideState.TARGET_PRESET_ID &&
                rebuilt.metrics.archBridgeCount > prevState.buildResult.metrics.archBridgeCount -> {
                Log.i(TAG, "event=first_bridge_guide status=completed bridges=${rebuilt.metrics.archBridgeCount}")
                prevGuide.onBridgeBuilt()
            }
            snapshot.activePresetId != FirstBridgeGuideState.TARGET_PRESET_ID ||
                snapshot.grid.get(prevGuide.targetX, prevGuide.targetY, prevGuide.targetZ) != CellType.EMPTY ||
                snapshot.grid.get(prevGuide.targetX, prevGuide.targetY - 1, prevGuide.targetZ) != CellType.WATER ||
                eventName == "clear" ||
                eventName == "import_json" -> prevGuide.onDismissed()
            else -> prevGuide
        }

        val nextCompletedStrokes = HashSet(prevState.completedDiscoveryStrokes)
        if (isUserVoxelEdit && snapshot.activePresetId == FirstBridgeGuideState.TARGET_PRESET_ID) {
            if (rebuilt.metrics.archBridgeCount > prevState.buildResult.metrics.archBridgeCount) {
                nextCompletedStrokes.add(DiscoveryStroke.BRIDGE)
            }
            if (rebuilt.metrics.waterfallCount > prevState.buildResult.metrics.waterfallCount) {
                nextCompletedStrokes.add(DiscoveryStroke.WATERFALL)
            }
            if (rebuilt.metrics.maxStoryLevel >= 4) {
                nextCompletedStrokes.add(DiscoveryStroke.COURTYARD_CARD)
            }
        }
        if (snapshot.timeOfDay == TimeOfDay.NIGHT) {
            nextCompletedStrokes.add(DiscoveryStroke.NIGHT_LANTERNS)
        }
        val nextHint = IsleInspirationAdvisor.nextJiangnanStroke(
            grid = snapshot.grid,
            style = snapshot.style,
            timeOfDay = snapshot.timeOfDay,
            completedStrokes = nextCompletedStrokes,
            activePresetId = snapshot.activePresetId,
        )

        val renderMode = if (prevState.cutawayEnabled) RenderMode.Cutaway(layer) else RenderMode.Normal
        _uiState.update { cur ->
            cur.copy(
                islandName = snapshot.islandName,
                activePresetId = snapshot.activePresetId,
                grid = snapshot.grid,
                route = Waterways.route(snapshot.grid),
                tool = if (enteringCanal) CanalTool.BRIDGE else cur.tool,
                selectedLayer = layer,
                buildResult = rebuilt,
                renderBuildResult = renderRebuilt,
                renderMode = renderMode,
                meshRevision = if (meshActuallyChanged) cur.meshRevision + 1L else cur.meshRevision,
                meshQueuedNanoTime = if (meshActuallyChanged) queuedAt else cur.meshQueuedNanoTime,
                themeRevision = if (themeChanged) cur.themeRevision + 1L else cur.themeRevision,
                style = snapshot.style,
                timeOfDay = snapshot.timeOfDay,
                evolutionToast = toast,
                evolutionToastRevision = if (toastChanged) cur.evolutionToastRevision + 1L else cur.evolutionToastRevision,
                firstBridgeGuide = nextGuide,
                completedDiscoveryStrokes = nextCompletedStrokes,
                discoveryHint = nextHint,
                cursor = if (enteringCanal) null else cursor ?: cur.cursor,
                cursorRevision = if (cursor != null) cur.cursorRevision + 1L else cur.cursorRevision,
                impactCell = if (isUserVoxelEdit && cursor != null) cursor else cur.impactCell,
                impactRevision = if (isUserVoxelEdit && cursor != null) cur.impactRevision + 1L else cur.impactRevision,
                newlyLitRules = diff.newlyActivatedRules,
                cardStatuses = cards,
                canUndo = history.canUndo,
                canRedo = history.canRedo,
                undoDepth = history.undoDepth,
                lastActionNote = note,
            )
        }
        if (isUserVoxelEdit || eventName in listOf("clear", "undo", "redo")) {
            scheduleAutoDraftSave(snapshot)
        }
        logSnapshot(eventName, rebuilt.metrics, snapshot.style, snapshot.timeOfDay)
    }

    private fun applyGridChange(
        nextGrid: IsleGrid,
        eventName: String,
        recordHistory: Boolean = true,
        placedCell: CellType? = null,
        cursor: SpatialCursorState? = null,
        emitDiffToast: Boolean = false,
        playAudio: Boolean = false,
        isUserVoxelEdit: Boolean = false,
        prepared: PreparedRiver? = null,
        noteBuilder: (prev: IsleMetrics, next: IsleMetrics, diff: GrammarDiffSummary) -> String,
    ) {
        val prevState = _uiState.value
        val snapshot = IsleSnapshot(
            grid = nextGrid,
            activePresetId = prevState.activePresetId,
            islandName = prevState.islandName,
            style = prevState.style,
            timeOfDay = prevState.timeOfDay,
        )
        applySnapshot(
            snapshot = snapshot,
            eventName = eventName,
            recordHistory = recordHistory,
            placedCell = placedCell,
            cursor = cursor,
            emitDiffToast = emitDiffToast,
            playAudio = playAudio,
            isUserVoxelEdit = isUserVoxelEdit,
            prepared = prepared,
            noteBuilder = noteBuilder,
        )
    }

    fun setHoverCell(x: Int?, z: Int?) {
        val cur = _uiState.value
        if (cur.timelapseActive) return
        if (x == null || z == null) {
            if (cur.cursor?.isHover == true) {
                _uiState.update { it.copy(cursor = it.cursor?.copy(isHover = false)) }
            }
            return
        }
        if (cur.cursor?.x == x && cur.cursor.y == cur.selectedLayer && cur.cursor.z == z && cur.cursor.isHover) return
        val existing = cur.grid.get(x, cur.selectedLayer, z)
        val willErase = cur.selectedBrush == CellType.EMPTY || existing == cur.selectedBrush
        _uiState.update {
            it.copy(
                cursor = SpatialCursorState(
                    x = x,
                    y = cur.selectedLayer,
                    z = z,
                    isErase = willErase,
                    isLayerFocus = false,
                    isHover = true,
                    isHintBeacon = false,
                ),
                cursorRevision = it.cursorRevision + 1L,
            )
        }
    }

    fun chooseTool(tool: CanalTool) {
        stopTimelapseIfRunning()
        if (tool != CanalTool.BUILD && _uiState.value.selectedLayer != 0) setLayer(0)
        _uiState.update { it.copy(tool = tool, autoRotate = false, cursor = null, lastActionNote = tool.title) }
        if (tool == CanalTool.RIVER) setCameraPreset(DioramaCameraPreset.TOP_CANAL)
    }

    fun sailAgain() {
        _uiState.update { it.copy(sailing = it.sailing + 1) }
    }

    internal fun editCanal(grid: IsleGrid, event: String, prepared: PreparedRiver? = null) {
        val old = _uiState.value.grid
        if (old.canal == null || grid.canal == null || grid == old) {
            _uiState.update { it.copy(lastActionNote = "请保留建筑与桥头，沿空地或青石开河") }
            return
        }
        applyGridChange(grid, event, playAudio = true, isUserVoxelEdit = true, prepared = prepared,
            placedCell = if (event == "river") CellType.WATER else CellType.STONE
        ) { _, _, _ -> if (Waterways.route(grid).isEmpty()) "航道未通 · 试试提桥或绕行" else "水巷已通 · 乌篷启航" }
    }

    fun tapCell(x: Int, z: Int, source: String = "grid") {
        val state = _uiState.value
        val y = state.selectedLayer
        val existing = state.grid.get(x, y, z)
        val canal = state.grid.canal
        if (canal != null && !state.timelapseActive) {
            val point = Moor(x,z)
            val level = canal.bridges[point]
            if (state.tool == CanalTool.RIVER) {
                editCanal(Waterways.carve(state.grid, listOf(point)), "river")
                return
            }
            if (state.tool == CanalTool.BRIDGE) {
                if (Waterways.alongX(state.grid, point) != null) {
                    val nextLevel = when (level) { null, 2 -> 0; else -> 2 }
                    editCanal(Waterways.bridge(state.grid, point, nextLevel), "bridge_tap")
                } else _uiState.update { it.copy(lastActionNote = "桥位需两侧青石、前后有水") }
                return
            }
            if (y == 0 && level != null && state.selectedBrush == CellType.EMPTY) {
                editCanal(Waterways.bridge(state.grid, point, null), "remove_bridge")
                return
            }
            if (existing == state.selectedBrush) return
        }
        // Zero-friction toggle: tapping same brush type erases it; otherwise paints brush
        val target = if (state.selectedBrush != CellType.EMPTY && existing == state.selectedBrush) {
            CellType.EMPTY
        } else {
            state.selectedBrush
        }
        val next = state.grid.withCell(x, y, z, target)
        val cursor = SpatialCursorState(x = x, y = y, z = z, isErase = target == CellType.EMPTY, isLayerFocus = false)
        if (next == state.grid) {
            _uiState.update { it.copy(cursor = cursor, cursorRevision = it.cursorRevision + 1L) }
            IsleSoundEngine.play(SoundCue.ERASE_SOFT, layerY = y, comboStep = 0)
            return
        }
        val eventTag = if (source == "spatial3d") "spatial_tap($x,$y,$z)->${target.id}" else "tap($x,$y,$z)->${target.id}"
        applyGridChange(
            nextGrid = next,
            eventName = eventTag,
            placedCell = target,
            cursor = cursor,
            emitDiffToast = true,
            playAudio = true,
            isUserVoxelEdit = true,
        ) { _, curr, diff ->
            val primary = diff.primaryToast
            when {
                primary != null -> "${primary.headlineZh}（${primary.badgeZh}）"
                target == CellType.EMPTY -> "已拆除 L$y($x,$z) · ${curr.totalTriangles} 面"
                else -> "已在 L$y($x,$z) 筑「${target.titleZh}」· ${curr.totalTriangles} 面"
            }
        }
    }

    fun setCell(x: Int, y: Int, z: Int, type: CellType) {
        val state = _uiState.value
        val next = state.grid.withCell(x, y, z, type)
        val cursor = SpatialCursorState(x = x, y = y, z = z, isErase = type == CellType.EMPTY, isLayerFocus = false)
        applyGridChange(
            nextGrid = next,
            eventName = "set($x,$y,$z)->${type.id}",
            placedCell = type,
            cursor = cursor,
            emitDiffToast = true,
            playAudio = true,
            isUserVoxelEdit = true,
        ) { _, _, diff ->
            val primary = diff.primaryToast
            if (primary != null) "${primary.headlineZh}（${primary.badgeZh}）"
            else "已在 L$y($x,$z) 设为「${type.titleZh}」"
        }
    }

    fun onSpatialIslandTap(x: Int, z: Int) {
        val state = _uiState.value
        if (state.grid.canal != null) {
            if (!state.timelapseActive) tapCell(x, z, source = "spatial3d")
            return
        }
        when (state.centerTapMode) {
            CenterTapMode.BUILD -> tapCell(x, z, source = "spatial3d")
            CenterTapMode.CYCLE_TIME -> {
                cycleTimeOfDay()
                Log.i(TAG, "event=spatial_tap_time next=${_uiState.value.timeOfDay.id}")
            }
        }
    }

    fun cycleTimeOfDay() {
        val next = when (_uiState.value.timeOfDay) {
            TimeOfDay.DAY -> TimeOfDay.DUSK
            TimeOfDay.DUSK -> TimeOfDay.NIGHT
            TimeOfDay.NIGHT -> TimeOfDay.DAY
        }
        setTimeOfDay(next)
    }

    fun cycleCameraPreset() {
        val all = DioramaCameraPreset.entries
        val idx = (all.indexOf(_uiState.value.cameraPreset) + 1) % all.size
        setCameraPreset(all[idx])
    }

    fun toggleZenMode(forced: Boolean? = null) {
        val next = forced ?: !_uiState.value.zenMode
        _uiState.update {
            it.copy(
                zenMode = next,
                lastActionNote = if (next) "已进入纯享观景模式（再点恢复建造侧窗）" else "已展开双侧营造面板",
            )
        }
        Log.i(TAG, "event=zen_mode enabled=$next")
    }

    fun dismissDiscoveryGuide() {
        _uiState.update {
            it.copy(
                firstBridgeGuide = it.firstBridgeGuide.onDismissed(),
                completedDiscoveryStrokes = DiscoveryStroke.entries.toSet(),
                discoveryHint = null,
                lastActionNote = "已收起初学引导，随时可点「灵感一笔」获得营造建议",
            )
        }
    }

    fun focusHint(hint: DiscoveryHint) {
        cancelGuidedTourIfRunning()
        if (hint.targetTime != null) {
            setTimeOfDay(hint.targetTime)
            return
        }
        val brush = hint.brush ?: _uiState.value.selectedBrush
        val wasTimelapse = _uiState.value.timelapseActive
        if (wasTimelapse) cancelTimelapseLocked(restoreMesh = false)
        val cur = _uiState.value
        val nextRender = buildRenderResult(cur.grid, cur.buildResult, cur.cutawayEnabled, hint.y)
        val meshChanged = !hasSameRenderGeometry(cur.renderBuildResult, nextRender)
        val beaconCursor = SpatialCursorState(
            x = hint.x,
            y = hint.y,
            z = hint.z,
            isErase = false,
            isLayerFocus = true,
            isHintBeacon = true,
        )
        IsleSoundEngine.play(SoundCue.PAVILION_CHIME, layerY = hint.y, comboStep = 0)
        _uiState.update { st ->
            st.copy(
                selectedLayer = hint.y,
                tool = CanalTool.BUILD,
                selectedBrush = brush,
                renderBuildResult = nextRender,
                renderMode = if (st.cutawayEnabled) RenderMode.Cutaway(hint.y) else RenderMode.Normal,
                meshRevision = if (meshChanged) st.meshRevision + 1L else st.meshRevision,
                meshQueuedNanoTime = if (meshChanged) System.nanoTime() else st.meshQueuedNanoTime,
                cursor = beaconCursor,
                cursorRevision = st.cursorRevision + 1L,
                evolutionToast = EvolutionToast(
                    badgeZh = hint.badgeZh,
                    headlineZh = "「${hint.titleZh}」",
                    detailZh = hint.instructionZh,
                    rule = null,
                    soundCue = SoundCue.PAVILION_CHIME,
                ),
                evolutionToastRevision = st.evolutionToastRevision + 1L,
                lastActionNote = hint.instructionZh,
            )
        }
        Log.i(TAG, "event=focus_hint target=(${hint.x},${hint.y},${hint.z}) brush=${brush.id} title=${hint.titleZh}")
    }

    fun triggerInspirationSpark() {
        val st = _uiState.value
        val activeStroke = st.discoveryHint
        if (activeStroke != null) {
            focusHint(activeStroke)
            return
        }
        val spark = IsleInspirationAdvisor.suggestNextSpark(st.grid, st.cardStatuses)
        if (spark != null) {
            focusHint(spark)
        } else {
            _uiState.update { it.copy(lastActionNote = "整座浮岛已臻圆满，可自由挥洒或切换预设探索！") }
        }
    }

    fun focusCardHint(cardId: String) {
        val st = _uiState.value
        val hint = IsleInspirationAdvisor.suggestForCard(cardId, st.grid)
        if (hint != null) {
            focusHint(hint)
        } else {
            val card = PoeticCards.all.firstOrNull { it.id == cardId }
            _uiState.update {
                it.copy(lastActionNote = "「${card?.titleZh ?: "营造印章"}」已成境或需先多留一格空位")
            }
        }
    }

    fun toggleCenterTapMode() {
        if (_uiState.value.timelapseActive) cancelTimelapseLocked(restoreMesh = true)
        val prev = _uiState.value
        val next = if (prev.centerTapMode == CenterTapMode.BUILD) CenterTapMode.CYCLE_TIME else CenterTapMode.BUILD
        _uiState.update {
            it.copy(
                centerTapMode = next,
                lastActionNote = if (next == CenterTapMode.BUILD) {
                    "中窗点选模式：直点 3D 浮岛即时落子（当前 L${prev.selectedLayer}）"
                } else {
                    "中窗点选模式：轻点 3D 浮岛循环切换昼/暮/月夜"
                },
            )
        }
        Log.i(TAG, "event=center_tap_mode mode=${next.id}")
    }

    fun setBrush(brush: CellType) {
        cancelGuidedTourIfRunning()
        if (_uiState.value.timelapseActive) cancelTimelapseLocked(restoreMesh = true)
        _uiState.update {
            it.copy(
                selectedBrush = brush,
                tool = CanalTool.BUILD,
                lastActionNote = "画笔：${brush.titleZh} — ${brush.hintZh}",
            )
        }
    }

    fun setLayer(layer: Int) {
        val clamped = layer.coerceIn(0, IsleSpec.GRID_H - 1)
        val wasTimelapse = _uiState.value.timelapseActive
        if (wasTimelapse) cancelTimelapseLocked(restoreMesh = false)
        val cur = _uiState.value
        val useGuideCell = cur.firstBridgeGuide.active && clamped == cur.firstBridgeGuide.targetY &&
            cur.firstBridgeGuide.isTargetCell(clamped, cur.firstBridgeGuide.targetX, cur.firstBridgeGuide.targetZ, cur.grid)
        val focusX = if (useGuideCell) cur.firstBridgeGuide.targetX else (cur.cursor?.x ?: 4)
        val focusZ = if (useGuideCell) cur.firstBridgeGuide.targetZ else (cur.cursor?.z ?: 4)
        val nextCursor = SpatialCursorState(
            x = focusX,
            y = clamped,
            z = focusZ,
            isErase = false,
            isLayerFocus = true,
            isHintBeacon = useGuideCell,
        )
        val queuedAt = System.nanoTime()
        val nextRender = buildRenderResult(cur.grid, cur.buildResult, cur.cutawayEnabled, clamped)
        val meshChanged = wasTimelapse || !hasSameRenderGeometry(cur.renderBuildResult, nextRender)

        _uiState.update { st ->
            st.copy(
                selectedLayer = clamped,
                tool = CanalTool.BUILD,
                renderBuildResult = nextRender,
                renderMode = if (st.cutawayEnabled) RenderMode.Cutaway(clamped) else RenderMode.Normal,
                meshRevision = if (meshChanged) st.meshRevision + 1L else st.meshRevision,
                meshQueuedNanoTime = if (meshChanged) queuedAt else st.meshQueuedNanoTime,
                cursor = nextCursor,
                cursorRevision = st.cursorRevision + 1L,
                lastActionNote = if (st.cutawayEnabled) {
                    "真剖面切至 L0–L$clamped（内部梁柱与水巷清晰可见）"
                } else {
                    "切至施工层 L$clamped（第 ${clamped + 1} 层 · 3D 光框已联动）"
                },
            )
        }
        Log.i(TAG, "event=layer layer=$clamped cutaway=${cur.cutawayEnabled}")
    }

    fun toggleCutaway(forced: Boolean? = null) {
        val prev = _uiState.value
        val next = forced ?: !prev.cutawayEnabled
        if (next == prev.cutawayEnabled) {
            if (prev.timelapseActive) cancelTimelapseLocked(restoreMesh = true)
            return
        }
        if (prev.timelapseActive) cancelTimelapseLocked(restoreMesh = false)
        val cur = _uiState.value
        val queuedAt = System.nanoTime()
        val nextRender = buildRenderResult(cur.grid, cur.buildResult, next, cur.selectedLayer)
        val meshChanged = !hasSameRenderGeometry(cur.renderBuildResult, nextRender)
        val toast = if (next) {
            EvolutionToast(
                badgeZh = "建筑剖面 L0–L${cur.selectedLayer}",
                headlineZh = "「建筑剖面 · 透视 L0–L${cur.selectedLayer}」",
                detailZh = "保留上层邻接，直视楼板木梁与内部水巷",
                rule = null,
                soundCue = SoundCue.STONE_TAP,
            )
        } else {
            EvolutionToast(
                badgeZh = "全岛视图",
                headlineZh = "「全岛复原 · 六层尽览」",
                detailZh = "已恢复完整叠院与飞檐渲染",
                rule = null,
                soundCue = SoundCue.STONE_TAP,
            )
        }
        IsleSoundEngine.play(SoundCue.STONE_TAP, layerY = cur.selectedLayer, comboStep = 0)
        _uiState.update { st ->
            st.copy(
                cutawayEnabled = next,
                renderBuildResult = nextRender,
                renderMode = if (next) RenderMode.Cutaway(st.selectedLayer) else RenderMode.Normal,
                meshRevision = if (meshChanged) st.meshRevision + 1L else st.meshRevision,
                meshQueuedNanoTime = if (meshChanged) queuedAt else st.meshQueuedNanoTime,
                evolutionToast = toast,
                evolutionToastRevision = st.evolutionToastRevision + 1L,
                lastActionNote = if (next) {
                    "已开启真剖面透视：显示 L0–L${st.selectedLayer} 梁架与水巷（${nextRender.metrics.totalTriangles} 面）"
                } else {
                    "已关闭分层剖面：恢复全岛渲染（${st.buildResult.metrics.totalTriangles} 面）"
                },
            )
        }
        Log.i(TAG, "event=cutaway enabled=$next maxLayer=${cur.selectedLayer} tris=${nextRender.metrics.totalTriangles}")
    }

    fun startOrStopTimelapse() {
        cancelGuidedTourIfRunning()
        val cur = _uiState.value
        if (cur.timelapseActive) {
            cancelTimelapseLocked(restoreMesh = true)
            _uiState.update { it.copy(lastActionNote = "已中断筑境生长回放，恢复完整浮岛") }
            Log.i(TAG, "event=timelapse_stop")
            return
        }
        val frames = IsleTimelapse.buildFrames(cur.grid)
        if (frames.isEmpty()) {
            _uiState.update { it.copy(lastActionNote = "当前画布为空，请先铺设地块再回放筑境演进") }
            return
        }
        val stepDelayMs = (4800L / frames.size).coerceIn(580L, 1200L)
        Log.i(TAG, "event=timelapse_start frames=${frames.size} stepDelayMs=$stepDelayMs")
        var jobRef: Job? = null
        jobRef = storeScope.launch {
            try {
                for (frame in frames) {
                    val stepQueuedAt = System.nanoTime()
                    val stepBuild = IsleGrammarEngine.build(frame.grid)
                    val stepNum = frame.stepIndex + 1
                    val toast = EvolutionToast(
                        badgeZh = "筑境 $stepNum/${frame.totalSteps}",
                        headlineZh = "「L${frame.maxLayer} ${frame.stageTitleZh}」",
                        detailZh = frame.stageSubtitleZh,
                        rule = null,
                        soundCue = if (stepNum == frame.totalSteps) SoundCue.CARD_UNLOCK_CHORD else SoundCue.BRIDGE_CHORD,
                    )
                    val cue = when {
                        stepNum == frame.totalSteps -> SoundCue.CARD_UNLOCK_CHORD
                        frame.stepIndex == 0 -> SoundCue.WATER_DROP
                        frame.maxLayer == 0 -> SoundCue.STONE_TAP
                        frame.maxLayer == 1 -> SoundCue.BRIDGE_CHORD
                        frame.maxLayer == 2 -> SoundCue.ROOF_EAVE
                        else -> SoundCue.PAVILION_CHIME
                    }
                    IsleSoundEngine.play(cue, layerY = frame.maxLayer, comboStep = stepNum % 8)
                    val label = "L${frame.maxLayer} ${frame.stageTitleZh}"
                    _uiState.update { latest ->
                        val changed = !hasSameRenderGeometry(latest.renderBuildResult, stepBuild)
                        latest.copy(
                            renderMode = RenderMode.Timelapse(stepNum, frame.totalSteps, label, frame.maxLayer),
                            timelapseActive = true,
                            timelapseStep = stepNum,
                            timelapseTotal = frame.totalSteps,
                            timelapseLabelZh = label,
                            renderBuildResult = stepBuild,
                            meshRevision = if (changed) latest.meshRevision + 1L else latest.meshRevision,
                            meshQueuedNanoTime = if (changed) stepQueuedAt else latest.meshQueuedNanoTime,
                            evolutionToast = toast,
                            evolutionToastRevision = latest.evolutionToastRevision + 1L,
                            lastActionNote = "筑境演进 $stepNum/${frame.totalSteps} · $label（${frame.stageSubtitleZh}）",
                        )
                    }
                    Log.i(TAG, "event=timelapse_step step=$stepNum/${frame.totalSteps} layer=${frame.maxLayer} tris=${stepBuild.metrics.totalTriangles}")
                    delay(stepDelayMs)
                }
                val doneState = _uiState.value
                val restoreGuideFocus = doneState.firstBridgeGuide.shouldRestoreFocusAfterTimelapse(
                    doneState.activePresetId,
                    doneState.grid,
                )
                val targetLayer = if (restoreGuideFocus) doneState.firstBridgeGuide.targetY else doneState.selectedLayer
                val targetBrush = if (restoreGuideFocus) CellType.STONE else doneState.selectedBrush
                val targetCursor = if (restoreGuideFocus) {
                    SpatialCursorState(
                        x = doneState.firstBridgeGuide.targetX,
                        y = doneState.firstBridgeGuide.targetY,
                        z = doneState.firstBridgeGuide.targetZ,
                        isErase = false,
                        isLayerFocus = true,
                        isHintBeacon = true,
                    )
                } else {
                    doneState.cursor
                }
                val finalRender = buildRenderResult(doneState.grid, doneState.buildResult, doneState.cutawayEnabled, targetLayer)
                val needsFinalUpload = !hasSameRenderGeometry(doneState.renderBuildResult, finalRender)
                val doneMode = if (doneState.cutawayEnabled) RenderMode.Cutaway(targetLayer) else RenderMode.Normal
                _uiState.update { st ->
                    st.copy(
                        renderMode = doneMode,
                        timelapseActive = false,
                        timelapseStep = frames.size,
                        timelapseTotal = frames.size,
                        timelapseLabelZh = null,
                        selectedLayer = targetLayer,
                        selectedBrush = targetBrush,
                        cursor = targetCursor,
                        cursorRevision = if (restoreGuideFocus) st.cursorRevision + 1L else st.cursorRevision,
                        renderBuildResult = finalRender,
                        meshRevision = if (needsFinalUpload) st.meshRevision + 1L else st.meshRevision,
                        meshQueuedNanoTime = if (needsFinalUpload) System.nanoTime() else st.meshQueuedNanoTime,
                        evolutionToast = null,
                        evolutionToastRevision = st.evolutionToastRevision + 1L,
                        lastActionNote = if (restoreGuideFocus) {
                            "筑境回放完成 · 直点 3D 金柱或 L1「桥+」水道格落青石，即时遇水成桥"
                        } else {
                            "筑境生长回放完成（${frames.size} 阶段 · ${st.buildResult.metrics.totalTriangles} 面）"
                        },
                    )
                }
                Log.i(TAG, "event=timelapse_done frames=${frames.size} skipped_redundant_upload=${!needsFinalUpload}")
            } finally {
                if (timelapseJob === jobRef) timelapseJob = null
            }
        }
        timelapseJob = jobRef
    }

    /**
     * 15-second hands-free poetic showcase tour for exhibitions & judges:
     * Day Hero -> Dusk Bridge Eye-Level -> Night Lanterns 360° -> Cross-Section Cutaway -> Day Hero.
     */
    fun startOrStopGuidedTour() {
        if (_uiState.value.guidedTourActive) {
            cancelGuidedTourIfRunning()
            _uiState.update { it.copy(autoRotate = false, lastActionNote = "已结束自动风物漫游") }
            return
        }
        cancelTimelapseLocked(restoreMesh = true)
        var jobRef: Job? = null
        jobRef = storeScope.launch {
            _uiState.update { it.copy(guidedTourActive = true, lastActionNote = "开启 15 秒风物自动漫游...") }
            Log.i(TAG, "event=guided_tour_start")
            try {
                setCameraPreset(DioramaCameraPreset.HERO_ISO)
                setTimeOfDay(TimeOfDay.DAY)
                _uiState.update { it.copy(autoRotate = true) }
                delay(3200L)

                setCameraPreset(DioramaCameraPreset.EYE_BRIDGE)
                setTimeOfDay(TimeOfDay.DUSK)
                delay(3500L)

                setCameraPreset(DioramaCameraPreset.HERO_ISO)
                setTimeOfDay(TimeOfDay.NIGHT)
                _uiState.update { it.copy(autoRotate = true) }
                delay(4200L)

                setLayer(1)
                toggleCutaway(true)
                setCameraPreset(DioramaCameraPreset.TOP_CANAL)
                delay(3200L)

                toggleCutaway(false)
                setTimeOfDay(TimeOfDay.DAY)
                setCameraPreset(DioramaCameraPreset.HERO_ISO)
                Log.i(TAG, "event=guided_tour_done")
            } finally {
                if (guidedTourJob === jobRef) guidedTourJob = null
                _uiState.update { it.copy(guidedTourActive = false, autoRotate = false) }
            }
        }
        guidedTourJob = jobRef
    }

    fun toggleMute(forced: Boolean? = null) {
        val prev = _uiState.value
        val next = forced ?: !prev.soundMuted
        IsleSoundEngine.muted = next
        if (!next) {
            IsleSoundEngine.play(SoundCue.STONE_TAP, layerY = prev.selectedLayer, comboStep = 0)
        }
        _uiState.update {
            it.copy(
                soundMuted = next,
                lastActionNote = if (next) "已静音五声古韵拟音" else "已开启纯 Kotlin 五声古韵拟音",
            )
        }
        Log.i(TAG, "event=mute muted=$next")
    }

    fun setStyle(style: IsleStyle) {
        val prev = _uiState.value
        if (prev.style == style) return
        history.updateCurrent { it.copy(style = style) }
        IsleSoundEngine.play(SoundCue.ROOF_EAVE, layerY = prev.selectedLayer, comboStep = 0)
        _uiState.update {
            it.copy(
                style = style,
                themeRevision = it.themeRevision + 1L,
                lastActionNote = "切换风貌：${style.titleZh}（${style.subtitleZh}）",
            )
        }
        logSnapshot("style", prev.buildResult.metrics, style, prev.timeOfDay)
    }

    fun setTimeOfDay(time: TimeOfDay) {
        val prev = _uiState.value
        if (prev.timeOfDay == time) return
        history.updateCurrent { it.copy(timeOfDay = time) }
        val toast = if (time == TimeOfDay.NIGHT) {
            EvolutionToast(
                badgeZh = "月夜启灯",
                headlineZh = "「月夜灯火 · 孔明灯升」",
                detailZh = "万家窗棂点亮，天灯伴月缓升",
                rule = EvolutionRule.EAVE_LANTERNS,
                soundCue = SoundCue.NIGHT_WINDCHIME,
            )
        } else {
            null
        }
        val toastChanged = toast != null || prev.evolutionToast != null
        IsleSoundEngine.play(if (time == TimeOfDay.NIGHT) SoundCue.NIGHT_WINDCHIME else SoundCue.PAVILION_CHIME)
        val nextStrokes = if (time == TimeOfDay.NIGHT) {
            prev.completedDiscoveryStrokes + DiscoveryStroke.NIGHT_LANTERNS
        } else {
            prev.completedDiscoveryStrokes
        }
        val nextHint = IsleInspirationAdvisor.nextJiangnanStroke(
            grid = prev.grid,
            style = prev.style,
            timeOfDay = time,
            completedStrokes = nextStrokes,
            activePresetId = prev.activePresetId,
        )
        _uiState.update {
            it.copy(
                timeOfDay = time,
                themeRevision = it.themeRevision + 1L,
                completedDiscoveryStrokes = nextStrokes,
                discoveryHint = nextHint,
                evolutionToast = toast,
                evolutionToastRevision = if (toastChanged) it.evolutionToastRevision + 1L else it.evolutionToastRevision,
                lastActionNote = when (time) {
                    TimeOfDay.DAY -> "切换天光：清朗白昼"
                    TimeOfDay.DUSK -> "切换天光：琥珀暮色 · 廊檐初明"
                    TimeOfDay.NIGHT -> "切换天光：月夜灯火 · 万家窗棂点亮、孔明灯升腾"
                },
            )
        }
        logSnapshot("time", prev.buildResult.metrics, prev.style, time)
    }

    fun loadPreset(preset: IslePreset) {
        cancelGuidedTourIfRunning()
        cancelTimelapseLocked(restoreMesh = false)
        if (preset.grid.canal != null) chooseTool(CanalTool.BRIDGE)
        val snapshot = IsleSnapshot(
            grid = preset.grid,
            activePresetId = preset.id,
            islandName = preset.titleZh,
            style = preset.recommendedStyle,
            timeOfDay = preset.recommendedTime,
        )
        val changed = history.commit(snapshot)
        if (!changed) {
            val prev = _uiState.value
            val themeChanged = prev.style != preset.recommendedStyle || prev.timeOfDay != preset.recommendedTime
            val renderRebuilt = buildRenderResult(preset.grid, prev.buildResult, prev.cutawayEnabled, prev.selectedLayer)
            val meshChanged = !hasSameRenderGeometry(prev.renderBuildResult, renderRebuilt)
            _uiState.update { cur ->
                cur.copy(
                    islandName = preset.titleZh,
                    activePresetId = preset.id,
                    grid = preset.grid,
                    renderBuildResult = renderRebuilt,
                    meshRevision = if (meshChanged) cur.meshRevision + 1L else cur.meshRevision,
                    meshQueuedNanoTime = if (meshChanged) System.nanoTime() else cur.meshQueuedNanoTime,
                    themeRevision = if (themeChanged) cur.themeRevision + 1L else cur.themeRevision,
                    style = preset.recommendedStyle,
                    timeOfDay = preset.recommendedTime,
                    evolutionToast = null,
                    evolutionToastRevision = cur.evolutionToastRevision + 1L,
                    firstBridgeGuide = if (preset.id != FirstBridgeGuideState.TARGET_PRESET_ID) {
                        cur.firstBridgeGuide.onDismissed()
                    } else {
                        cur.firstBridgeGuide
                    },
                    newlyLitRules = emptySet(),
                    lastActionNote = "已载入预设「${preset.titleZh}」· ${cur.buildResult.metrics.archBridgeCount} 拱桥 / ${cur.buildResult.metrics.evolvedPavilionCount} 亭阁",
                )
            }
            logSnapshot("preset:${preset.id}", prev.buildResult.metrics, preset.recommendedStyle, preset.recommendedTime)
            return
        }
        applySnapshot(snapshot, "preset:${preset.id}", recordHistory = false, playAudio = true) { _, m, _ ->
            "已载入预设「${preset.titleZh}」· ${m.archBridgeCount} 拱桥 / ${m.evolvedPavilionCount} 亭阁"
        }
    }

    fun clearIsland() {
        applyGridChange(IsleGrid.empty(), "clear", placedCell = CellType.EMPTY, playAudio = true) { _, _, _ ->
            "已清空浮岛画布（可点「撤销」随时复原）"
        }
    }

    fun undo() {
        val restored = history.undo() ?: return
        applySnapshot(restored, "undo", recordHistory = false, placedCell = CellType.EMPTY, playAudio = true) { _, m, _ ->
            "已撤销一步（${restored.islandName} · ${m.totalOccupied} 格）"
        }
    }

    fun redo() {
        val restored = history.redo() ?: return
        applySnapshot(restored, "redo", recordHistory = false, placedCell = CellType.STONE, playAudio = true) { _, m, _ ->
            "已重做一步（${restored.islandName} · ${m.totalOccupied} 格）"
        }
    }

    fun toggleAutoRotate() {
        val next = !_uiState.value.autoRotate
        _uiState.update {
            it.copy(
                autoRotate = next,
                lastActionNote = if (next) "开启浮岛 360° 缓转观赏" else "已暂停自转",
            )
        }
    }

    fun setCameraPreset(preset: DioramaCameraPreset) {
        _uiState.update {
            it.copy(
                cameraPreset = preset,
                cameraRevision = it.cameraRevision + 1L,
                autoRotate = false,
                lastActionNote = "视角切至「${preset.titleZh}」",
            )
        }
        Log.i(TAG, "event=camera preset=${preset.id}")
    }

    /**
     * Updates upload metrics on a dedicated telemetry flow so the 3 Spatial windows
     * never recompose on every GPU mesh synchronization.
     */
    fun recordMeshUploadTelemetry(
        kotlinRebuildMs: Double,
        sdkUploadMs: Double,
        e2eUpdateMs: Double,
        dirtyBuckets: Int,
        uploaderMode: String,
    ) {
        _telemetryState.value = MeshUploadTelemetry(
            lastKotlinRebuildMs = kotlinRebuildMs,
            lastSdkUploadMs = sdkUploadMs,
            lastE2eUpdateMs = e2eUpdateMs,
            lastDirtyBuckets = dirtyBuckets,
            lastUploaderMode = uploaderMode,
        )
    }

    fun copyBlueprintJsonToClipboard(context: Context) {
        val st = _uiState.value
        val bp = IsleBlueprint(name = st.islandName, style = st.style, timeOfDay = st.timeOfDay, grid = st.grid)
        val json = IsleExporter.exportJson(bp)
        val code = IsleExporter.computeBlueprintCode(bp)
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("IsleCraft Blueprint $code", json))
            IsleSoundEngine.play(SoundCue.STONE_TAP)
            _uiState.update { it.copy(lastActionNote = "已复制蓝图 JSON 到剪贴板（校验码 $code · ${json.length} B）") }
        } catch (e: Exception) {
            _uiState.update { it.copy(lastActionNote = "复制剪贴板失败：${e.message}") }
        }
    }

    fun importBlueprintFromClipboard(context: Context) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
            if (text.isBlank()) {
                _uiState.update { it.copy(lastActionNote = "剪贴板为空，请先复制 .isle.json 内容") }
                return
            }
            IsleExporter.importJson(text).onSuccess { bp ->
                val snap = IsleSnapshot(
                    grid = bp.grid,
                    activePresetId = "clipboard_isle",
                    islandName = bp.name,
                    style = bp.style,
                    timeOfDay = bp.timeOfDay,
                )
                history.commit(snap)
                applySnapshot(snap, "import_clipboard", recordHistory = false, playAudio = true) { _, m, _ ->
                    "已从剪贴板复原「${bp.name}」（${m.totalOccupied} 格）"
                }
            }.onFailure { err ->
                _uiState.update { it.copy(lastActionNote = "剪贴板蓝图格式无效：${err.message}") }
            }
        } catch (e: Exception) {
            _uiState.update { it.copy(lastActionNote = "读取剪贴板失败：${e.message}") }
        }
    }

    fun exportArtifact(context: Context, format: ExportFormat, subDir: String? = null) {
        val snapshotState = _uiState.value
        if (snapshotState.exportInFlight && subDir == null) {
            _uiState.update { it.copy(lastActionNote = "正在后台导出中，请稍候...") }
            return
        }
        val baseDir = context.applicationContext.getExternalFilesDir(null) ?: context.applicationContext.filesDir
        val slug = IsleBlueprintStorage.sanitizeSlug(snapshotState.activePresetId)
        val blueprint = IsleBlueprint(
            name = snapshotState.islandName,
            style = snapshotState.style,
            timeOfDay = snapshotState.timeOfDay,
            grid = snapshotState.grid,
        )
        val buildSnapshot = snapshotState.buildResult
        _uiState.update { it.copy(exportInFlight = true) }

        storeScope.launch(Dispatchers.IO) {
            val startNs = System.nanoTime()
            try {
                val file: File
                val byteCount: Int
                var companionNote = ""
                when (format) {
                    ExportFormat.JSON -> {
                        val saved = IsleBlueprintStorage.saveBlueprint(
                            baseDir = baseDir,
                            slug = slug,
                            blueprint = blueprint,
                            subDir = subDir,
                        )
                        file = saved.file
                        byteCount = saved.byteCount
                    }
                    ExportFormat.OBJ -> {
                        val exportDir = IsleBlueprintStorage.resolveExportDir(baseDir, subDir)
                        val mtlName = "$slug.mtl"
                        val mtlFile = File(exportDir, mtlName)
                        val mtlText = IsleExporter.exportMtl(blueprint.style, blueprint.timeOfDay)
                        IsleBlueprintStorage.writeTextAtomic(mtlFile, mtlText)

                        file = File(exportDir, "$slug.obj")
                        val tmpObj = File(exportDir, "$slug.obj.tmp")
                        BufferedWriter(OutputStreamWriter(FileOutputStream(tmpObj), Charsets.UTF_8), 64 * 1024).use { writer ->
                            IsleExporter.writeObj(
                                result = buildSnapshot,
                                writer = writer,
                                title = blueprint.name,
                                mtlFileName = mtlName,
                                useSubBandMaterials = true,
                            )
                        }
                        if (!tmpObj.renameTo(file)) {
                            tmpObj.copyTo(file, overwrite = true)
                            tmpObj.delete()
                        }
                        byteCount = file.length().toInt()
                        companionNote = " + $mtlName (28色)"
                    }
                    ExportFormat.STL -> {
                        val exportDir = IsleBlueprintStorage.resolveExportDir(baseDir, subDir)
                        file = File(exportDir, "$slug.stl")
                        val tmpStl = File(exportDir, "$slug.stl.tmp")
                        FileOutputStream(tmpStl).buffered(64 * 1024).use { out ->
                            IsleExporter.writeBinaryStl(
                                result = buildSnapshot,
                                out = out,
                                headerText = "IsleCraft V1.1 ${blueprint.style.id} 150mm",
                            )
                        }
                        if (!tmpStl.renameTo(file)) {
                            tmpStl.copyTo(file, overwrite = true)
                            tmpStl.delete()
                        }
                        byteCount = file.length().toInt()
                        companionNote = " (Binary STL)"
                    }
                }
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
                val report = IsleExporter.inspectExport(buildSnapshot, blueprint, byteCount)
                val kb = byteCount / 1024.0
                val summary = String.format(
                    Locale.US,
                    "已导出 %s%s（%.1f KB · %.0f ms）\n%s\n校验码 %s · %s",
                    file.name,
                    companionNote,
                    kb,
                    elapsedMs,
                    report.summaryZh,
                    report.blueprintCode,
                    file.absolutePath,
                )
                withContext(Dispatchers.Main.immediate) {
                    IsleSoundEngine.play(SoundCue.CARD_UNLOCK_CHORD, layerY = 2, comboStep = 0, critical = true)
                    _uiState.update { cur ->
                        cur.copy(
                            exportInFlight = false,
                            lastActionNote = "导出成功：${file.name}$companionNote（${report.blueprintCode}）",
                            lastExportSummary = summary,
                            lastExportReport = report,
                            lastJsonPath = if (format == ExportFormat.JSON && subDir == null) file.absolutePath else cur.lastJsonPath,
                        )
                    }
                    Log.i(
                        TAG,
                        String.format(
                            Locale.US,
                            "event=export format=%s subdir=%s bytes=%d exportMs=%.1f verts=%d tris=%d boundsMm=%.1fx%.1fx%.1f buckets=%d code=%s path=%s",
                            format.ext,
                            subDir ?: "user",
                            byteCount,
                            elapsedMs,
                            report.vertexCount,
                            report.triangleCount,
                            report.boundsMm.widthMm,
                            report.boundsMm.depthMm,
                            report.boundsMm.heightMm,
                            report.nonEmptyBucketCount,
                            report.blueprintCode,
                            file.absolutePath,
                        ),
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Export failed: ${format.ext}", e)
                withContext(Dispatchers.Main.immediate) {
                    _uiState.update { cur ->
                        cur.copy(
                            exportInFlight = false,
                            lastActionNote = "导出失败：${e.message}",
                        )
                    }
                }
            }
        }
    }

    fun importLatestJson(context: Context, subDir: String? = null) {
        val state = _uiState.value
        val baseDir = context.applicationContext.getExternalFilesDir(null) ?: context.applicationContext.filesDir
        val loaded = IsleBlueprintStorage.loadLatestBlueprint(
            baseDir = baseDir,
            fallbackSlug = state.activePresetId,
            subDir = subDir,
        )
        loaded.onSuccess { res ->
            val bp = res.blueprint
            val snapshot = IsleSnapshot(
                grid = bp.grid,
                activePresetId = res.slug,
                islandName = bp.name,
                style = bp.style,
                timeOfDay = bp.timeOfDay,
            )
            history.commit(snapshot)
            applySnapshot(snapshot, "import_json", recordHistory = false, playAudio = true) { _, m, _ ->
                "已从 ${res.file.name} 复原蓝图（${m.totalOccupied} 格）"
            }
            if (subDir == null) {
                _uiState.update { it.copy(lastJsonPath = res.file.absolutePath) }
            }
        }.onFailure { err ->
            Log.e(TAG, "JSON import failed", err)
            _uiState.update { it.copy(lastActionNote = "蓝图解析失败：${err.message}") }
        }
    }
}
