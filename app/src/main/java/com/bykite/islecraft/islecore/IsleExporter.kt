package com.bykite.islecraft.islecore

import com.google.gson.GsonBuilder
import com.google.gson.JsonSyntaxException
import java.io.File
import java.util.Locale
import java.util.zip.CRC32

/**
 * Versioned blueprint metadata & sparse voxel serialization for .isle.json,
 * plus standard Wavefront .obj and ASCII .stl geometry exporters.
 */
data class IsleBlueprint(
    val schemaVersion: Int = 1,
    val name: String,
    val style: IsleStyle,
    val timeOfDay: TimeOfDay,
    val grid: IsleGrid,
)

private data class BlueprintDto(
    val schemaVersion: Int? = 1,
    val name: String? = "Untitled Isle",
    val style: String? = IsleStyle.JIANGNAN.id,
    val timeOfDay: String? = TimeOfDay.DAY.id,
    val width: Int? = IsleSpec.GRID_W,
    val depth: Int? = IsleSpec.GRID_D,
    val height: Int? = IsleSpec.GRID_H,
    val cells: List<CellDto?>? = emptyList(),
)

private data class CellDto(
    val x: Int,
    val y: Int,
    val z: Int,
    val type: String?,
)

data class ExportBoundingBoxMm(val widthMm: Float, val depthMm: Float, val heightMm: Float)

data class BucketTriangleStat(val bucket: MaterialBucket, val vertexCount: Int, val triangleCount: Int)

data class ExportHealthReport(
    val vertexCount: Int,
    val triangleCount: Int,
    val boundsMm: ExportBoundingBoxMm,
    val bucketStats: List<BucketTriangleStat>,
    val nonEmptyBucketCount: Int,
    val blueprintCode: String,
    val byteCount: Int,
    val summaryZh: String,
)

object IsleExporter {
    private const val STL_SCALE_MM = 220f

    fun computeBlueprintCode(blueprint: IsleBlueprint): String {
        val canonical = buildString {
            append("${blueprint.style.id}|${blueprint.timeOfDay.id}")
            // nonEmptyCells traverses y, z, x regardless of placement order.
            for ((x, y, z, type) in blueprint.grid.nonEmptyCells()) append("|$x,$y,$z:${type.id}")
        }
        val crc = CRC32().apply { update(canonical.toByteArray(Charsets.UTF_8)) }
        return String.format(Locale.ROOT, "ISLE-%08X", crc.value)
    }

    fun inspectExport(result: IsleBuildResult, blueprint: IsleBlueprint, byteCount: Int): ExportHealthReport {
        val min = FloatArray(3) { Float.POSITIVE_INFINITY }
        val max = FloatArray(3) { Float.NEGATIVE_INFINITY }
        val stats = MaterialBucket.entries.map { bucket ->
            val mesh = result.bucket(bucket)
            for (i in mesh.positions.indices) {
                val axis = i % 3
                min[axis] = minOf(min[axis], mesh.positions[i])
                max[axis] = maxOf(max[axis], mesh.positions[i])
            }
            BucketTriangleStat(bucket, mesh.vertexCount, mesh.triangleCount)
        }
        fun span(axis: Int) = (max[axis] - min[axis]).coerceAtLeast(0f) * STL_SCALE_MM
        val bounds = ExportBoundingBoxMm(span(0), span(2), span(1))
        val vertices = stats.sumOf { it.vertexCount }
        val triangles = stats.sumOf { it.triangleCount }
        val used = stats.count { it.triangleCount > 0 }
        val summary = String.format(Locale.ROOT, "%d 顶点 · %d 面 · %.1f×%.1f×%.1f mm · %d 材质 · %d B",
            vertices, triangles, bounds.widthMm, bounds.depthMm, bounds.heightMm, used, byteCount)
        return ExportHealthReport(vertices, triangles, bounds, stats, used, computeBlueprintCode(blueprint), byteCount, summary)
    }

    private val gson = GsonBuilder().setPrettyPrinting().create()

    fun exportJson(blueprint: IsleBlueprint): String {
        val dto = BlueprintDto(
            schemaVersion = blueprint.schemaVersion,
            name = blueprint.name,
            style = blueprint.style.id,
            timeOfDay = blueprint.timeOfDay.id,
            width = blueprint.grid.width,
            depth = blueprint.grid.depth,
            height = blueprint.grid.height,
            cells = blueprint.grid.nonEmptyCells().map { CellDto(it.x, it.y, it.z, it.type.id) },
        )
        return gson.toJson(dto)
    }

