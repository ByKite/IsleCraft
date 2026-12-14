package com.bykite.islecraft.islecore

/**
 * Core data models for IsleCraft procedural floating-island diorama engine.
 * 100% pure Kotlin (zero Android dependencies) for deterministic JVM verification.
 */
object IsleSpec {
    const val GRID_W = 10
    const val GRID_D = 10
    const val GRID_H = 6
    const val CELL_COUNT = GRID_W * GRID_D * GRID_H
    const val CELL_SIZE = 0.068f
}

/**
 * Six zero-failure brush types placed on the 10x10x6 voxel grid.
 */
enum class CellType(
    val code: Byte,
    val id: String,
    val titleZh: String,
    val shortZh: String,
    val hintZh: String,
) {
    EMPTY(0, "empty", "拆除", "空", "清除当前格"),
    STONE(1, "stone", "青石台", "石", "岛基/石阶；高台成亭，架水成桥"),
    WATER(2, "water", "碧水道", "水", "池塘运河；夹岸自动跨水成桥"),
    HOUSE(3, "house", "粉墙屋", "屋", "白墙黛瓦；相连飞檐与马头墙"),
    PAVILION(4, "pavilion", "飞檐亭", "亭", "四角亭阁；临水自动垂木柱"),
    TREE(5, "tree", "翠林木", "木", "塑形树冠；临水垂柳，临崖古松");

    companion object {
        fun fromCode(code: Byte): CellType = entries.firstOrNull { it.code == code } ?: EMPTY
        fun fromId(id: String): CellType = entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: EMPTY
    }
}

/**
 * Seven persistent material buckets rendered via 7 static ModelEntities + replaceWithMeshModel.
 * Never creates or destroys entities per voxel.
 */
enum class MaterialBucket(val id: String, val titleZh: String) {
    ROCK("rock", "浮岩崖壁"),
    WATER("water", "碧绿水道"),
    WALL("wall", "粉墙青石"),
    ROOF("roof", "黛瓦飞檐"),
    WOOD("wood", "檀木柱廊"),
    FOLIAGE("foliage", "翠木冠层"),
    GLOW("glow", "暖灯窗棂"),
}

/**
 * The 12 deterministic 3D adjacency procedural evolution rules.
 */
enum class EvolutionRule(val titleZh: String, val descZh: String) {
    FLOATING_ROCK_CONE("浮岩底锥", "L0 地块下方自动生长倒锥悬岩与层理"),
    WATER_EMBANKMENT("石堤护岸", "水道邻接陆地自动砌筑青石护岸与码头石阶"),
    WATER_ARCH_BRIDGE("遇水成桥", "夹岸水道或水上石基自动拱起江南石拱桥"),
    CLIFF_PAVILION("临崖起亭", "孤立高台或亭格自动长出双层飞檐凉亭"),
    WATER_PAVILION_STILTS("水榭吊脚", "临水悬挑屋亭自动垂落木桩支撑与斜撑"),
    CONNECTED_EAVES_ROOF("连屋飞檐", "相邻屋顶自动连通起脊并向四角微翘"),
    HORSE_HEAD_GABLE("马头山墙", "端头与错落屋舍自动起跌落马头防火墙"),
    MULTI_STORY_CORRIDOR("叠院腰檐", "多层屋舍下层自动演化腰檐、木柱与回廊栏杆"),
    GLOWING_LATTICE_WINDOWS("夜灯窗棂", "外露粉墙自动镶嵌木格花窗与月洞门"),
    EAVE_LANTERNS("廊檐红灯", "临水屋檐、亭心与桥头自动悬垂暖光灯笼"),
    COURTYARD_STONE_PLAZA("石阶栏杆", "临崖石台边缘自动加装石栏与青石铺装"),
    SCULPTED_CANOPY_TREE("临水垂柳", "翠木依水变垂柳、依崖变古松、连片成林"),
}

