package app.codeeditor

internal class LineIndex {
    data class Position(val line: Int, val lineStart: Int)

    private data class Checkpoint(val offset: Int, val position: Position)

    private val checkpoints = arrayListOf(Checkpoint(0, Position(1, 0)))
    private var recent = checkpoints[0]

    fun invalidateFrom(offset: Int) {
        while (checkpoints.last().offset > offset) checkpoints.removeAt(checkpoints.lastIndex)
        if (recent.offset > offset) recent = checkpoints.last()
    }

    fun positionAt(text: CharSequence, offset: Int): Position {
        val block = offset / BLOCK_SIZE
        val checkpoint = checkpoints[minOf(block, checkpoints.lastIndex)]
        var current = if (recent.offset in checkpoint.offset..offset) recent else checkpoint
        if (current.offset == offset) return current.position
        var line = current.position.line
        var lineStart = current.position.lineStart
        var nextBlock = checkpoints.size * BLOCK_SIZE
        for (i in current.offset until offset) {
            if (text[i] == '\n') {
                line++
                lineStart = i + 1
            }
            if (i + 1 == nextBlock) {
                checkpoints.add(Checkpoint(nextBlock, Position(line, lineStart)))
                nextBlock += BLOCK_SIZE
            }
        }
        current = Checkpoint(offset, Position(line, lineStart))
        recent = current
        return current.position
    }

    private companion object {
        const val BLOCK_SIZE = 4096
    }
}
