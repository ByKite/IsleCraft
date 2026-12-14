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
    private val history = IsleHistory(initialPreset.grid)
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

    private fun applyGridChange(
        nextGrid: IsleGrid,
        eventName: String,
        recordHistory: Boolean = true,
        noteBuilder: (prev: IsleMetrics, next: IsleMetrics) -> String,
    ) {
        val prevState = _uiState.value
        if (recordHistory && !history.commit(nextGrid)) return

        val rebuilt = IsleGrammarEngine.build(nextGrid)
        val cards = PoeticCards.evaluateAll(rebuilt.metrics)
        val note = noteBuilder(prevState.buildResult.metrics, rebuilt.metrics)

        _uiState.value = prevState.copy(
            grid = nextGrid,
            buildResult = rebuilt,
            meshRevision = prevState.meshRevision + 1L,
            cardStatuses = cards,
            canUndo = history.canUndo,
            canRedo = history.canRedo,
            undoDepth = history.undoDepth,
            lastActionNote = note,
        )
        logSnapshot(eventName, rebuilt.metrics, prevState.style, prevState.timeOfDay)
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
        val prev = _uiState.value
        history.commit(preset.grid)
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
            canUndo = history.canUndo,
            canRedo = history.canRedo,
            undoDepth = history.undoDepth,
            lastActionNote = "已载入预设「${preset.titleZh}」· ${rebuilt.metrics.archBridgeCount} 拱桥 / ${rebuilt.metrics.evolvedPavilionCount} 亭阁",
        )
        logSnapshot("preset:${preset.id}", rebuilt.metrics, preset.recommendedStyle, preset.recommendedTime)
    }

    fun clearIsland() {
        applyGridChange(IsleGrid.empty(), "clear") { _, _ ->
            "已清空浮岛画布（可点「撤销」随时复原）"
        }
    }

    fun undo() {
        val restored = history.undo() ?: return
        applyGridChange(restored, "undo", recordHistory = false) { _, m -> "已撤销一步 · 当前 ${m.totalOccupied} 格" }
    }

    fun redo() {
        val restored = history.redo() ?: return
        applyGridChange(restored, "redo", recordHistory = false) { _, m -> "已重做一步 · 当前 ${m.totalOccupied} 格" }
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

    fun exportArtifact(context: Context, format: ExportFormat) {
        val state = _uiState.value
        val exportDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "exports").apply {
            if (!exists()) mkdirs()
        }
        val slug = state.activePresetId.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "custom_isle" }
        val file = File(exportDir, "${slug}.${format.ext}")
        try {
            val content = when (format) {
                ExportFormat.OBJ -> IsleExporter.exportObj(state.buildResult, state.islandName)
                ExportFormat.STL -> IsleExporter.exportStl(state.buildResult, slug)
                ExportFormat.JSON -> IsleExporter.exportJson(
                    IsleBlueprint(
                        name = state.islandName,
                        style = state.style,
                        timeOfDay = state.timeOfDay,
                        grid = state.grid,
                    ),
                )
            }
            file.writeText(content, Charsets.UTF_8)
            val kb = content.toByteArray(Charsets.UTF_8).size / 1024.0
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
                lastJsonPath = if (format == ExportFormat.JSON) file.absolutePath else state.lastJsonPath,
            )
            Log.i(TAG, "event=export format=${format.ext} bytes=${content.length} path=${file.absolutePath}")
        } catch (e: Exception) {
            Log.e(TAG, "Export failed: ${format.ext}", e)
            _uiState.value = state.copy(lastActionNote = "导出失败：${e.message}")
        }
    }

    fun importLatestJson(context: Context) {
        val state = _uiState.value
        val safeSlug = state.activePresetId.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "custom_isle" }
        val path = state.lastJsonPath ?: File(
            File(context.getExternalFilesDir(null) ?: context.filesDir, "exports"),
            "${safeSlug}.isle.json",
        ).absolutePath
        val file = File(path)
        if (!file.exists()) {
            _uiState.value = state.copy(lastActionNote = "尚未找到可回读的 .isle.json，请先导出蓝图")
            return
        }
        val rawText = try {
            file.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            Log.e(TAG, "JSON read failed: ${file.absolutePath}", e)
            _uiState.value = state.copy(lastActionNote = "蓝图读取失败：${e.message}")
            return
        }
        val parsed = IsleExporter.importJson(rawText)
        parsed.onSuccess { bp ->
            history.commit(bp.grid)
            val rebuilt = IsleGrammarEngine.build(bp.grid)
            _uiState.value = state.copy(
                islandName = bp.name,
                grid = bp.grid,
                buildResult = rebuilt,
                meshRevision = state.meshRevision + 1L,
                themeRevision = state.themeRevision + 1L,
                style = bp.style,
                timeOfDay = bp.timeOfDay,
                cardStatuses = PoeticCards.evaluateAll(rebuilt.metrics),
                canUndo = history.canUndo,
                canRedo = history.canRedo,
                undoDepth = history.undoDepth,
                lastActionNote = "已从 ${file.name} 复原蓝图（${rebuilt.metrics.totalOccupied} 格）",
            )
            logSnapshot("import_json", rebuilt.metrics, bp.style, bp.timeOfDay)
        }.onFailure { err ->
            Log.e(TAG, "JSON import failed", err)
            _uiState.value = state.copy(lastActionNote = "蓝图解析失败：${err.message}")
        }
    }
}
