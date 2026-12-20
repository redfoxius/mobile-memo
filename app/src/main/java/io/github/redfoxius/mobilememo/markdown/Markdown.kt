package io.github.redfoxius.mobilememo.markdown

/**
 * A small Markdown subset for notes: headings, lists, task lists, quotes, rules,
 * fenced code and inline styles. Parsing is line-based and never fails: anything
 * it does not recognise is shown as a plain paragraph.
 */
object Markdown {

    sealed interface Block {
        data class Heading(val level: Int, val text: String) : Block
        data class Paragraph(val text: String) : Block
        data class Bullet(val depth: Int, val text: String) : Block
        data class Numbered(val depth: Int, val number: String, val text: String) : Block

        /** [line] is the line index in the source, used to tick the box. */
        data class Task(val depth: Int, val checked: Boolean, val text: String, val line: Int) : Block
        data class Quote(val text: String) : Block
        data class Code(val text: String) : Block
        data object Rule : Block
    }

    private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
    private val TASK = Regex("""^(\s*)[-*+]\s+\[([ xX])]\s?(.*)$""")
    private val BULLET = Regex("""^(\s*)[-*+]\s+(.*)$""")
    private val NUMBERED = Regex("""^(\s*)(\d{1,9})[.)]\s+(.*)$""")
    private val QUOTE = Regex("""^\s*>\s?(.*)$""")
    private val RULE = Regex("""^\s*([-*_])(\s*\1){2,}\s*$""")
    private val FENCE = Regex("""^\s*```.*$""")

    fun parse(source: String): List<Block> {
        val lines = source.lines()
        val blocks = mutableListOf<Block>()
        val paragraph = mutableListOf<String>()
        fun flush() {
            if (paragraph.isNotEmpty()) blocks += Block.Paragraph(paragraph.joinToString("\n"))
            paragraph.clear()
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (FENCE.matches(line)) {
                flush()
                val code = mutableListOf<String>()
                i++
                while (i < lines.size && !FENCE.matches(lines[i])) code += lines[i++]
                blocks += Block.Code(code.joinToString("\n"))
                i++ // closing fence (or end of text)
                continue
            }
            val heading = HEADING.matchEntire(line)
            val task = TASK.matchEntire(line)
            val bullet = BULLET.matchEntire(line)
            val numbered = NUMBERED.matchEntire(line)
            val quote = QUOTE.matchEntire(line)
            when {
                line.isBlank() -> flush()
                heading != null -> { flush(); blocks += Block.Heading(heading.groupValues[1].length, heading.groupValues[2].trim()) }
                RULE.matches(line) -> { flush(); blocks += Block.Rule }
                task != null -> {
                    flush()
                    blocks += Block.Task(depth(task.groupValues[1]), task.groupValues[2] != " ", task.groupValues[3], i)
                }
                bullet != null -> { flush(); blocks += Block.Bullet(depth(bullet.groupValues[1]), bullet.groupValues[2]) }
                numbered != null -> {
                    flush()
                    blocks += Block.Numbered(depth(numbered.groupValues[1]), numbered.groupValues[2], numbered.groupValues[3])
                }
                quote != null -> {
                    // Consecutive quote lines form one quote.
                    val last = blocks.lastOrNull()
                    if (paragraph.isEmpty() && last is Block.Quote) {
                        blocks[blocks.lastIndex] = Block.Quote(last.text + "\n" + quote.groupValues[1])
                    } else {
                        flush(); blocks += Block.Quote(quote.groupValues[1])
                    }
                }
                else -> paragraph += line
            }
            i++
        }
        flush()
        return blocks
    }

    private fun depth(indent: String) = indent.replace("\t", "    ").length / 2

    /** Ticks or unticks the task box on [line] of [source]. Other lines are untouched. */
    fun toggleTask(source: String, line: Int): String {
        val lines = source.lines().toMutableList()
        val match = TASK.matchEntire(lines.getOrNull(line) ?: return source) ?: return source
        val box = match.groups[2]!!.range
        val checked = match.groupValues[2] != " "
        lines[line] = lines[line].replaceRange(box, if (checked) " " else "x")
        return lines.joinToString("\n")
    }

    data class TaskProgress(val done: Int, val total: Int)

    fun taskProgress(source: String): TaskProgress? {
        val tasks = source.lines().mapNotNull { TASK.matchEntire(it) }
        if (tasks.isEmpty()) return null
        return TaskProgress(tasks.count { it.groupValues[2] != " " }, tasks.size)
    }

    /** Plain text for list previews: markers removed, boxes shown as ☐ / ☑. */
    fun preview(source: String): String = source.lines()
        .filterNot { FENCE.matches(it) || RULE.matches(it) }
        .map { line ->
            TASK.matchEntire(line)?.let { (if (it.groupValues[2] != " ") "☑ " else "☐ ") + it.groupValues[3] }
                ?: HEADING.matchEntire(line)?.groupValues?.get(2)
                ?: BULLET.matchEntire(line)?.let { "• " + it.groupValues[2] }
                ?: QUOTE.matchEntire(line)?.groupValues?.get(1)
                ?: line
        }
        .map(Inline::strip)
        .filter { it.isNotBlank() }
        .joinToString("\n")

    /**
     * List continuation for the editor. When the user presses Enter at the end of a
     * list line, returns the prefix to insert on the new line ("- [ ] ", "- ", "3. ").
     * Returns [EndList] when the list line was empty, so the empty item should be removed.
     */
    sealed interface Continuation {
        data class Insert(val prefix: String) : Continuation
        data object EndList : Continuation
    }

