package com.bykite.islecraft.islecore

import com.google.gson.GsonBuilder
import com.google.gson.JsonSyntaxException
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.io.StringReader
import java.io.StringWriter
import java.io.Writer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.CRC32
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Versioned blueprint metadata & sparse voxel serialization for .isle.json,
 * plus full-color Wavefront .obj + .mtl, fast ASCII .stl, and compact Binary .stl exporters.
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
    val canal: CanalDto? = null,
)

private data class CanalDto(val start: Moor, val goal: Moor, val bridges: List<BridgeDto>)
private data class BridgeDto(val x: Int, val z: Int, val level: Int)

private fun Canal.toDto() = CanalDto(
    start, goal,
    bridges.map { (at, level) -> BridgeDto(at.x, at.z, level) }
        .sortedWith(compareBy({ it.z }, { it.x })),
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
    private const val MAX_SUPPORTED_SCHEMA_VERSION = 2

    fun computeBlueprintCode(blueprint: IsleBlueprint): String {
        val canonical = buildString {
            append("${blueprint.style.id}|${blueprint.timeOfDay.id}")
            // nonEmptyCells traverses y, z, x regardless of placement order.
            for ((x, y, z, type) in blueprint.grid.nonEmptyCells()) append("|$x,$y,$z:${type.id}")
            blueprint.grid.canal?.toDto()?.let { (start, goal, bridges) ->
                append("|canal:${start.x},${start.z}>${goal.x},${goal.z}")
                for ((x, z, level) in bridges) append("|bridge:$x,$z:$level")
            }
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
        val summary = String.format(
            Locale.ROOT,
            "%d 顶点 · %d 面 · %.1f×%.1f×%.1f mm · %d 材质 · %d B",
            vertices, triangles, bounds.widthMm, bounds.depthMm, bounds.heightMm, used, byteCount,
        )
        return ExportHealthReport(vertices, triangles, bounds, stats, used, computeBlueprintCode(blueprint), byteCount, summary)
    }

    private val gson = GsonBuilder().setPrettyPrinting().create()

    fun exportJson(blueprint: IsleBlueprint): String {
        val dto = BlueprintDto(
            schemaVersion = if (blueprint.grid.canal == null) 1 else 2,
            name = blueprint.name,
            style = blueprint.style.id,
            timeOfDay = blueprint.timeOfDay.id,
            width = blueprint.grid.width,
            depth = blueprint.grid.depth,
            height = blueprint.grid.height,
            cells = blueprint.grid.nonEmptyCells().map { CellDto(it.x, it.y, it.z, it.type.id) },
            canal = blueprint.grid.canal?.toDto(),
        )
        return gson.toJson(dto)
    }

    // Gson otherwise coerces quoted numbers, defaults missing coordinates to zero and overwrites duplicate keys.
    private fun checkV2Shape(rawJson: String) {
        val reader = JsonReader(StringReader(rawJson))
        val metadata = setOf("name", "style", "timeOfDay", "width", "height", "depth")
        val coordinates = setOf("x", "z")
        val fields = mapOf(
            "root" to setOf("schemaVersion", "cells", "canal"),
            "canal" to setOf("start", "goal", "bridges"),
            "start" to coordinates, "goal" to coordinates,
            "cells" to setOf("x", "y", "z", "type"),
            "bridges" to setOf("x", "z", "level"),
        )
        fun record(kind: String) {
            val required = fields.getValue(kind)
            val keys = mutableSetOf<String>()
            reader.beginObject()
            while (reader.hasNext()) {
                val key = reader.nextName()
                require(keys.add(key)) { "Duplicate key: ${reader.path}" }
                require(key in required || (kind == "root" && key in metadata)) { "Unexpected key: ${reader.path}" }
                when (key) {
                    "canal", "start", "goal" -> record(key)
                    "cells", "bridges" -> {
                        reader.beginArray()
                        while (reader.hasNext()) record(key)
                        reader.endArray()
                    }
                    "name", "style", "timeOfDay", "type" -> {
                        require(reader.peek() == JsonToken.STRING)
                        reader.skipValue()
                    }
                    else -> require(reader.peek() == JsonToken.NUMBER && reader.nextString().toIntOrNull() != null)
                }
            }
            reader.endObject()
            require(keys.containsAll(required)) { "Missing $kind fields: ${required - keys}" }
        }
        record("root")
        require(reader.peek() == JsonToken.END_DOCUMENT)
    }

    fun importJson(rawJson: String): Result<IsleBlueprint> {
        return try {
            val dto = gson.fromJson(rawJson, BlueprintDto::class.java)
                ?: return Result.failure(IllegalArgumentException("Empty JSON blueprint"))
            val ver = dto.schemaVersion ?: 1
            if (ver < 1 || ver > MAX_SUPPORTED_SCHEMA_VERSION) {
                return Result.failure(IllegalArgumentException("Unsupported schemaVersion: $ver"))
            }
            val style = IsleStyle.entries.firstOrNull { it.id.equals(dto.style, ignoreCase = true) }
            val time = TimeOfDay.entries.firstOrNull { it.id.equals(dto.timeOfDay, ignoreCase = true) }
            if (ver == 2) {
                checkV2Shape(rawJson)
                require(dto.width == IsleSpec.GRID_W && dto.height == IsleSpec.GRID_H && dto.depth == IsleSpec.GRID_D)
                require(style != null && time != null) { "Invalid style or timeOfDay" }
            } else {
                require(dto.canal == null) { "Canal requires schemaVersion 2" }
            }
            val seen = mutableSetOf<Triple<Int, Int, Int>>()
            val placements = dto.cells.orEmpty().filterNotNull().mapNotNull { c ->
                val t = CellType.fromId(c.type.orEmpty())
                val valid = t != CellType.EMPTY && c.x in 0 until IsleSpec.GRID_W &&
                    c.y in 0 until IsleSpec.GRID_H &&
                    c.z in 0 until IsleSpec.GRID_D
                if (ver == 2) {
                    require(valid && seen.add(Triple(c.x, c.y, c.z))) { "Invalid or duplicate cell" }
                }
                if (valid) CellPlacement(c.x, c.y, c.z, t) else null
            }
            var grid = IsleGrid.fromPlacements(placements)
            dto.canal?.let { canal ->
                val bridges = canal.bridges.associate { Moor(it.x, it.z) to it.level }
                require(bridges.size == canal.bridges.size) { "Duplicate bridge" }
                grid = grid.withCanal(Canal(canal.start, canal.goal, bridges))
                require(grid.canal != null) { "Invalid docks or bridges" }
            }
            Result.success(
                IsleBlueprint(
                    schemaVersion = ver,
                    name = dto.name?.takeIf { it.isNotBlank() } ?: "Imported Isle",
                    style = style ?: IsleStyle.JIANGNAN,
                    timeOfDay = time ?: TimeOfDay.DAY,
                    grid = grid,
                ),
            )
        } catch (e: JsonSyntaxException) {
            Result.failure(IllegalArgumentException("Invalid JSON syntax: ${e.message}", e))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Fast allocation-free fixed-point float formatter (avoids 80k+ String.format calls during OBJ/STL export)
    private fun StringBuilder.appendFixed(value: Float, decimals: Int): StringBuilder {
        val safe = if (value.isFinite()) value else 0f
        val mult = when (decimals) {
            4 -> 10000L
            5 -> 100000L
            else -> 1000L
        }
        val scaled = Math.round(safe.toDouble() * mult)
        if (scaled < 0L) append('-')
        val absScaled = abs(scaled)
        val whole = absScaled / mult
        val frac = absScaled % mult
        append(whole).append('.')
        var div = mult / 10L
        while (div >= 1L) {
            append(('0'.code + ((frac / div) % 10L).toInt()).toChar())
            div /= 10L
        }
        return this
    }

    /**
     * Generates a full 28-sub-band + 7-base Wavefront Material Library (.mtl) matching the active
     * architectural style and time of day (including warm emissive glow `Ke` at dusk & night).
     */
    fun exportMtl(style: IsleStyle, timeOfDay: TimeOfDay): String {
        val resolved = IsleThemeResolver.resolve(style, timeOfDay)
        val sb = StringBuilder(4096)
        sb.append("# IsleCraft Wavefront Material Library (.mtl)\n")
        sb.append("# Style: ").append(style.id).append(" | Time: ").append(timeOfDay.id).append('\n')

        fun writeMat(name: String, stop: Rgb, palette: BucketPalette) {
            val kdR = (stop.r * palette.baseTint.r).coerceIn(0f, 1f)
            val kdG = (stop.g * palette.baseTint.g).coerceIn(0f, 1f)
            val kdB = (stop.b * palette.baseTint.b).coerceIn(0f, 1f)
            val keR = (stop.r * palette.emissiveTint.r).coerceIn(0f, 2f)
            val keG = (stop.g * palette.emissiveTint.g).coerceIn(0f, 2f)
            val keB = (stop.b * palette.emissiveTint.b).coerceIn(0f, 2f)
            val spec = ((1f - palette.roughness) * 0.45f + palette.metallic * 0.45f).coerceIn(0.02f, 0.9f)
            val ns = ((1f - palette.roughness).coerceIn(0.05f, 1f) * 240f).roundToInt().coerceIn(8, 256)

            sb.append("\nnewmtl ").append(name).append('\n')
            sb.append("Kd ").appendFixed(kdR, 4).append(' ').appendFixed(kdG, 4).append(' ').appendFixed(kdB, 4).append('\n')
            sb.append("Ks ").appendFixed(spec, 4).append(' ').appendFixed(spec, 4).append(' ').appendFixed(spec, 4).append('\n')
            sb.append("Ke ").appendFixed(keR, 4).append(' ').appendFixed(keG, 4).append(' ').appendFixed(keB, 4).append('\n')
            sb.append("Ns ").append(ns).append('\n')
            sb.append("d ").appendFixed(palette.opacity.coerceIn(0.05f, 1f), 4).append('\n')
            sb.append("illum 2\n")
        }

        for (bucket in MaterialBucket.entries) {
            val palette = resolved.buckets.getValue(bucket)
            val stops = palette.stops()
            // Base fallback material + 4 tonal sub-bands
            writeMat(bucket.id, stops[0], palette)
            for (sIdx in 0..3) {
                writeMat("${bucket.id}_s$sIdx", stops[sIdx], palette)
            }
        }
        return sb.toString()
    }

    /**
     * Streaming Wavefront .obj exporter grouped by the 7 material buckets and optional 28 tonal sub-bands.
     * Coordinates scaled to centimeters (100x meters) for pleasant out-of-the-box sizing in Blender/viewers.
     */
    fun writeObj(
        result: IsleBuildResult,
        writer: Writer,
        title: String = "IsleCraft",
        mtlFileName: String? = null,
        useSubBandMaterials: Boolean = true,
    ) {
        val lineBuf = StringBuilder(256)
        fun flushLine() {
            writer.write(lineBuf.toString())
            lineBuf.setLength(0)
        }

        lineBuf.append("# IsleCraft Procedural Floating Island (.obj)\n")
        lineBuf.append("# Title: ").append(title).append('\n')
        lineBuf.append("# Vertices: ").append(result.metrics.totalVertices)
            .append(", Triangles: ").append(result.metrics.totalTriangles).append('\n')
        if (!mtlFileName.isNullOrBlank()) {
            lineBuf.append("mtllib ").append(mtlFileName).append('\n')
        }
        flushLine()

        val scale = 100f
        var vertexOffset = 1 // OBJ uses 1-based indices

        for (bucket in MaterialBucket.entries) {
            val mesh = result.bucket(bucket)
            if (mesh.isEmpty) continue

            lineBuf.append("\ng ").append(bucket.id).append('\n')
            if (!useSubBandMaterials) {
                lineBuf.append("usemtl ").append(bucket.id).append('\n')
            }
            flushLine()

            val vCount = mesh.vertexCount
            val pos = mesh.positions
            val norm = mesh.normals
            val uvs = mesh.uvs

            for (i in 0 until vCount) {
                val p3 = i * 3
                lineBuf.append("v ")
                    .appendFixed(pos[p3] * scale, 5).append(' ')
                    .appendFixed(pos[p3 + 1] * scale, 5).append(' ')
                    .appendFixed(pos[p3 + 2] * scale, 5).append('\n')
                if (lineBuf.length >= 4096) flushLine()
            }
            for (i in 0 until vCount) {
                val p3 = i * 3
                lineBuf.append("vn ")
                    .appendFixed(norm[p3], 5).append(' ')
                    .appendFixed(norm[p3 + 1], 5).append(' ')
                    .appendFixed(norm[p3 + 2], 5).append('\n')
                if (lineBuf.length >= 4096) flushLine()
            }
            for (i in 0 until vCount) {
                val p2 = i * 2
                lineBuf.append("vt ")
                    .appendFixed(uvs[p2], 4).append(' ')
                    .appendFixed(uvs[p2 + 1], 4).append('\n')
                if (lineBuf.length >= 4096) flushLine()
            }
            flushLine()

            val idx = mesh.triangleIndices
            var currentSubBand = -1
            var t = 0
            while (t + 2 < idx.size) {
                val v0 = idx[t]
                val v1 = idx[t + 1]
                val v2 = idx[t + 2]
                if (useSubBandMaterials) {
                    val uSample = uvs[v0 * 2]
                    val band = (uSample * 4f).toInt().coerceIn(0, 3)
                    if (band != currentSubBand) {
                        currentSubBand = band
                        lineBuf.append("usemtl ").append(bucket.id).append("_s").append(band).append('\n')
                    }
                }
                val a = v0 + vertexOffset
                val b = v1 + vertexOffset
                val c = v2 + vertexOffset
                lineBuf.append("f ").append(a).append('/').append(a).append('/').append(a)
                    .append(' ').append(b).append('/').append(b).append('/').append(b)
                    .append(' ').append(c).append('/').append(c).append('/').append(c)
                    .append('\n')
                if (lineBuf.length >= 4096) flushLine()
                t += 3
            }
            flushLine()
            vertexOffset += vCount
        }
        writer.flush()
    }

    /**
     * Backward-compatible in-memory Wavefront .obj exporter grouped by the 7 persistent material buckets.
     */
    fun exportObj(result: IsleBuildResult, title: String = "IsleCraft"): String {
        val sw = StringWriter(64 * 1024)
        writeObj(result, sw, title = title, mtlFileName = null, useSubBandMaterials = false)
        return sw.toString()
    }

    /**
     * Compact little-endian Binary STL writer (80-byte header + 4-byte face count + 50 bytes/triangle)
     * with recomputed unit face normals and 150 mm desktop diorama scaling.
     */
    fun writeBinaryStl(
        result: IsleBuildResult,
        out: OutputStream,
        headerText: String = "IsleCraft V1.1 150mm Diorama",
    ) {
        val totalTris = MaterialBucket.entries.sumOf { result.bucket(it).triangleCount }
        val header = ByteArray(80)
        val titleBytes = headerText.toByteArray(Charsets.US_ASCII)
        System.arraycopy(titleBytes, 0, header, 0, minOf(titleBytes.size, 80))
        out.write(header)

        val countBuf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(totalTris)
        out.write(countBuf.array())

        val scaleMm = STL_SCALE_MM
        val triBuf = ByteBuffer.allocate(50).order(ByteOrder.LITTLE_ENDIAN)
        val triBytes = triBuf.array()

        for (bucket in MaterialBucket.entries) {
            val mesh = result.bucket(bucket)
            if (mesh.isEmpty) continue
            val pos = mesh.positions
            val idx = mesh.triangleIndices
            var t = 0
            while (t + 2 < idx.size) {
                val i0 = idx[t] * 3
                val i1 = idx[t + 1] * 3
                val i2 = idx[t + 2] * 3

                val x0 = pos[i0] * scaleMm
                val y0 = pos[i0 + 1] * scaleMm
                val z0 = pos[i0 + 2] * scaleMm

                val x1 = pos[i1] * scaleMm
                val y1 = pos[i1 + 1] * scaleMm
                val z1 = pos[i1 + 2] * scaleMm

                val x2 = pos[i2] * scaleMm
                val y2 = pos[i2 + 1] * scaleMm
                val z2 = pos[i2 + 2] * scaleMm

                // Recompute exact outward face normal from scaled vertices
                val ux = x1 - x0
                val uy = y1 - y0
                val uz = z1 - z0
                val vx = x2 - x0
                val vy = y2 - y0
                val vz = z2 - z0
                var nx = uy * vz - uz * vy
                var ny = uz * vx - ux * vz
                var nz = ux * vy - uy * vx
                val nLen = sqrt(nx * nx + ny * ny + nz * nz)
                if (nLen > 1e-8f) {
                    nx /= nLen
                    ny /= nLen
                    nz /= nLen
                } else {
                    nx = 0f
                    ny = 1f
                    nz = 0f
                }

                triBuf.clear()
                triBuf.putFloat(nx).putFloat(ny).putFloat(nz)
                triBuf.putFloat(x0).putFloat(y0).putFloat(z0)
                triBuf.putFloat(x1).putFloat(y1).putFloat(z1)
                triBuf.putFloat(x2).putFloat(y2).putFloat(z2)
                triBuf.putShort(0)
                out.write(triBytes)
                t += 3
            }
        }
        out.flush()
    }

    fun exportBinaryStl(
        result: IsleBuildResult,
        headerText: String = "IsleCraft V1.1 150mm Diorama",
    ): ByteArray {
        val totalTris = MaterialBucket.entries.sumOf { result.bucket(it).triangleCount }
        val baos = ByteArrayOutputStream(84 + totalTris * 50)
        writeBinaryStl(result, baos, headerText)
        return baos.toByteArray()
    }

    /**
     * Backward-compatible ASCII STL exporter combining all 7 material buckets into a 150 mm diorama mesh.
     */
    fun exportStl(result: IsleBuildResult, solidName: String = "IsleCraftDiorama"): String {
        val cleanName = solidName.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "IsleCraftDiorama" }
        val sb = StringBuilder(96 * 1024)
        sb.append("solid ").append(cleanName).append('\n')

        val scaleMm = STL_SCALE_MM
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
                sb.append("  facet normal ")
                    .appendFixed(norm[i0], 5).append(' ')
                    .appendFixed(norm[i0 + 1], 5).append(' ')
                    .appendFixed(norm[i0 + 2], 5).append('\n')
                sb.append("    outer loop\n")
                sb.append("      vertex ")
                    .appendFixed(pos[i0] * scaleMm, 4).append(' ')
                    .appendFixed(pos[i0 + 1] * scaleMm, 4).append(' ')
                    .appendFixed(pos[i0 + 2] * scaleMm, 4).append('\n')
                sb.append("      vertex ")
                    .appendFixed(pos[i1] * scaleMm, 4).append(' ')
                    .appendFixed(pos[i1 + 1] * scaleMm, 4).append(' ')
                    .appendFixed(pos[i1 + 2] * scaleMm, 4).append('\n')
                sb.append("      vertex ")
                    .appendFixed(pos[i2] * scaleMm, 4).append(' ')
                    .appendFixed(pos[i2 + 1] * scaleMm, 4).append(' ')
                    .appendFixed(pos[i2 + 2] * scaleMm, 4).append('\n')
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
 * Pure Kotlin file storage helper for .isle.json blueprints, atomic writes,
 * persistent last-saved marker, and isolated auto-draft recovery.
 */
object IsleBlueprintStorage {
    private const val LAST_MARKER_FILE = ".last_blueprint"
    private const val AUTO_DRAFT_FILE = "draft_autosave.isle.json"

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

    fun writeTextAtomic(target: File, content: String): Int {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val bytes = content.toByteArray(Charsets.UTF_8)
        val tmp = File(parent, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
        return bytes.size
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
        val byteCount = writeTextAtomic(file, json)
        writeTextAtomic(File(dir, LAST_MARKER_FILE), fileName)
        return SavedBlueprint(file = file, slug = cleanSlug, byteCount = byteCount)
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
                markerName != AUTO_DRAFT_FILE &&
                File(dir, markerName).isFile -> File(dir, markerName)
            else -> {
                val fallbackFile = File(dir, "${sanitizeSlug(fallbackSlug)}.isle.json")
                if (fallbackFile.isFile) {
                    fallbackFile
                } else {
                    dir.listFiles { f -> f.isFile && f.name.endsWith(".isle.json") && f.name != AUTO_DRAFT_FILE }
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

    /**
     * Saves debounced auto-draft isolated from manual exports and `.last_blueprint`.
     */
    fun saveAutoDraft(
        baseDir: File,
        slug: String,
        blueprint: IsleBlueprint,
    ): SavedBlueprint {
        val dir = resolveExportDir(baseDir, null)
        val cleanSlug = sanitizeSlug(slug)
        val file = File(dir, AUTO_DRAFT_FILE)
        val json = IsleExporter.exportJson(blueprint)
        val byteCount = writeTextAtomic(file, json)
        return SavedBlueprint(file = file, slug = cleanSlug, byteCount = byteCount)
    }

    fun loadAutoDraft(baseDir: File): Result<LoadedBlueprint> {
        val dir = resolveExportDir(baseDir, null)
        val file = File(dir, AUTO_DRAFT_FILE)
        if (!file.isFile) return Result.failure(IllegalStateException("无自动草稿"))
        val rawText = try {
            file.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return Result.failure(e)
        }
        return IsleExporter.importJson(rawText).map { bp ->
            LoadedBlueprint(file = file, slug = "auto_draft", blueprint = bp)
        }
    }

    fun clearAutoDraft(baseDir: File): Boolean {
        val dir = resolveExportDir(baseDir, null)
        val file = File(dir, AUTO_DRAFT_FILE)
        return if (file.exists()) file.delete() else false
    }
}
