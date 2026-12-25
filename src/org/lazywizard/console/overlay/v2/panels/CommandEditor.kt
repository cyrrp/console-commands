package org.lazywizard.console.overlay.v2.panels

import org.lwjgl.input.Keyboard
import kotlin.math.abs
import kotlin.math.ceil

/** Text offsets always refer to the unwrapped command, including for pasted code. */
internal class CommandEditor {
    private data class State(val text: String, val cursor: Int, val anchor: Int)
    private var state = State("", 0, 0)
    private val undo = ArrayDeque<State>()
    private val redo = ArrayDeque<State>()
    private var preferredX: Float? = null

    val text get() = state.text
    val cursor get() = state.cursor
    val start get() = minOf(cursor, state.anchor)
    val end get() = maxOf(cursor, state.anchor)
    val selected get() = start != end
    val selection get() = text.substring(start, end)

    // History and command submission start independent editing sessions.
    fun load(value: String, position: Int = value.length) {
        val at = position.coerceIn(0, value.length)
        state = State(value, at, at)
        undo.clear()
        redo.clear()
        preferredX = null
    }

    fun move(position: Int, extend: Boolean = false) {
        val at = position.coerceIn(0, text.length)
        state = state.copy(cursor = at, anchor = if (extend) state.anchor else at)
        preferredX = null
    }

    fun replace(value: String, from: Int = start, until: Int = end) {
        val updated = text.replaceRange(from, until, value)
        if (updated != text) {
            if (undo.size == 100) undo.removeFirst()
            undo.addLast(state)
            redo.clear()
        }
        val at = from + value.length
        state = State(updated, at, at)
        preferredX = null
    }

    private fun restore(source: ArrayDeque<State>, destination: ArrayDeque<State>) {
        if (source.isEmpty()) return
        destination.addLast(state)
        state = source.removeLast()
        preferredX = null
    }

    private fun step(at: Int, direction: Int): Int =
        if (at + direction in 0..text.length) text.offsetByCodePoints(at, direction) else at

    // Treat mod IDs as words, separating punctuation in expressions like fleet.getCargo().
    private fun wordEdge(direction: Int): Int {
        var i = cursor
        fun next() = if (direction < 0) text.codePointBefore(i) else text.codePointAt(i)
        fun hasNext() = i + direction in 0..text.length
        fun space() = Character.isWhitespace(next()) || Character.isSpaceChar(next())
        fun identifier() = Character.isLetterOrDigit(next()) || next() == '_'.code

        while (hasNext() && space()) i = step(i, direction)
        if (hasNext()) {
            val word = identifier()
            while (hasNext() && !space() && identifier() == word) i = step(i, direction)
        }
        return i
    }

    /** Returns false for keys owned by the console (history, suggestions, submit, typing). */
    fun handle(key: Int, ctrl: Boolean, shift: Boolean, alt: Boolean,
               layout: () -> CommandLayout, read: () -> String, write: (String) -> Unit): Boolean {
        if (alt) return false
        when (key) {
            Keyboard.KEY_LEFT, Keyboard.KEY_RIGHT -> {
                val direction = if (key == Keyboard.KEY_LEFT) -1 else 1
                val at = when {
                    selected && !shift && !ctrl -> if (direction < 0) start else end
                    ctrl -> wordEdge(direction)
                    else -> step(cursor, direction)
                }
                move(at, shift)
            }
            Keyboard.KEY_HOME -> move(if (ctrl) 0 else text.lastIndexOf('\n', cursor - 1) + 1, shift)
            Keyboard.KEY_END -> move(if (ctrl) text.length else
                text.indexOf('\n', cursor).let { if (it < 0) text.length else it }, shift)
            Keyboard.KEY_UP, Keyboard.KEY_DOWN -> {
                val lines = layout()
                if (lines.rows.size == 1 && !shift) return false
                val up = key == Keyboard.KEY_UP
                val target = lines.rowAt(cursor) + if (up) -1 else 1
                val x = preferredX ?: lines.x[cursor]
                move(when {
                    target < 0 -> 0
                    target >= lines.rows.size -> text.length
                    else -> lines.closest(target, x)
                }, shift)
                preferredX = x
            }
            Keyboard.KEY_BACK, Keyboard.KEY_DELETE -> {
                if (selected) replace("")
                else {
                    val direction = if (key == Keyboard.KEY_BACK) -1 else 1
                    val at = if (ctrl) wordEdge(direction) else step(cursor, direction)
                    if (at != cursor) replace("", minOf(cursor, at), maxOf(cursor, at))
                }
            }
            else -> if (ctrl) when (key) {
                Keyboard.KEY_A -> { move(0); move(text.length, true) }
                Keyboard.KEY_C, Keyboard.KEY_X -> if (selected) {
                    write(selection)
                    if (key == Keyboard.KEY_X) replace("")
                }
                Keyboard.KEY_V -> read().takeIf { it.isNotEmpty() }?.let { replace(it) }
                Keyboard.KEY_Z -> if (shift) restore(redo, undo) else restore(undo, redo)
                Keyboard.KEY_Y -> restore(redo, undo)
                else -> return false
            } else return false
        }
        return true
    }
}

/** Pixel positions for the console's monospaced font. Soft wraps never enter the command. */
internal class CommandLayout(private val text: String, private val width: Float,
                             private val cell: Float, private val tab: Float) {
    data class Row(val start: Int, val end: Int, val width: Float)
    val rows = ArrayList<Row>()
    val x = FloatArray(text.length + 1)
    private fun advance(char: Char, position: Float) = when {
        char == '\t' -> ceil((position + 0.001f) / tab) * tab - position
        char.isWhitespace() && char != ' ' -> 0f
        else -> cell
    }

    val display = buildString {
        var start = 0
        var position = 0f
        for ((i, char) in text.withIndex()) {
            if (char == '\n') {
                rows.add(Row(start, i, position))
                start = i + 1
                position = 0f
            } else {
                val advance = advance(char, position)
                if (position + advance > width && i > start && !char.isLowSurrogate()) {
                    rows.add(Row(start, i, position))
                    append('\n')
                    start = i
                    position = 0f
                    x[i] = 0f
                }
                position += if (char == '\t' && i == start) tab else advance
            }
            append(char)
            x[i + 1] = position
        }
        rows.add(Row(start, text.length, position))
    }

    // Ghost text may fill the last editable row but must never add a row of its own.
    // Right still accepts the original suffix, including any hidden lines.
    fun inlinePrediction(suffix: String): String {
        var position = rows.last().width
        val dots = ((width - position) / cell).toInt().coerceIn(0, 3)
        if (dots == 0) return ""
        var end = 0
        var beforeDots = 0
        for (ch in suffix) {
            position += advance(ch, position)
            if (ch == '\n' || position > width) break
            end++
            if (position + dots * cell <= width && !ch.isHighSurrogate()) beforeDots = end
        }
        return buildString {
            for (ch in display) append(if (ch.isWhitespace()) ch else ' ')
            if (end == suffix.length) append(suffix)
            else append(suffix, 0, beforeDots).append(".".repeat(dots))
        }
    }

    fun rowAt(at: Int) = rows.indexOfLast { it.start <= at }

    fun closest(row: Int, goal: Float): Int {
        val line = rows[row]
        val last = minOf(line.end, (rows.getOrNull(row + 1)?.start ?: (text.length + 1)) - 1)
        var best = line.start
        for (i in line.start + 1..last) {
            if (text.getOrNull(i)?.isLowSurrogate() == true) continue
            if (abs(x[i] - goal) < abs(x[best] - goal)) best = i
        }
        return best
    }
}
