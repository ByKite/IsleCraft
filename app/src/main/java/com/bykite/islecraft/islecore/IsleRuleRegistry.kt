package com.bykite.islecraft.islecore

/**
 * Metadata describing a pluggable architectural grammar extension rule.
 */
data class RuleExtensionSpec(
    val id: String,
    val titleZh: String,
    val descZh: String,
    val headlineZh: String,
    val detailZh: String,
    val soundCue: SoundCue = SoundCue.ROOF_EAVE,
)

/**
 * Pure Kotlin geometry emission context passed to pluggable [IsleRuleExtension] instances.
 * Exposes safe primitive emitters without leaking internal mutable builder types.
 */
class RuleEvalContext internal constructor(
    val grid: IsleGrid,
    val cellSize: Float,
    private val builders: Map<MaterialBucket, BucketMeshBuilder>,
) {
    fun addBox(
        bucket: MaterialBucket,
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        u: Float = 0.5f,
        topU: Float = u,
        includeTop: Boolean = true,
        includeBottom: Boolean = true,
        sweepU: Boolean = true,
    ) {
        builders.getValue(bucket).addBox(
            x0, y0, z0, x1, y1, z1,
            u = u, topU = topU, includeTop = includeTop, includeBottom = includeBottom, sweepU = sweepU,
        )
    }

    fun addCenteredBox(
        bucket: MaterialBucket,
        cx: Float, cy: Float, cz: Float,
        hx: Float, hy: Float, hz: Float,
        u: Float = 0.5f,
        topU: Float = u,
        includeTop: Boolean = true,
        includeBottom: Boolean = true,
        sweepU: Boolean = true,
    ) {
        builders.getValue(bucket).addCenteredBox(
            cx, cy, cz, hx, hy, hz,
            u = u, topU = topU, includeTop = includeTop, includeBottom = includeBottom, sweepU = sweepU,
        )
    }

    fun addFrustum(
        bucket: MaterialBucket,
        cx: Float, y0: Float, cz: Float,
        hx0: Float, hz0: Float,
        y1: Float,
        hx1: Float, hz1: Float,
        u: Float = 0.5f,
        topU: Float = u,
        capTop: Boolean = true,
        capBottom: Boolean = true,
        sweepU: Boolean = true,
    ) {
        builders.getValue(bucket).addFrustum(
            cx, y0, cz, hx0, hz0, y1, hx1, hz1,
            u = u, topU = topU, capTop = capTop, capBottom = capBottom, sweepU = sweepU,
        )
    }

    fun addPrism(
        bucket: MaterialBucket,
        cx: Float, y0: Float, cz: Float,
        r0: Float,
        y1: Float,
        r1: Float,
        sides: Int = 6,
        u: Float = 0.5f,
        capTop: Boolean = true,
        capBottom: Boolean = true,
    ) {
        builders.getValue(bucket).addPrism(cx, y0, cz, r0, y1, r1, sides = sides, u = u, capTop = capTop, capBottom = capBottom)
    }

    fun addQuad(bucket: MaterialBucket, a: Vec3, b: Vec3, c: Vec3, d: Vec3, u: Float = 0.5f, v: Float = 0.5f) {
        builders.getValue(bucket).addQuad(a, b, c, d, u = u, v = v)
    }

    fun addTri(bucket: MaterialBucket, a: Vec3, b: Vec3, c: Vec3, u: Float = 0.5f, v: Float = 0.5f) {
        builders.getValue(bucket).addTri(a, b, c, u = u, v = v)
    }
}

/**
 * Pluggable architecture grammar extension contract.
 * Returns the number of triggered instances for telemetry reporting.
 */
interface IsleRuleExtension {
    val spec: RuleExtensionSpec
    fun apply(ctx: RuleEvalContext): Int
}

/**
 * Thread-safe registry for optional custom architecture grammar rules.
 * Empty by default so the 12 core rules and curated presets remain strictly deterministic.
 */
object IsleRuleRegistry {
    private val extensions = LinkedHashMap<String, IsleRuleExtension>()

    @Synchronized
    fun register(extension: IsleRuleExtension) {
        extensions[extension.spec.id] = extension
    }

    @Synchronized
    fun unregister(id: String): Boolean = extensions.remove(id) != null

    @Synchronized
    fun clear() {
        extensions.clear()
    }

