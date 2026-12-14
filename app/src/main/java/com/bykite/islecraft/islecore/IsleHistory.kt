package com.bykite.islecraft.islecore

/**
 * Full undo/redo state snapshot preserving grid geometry together with
 * work identity and visual atmosphere so cross-preset undo never mismatches exports.
 */
data class IsleSnapshot(
    val grid: IsleGrid,
    val activePresetId: String,
    val islandName: String,
    val style: IsleStyle,
    val timeOfDay: TimeOfDay,
)

/**
 * Bounded immutable undo/redo history stack for full IsleSnapshot edits.
 */
class IsleSnapshotHistory(
    initial: IsleSnapshot,
    private val maxUndoDepth: Int = 64,
) {
    private val undoStack = ArrayDeque<IsleSnapshot>()
    private val redoStack = ArrayDeque<IsleSnapshot>()

    var current: IsleSnapshot = initial
        private set

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoDepth: Int get() = undoStack.size
    val redoDepth: Int get() = redoStack.size

    fun commit(next: IsleSnapshot): Boolean {
        if (next == current) return false
        undoStack.addLast(current)
        while (undoStack.size > maxUndoDepth) {
            undoStack.removeFirst()
        }
        redoStack.clear()
        current = next
        return true
    }

    fun undo(): IsleSnapshot? {
        if (undoStack.isEmpty()) return null
        redoStack.addLast(current)
        current = undoStack.removeLast()
        return current
    }

    fun redo(): IsleSnapshot? {
        if (redoStack.isEmpty()) return null
        undoStack.addLast(current)
        current = redoStack.removeLast()
        return current
    }

    fun updateCurrent(transform: (IsleSnapshot) -> IsleSnapshot) {
        current = transform(current)
    }

    fun reset(snapshot: IsleSnapshot) {
        undoStack.clear()
        redoStack.clear()
        current = snapshot
    }
}

/**
 * Bounded immutable undo/redo history stack for standalone IsleGrid edits.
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
