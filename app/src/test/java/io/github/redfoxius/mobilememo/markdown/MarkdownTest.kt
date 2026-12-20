package io.github.redfoxius.mobilememo.markdown

import io.github.redfoxius.mobilememo.markdown.Markdown.Block
import io.github.redfoxius.mobilememo.markdown.Markdown.Continuation
import io.github.redfoxius.mobilememo.markdown.Markdown.Inline.Span
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarkdownTest {

    @Test
    fun parsesBlocks() {
        val text = """
            # Title
            Some *text*
            continues here

            - one
              - nested
            1. first
            - [ ] todo
            - [x] done
            > quote
            > more
            ---
            ```
            code **not bold**
            ```
        """.trimIndent()
        assertEquals(
            listOf(
                Block.Heading(1, "Title"),
                Block.Paragraph("Some *text*\ncontinues here"),
                Block.Bullet(0, "one"),
                Block.Bullet(1, "nested"),
                Block.Numbered(0, "1", "first"),
                Block.Task(0, false, "todo", 7),
                Block.Task(0, true, "done", 8),
                Block.Quote("quote\nmore"),
                Block.Rule,
                Block.Code("code **not bold**"),
            ),
            Markdown.parse(text),
        )
    }

    @Test
    fun togglesOnlyTheGivenTask() {
        val text = "- [ ] a\n- [x] b\nplain"
        assertEquals("- [x] a\n- [x] b\nplain", Markdown.toggleTask(text, 0))
        assertEquals("- [ ] a\n- [ ] b\nplain", Markdown.toggleTask(text, 1))
        assertEquals(text, Markdown.toggleTask(text, 2))
        assertEquals(text, Markdown.toggleTask(text, 99))
    }

    @Test
    fun progressAndPreview() {
        val text = "## Shopping\n- [x] **milk**\n- [ ] bread\n- eggs"
        assertEquals(Markdown.TaskProgress(1, 2), Markdown.taskProgress(text))
        assertNull(Markdown.taskProgress("no tasks"))
        assertEquals("Shopping\n☑ milk\n☐ bread\n• eggs", Markdown.preview(text))
    }

    @Test
    fun inlineSpans() {
        assertEquals(
            listOf(
                Span.Bold("b"), Span.Plain(" "), Span.Italic("i"), Span.Plain(" "), Span.Code("c"),
                Span.Plain(" "), Span.Strike("s"), Span.Plain(" "), Span.Link("site", "https://x.org"),
                Span.Plain(" and "), Span.Link("https://y.org/a", "https://y.org/a"), Span.Plain("."),
            ),
            Markdown.Inline.parse("**b** *i* `c` ~~s~~ [site](https://x.org) and https://y.org/a."),
        )
        // Underscores inside words are not italics.
        assertEquals(listOf(Span.Plain("snake_case_name")), Markdown.Inline.parse("snake_case_name"))
        assertEquals(listOf(Span.Plain("2 * 3 * 4")), Markdown.Inline.parse("2 * 3 * 4"))
    }

    @Test
    fun listContinuation() {
        assertEquals(Continuation.Insert("- [ ] "), Markdown.continuation("- [x] done"))
        assertEquals(Continuation.Insert("  * "), Markdown.continuation("  * item"))
        assertEquals(Continuation.Insert("3. "), Markdown.continuation("2. second"))
        assertEquals(Continuation.EndList, Markdown.continuation("- [ ] "))
        assertEquals(Continuation.EndList, Markdown.continuation("- "))
        assertNull(Markdown.continuation("just text"))
        assertNull(Markdown.continuation("---"))
    }

    @Test
    fun enterContinuesAndEndsLists() {
        assertEquals(Markdown.Edit("- [ ] a\n- [ ] ", 14), Markdown.afterEnter("- [ ] a", "- [ ] a\n", 8))
        assertEquals(Markdown.Edit("1. a\n2. ", 8), Markdown.afterEnter("1. a", "1. a\n", 5))
        // Enter on an empty item ends the list: the empty marker goes away.
        assertEquals(Markdown.Edit("- a\n", 4), Markdown.afterEnter("- a\n- ", "- a\n- \n", 7))
        // Not a list line, or not a single Enter: no change.
        assertNull(Markdown.afterEnter("text", "text\n", 5))
        assertNull(Markdown.afterEnter("- a", "- ab", 4))
    }

    @Test
    fun toolbarEdits() {
        assertEquals(Markdown.Edit("x\n- [ ] item", 10), Markdown.togglePrefix("x\nitem", 4, "- [ ] "))
        assertEquals(Markdown.Edit("item", 2), Markdown.togglePrefix("- [ ] item", 8, "- [ ] "))
        assertEquals(Markdown.Edit("- [ ] item", 8), Markdown.togglePrefix("- item", 4, "- [ ] "))
        assertEquals(Markdown.Edit("a **bc** d", 8), Markdown.wrap("a bc d", 2, 4, "**"))
        assertEquals(Markdown.Edit("****", 2), Markdown.wrap("", 0, 0, "**"))
        // Switching a task line to a bullet replaces the whole task marker.
        assertEquals(Markdown.Edit("- item", 2), Markdown.togglePrefix("- [ ] item", 6, "- "))
    }
}
