package com.daoyu.tingshu.reader

import com.daoyu.tingshu.data.BookNote

/** Pure helpers for text selection, underlines and notes (unit-tested). */
object Marks {
    private const val ENDS = "。！？!?；;…\n"
    private const val CLOSERS = "”’」』）)》\"'"

    /** The sentence around [off] in [body], as [start, end). Never empty unless body is. */
    fun sentenceAt(body: String, off: Int, maxLen: Int = 240): IntRange {
        if (body.isEmpty()) return 0 until 0
        val o = off.coerceIn(0, body.length - 1)
        // start: just after the previous sentence end (and the quotes closing it)
        var s = o
        while (s > 0) {
            val c = body[s - 1]
            if (c in ENDS) break
            if (c in CLOSERS && s >= 2 && body[s - 2] in ENDS) break
            s--
        }
        while (s < o && (body[s].isWhitespace() || body[s] == '　')) s++
        // end: through the next sentence end plus closing quotes
        var e = o
        while (e < body.length && body[e] !in ENDS) e++
        if (e < body.length && body[e] != '\n') {
            while (e < body.length && body[e] in ENDS && body[e] != '\n') e++
            while (e < body.length && body[e] in CLOSERS) e++
        }
        while (e > s + 1 && body[e - 1].isWhitespace()) e--
        if (e <= s) return o until o + 1
        if (e - s > maxLen) {
            s = maxOf(s, o - maxLen / 2)
            e = minOf(e, s + maxLen)
        }
        return s until e
    }

    /** Merges a new plain underline with the plain underlines it overlaps or touches. Returns the merged range and the ids it absorbs. */
    fun mergeUnderline(existing: List<BookNote>, chapter: Int, start: Int, end: Int): Triple<Int, Int, List<Long>> {
        var s = start; var e = end
        val absorbed = ArrayList<Long>()
        var changed = true
        while (changed) {
            changed = false
            for (n in existing) {
                if (n.chapter != chapter || n.note.isNotEmpty() || n.id in absorbed) continue
                if (n.startOff <= e && n.endOff >= s) {
                    s = minOf(s, n.startOff); e = maxOf(e, n.endOff)
                    absorbed.add(n.id); changed = true
                }
            }
        }
        return Triple(s, e, absorbed)
    }

    /** The mark under a body offset; notes win over plain underlines, shorter ranges over longer ones. */
    fun markAt(marks: List<BookNote>, chapter: Int, off: Int): BookNote? =
        marks.filter { it.chapter == chapter && off >= it.startOff && off < it.endOff }
            .minWithOrNull(compareBy<BookNote>({ it.note.isEmpty() }, { it.endOff - it.startOff }))
}
