package com.bykite.islecraft

import android.content.Context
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
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

enum class DioramaCameraPreset(
    val id: String,
    val titleZh: String,
    val pitchDeg: Float,
    val yawDeg: Float,
) {
    HERO_ISO("hero_iso", "全景", 28f, -40f),
    EYE_BRIDGE("eye_bridge", "平视水巷", 10f, 36f),
    TOP_CANAL("top_canal", "俯瞰运河", 56f, -15f),
    LOW_CLIFF("low_cliff", "仰观浮岩", -16f, 26f),
}

enum class ExportFormat(val ext: String, val labelZh: String) {
    OBJ("obj", "OBJ 模型"),
    STL("stl", "STL 打印件"),
    JSON("isle.json", "JSON 蓝图"),
}

enum class CenterTapMode(val id: String, val labelZh: String) {
    BUILD("build", "点岛:筑境"),
    CYCLE_TIME("time", "点岛:天光"),
}

data class SpatialCursorState(
    val x: Int,
    val y: Int,
    val z: Int,
    val isErase: Boolean = false,
    val isLayerFocus: Boolean = false,
)

data class IsleCraftUiState(
    val islandName: String,
    val activePresetId: String,
    val grid: IsleGrid,
    val buildResult: IsleBuildResult,
    val renderBuildResult: IsleBuildResult,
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
    val evolutionToast: EvolutionToast?,
    val evolutionToastRevision: Long,
    val firstBridgeGuide: FirstBridgeGuideState,
    val cursor: SpatialCursorState?,
    val cursorRevision: Long,
    val soundMuted: Boolean,
    val centerTapMode: CenterTapMode,
    val newlyLitRules: Set<EvolutionRule>,
    val lastSdkUploadMs: Double,
    val lastE2eUpdateMs: Double,
    val cardStatuses: List<PoeticCardStatus>,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val undoDepth: Int,
    val autoRotate: Boolean,
    val cameraPreset: DioramaCameraPreset,
    val cameraRevision: Long,
    val lastActionNote: String,
    val lastExportSummary: String?,
    val lastExportReport: ExportHealthReport?,
    val lastJsonPath: String?,
)

object IsleCraftStore {
    private const val TAG = "IsleCraft"

    private val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var timelapseJob: Job? = null

    private val initialPreset = IslePresets.MISTY_JIANGNAN
    private val initialSnapshot = IsleSnapshot(
        grid = initialPreset.grid,
        activePresetId = initialPreset.id,
        islandName = initialPreset.titleZh,
        style = initialPreset.recommendedStyle,
        timeOfDay = initialPreset.recommendedTime,
    )
    private val history = IsleSnapshotHistory(initialSnapshot)
    private val initialBuild = IsleGrammarEngine.build(initialPreset.grid)

    private val _uiState = MutableStateFlow(
        IsleCraftUiState(
            islandName = initialPreset.titleZh,
            activePresetId = initialPreset.id,
            grid = initialPreset.grid,
            buildResult = initialBuild,
            renderBuildResult = initialBuild,
            meshRevision = 1L,
            meshQueuedNanoTime = System.nanoTime(),
            themeRevision = 1L,
            style = initialPreset.recommendedStyle,
            timeOfDay = initialPreset.recommendedTime,
            selectedLayer = FirstBridgeGuideState.TARGET_Y,
            selectedBrush = CellType.STONE,
            cutawayEnabled = false,
            timelapseActive = false,
            timelapseStep = 0,
            timelapseTotal = 0,
            timelapseLabelZh = null,
            evolutionToast = null,
            evolutionToastRevision = 0L,
            firstBridgeGuide = FirstBridgeGuideState.initial(),
            cursor = SpatialCursorState(
                x = FirstBridgeGuideState.TARGET_X,
                y = FirstBridgeGuideState.TARGET_Y,
                z = FirstBridgeGuideState.TARGET_Z,
                isErase = false,
                isLayerFocus = true,
            ),
            cursorRevision = 1L,
            soundMuted = false,
            centerTapMode = CenterTapMode.BUILD,
            newlyLitRules = emptySet(),
            lastSdkUploadMs = 0.0,
            lastE2eUpdateMs = 0.0,
            cardStatuses = PoeticCards.evaluateAll(initialBuild.metrics),
            canUndo = false,
            canRedo = false,
            undoDepth = 0,
            autoRotate = false,
            cameraPreset = DioramaCameraPreset.HERO_ISO,
            cameraRevision = 1L,
            lastActionNote = "首步体验：在 L1 高亮「桥+」水道格落一格青石，即时遇水成桥",
            lastExportSummary = null,
            lastExportReport = null,
            lastJsonPath = null,
        ),
    )