enum class IsleStyle(val id: String, val titleZh: String, val subtitleZh: String) {
    JIANGNAN("jiangnan", "烟雨江南", "白墙黛瓦 · 碧水拱桥"),
    MOUNTAIN_TOWN("mountain_town", "暮色山城", "叠院红灯 · 暖崖枫韵"),
    AZURE_ISLE("azure_isle", "碧海白岛", "晴蓝穹顶 · 珊瑚白墙"),
}

enum class TimeOfDay(val id: String, val titleZh: String) {
    DAY("day", "白昼"),
    DUSK("dusk", "暮色"),
    NIGHT("night", "月夜"),
}

/**
 * Immutable 10x10x6 voxel grid snapshot backed by a compact 600-byte array.
 */
class IsleGrid private constructor(private val cells: ByteArray) {
    val width: Int get() = IsleSpec.GRID_W
    val depth: Int get() = IsleSpec.GRID_D
    val height: Int get() = IsleSpec.GRID_H

    fun inBounds(x: Int, y: Int, z: Int): Boolean =
        x in 0 until width && y in 0 until height && z in 0 until depth

    private fun index(x: Int, y: Int, z: Int): Int =
        (y * depth + z) * width + x

    fun get(x: Int, y: Int, z: Int): CellType {
        if (!inBounds(x, y, z)) return CellType.EMPTY
        return CellType.fromCode(cells[index(x, y, z)])
    }

    fun withCell(x: Int, y: Int, z: Int, type: CellType): IsleGrid {
        if (!inBounds(x, y, z)) return this
        val idx = index(x, y, z)
        if (cells[idx] == type.code) return this
        val copy = cells.copyOf()
        copy[idx] = type.code
        return IsleGrid(copy)
    }

    fun upToLayer(maxLayer: Int): IsleGrid {
        if (maxLayer >= height - 1) return this
        val copy = cells.copyOf()
        copy.fill(CellType.EMPTY.code, (maxLayer.coerceAtLeast(0) + 1) * width * depth)
        return IsleGrid(copy)
    }

    fun countNonEmpty(): Int {
        var c = 0
        for (b in cells) if (b != 0.toByte()) c++
        return c
    }

    fun countOf(type: CellType): Int {
        var c = 0
        val code = type.code
        for (b in cells) if (b == code) c++
        return c
    }

    fun nonEmptyCells(): List<CellPlacement> {
        val out = ArrayList<CellPlacement>()
        for (y in 0 until height) {
            for (z in 0 until depth) {
                for (x in 0 until width) {
                    val t = get(x, y, z)
                    if (t != CellType.EMPTY) out.add(CellPlacement(x, y, z, t))
                }
            }
        }
        return out
    }

    fun layerCells(y: Int): Array<Array<CellType>> =
        Array(depth) { z -> Array(width) { x -> get(x, y, z) } }

    override fun equals(other: Any?): Boolean =
        this === other || (other is IsleGrid && cells.contentEquals(other.cells))

    override fun hashCode(): Int = cells.contentHashCode()

    companion object {
        fun empty(): IsleGrid = IsleGrid(ByteArray(IsleSpec.CELL_COUNT))

        fun fromPlacements(placements: Iterable<CellPlacement>): IsleGrid {
            val arr = ByteArray(IsleSpec.CELL_COUNT)
            for (p in placements) {
                if (p.x in 0 until IsleSpec.GRID_W &&
                    p.y in 0 until IsleSpec.GRID_H &&
                    p.z in 0 until IsleSpec.GRID_D
                ) {
                    arr[(p.y * IsleSpec.GRID_D + p.z) * IsleSpec.GRID_W + p.x] = p.type.code
                }
            }
            return IsleGrid(arr)
        }
    }
}

data class CellPlacement(val x: Int, val y: Int, val z: Int, val type: CellType)

/**
 * Packed mesh data for a single persistent material bucket.
 * Positions & normals: 3 floats/vertex; UVs: 2 floats/vertex; triangleIndices: 3 ints/triangle.
 */