    @Synchronized
    fun all(): List<IsleRuleExtension> = extensions.values.toList()
}

/**
 * Reference pluggable rule (#13 example): Courtyard Paifang Archway (水巷牌坊).
 * Automatically erects a carved Jiangnan timber-and-slate memorial archway on any open STONE
 * courtyard cell flanked by two opposite same-level HOUSE facades, strictly guarding that the
 * cell directly above is EMPTY so the lintel never clips into an upper floor slab.
 */
object CourtyardPaifangRule : IsleRuleExtension {
    override val spec = RuleExtensionSpec(
        id = "courtyard_paifang",
        titleZh = "水巷牌坊",
        descZh = "夹于两栋同层粉墙屋之间的开敞石巷自动立起飞檐木牌坊",
        headlineZh = "「水巷牌坊 · 门阙初立」",
        detailZh = "两户粉墙相夹的石巷间，自动立起雕木飞檐牌坊。",
        soundCue = SoundCue.ROOF_EAVE,
    )

    override fun apply(ctx: RuleEvalContext): Int {
        val grid = ctx.grid
        val s = ctx.cellSize
        var count = 0
        for (y in 0 until grid.height) {
            for (z in 0 until grid.depth) {
                for (x in 0 until grid.width) {
                    if (grid.get(x, y, z) != CellType.STONE) continue
                    // Guard against upper-story clipping and elevated water bridges
                    if (grid.get(x, y + 1, z) != CellType.EMPTY) continue
                    if (y > 0 && grid.get(x, y - 1, z) == CellType.WATER) continue

                    val housesX = grid.get(x - 1, y, z) == CellType.HOUSE && grid.get(x + 1, y, z) == CellType.HOUSE
                    val housesZ = grid.get(x, y, z - 1) == CellType.HOUSE && grid.get(x, y, z + 1) == CellType.HOUSE
                    if (!housesX && !housesZ) continue

                    val cx = (x - 4.5f) * s
                    val baseY = y * s + 0.54f * s
                    val cz = (z - 4.5f) * s
                    val span = 0.34f * s
                    val pillarTop = baseY + 0.62f * s
                    val alongX = housesX

                    // Twin stone pedestals + cedar pillars
                    for (side in floatArrayOf(-1f, 1f)) {
                        val px = if (alongX) cx + side * span else cx
                        val pz = if (alongX) cz else cz + side * span
                        ctx.addCenteredBox(
                            MaterialBucket.WALL,
                            px, baseY + 0.055f * s, pz,
                            0.062f * s, 0.055f * s, 0.062f * s,
                            u = 0.68f,
                        )
                        ctx.addPrism(
                            MaterialBucket.WOOD,
                            px, baseY + 0.11f * s, pz,
                            0.036f * s, pillarTop, 0.030f * s,
                            sides = 6, u = 0.18f,
                        )
                    }

                    // Double horizontal lintels + inscribed plaque tablet + small slate cap roof
                    val beamHx = if (alongX) span + 0.06f * s else 0.045f * s
                    val beamHz = if (alongX) 0.045f * s else span + 0.06f * s
                    ctx.addCenteredBox(MaterialBucket.WOOD, cx, pillarTop - 0.12f * s, cz, beamHx, 0.032f * s, beamHz, u = 0.48f)
                    ctx.addCenteredBox(MaterialBucket.WOOD, cx, pillarTop - 0.02f * s, cz, beamHx * 1.06f, 0.036f * s, beamHz * 1.06f, u = 0.18f)

                    val plaqueHx = if (alongX) 0.14f * s else 0.035f * s
                    val plaqueHz = if (alongX) 0.035f * s else 0.14f * s
                    ctx.addCenteredBox(MaterialBucket.GLOW, cx, pillarTop - 0.07f * s, cz, plaqueHx, 0.048f * s, plaqueHz, u = 0.18f)

                    val roofHx = if (alongX) span + 0.13f * s else 0.14f * s
                    val roofHz = if (alongX) 0.14f * s else span + 0.13f * s
                    ctx.addFrustum(
                        MaterialBucket.ROOF,
                        cx, pillarTop + 0.01f * s, cz,
                        roofHx, roofHz,
                        pillarTop + 0.15f * s,
                        roofHx * 0.72f, roofHz * 0.25f,
                        u = 0.15f, topU = 0.76f,
                    )
                    count++
                }
            }
        }
        return count
    }
}
