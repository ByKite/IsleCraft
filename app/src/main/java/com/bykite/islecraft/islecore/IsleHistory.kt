package com.bykite.islecraft.islecore

/**
 * Bounded immutable undo/redo history stack for IsleGrid edits.
 */
class IsleHistory(
    initial: IsleGrid,
    private val maxUndoDepth: Int = 64,
) {
    private val undoStack = ArrayDeque<IsleGrid>()
    private val redoStack = ArrayDeque<IsleGrid>()

    var current: IsleGrid = initial
        private set

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoDepth: Int get() = undoStack.size
    val redoDepth: Int get() = redoStack.size

    fun commit(next: IsleGrid): Boolean {
        if (next == current) return false
        undoStack.addLast(current)
        while (undoStack.size > maxUndoDepth) {
            undoStack.removeFirst()
        }
        redoStack.clear()
        current = next
        return true
    }

    fun undo(): IsleGrid? {
        if (undoStack.isEmpty()) return null
        redoStack.addLast(current)
        current = undoStack.removeLast()
        return current
    }

    fun redo(): IsleGrid? {
        if (redoStack.isEmpty()) return null
        undoStack.addLast(current)
        current = redoStack.removeLast()
        return current
    }

    fun reset(grid: IsleGrid) {
        undoStack.clear()
        redoStack.clear()
        current = grid
    }
}
