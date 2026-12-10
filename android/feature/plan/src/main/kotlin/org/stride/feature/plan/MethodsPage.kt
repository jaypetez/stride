package org.stride.feature.plan

import androidx.compose.runtime.Immutable

/*
 * The methods page behind every "why this pace?" link (PLAN-066), offline: docs/science/daniels.md is bundled as an
 * asset (see this module's build.gradle.kts) and rendered in-app at the same anchors the web links to
 * (PLAN-042). scripts/science-docs.test.ts checks every `daniels.md#…` reference below against the page's anchors.
 */

/** The bundled asset: docs/science/daniels.md, copied verbatim at build time. */
const val METHODS_ASSET = "daniels.md"

/** Where relative links on the page point: the same file tree on GitHub (code links open in the browser). */
const val METHODS_REPO_BLOB = "https://github.com/jaypetez/stride/blob/main/"

/** The page's own folder in the repo, for resolving its relative links. */
private const val METHODS_PAGE_DIR = "docs/science"

/** Sections of the methods page the plan screen links to; the same anchor ids the web uses (PLAN-042). */
enum class MethodsAnchor(val ref: String) {
    /** "Why this pace?" */
    PACES("daniels.md#paces"),

    /** "Where does my VDOT come from?" */
    VDOT("daniels.md#vdot"),

    /** The per-session caps and load guardrails. */
    CAPS("daniels.md#caps"),

    /** The Daniels season phases I–IV. */
    SEASON("daniels.md#season");

    val id: String get() = ref.substringAfter('#')

    companion object {
        fun of(id: String): MethodsAnchor? = entries.firstOrNull { it.id == id }
    }
}

/** One block of the page. */
@Immutable
sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock

    data class Paragraph(val text: String) : MdBlock

    /** A list item; [depth] 0 at the margin, 1 when indented under another item. */
    data class ListItem(val marker: String, val text: String, val depth: Int) : MdBlock

    /** A table, its header row first. */
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
}

/** The parsed page: its blocks and, per `<a id="…"></a>` anchor, the index of the block it marks. */
@Immutable
data class MethodsDoc(val blocks: List<MdBlock>, val anchors: Map<String, Int>) {
    /** The block an anchor opens at (0, the top, when it is unknown). */
    fun indexOf(anchor: String?): Int = anchor?.let { anchors[it] } ?: 0
}

private val ANCHOR = Regex("""^<a id="([A-Za-z0-9_-]+)"></a>$""")
private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
private val LIST_ITEM = Regex("""^(\s*)([-*]|\d+\.)\s+(.*)$""")
private val TABLE_SEPARATOR = Regex("""^\|?\s*:?-{3,}.*$""")
private val TAG = Regex("""<[^>]+>""")

private fun cells(line: String): List<String> = line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

/**
 * Parses the subset of Markdown the methods page uses: headings, paragraphs, (nested) lists, pipe tables and
 * `<a id>` anchors. Inline markup stays in the text for [inlineSpans].
 */
@Suppress("CyclomaticComplexMethod", "LoopWithTooManyJumpStatements") // one pass over the lines, one branch per block kind
fun parseMethodsPage(markdown: String): MethodsDoc {
    val blocks = mutableListOf<MdBlock>()
    val anchors = mutableMapOf<String, Int>()
    val paragraph = StringBuilder()
    var item: MdBlock.ListItem? = null
    var table: MutableList<List<String>>? = null

    fun flush() {
        if (paragraph.isNotBlank()) blocks += MdBlock.Paragraph(paragraph.toString().trim())
        paragraph.clear()
        item?.let { blocks += it }
        item = null
        table?.let { t -> if (t.isNotEmpty()) blocks += MdBlock.Table(t.first(), t.drop(1)) }
        table = null
    }

    for (raw in markdown.replace("\r\n", "\n").lines()) {
        val line = raw.trimEnd()
        val trimmed = line.trim()
        ANCHOR.matchEntire(trimmed)?.let { m ->
            flush()
            anchors[m.groupValues[1]] = blocks.size
            continue
        }
        if (trimmed.isEmpty()) {
            flush()
            continue
        }
        if (trimmed.startsWith("|")) {
            if (table == null) flush()
            val rows = table ?: mutableListOf<List<String>>().also { table = it }
            if (!TABLE_SEPARATOR.matches(trimmed)) rows += cells(trimmed)
            continue
        }
        HEADING.matchEntire(trimmed)?.let { m ->
            flush()
            blocks += MdBlock.Heading(m.groupValues[1].length, m.groupValues[2].trim())
            continue
        }
        val li = LIST_ITEM.matchEntire(line)
        if (li != null) {
            flush()
            item = MdBlock.ListItem(li.groupValues[2], li.groupValues[3].trim(), if (li.groupValues[1].isEmpty()) 0 else 1)
            continue
        }
        val text = TAG.replace(trimmed, "").trim()
        if (text.isEmpty()) continue
        val open = item
        if (open != null) {
            item = open.copy(text = "${open.text} $text")
        } else {
            if (paragraph.isNotEmpty()) paragraph.append(' ')
            paragraph.append(text)
        }
    }
    flush()
    return MethodsDoc(blocks, anchors)
}

/** A run of inline text: plain, bold, italic, code, or a link to [href] (an in-page `#anchor` or a full URL). */
@Immutable
data class InlineSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val href: String? = null
)

private val INLINE = Regex("""\*\*(.+?)\*\*|\[([^\]]+)]\(([^)\s]+)\)|`([^`]+)`|(?<![\w*])\*(?!\s)(.+?)(?<!\s)\*(?![\w*])""")

/**
 * Splits [text] into [InlineSpan]s. A link keeps its text, with backticks dropped; relative file links resolve to
 * [METHODS_REPO_BLOB] (from [METHODS_PAGE_DIR]); `#anchor` links stay in-page.
 */
fun inlineSpans(text: String): List<InlineSpan> {
    val out = mutableListOf<InlineSpan>()
    var at = 0
    for (m in INLINE.findAll(text)) {
        if (m.range.first > at) out += InlineSpan(text.substring(at, m.range.first))
        val g = m.groupValues
        out += when {
            g[1].isNotEmpty() -> InlineSpan(g[1].replace("`", ""), bold = true)
            g[2].isNotEmpty() -> InlineSpan(g[2].replace("`", ""), code = g[2].startsWith("`"), href = resolveHref(g[3]))
            g[4].isNotEmpty() -> InlineSpan(g[4], code = true)
            else -> InlineSpan(g[5], italic = true)
        }
        at = m.range.last + 1
    }
    if (at < text.length) out += InlineSpan(text.substring(at))
    return out
}

/** `#x` stays in-page; `http(s)` is kept; a relative path resolves against the page's folder on GitHub. */
fun resolveHref(href: String): String {
    if (href.startsWith("#") || href.startsWith("http://") || href.startsWith("https://")) return href
    val path = href.substringBefore('#')
    val fragment = href.substringAfter('#', "").let { if (it.isEmpty()) "" else "#$it" }
    val parts = METHODS_PAGE_DIR.split('/').toMutableList()
    for (p in path.split('/')) {
        when (p) {
            "", "." -> Unit
            ".." -> parts.removeLastOrNull()
            else -> parts += p
        }
    }
    return METHODS_REPO_BLOB + parts.joinToString("/") + fragment
}