    val uiState: StateFlow<IsleCraftUiState> = _uiState.asStateFlow()

    init {
        logSnapshot("init", initialBuild.metrics, initialPreset.recommendedStyle, initialPreset.recommendedTime)
    }

    private fun logSnapshot(event: String, m: IsleMetrics, style: IsleStyle, time: TimeOfDay) {
        Log.i(
            TAG,
            String.format(
                Locale.US,
                "event=%s style=%s time=%s cells=%d bridges=%d pavilions=%d gables=%d falls=%d lanterns=%d rules=%d/12 tris=%d buildMs=%.2f",
                event, style.id, time.id, m.totalOccupied, m.archBridgeCount,
                m.evolvedPavilionCount, m.horseHeadGableCount, m.waterfallCount, m.lanternCount,
                m.activeRules.size, m.totalTriangles, m.buildTimeMs,
            ),
        )
    }

    private fun buildRenderResult(grid: IsleGrid, fullBuild: IsleBuildResult, cutaway: Boolean, layer: Int): IsleBuildResult =
        if (!cutaway || layer >= IsleSpec.GRID_H - 1) fullBuild else IsleGrammarEngine.build(grid, maxLayer = layer)

    private fun cancelTimelapseLocked(restoreMesh: Boolean) {
        val wasActive = timelapseJob != null || _uiState.value.timelapseActive
        timelapseJob?.cancel()
        timelapseJob = null
        if (!wasActive) return
        val prev = _uiState.value
        val restoredRender = if (restoreMesh) {
            buildRenderResult(prev.grid, prev.buildResult, prev.cutawayEnabled, prev.selectedLayer)
        } else {
            prev.renderBuildResult
        }
        _uiState.value = prev.copy(
            timelapseActive = false,
            timelapseStep = 0,
            timelapseTotal = 0,
            timelapseLabelZh = null,
            renderBuildResult = restoredRender,
            meshRevision = if (restoreMesh) prev.meshRevision + 1L else prev.meshRevision,
            meshQueuedNanoTime = if (restoreMesh) System.nanoTime() else prev.meshQueuedNanoTime,
            evolutionToast = null,
            evolutionToastRevision = prev.evolutionToastRevision + 1L,
        )
    }

    fun dismissEvolutionToast(revision: Long) {
        val cur = _uiState.value
        if (cur.evolutionToastRevision == revision && cur.evolutionToast != null) {
            _uiState.value = cur.copy(evolutionToast = null)
        }
    }

    fun stopTimelapseIfRunning() {
        cancelTimelapseLocked(restoreMesh = true)
    }

