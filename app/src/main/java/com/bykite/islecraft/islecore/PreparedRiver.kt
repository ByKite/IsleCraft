package com.bykite.islecraft.islecore

/** Never publish an old drag result over a newer edit, even after an undo. */
internal class PreparedRiver private constructor(
    private val base: IsleGrid,
    private val previous: IsleBuildResult,
    val target: IsleGrid,
    val result: IsleBuildResult,
) {
    fun match(grid: IsleGrid, build: IsleBuildResult, next: IsleGrid) =
        result.takeIf { grid === base && build === previous && target === next }

    companion object {
        fun build(base: IsleGrid, previous: IsleBuildResult, target: IsleGrid) =
            PreparedRiver(base, previous, target, IsleGrammarEngine.update(base, previous, target))
    }
}