class BucketMeshData(
    val bucket: MaterialBucket,
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val triangleIndices: IntArray,
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = triangleIndices.size / 3
    val isEmpty: Boolean get() = triangleIndices.isEmpty()

    /**
     * Deterministic 64-bit FNV-1a content fingerprint used by dirty-bucket GPU upload skipping.
     */
    val contentHash: Long by lazy(LazyThreadSafetyMode.PUBLICATION) {
        var h = -3750763034362895579L // 0xcbf29ce484222325
        val prime = 1099511628211L
        fun mixInt(v: Int) {
            h = (h xor (v.toLong() and 0xFFFFFFFFL)) * prime
        }
        mixInt(bucket.ordinal)
        mixInt(positions.size)
        mixInt(normals.size)
        mixInt(uvs.size)
        mixInt(triangleIndices.size)
        for (v in positions) mixInt(v.toRawBits())
        for (v in normals) mixInt(v.toRawBits())
        for (v in uvs) mixInt(v.toRawBits())
        for (v in triangleIndices) mixInt(v)
        h
    }

    /**
     * Zero-collision structural equality check optimized with fast hash + size short-circuits.
     */
    fun sameContentAs(other: BucketMeshData?): Boolean {
        if (other == null) return false
        if (this === other) return true
        if (bucket != other.bucket) return false
        if (positions.size != other.positions.size ||
            normals.size != other.normals.size ||
            uvs.size != other.uvs.size ||
            triangleIndices.size != other.triangleIndices.size
        ) {
            return false
        }
        if (contentHash != other.contentHash) return false
        return positions.contentEquals(other.positions) &&
            normals.contentEquals(other.normals) &&
            uvs.contentEquals(other.uvs) &&
            triangleIndices.contentEquals(other.triangleIndices)
    }

    /**
     * Returns a non-empty degenerate triangle payload when this bucket has no geometry,
     * ensuring SDK createWithMeshModel / replaceWithMeshModel never receive empty buffers.
     * Callers should pair this with ModelComponent.isVisible = !isEmpty.
     */
    fun safePositions(): FloatArray =
        if (isEmpty) floatArrayOf(0f, 0f, 0f, 1e-5f, 0f, 0f, 0f, 1e-5f, 0f) else positions

    fun safeNormals(): FloatArray =
        if (isEmpty) floatArrayOf(0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f) else normals

    fun safeUvs(): FloatArray =
        if (isEmpty) floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f) else uvs

    fun safeTriangleIndices(): IntArray =
        if (isEmpty) intArrayOf(0, 1, 2) else triangleIndices
}

/**
 * Deterministic architectural & ecological telemetry extracted during grammar evaluation.
 */
data class IsleMetrics(
    val totalOccupied: Int,
    val stoneCount: Int,
    val waterCount: Int,
    val houseCount: Int,
    val pavilionCount: Int,
    val treeCount: Int,
    val archBridgeCount: Int,
    val evolvedPavilionCount: Int,
    val connectedRoofCount: Int,
    val horseHeadGableCount: Int,
    val waterStiltCount: Int,
    val windowCount: Int,
    val lanternCount: Int,
    val willowTreeCount: Int,
    val floatingRockCount: Int,
    val waterfrontHouseCount: Int,
    val highPavilionCount: Int,
    val maxStoryLevel: Int,
    val totalVertices: Int,
    val totalTriangles: Int,
    val buildTimeMs: Double,
    val activeRules: Set<EvolutionRule>,
    val waterfallCount: Int = 0,
    val ruleCounts: Map<EvolutionRule, Int> = emptyMap(),
    val extensionRuleCounts: Map<String, Int> = emptyMap(),
)

/**
 * Complete output of evaluating the 10x10x6 voxel grid into 7 batched material meshes + metrics.
 */
data class IsleBuildResult(
    val buckets: Map<MaterialBucket, BucketMeshData>,
    val metrics: IsleMetrics,
) {
    fun bucket(type: MaterialBucket): BucketMeshData =
        buckets[type] ?: BucketMeshData(type, FloatArray(0), FloatArray(0), FloatArray(0), IntArray(0))
}