    fun importJson(rawJson: String): Result<IsleBlueprint> {
        return try {
            val dto = gson.fromJson(rawJson, BlueprintDto::class.java)
                ?: return Result.failure(IllegalArgumentException("Empty JSON blueprint"))
            val ver = dto.schemaVersion ?: 1
            if (ver < 1) {
                return Result.failure(IllegalArgumentException("Unsupported schemaVersion: $ver"))
            }
            val style = IsleStyle.entries.firstOrNull { it.id.equals(dto.style, ignoreCase = true) }
                ?: IsleStyle.JIANGNAN
            val time = TimeOfDay.entries.firstOrNull { it.id.equals(dto.timeOfDay, ignoreCase = true) }
                ?: TimeOfDay.DAY
            val placements = dto.cells.orEmpty().filterNotNull().mapNotNull { c ->
                val t = CellType.fromId(c.type.orEmpty())
                if (t == CellType.EMPTY) null
                else if (c.x in 0 until IsleSpec.GRID_W &&
                    c.y in 0 until IsleSpec.GRID_H &&
                    c.z in 0 until IsleSpec.GRID_D
                ) {
                    CellPlacement(c.x, c.y, c.z, t)
                } else {
                    null
                }
            }
            Result.success(
                IsleBlueprint(
                    schemaVersion = ver,
                    name = dto.name?.takeIf { it.isNotBlank() } ?: "Imported Isle",
                    style = style,
                    timeOfDay = time,
                    grid = IsleGrid.fromPlacements(placements),
                ),
            )
        } catch (e: JsonSyntaxException) {
            Result.failure(IllegalArgumentException("Invalid JSON syntax: ${e.message}", e))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Wavefront .obj exporter grouped by the 7 persistent material buckets.
     * Coordinates scaled to centimeters (100x meters) for pleasant out-of-the-box sizing in Blender/viewers.
     */
    fun exportObj(result: IsleBuildResult, title: String = "IsleCraft"): String {
        val sb = StringBuilder(64 * 1024)
        sb.append("# IsleCraft Procedural Floating Island (.obj)\n")
        sb.append("# Title: ").append(title).append('\n')
        sb.append("# Vertices: ").append(result.metrics.totalVertices)
            .append(", Triangles: ").append(result.metrics.totalTriangles).append('\n')

        val scale = 100f
        var vertexOffset = 1 // OBJ uses 1-based indices

        for (bucket in MaterialBucket.entries) {
            val mesh = result.bucket(bucket)
            if (mesh.isEmpty) continue

            sb.append("\ng ").append(bucket.id).append('\n')
            sb.append("usemtl ").append(bucket.id).append('\n')

            val vCount = mesh.vertexCount
            for (i in 0 until vCount) {
                val p3 = i * 3
                sb.append(
                    String.format(
                        Locale.US,
                        "v %.5f %.5f %.5f\n",
                        mesh.positions[p3] * scale,
                        mesh.positions[p3 + 1] * scale,
                        mesh.positions[p3 + 2] * scale,
                    ),
                )
            }
            for (i in 0 until vCount) {
                val p3 = i * 3
                sb.append(
                    String.format(
                        Locale.US,
                        "vn %.5f %.5f %.5f\n",
                        mesh.normals[p3],
                        mesh.normals[p3 + 1],
                        mesh.normals[p3 + 2],
                    ),
                )
            }
            for (i in 0 until vCount) {
                val p2 = i * 2
                sb.append(
                    String.format(
                        Locale.US,
                        "vt %.4f %.4f\n",
                        mesh.uvs[p2],
                        mesh.uvs[p2 + 1],
                    ),
                )
            }
            val idx = mesh.triangleIndices
            var t = 0
            while (t + 2 < idx.size) {
                val a = idx[t] + vertexOffset
                val b = idx[t + 1] + vertexOffset
                val c = idx[t + 2] + vertexOffset
                sb.append("f ").append(a).append('/').append(a).append('/').append(a)
                    .append(' ').append(b).append('/').append(b).append('/').append(b)
                    .append(' ').append(c).append('/').append(c).append('/').append(c)
                    .append('\n')
                t += 3
            }
            vertexOffset += vCount
        }
        return sb.toString()
    }

    /**
     * ASCII STL exporter combining all 7 material buckets into a single printable miniature diorama.
     * Coordinates scaled to millimeters (150 mm wide miniature desktop figurine!).
     */
    fun exportStl(result: IsleBuildResult, solidName: String = "IsleCraftDiorama"): String {
        val cleanName = solidName.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "IsleCraftDiorama" }
        val sb = StringBuilder(96 * 1024)
        sb.append("solid ").append(cleanName).append('\n')

        val scaleMm = STL_SCALE_MM // ~150mm width across 10 cells
        for (bucket in MaterialBucket.entries) {
            val mesh = result.bucket(bucket)
            if (mesh.isEmpty) continue
            val pos = mesh.positions
            val norm = mesh.normals
            val idx = mesh.triangleIndices
            var t = 0
            while (t + 2 < idx.size) {
                val i0 = idx[t] * 3
                val i1 = idx[t + 1] * 3
                val i2 = idx[t + 2] * 3
                sb.append(
                    String.format(
                        Locale.US,
                        "  facet normal %.5f %.5f %.5f\n",
                        norm[i0], norm[i0 + 1], norm[i0 + 2],
                    ),
                )
                sb.append("    outer loop\n")
                sb.append(
                    String.format(
                        Locale.US,
                        "      vertex %.4f %.4f %.4f\n",
                        pos[i0] * scaleMm, pos[i0 + 1] * scaleMm, pos[i0 + 2] * scaleMm,
                    ),
                )
                sb.append(
                    String.format(
                        Locale.US,
                        "      vertex %.4f %.4f %.4f\n",
                        pos[i1] * scaleMm, pos[i1 + 1] * scaleMm, pos[i1 + 2] * scaleMm,
                    ),
                )
                sb.append(
                    String.format(
                        Locale.US,
                        "      vertex %.4f %.4f %.4f\n",
                        pos[i2] * scaleMm, pos[i2 + 1] * scaleMm, pos[i2 + 2] * scaleMm,
                    ),
                )
                sb.append("    endloop\n")
                sb.append("  endfacet\n")
                t += 3
            }
        }
        sb.append("endsolid ").append(cleanName).append('\n')
        return sb.toString()
    }
}

data class SavedBlueprint(
    val file: File,
    val slug: String,
    val byteCount: Int,
)

data class LoadedBlueprint(
    val file: File,
    val slug: String,
    val blueprint: IsleBlueprint,
)

/**
 * Pure Kotlin file storage helper for .isle.json blueprints and persistent last-saved marker.
 * Supports optional isolated subdirectories (e.g. automated soak runs) so user exports are never overwritten.
 */
object IsleBlueprintStorage {
    private const val LAST_MARKER_FILE = ".last_blueprint"