    private fun applySnapshot(
        snapshot: IsleSnapshot,
        eventName: String,
        recordHistory: Boolean = true,
        placedCell: CellType? = null,
        cursor: SpatialCursorState? = null,
        emitDiffToast: Boolean = false,
        playAudio: Boolean = false,
        noteBuilder: (prev: IsleMetrics, next: IsleMetrics, diff: GrammarDiffSummary) -> String,
    ) {
        if (recordHistory && !history.commit(snapshot)) {
            cancelTimelapseLocked(restoreMesh = true)
            return
        }
        cancelTimelapseLocked(restoreMesh = false)
        val prevState = _uiState.value

        val queuedAt = System.nanoTime()
        val rebuilt = IsleGrammarEngine.build(snapshot.grid)
        val renderRebuilt = buildRenderResult(snapshot.grid, rebuilt, prevState.cutawayEnabled, prevState.selectedLayer)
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

        if (playAudio) {
            IsleSoundEngine.play(diff.primaryCue)
        }
        if (toast != null) {
            Log.i(TAG, "event=evolution_toast badge=${toast.badgeZh} headline=${toast.headlineZh} cue=${toast.soundCue.name}")
        }

        val toastChanged = toast != null || prevState.evolutionToast != null
        val prevGuide = prevState.firstBridgeGuide
        val nextGuide = when {
            !prevGuide.active -> prevGuide
            rebuilt.metrics.archBridgeCount > prevState.buildResult.metrics.archBridgeCount -> {
                Log.i(TAG, "event=first_bridge_guide status=completed bridges=${rebuilt.metrics.archBridgeCount}")
                prevGuide.onBridgeBuilt()
            }
            snapshot.activePresetId != FirstBridgeGuideState.TARGET_PRESET_ID ||
                snapshot.grid.get(prevGuide.targetX, prevGuide.targetY, prevGuide.targetZ) != CellType.EMPTY ||
                eventName == "clear" ||
                eventName == "import_json" -> prevGuide.onDismissed()
            else -> prevGuide
        }
        _uiState.value = prevState.copy(
            islandName = snapshot.islandName,
            activePresetId = snapshot.activePresetId,
            grid = snapshot.grid,
            buildResult = rebuilt,
            renderBuildResult = renderRebuilt,
            meshRevision = prevState.meshRevision + 1L,
            meshQueuedNanoTime = queuedAt,
            themeRevision = if (themeChanged) prevState.themeRevision + 1L else prevState.themeRevision,
            style = snapshot.style,
            timeOfDay = snapshot.timeOfDay,
            evolutionToast = toast,
            evolutionToastRevision = if (toastChanged) prevState.evolutionToastRevision + 1L else prevState.evolutionToastRevision,
            firstBridgeGuide = nextGuide,
            cursor = cursor ?: prevState.cursor,
            cursorRevision = if (cursor != null) prevState.cursorRevision + 1L else prevState.cursorRevision,
            newlyLitRules = diff.newlyActivatedRules,
            cardStatuses = cards,
            canUndo = history.canUndo,
            canRedo = history.canRedo,
            undoDepth = history.undoDepth,
            lastActionNote = note,
        )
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
            noteBuilder = noteBuilder,
        )
    }

    fun tapCell(x: Int, z: Int, source: String = "grid") {
        val state = _uiState.value
        val y = state.selectedLayer
        val existing = state.grid.get(x, y, z)
        // Zero-friction toggle: tapping same brush type erases it; otherwise paints brush
        val target = if (state.selectedBrush != CellType.EMPTY && existing == state.selectedBrush) {
            CellType.EMPTY
        } else {
            state.selectedBrush
        }
        val next = state.grid.withCell(x, y, z, target)
        val cursor = SpatialCursorState(x = x, y = y, z = z, isErase = target == CellType.EMPTY, isLayerFocus = false)
        if (next == state.grid) {
            _uiState.value = state.copy(cursor = cursor, cursorRevision = state.cursorRevision + 1L)
            IsleSoundEngine.play(SoundCue.ERASE_SOFT)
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
        ) { _, _, diff ->
            val primary = diff.primaryToast
            if (primary != null) "${primary.headlineZh}（${primary.badgeZh}）"
            else "已在 L$y($x,$z) 设为「${type.titleZh}」"
        }
    }

    fun onSpatialIslandTap(x: Int, z: Int) {
        val state = _uiState.value
        when (state.centerTapMode) {
            CenterTapMode.BUILD -> tapCell(x, z, source = "spatial3d")
            CenterTapMode.CYCLE_TIME -> {
                val nextTime = when (state.timeOfDay) {
                    TimeOfDay.DAY -> TimeOfDay.DUSK
                    TimeOfDay.DUSK -> TimeOfDay.NIGHT
                    TimeOfDay.NIGHT -> TimeOfDay.DAY
                }
                setTimeOfDay(nextTime)
                Log.i(TAG, "event=spatial_tap_time next=${nextTime.id}")
            }
        }
    }

    fun toggleCenterTapMode() {
        if (_uiState.value.timelapseActive) cancelTimelapseLocked(restoreMesh = true)
        val prev = _uiState.value
        val next = if (prev.centerTapMode == CenterTapMode.BUILD) CenterTapMode.CYCLE_TIME else CenterTapMode.BUILD
        _uiState.value = prev.copy(
            centerTapMode = next,
            lastActionNote = if (next == CenterTapMode.BUILD) {
                "中窗点选模式：直点 3D 浮岛即时落子（当前 L${prev.selectedLayer}）"
            } else {
                "中窗点选模式：轻点 3D 浮岛循环切换昼/暮/月夜"
            },
        )
        Log.i(TAG, "event=center_tap_mode mode=${next.id}")
    }

    fun setBrush(brush: CellType) {
        if (_uiState.value.timelapseActive) cancelTimelapseLocked(restoreMesh = true)
        _uiState.value = _uiState.value.copy(
            selectedBrush = brush,
            lastActionNote = "画笔：${brush.titleZh} — ${brush.hintZh}",
        )
    }

    fun setLayer(layer: Int) {
        val clamped = layer.coerceIn(0, IsleSpec.GRID_H - 1)
        val wasTimelapse = _uiState.value.timelapseActive
        if (wasTimelapse) cancelTimelapseLocked(restoreMesh = false)
        val cur = _uiState.value
        val useGuideCell = cur.firstBridgeGuide.active && clamped == cur.firstBridgeGuide.targetY
        val focusX = if (useGuideCell) cur.firstBridgeGuide.targetX else (cur.cursor?.x ?: 4)
        val focusZ = if (useGuideCell) cur.firstBridgeGuide.targetZ else (cur.cursor?.z ?: 4)
        val nextCursor = SpatialCursorState(x = focusX, y = clamped, z = focusZ, isErase = false, isLayerFocus = true)
        val queuedAt = System.nanoTime()
        val nextRender = buildRenderResult(cur.grid, cur.buildResult, cur.cutawayEnabled, clamped)
        val meshChanged = wasTimelapse || (cur.cutawayEnabled && cur.selectedLayer != clamped)

        _uiState.value = cur.copy(
            selectedLayer = clamped,
            renderBuildResult = nextRender,
            meshRevision = if (meshChanged) cur.meshRevision + 1L else cur.meshRevision,
            meshQueuedNanoTime = if (meshChanged) queuedAt else cur.meshQueuedNanoTime,
            cursor = nextCursor,
            cursorRevision = cur.cursorRevision + 1L,
            lastActionNote = if (cur.cutawayEnabled) {
                "剖面透视切至 L0–L$clamped（3D 定位光框已标出 L$clamped）"
            } else {
                "切至施工层 L$clamped（第 ${clamped + 1} 层 · 3D 光框已联动）"
            },
        )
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
        val toast = if (next) {
            EvolutionToast(
                badgeZh = "剖面 L0–L${cur.selectedLayer}",
                headlineZh = "「分层剖面 · 透视 L0–L${cur.selectedLayer}」",
                detailZh = "可俯视直穿内部水巷、月洞门与回廊",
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
        IsleSoundEngine.play(SoundCue.STONE_TAP)
        _uiState.value = cur.copy(
            cutawayEnabled = next,
            renderBuildResult = nextRender,
            meshRevision = cur.meshRevision + 1L,
            meshQueuedNanoTime = queuedAt,
            evolutionToast = toast,
            evolutionToastRevision = cur.evolutionToastRevision + 1L,
            lastActionNote = if (next) {
                "已开启分层剖面透视：仅显示 L0–L${cur.selectedLayer}（${nextRender.metrics.totalTriangles} 面）"
            } else {
                "已关闭分层剖面：恢复全岛渲染（${cur.buildResult.metrics.totalTriangles} 面）"
            },
        )
        Log.i(TAG, "event=cutaway enabled=$next maxLayer=${cur.selectedLayer} tris=${nextRender.metrics.totalTriangles}")
    }

    fun startOrStopTimelapse() {
        val cur = _uiState.value
        if (cur.timelapseActive) {
            cancelTimelapseLocked(restoreMesh = true)
            _uiState.value = _uiState.value.copy(lastActionNote = "已中断筑境生长回放，恢复完整浮岛")
            Log.i(TAG, "event=timelapse_stop")
            return
        }
        val frames = IsleTimelapse.buildFrames(cur.grid)
        if (frames.isEmpty()) {
            _uiState.value = cur.copy(lastActionNote = "当前画布为空，请先铺设地块再回放筑境演进")
            return
        }
        val stepDelayMs = (4800L / frames.size).coerceIn(580L, 1200L)
        Log.i(TAG, "event=timelapse_start frames=${frames.size} stepDelayMs=$stepDelayMs")
        timelapseJob = storeScope.launch {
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
                    IsleSoundEngine.play(cue)
                    val latest = _uiState.value
                    _uiState.value = latest.copy(
                        timelapseActive = true,
                        timelapseStep = stepNum,
                        timelapseTotal = frame.totalSteps,
                        timelapseLabelZh = "L${frame.maxLayer} ${frame.stageTitleZh}",
                        renderBuildResult = stepBuild,
                        meshRevision = latest.meshRevision + 1L,
                        meshQueuedNanoTime = stepQueuedAt,
                        evolutionToast = toast,
                        evolutionToastRevision = latest.evolutionToastRevision + 1L,
                        lastActionNote = "筑境演进 $stepNum/${frame.totalSteps} · L${frame.maxLayer} ${frame.stageTitleZh}（${frame.stageSubtitleZh}）",
                    )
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
                    )
                } else {
                    doneState.cursor
                }
                val finalRender = buildRenderResult(doneState.grid, doneState.buildResult, doneState.cutawayEnabled, targetLayer)
                _uiState.value = doneState.copy(
                    timelapseActive = false,
                    timelapseStep = frames.size,
                    timelapseTotal = frames.size,
                    timelapseLabelZh = null,
                    selectedLayer = targetLayer,
                    selectedBrush = targetBrush,
                    cursor = targetCursor,
                    cursorRevision = if (restoreGuideFocus) doneState.cursorRevision + 1L else doneState.cursorRevision,
                    renderBuildResult = finalRender,
                    meshRevision = doneState.meshRevision + 1L,
                    meshQueuedNanoTime = System.nanoTime(),
                    evolutionToast = null,
                    evolutionToastRevision = doneState.evolutionToastRevision + 1L,
                    lastActionNote = if (restoreGuideFocus) {
                        "筑境回放完成 · 在 L1 高亮「桥+」水道格落一格青石，即时遇水成桥"
                    } else {
                        "筑境生长回放完成（${frames.size} 阶段 · ${doneState.buildResult.metrics.totalTriangles} 面）"
                    },
                )
                Log.i(TAG, "event=timelapse_done frames=${frames.size}")
            } finally {
                timelapseJob = null
            }
        }
    }

    fun toggleMute(forced: Boolean? = null) {
        val prev = _uiState.value
        val next = forced ?: !prev.soundMuted
        IsleSoundEngine.muted = next
        if (!next) {
            IsleSoundEngine.play(SoundCue.STONE_TAP)
        }
        _uiState.value = prev.copy(
            soundMuted = next,
            lastActionNote = if (next) "已静音五声古韵拟音" else "已开启纯 Kotlin 五声古韵拟音",
        )
        Log.i(TAG, "event=mute muted=$next")
    }

    fun setStyle(style: IsleStyle) {
        val prev = _uiState.value
        if (prev.style == style) return
        history.updateCurrent { it.copy(style = style) }
        IsleSoundEngine.play(SoundCue.ROOF_EAVE)
        _uiState.value = prev.copy(
            style = style,
            themeRevision = prev.themeRevision + 1L,
            lastActionNote = "切换风貌：${style.titleZh}（${style.subtitleZh}）",
        )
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
        _uiState.value = prev.copy(
            timeOfDay = time,
            themeRevision = prev.themeRevision + 1L,
            evolutionToast = toast,
            evolutionToastRevision = if (toastChanged) prev.evolutionToastRevision + 1L else prev.evolutionToastRevision,
            lastActionNote = when (time) {
                TimeOfDay.DAY -> "切换天光：清朗白昼"
                TimeOfDay.DUSK -> "切换天光：琥珀暮色 · 廊檐初明"
                TimeOfDay.NIGHT -> "切换天光：月夜灯火 · 万家窗棂点亮、孔明灯升腾"
            },
        )
        logSnapshot("time", prev.buildResult.metrics, prev.style, time)
    }

    fun loadPreset(preset: IslePreset) {
        cancelTimelapseLocked(restoreMesh = false)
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
            val queuedAt = System.nanoTime()
            val rebuilt = IsleGrammarEngine.build(preset.grid)
            val renderRebuilt = buildRenderResult(preset.grid, rebuilt, prev.cutawayEnabled, prev.selectedLayer)
            _uiState.value = prev.copy(
                islandName = preset.titleZh,
                activePresetId = preset.id,
                grid = preset.grid,
                buildResult = rebuilt,
                renderBuildResult = renderRebuilt,
                meshRevision = prev.meshRevision + 1L,
                meshQueuedNanoTime = queuedAt,
                themeRevision = prev.themeRevision + 1L,
                style = preset.recommendedStyle,
                timeOfDay = preset.recommendedTime,
                evolutionToast = null,
                evolutionToastRevision = prev.evolutionToastRevision + 1L,
                firstBridgeGuide = if (preset.id != FirstBridgeGuideState.TARGET_PRESET_ID) {
                    prev.firstBridgeGuide.onDismissed()
                } else {
                    prev.firstBridgeGuide
                },
                newlyLitRules = emptySet(),
                cardStatuses = PoeticCards.evaluateAll(rebuilt.metrics),
                lastActionNote = "已载入预设「${preset.titleZh}」· ${rebuilt.metrics.archBridgeCount} 拱桥 / ${rebuilt.metrics.evolvedPavilionCount} 亭阁",
            )
            logSnapshot("preset:${preset.id}", rebuilt.metrics, preset.recommendedStyle, preset.recommendedTime)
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
        val prev = _uiState.value
        val next = !prev.autoRotate
        _uiState.value = prev.copy(
            autoRotate = next,
            lastActionNote = if (next) "开启浮岛 360° 缓转观赏" else "已暂停自转",
        )
    }

    fun setCameraPreset(preset: DioramaCameraPreset) {
        val prev = _uiState.value
        _uiState.value = prev.copy(
            cameraPreset = preset,
            cameraRevision = prev.cameraRevision + 1L,
            autoRotate = false,
            lastActionNote = "视角切至「${preset.titleZh}」",
        )
        Log.i(TAG, "event=camera preset=${preset.id}")
    }

    fun recordMeshUploadTelemetry(sdkUploadMs: Double, e2eUpdateMs: Double) {
        val prev = _uiState.value
        _uiState.value = prev.copy(
            lastSdkUploadMs = sdkUploadMs,
            lastE2eUpdateMs = e2eUpdateMs,
        )
    }

    fun exportArtifact(context: Context, format: ExportFormat, subDir: String? = null) {
        val state = _uiState.value
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val slug = IsleBlueprintStorage.sanitizeSlug(state.activePresetId)
        val blueprint = IsleBlueprint(
            name = state.islandName,
            style = state.style,
            timeOfDay = state.timeOfDay,
            grid = state.grid,
        )
        try {
            val file: File
            val byteCount: Int
            if (format == ExportFormat.JSON) {
                val saved = IsleBlueprintStorage.saveBlueprint(
                    baseDir = baseDir,
                    slug = slug,
                    blueprint = blueprint,
                    subDir = subDir,
                )
                file = saved.file
                byteCount = saved.byteCount
            } else {
                val exportDir = IsleBlueprintStorage.resolveExportDir(baseDir, subDir)
                file = File(exportDir, "${slug}.${format.ext}")
                val content = when (format) {
                    ExportFormat.OBJ -> IsleExporter.exportObj(state.buildResult, state.islandName)
                    ExportFormat.STL -> IsleExporter.exportStl(state.buildResult, slug)
                    ExportFormat.JSON -> error("Handled above")
                }
                file.writeText(content, Charsets.UTF_8)
                byteCount = content.toByteArray(Charsets.UTF_8).size
            }
            val report = IsleExporter.inspectExport(state.buildResult, blueprint, byteCount)
            val kb = byteCount / 1024.0
            val summary = String.format(
                Locale.US,
                "已导出 %s（%.1f KB）\n%s\n校验码 %s · %s",
                file.name,
                kb,
                report.summaryZh,
                report.blueprintCode,
                file.absolutePath,
            )
            IsleSoundEngine.play(SoundCue.CARD_UNLOCK_CHORD)
            _uiState.value = state.copy(
                lastActionNote = "导出成功：${file.name}（${report.blueprintCode}）",
                lastExportSummary = summary,
                lastExportReport = report,
                lastJsonPath = if (format == ExportFormat.JSON && subDir == null) file.absolutePath else state.lastJsonPath,
            )
            Log.i(
                TAG,
                String.format(
                    Locale.US,
                    "event=export format=%s subdir=%s bytes=%d verts=%d tris=%d boundsMm=%.1fx%.1fx%.1f buckets=%d code=%s path=%s",
                    format.ext,
                    subDir ?: "user",
                    byteCount,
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
        } catch (e: Exception) {
            Log.e(TAG, "Export failed: ${format.ext}", e)
            _uiState.value = state.copy(lastActionNote = "导出失败：${e.message}")
        }
    }

    fun importLatestJson(context: Context, subDir: String? = null) {
        val state = _uiState.value
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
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
                _uiState.value = _uiState.value.copy(lastJsonPath = res.file.absolutePath)
            }
        }.onFailure { err ->
            Log.e(TAG, "JSON import failed", err)
            _uiState.value = state.copy(lastActionNote = "蓝图解析失败：${err.message}")
        }
    }
}
