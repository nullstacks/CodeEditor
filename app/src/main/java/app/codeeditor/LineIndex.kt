package app.codeeditor

import android.text.TextUtils

internal class LineIndex {
    data class Position(val line: Int, val lineStart: Int)

    private data class Checkpoint(val offset: Int, val position: Position)

    private val checkpoints = arrayListOf(Checkpoint(0, Position(1, 0)))
    private var recent = checkpoints[0]
    private val buffer = CharArray(BLOCK_SIZE)

    /** Build checkpoints during the file reader's newline count, before the first draw. */
    fun prepare(text: String): Int {
        invalidateFrom(0)
        var line = 1
        var start = 0
        var boundary = BLOCK_SIZE
        while (true) {
            val newline = text.indexOf('\n', start)
            val end = if (newline < 0) text.length else newline
            while (boundary <= end) {
                checkpoints.add(Checkpoint(boundary, Position(line, start)))
                boundary += BLOCK_SIZE
            }
            if (newline < 0) return line
            start = newline + 1
            line++
        }
    }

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
        // Copy in blocks: reading a big Editable one character at a time is slow.
        var from = current.offset
        for (i in current.offset until offset) {
            if (i == current.offset || i == from + BLOCK_SIZE) {
                from = i
                TextUtils.getChars(text, i, minOf(offset, i + BLOCK_SIZE), buffer, 0)
            }
            if (buffer[i - from] == '\n') {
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
