package org.stride.feature.plan

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.navigation.LocalNavigator

/** Reads and parses the bundled methods page (an asset of this module). */
fun loadMethodsPage(context: Context): MethodsDoc =
    context.assets.open(METHODS_ASSET).bufferedReader().use { parseMethodsPage(it.readText()) }

/** The methods route: loads the bundled page off the main thread, then opens it at [anchor]. */
@Composable
fun MethodsFlow(anchor: String?, modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val doc by produceState<MethodsDoc?>(null) { value = withContext(Dispatchers.IO) { loadMethodsPage(context) } }
    MethodsScreen(doc = doc, anchor = anchor, onBack = { navigator.goBack() }, modifier = modifier)
}

/** The tag of the methods page list, for tests. */
const val METHODS_LIST_TAG = "methods_page"

/** The methods page, offline (PLAN-066), scrolled to [anchor]. In-page links scroll; code links open on GitHub. */
@Composable
fun MethodsScreen(doc: MethodsDoc?, anchor: String?, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier,
        topBar = { StrideTopAppBar(title = stringResource(R.string.plan_methods_title), onBack = onBack) }
    ) { padding ->
        if (doc == null) {
            LoadingState(modifier = Modifier.padding(padding))
            return@Scaffold
        }
        val state = rememberLazyListState(initialFirstVisibleItemIndex = doc.indexOf(anchor))
        val scope = rememberCoroutineScope()
        LazyColumn(
            state = state,
            modifier = Modifier.padding(padding).fillMaxSize().testTag(METHODS_LIST_TAG),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(doc.blocks) { block -> MdBlockView(block, doc, state, scope) }
        }
    }
}

@Composable
private fun MdBlockView(block: MdBlock, doc: MethodsDoc, state: LazyListState, scope: CoroutineScope) {
    val text = @Composable { s: String, style: TextStyle -> Text(rich(s, doc, state, scope), style = style) }
    when (block) {
        is MdBlock.Heading -> Text(
            text = block.text,
            style = when (block.level) {
                1 -> MaterialTheme.typography.headlineSmall
                2 -> MaterialTheme.typography.titleLarge
                else -> MaterialTheme.typography.titleMedium
            },
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 8.dp).semantics { heading() }
        )

        is MdBlock.Paragraph -> text(block.text, MaterialTheme.typography.bodyMedium)

        is MdBlock.ListItem -> Row(
            modifier = Modifier.padding(start = (block.depth * 16).dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = if (block.marker == "-" || block.marker == "*") "•" else block.marker,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.width(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) { text(block.text, MaterialTheme.typography.bodyMedium) }
        }

        is MdBlock.Table -> TableView(block, text)
    }
}

/** A table as one card per row ("Header: value" lines): readable on a phone and in TalkBack. */
@Composable
private fun TableView(table: MdBlock.Table, text: @Composable (String, TextStyle) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        table.rows.forEach { row ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                row.forEachIndexed { i, cell ->
                    if (cell.isBlank()) return@forEachIndexed
                    val header = table.header.getOrNull(i).orEmpty()
                    text(if (header.isBlank()) cell else "**$header:** $cell", MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** Inline Markdown as styled text with live links: `#anchor` scrolls the page, anything else opens a browser. */
@Composable
private fun rich(source: String, doc: MethodsDoc, state: LazyListState, scope: CoroutineScope): AnnotatedString {
    val linkStyles = TextLinkStyles(
        style = SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline)
    )
    val codeStyle = SpanStyle(fontFamily = FontFamily.Monospace)
    return buildAnnotatedString {
        for (span in inlineSpans(source)) {
            val style = SpanStyle(
                fontWeight = if (span.bold) FontWeight.Bold else null,
                fontStyle = if (span.italic) FontStyle.Italic else null,
                fontFamily = if (span.code) codeStyle.fontFamily else null
            )
            val href = span.href
            when {
                href == null -> withStyle(style) { append(span.text) }

                href.startsWith("#") -> {
                    val target = doc.anchors[href.removePrefix("#")]
                    if (target == null) {
                        withStyle(style) { append(span.text) }
                    } else {
                        val link = LinkAnnotation.Clickable(href, linkStyles) { scope.launch { state.animateScrollToItem(target) } }
                        withLink(link) { withStyle(style) { append(span.text) } }
                    }
                }

                else -> withLink(LinkAnnotation.Url(href, linkStyles)) { withStyle(style) { append(span.text) } }
            }
        }
    }
}
