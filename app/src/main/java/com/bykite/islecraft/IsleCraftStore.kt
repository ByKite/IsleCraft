package com.bykite.islecraft

import android.content.Context
import android.util.Log
import com.bykite.islecraft.islecore.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

data class IsleCraftUiState(
    val islandName: String,
    val activePresetId: String,
    val grid: IsleGrid,
    val buildResult: IsleBuildResult,
    val meshRevision: Long,
    val themeRevision: Long,
    val style: IsleStyle,
    val timeOfDay: TimeOfDay,
    val selectedLayer: Int,
    val selectedBrush: CellType,
    val cardStatuses: List<PoeticCardStatus>,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val undoDepth: Int,
    val autoRotate: Boolean,
    val cameraPreset: DioramaCameraPreset,
    val cameraRevision: Long,
    val lastActionNote: String,
    val lastExportSummary: String?,
    val lastJsonPath: String?,
)

object IsleCraftStore {
    private const val TAG = "IsleCraft"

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
            meshRevision = 1L,
            themeRevision = 1L,
            style = initialPreset.recommendedStyle,
            timeOfDay = initialPreset.recommendedTime,
            selectedLayer = 0,
            selectedBrush = CellType.STONE,
            cardStatuses = PoeticCards.evaluateAll(initialBuild.metrics),
            canUndo = false,
            canRedo = false,
            undoDepth = 0,
            autoRotate = false,
            cameraPreset = DioramaCameraPreset.HERO_ISO,
            cameraRevision = 1L,
            lastActionNote = "已载入「${initialPreset.titleZh}」· 点击左侧格网即时筑境",
            lastExportSummary = null,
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
                "event=%s style=%s time=%s cells=%d bridges=%d pavilions=%d gables=%d lanterns=%d tris=%d buildMs=%.2f",
                event, style.id, time.id, m.totalOccupied, m.archBridgeCount,
                m.evolvedPavilionCount, m.horseHeadGableCount, m.lanternCount,
                m.totalTriangles, m.buildTimeMs,
            ),
        )
    }

    private fun applySnapshot(
        snapshot: IsleSnapshot,
        eventName: String,
        recordHistory: Boolean = true,
        noteBuilder: (prev: IsleMetrics, next: IsleMetrics) -> String,
    ) {
        val prevState = _uiState.value
        if (recordHistory && !history.commit(snapshot)) return

        val rebuilt = IsleGrammarEngine.build(snapshot.grid)
        val cards = PoeticCards.evaluateAll(rebuilt.metrics)
        val note = noteBuilder(prevState.buildResult.metrics, rebuilt.metrics)
        val themeChanged = prevState.style != snapshot.style || prevState.timeOfDay != snapshot.timeOfDay

        _uiState.value = prevState.copy(
            islandName = snapshot.islandName,
            activePresetId = snapshot.activePresetId,
            grid = snapshot.grid,
            buildResult = rebuilt,
            meshRevision = prevState.meshRevision + 1L,
            themeRevision = if (themeChanged) prevState.themeRevision + 1L else prevState.themeRevision,
            style = snapshot.style,
            timeOfDay = snapshot.timeOfDay,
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
        noteBuilder: (prev: IsleMetrics, next: IsleMetrics) -> String,
    ) {
        val prevState = _uiState.value
        val snapshot = IsleSnapshot(
            grid = nextGrid,
            activePresetId = prevState.activePresetId,
            islandName = prevState.islandName,
            style = prevState.style,
            timeOfDay = prevState.timeOfDay,
        )
        applySnapshot(snapshot, eventName, recordHistory, noteBuilder)
    }

    fun tapCell(x: Int, z: Int) {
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
        applyGridChange(next, "tap($x,$y,$z)->${target.id}") { prev, curr ->
            when {
                curr.archBridgeCount > prev.archBridgeCount ->
                    "遇水成桥！自动拱起石拱桥（共 ${curr.archBridgeCount} 座）"
                curr.evolvedPavilionCount > prev.evolvedPavilionCount ->
                    "临崖起亭！自动生出飞檐亭阁（共 ${curr.evolvedPavilionCount} 座）"
                curr.horseHeadGableCount > prev.horseHeadGableCount ->
                    "连屋生檐！自动起脊与马头墙（共 ${curr.horseHeadGableCount} 处）"
                curr.willowTreeCount > prev.willowTreeCount ->
                    "翠柳映波！临水翠木垂丝生姿"
                target == CellType.EMPTY ->
                    "已拆除 L$y($x,$z) · ${curr.totalTriangles} 面"
                else ->
                    "已在 L$y($x,$z) 筑「${target.titleZh}」· ${curr.totalTriangles} 面"
            }
        }
    }

    fun setCell(x: Int, y: Int, z: Int, type: CellType) {
        val state = _uiState.value
        val next = state.grid.withCell(x, y, z, type)
        applyGridChange(next, "set($x,$y,$z)->${type.id}") { prev, curr ->
            if (curr.archBridgeCount > prev.archBridgeCount) {
                "遇水成桥！自动拱起石拱桥（共 ${curr.archBridgeCount} 座）"
            } else {
                "已在 L$y($x,$z) 设为「${type.titleZh}」"
            }
        }
    }

    fun setBrush(brush: CellType) {
        _uiState.value = _uiState.value.copy(
            selectedBrush = brush,
            lastActionNote = "画笔：${brush.titleZh} — ${brush.hintZh}",
        )
    }

    fun setLayer(layer: Int) {
        val clamped = layer.coerceIn(0, IsleSpec.GRID_H - 1)
        _uiState.value = _uiState.value.copy(
            selectedLayer = clamped,
            lastActionNote = "切至施工层 L$clamped（第 ${clamped + 1} 层）",
        )
    }

    fun setStyle(style: IsleStyle) {
        val prev = _uiState.value
        if (prev.style == style) return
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
        _uiState.value = prev.copy(
            timeOfDay = time,
            themeRevision = prev.themeRevision + 1L,
            lastActionNote = when (time) {
                TimeOfDay.DAY -> "切换天光：清朗白昼"
                TimeOfDay.DUSK -> "切换天光：琥珀暮色 · 廊檐初明"
                TimeOfDay.NIGHT -> "切换天光：月夜灯火 · 万家窗棂点亮"
            },
        )
        logSnapshot("time", prev.buildResult.metrics, prev.style, time)
    }

    fun loadPreset(preset: IslePreset) {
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
            val rebuilt = IsleGrammarEngine.build(preset.grid)
            _uiState.value = prev.copy(
                islandName = preset.titleZh,
                activePresetId = preset.id,
                grid = preset.grid,
                buildResult = rebuilt,
                meshRevision = prev.meshRevision + 1L,
                themeRevision = prev.themeRevision + 1L,
                style = preset.recommendedStyle,
                timeOfDay = preset.recommendedTime,
                cardStatuses = PoeticCards.evaluateAll(rebuilt.metrics),
                lastActionNote = "已载入预设「${preset.titleZh}」· ${rebuilt.metrics.archBridgeCount} 拱桥 / ${rebuilt.metrics.evolvedPavilionCount} 亭阁",
            )
            logSnapshot("preset:${preset.id}", rebuilt.metrics, preset.recommendedStyle, preset.recommendedTime)
            return
        }
        applySnapshot(snapshot, "preset:${preset.id}", recordHistory = false) { _, m ->
            "已载入预设「${preset.titleZh}」· ${m.archBridgeCount} 拱桥 / ${m.evolvedPavilionCount} 亭阁"
        }
    }

    fun clearIsland() {
        applyGridChange(IsleGrid.empty(), "clear") { _, _ ->
            "已清空浮岛画布（可点「撤销」随时复原）"
        }
    }

    fun undo() {
        val restored = history.undo() ?: return
        applySnapshot(restored, "undo", recordHistory = false) { _, m ->
            "已撤销一步（${restored.islandName} · ${m.totalOccupied} 格）"
        }
    }

    fun redo() {
        val restored = history.redo() ?: return
        applySnapshot(restored, "redo", recordHistory = false) { _, m ->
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

    fun exportArtifact(context: Context, format: ExportFormat, subDir: String? = null) {
        val state = _uiState.value
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val slug = IsleBlueprintStorage.sanitizeSlug(state.activePresetId)
        try {
            val file: File
            val byteCount: Int
            if (format == ExportFormat.JSON) {
                val saved = IsleBlueprintStorage.saveBlueprint(
                    baseDir = baseDir,
                    slug = slug,
                    blueprint = IsleBlueprint(
                        name = state.islandName,
                        style = state.style,
                        timeOfDay = state.timeOfDay,
                        grid = state.grid,
                    ),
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
            val kb = byteCount / 1024.0
            val summary = String.format(
                Locale.US,
                "已导出 %s（%.1f KB · %d 面）\n%s",
                file.name,
                kb,
                state.buildResult.metrics.totalTriangles,
                file.absolutePath,
            )
            _uiState.value = state.copy(
                lastActionNote = "导出成功：${file.name}",
                lastExportSummary = summary,
                lastJsonPath = if (format == ExportFormat.JSON && subDir == null) file.absolutePath else state.lastJsonPath,
            )
            Log.i(TAG, "event=export format=${format.ext} subdir=${subDir ?: "user"} bytes=$byteCount path=${file.absolutePath}")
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
            applySnapshot(snapshot, "import_json", recordHistory = false) { _, m ->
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