    fun sanitizeSlug(raw: String, fallback: String = "custom_isle"): String =
        raw.replace(Regex("[^A-Za-z0-9_-]"), "_").trim('_').ifBlank { fallback }

    fun resolveExportDir(baseDir: File, subDir: String? = null): File {
        val root = File(baseDir, "exports")
        val target = if (subDir.isNullOrBlank()) {
            root
        } else {
            File(root, sanitizeSlug(subDir, "session"))
        }
        if (!target.exists()) target.mkdirs()
        return target
    }

    fun saveBlueprint(
        baseDir: File,
        slug: String,
        blueprint: IsleBlueprint,
        subDir: String? = null,
    ): SavedBlueprint {
        val dir = resolveExportDir(baseDir, subDir)
        val cleanSlug = sanitizeSlug(slug)
        val fileName = "$cleanSlug.isle.json"
        val file = File(dir, fileName)
        val json = IsleExporter.exportJson(blueprint)
        file.writeText(json, Charsets.UTF_8)
        File(dir, LAST_MARKER_FILE).writeText(fileName, Charsets.UTF_8)
        return SavedBlueprint(file = file, slug = cleanSlug, byteCount = json.toByteArray(Charsets.UTF_8).size)
    }

    fun loadLatestBlueprint(
        baseDir: File,
        fallbackSlug: String,
        subDir: String? = null,
    ): Result<LoadedBlueprint> {
        val dir = resolveExportDir(baseDir, subDir)
        val marker = File(dir, LAST_MARKER_FILE)
        val markerName = try {
            if (marker.exists()) marker.readText(Charsets.UTF_8).trim() else ""
        } catch (_: Exception) {
            ""
        }
        val candidateFile = when {
            markerName.isNotEmpty() &&
                markerName == File(markerName).name &&
                markerName.endsWith(".isle.json") &&
                File(dir, markerName).isFile -> File(dir, markerName)
            else -> {
                val fallbackFile = File(dir, "${sanitizeSlug(fallbackSlug)}.isle.json")
                if (fallbackFile.isFile) {
                    fallbackFile
                } else {
                    dir.listFiles { f -> f.isFile && f.name.endsWith(".isle.json") }
                        ?.maxByOrNull { it.lastModified() }
                }
            }
        } ?: return Result.failure(IllegalStateException("尚未找到可回读的 .isle.json，请先导出蓝图"))

        val rawText = try {
            candidateFile.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val slug = sanitizeSlug(candidateFile.name.removeSuffix(".isle.json"))
        return IsleExporter.importJson(rawText).map { bp ->
            LoadedBlueprint(file = candidateFile, slug = slug, blueprint = bp)
        }
    }
}