    fun continuation(previousLine: String): Continuation? {
        TASK.matchEntire(previousLine)?.let { m ->
            return if (m.groupValues[3].isBlank()) Continuation.EndList
            else Continuation.Insert(m.groupValues[1] + "- [ ] ")
        }
        NUMBERED.matchEntire(previousLine)?.let { m ->
            return if (m.groupValues[3].isBlank()) Continuation.EndList
            else Continuation.Insert(m.groupValues[1] + (m.groupValues[2].toLong() + 1) + ". ")
        }
        BULLET.matchEntire(previousLine)?.let { m ->
            if (RULE.matches(previousLine)) return null
            val marker = previousLine.trimStart().first()
            return if (m.groupValues[2].isBlank()) Continuation.EndList
            else Continuation.Insert(m.groupValues[1] + marker + " ")
        }
        return null
    }

    /** A text edit with the resulting cursor position. */
    data class Edit(val text: String, val cursor: Int)

    /**
     * Called after each change in the editor. If the change was a single Enter typed
     * at the end of a list line, continues the list (or ends it after an empty item).
     */
    fun afterEnter(old: String, new: String, cursor: Int): Edit? {
        if (new.length != old.length + 1 || cursor <= 0 || cursor > new.length || new[cursor - 1] != '\n') return null
        if (new.removeRange(cursor - 1, cursor) != old) return null
        val lineStart = new.lastIndexOf('\n', cursor - 2) + 1
        val previous = new.substring(lineStart, cursor - 1)
        return when (val c = continuation(previous)) {
            is Continuation.Insert -> Edit(new.substring(0, cursor) + c.prefix + new.substring(cursor), cursor + c.prefix.length)
            Continuation.EndList -> Edit(new.substring(0, lineStart) + new.substring(cursor), lineStart)
            null -> null
        }
    }

    /** Adds [prefix] at the start of the cursor's line, or removes it if it is already there. */
    fun togglePrefix(text: String, cursor: Int, prefix: String): Edit {
        val at = cursor.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', at - 1) + 1
        val line = text.substring(lineStart).substringBefore('\n')
        // Longest marker first, so "- [ ] " is not mistaken for "- ".
        val existing = (listOf("- [ ] ", "- [x] ", "### ", "## ", "# ", "- ") + prefix)
            .distinct()
            .sortedByDescending { it.length }
            .firstOrNull { line.startsWith(it) }
        return when (existing) {
            prefix -> Edit(text.removeRange(lineStart, lineStart + prefix.length), (at - prefix.length).coerceAtLeast(lineStart))
            null -> Edit(text.substring(0, lineStart) + prefix + text.substring(lineStart), at + prefix.length)
            // Replace another list or heading marker instead of stacking them.
            else -> Edit(
                text.substring(0, lineStart) + prefix + text.substring(lineStart + existing.length),
                (at - existing.length + prefix.length).coerceAtLeast(lineStart + prefix.length),
            )
        }
    }

    /** Wraps the selection in [marker] (e.g. "**"); with no selection, inserts a pair and puts the cursor inside. */
    fun wrap(text: String, start: Int, end: Int, marker: String): Edit {
        val a = minOf(start, end).coerceIn(0, text.length)
        val b = maxOf(start, end).coerceIn(0, text.length)
        val wrapped = text.substring(0, a) + marker + text.substring(a, b) + marker + text.substring(b)
        return Edit(wrapped, if (a == b) a + marker.length else b + 2 * marker.length)
    }

    /** Inline styles: **bold**, *italic*, `code`, ~~strike~~, [links](url) and bare URLs. */
    object Inline {
        sealed interface Span {
            val text: String
            data class Plain(override val text: String) : Span
            data class Bold(override val text: String) : Span
            data class Italic(override val text: String) : Span
            data class Code(override val text: String) : Span
            data class Strike(override val text: String) : Span
            data class Link(override val text: String, val url: String) : Span
        }

        private val TOKEN = Regex(
            listOf(
                """\*\*(.+?)\*\*""",                          // 1 bold
                """__(.+?)__""",                              // 2 bold
                """(?<![\w*])\*(?![\s*])(.+?)(?<!\s)\*(?!\*)""", // 3 italic
                """(?<!\w)_(?![\s_])(.+?)(?<!\s)_(?!\w)""",   // 4 italic
                """`([^`]+)`""",                              // 5 code
                """~~(.+?)~~""",                              // 6 strike
                """\[([^\]]+)]\(([^)\s]+)\)""",               // 7, 8 link
                """(https?://[^\s<>()]+[^\s<>().,;:!?'"])""", // 9 bare URL
            ).joinToString("|")
        )

        fun parse(text: String): List<Span> {
            val spans = mutableListOf<Span>()
            var last = 0
            for (m in TOKEN.findAll(text)) {
                if (m.range.first > last) spans += Span.Plain(text.substring(last, m.range.first))
                val g = m.groupValues
                spans += when {
                    g[1].isNotEmpty() -> Span.Bold(g[1])
                    g[2].isNotEmpty() -> Span.Bold(g[2])
                    g[3].isNotEmpty() -> Span.Italic(g[3])
                    g[4].isNotEmpty() -> Span.Italic(g[4])
                    g[5].isNotEmpty() -> Span.Code(g[5])
                    g[6].isNotEmpty() -> Span.Strike(g[6])
                    g[7].isNotEmpty() -> Span.Link(g[7], g[8])
                    else -> Span.Link(g[9], g[9])
                }
                last = m.range.last + 1
            }
            if (last < text.length) spans += Span.Plain(text.substring(last))
            return spans
        }

        fun strip(text: String): String = parse(text).joinToString("") { it.text }
    }
}
