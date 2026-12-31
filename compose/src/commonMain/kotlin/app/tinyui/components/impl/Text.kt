package app.tinyui.components.impl

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import app.tinyui.components.LocalTinyUIDefaults
import app.tinyui.components.NodeScope
import app.tinyui.components.Theme

@Composable
internal fun TextComponent(scope: NodeScope) {
    val minFontSize = scope.get<TextUnit>("minFontSize")?.takeIf { it.value > 0f }
    // text that shrinks to fit is one line unless the page says otherwise: with no limit it would wrap and always fit.
    // Told by what the page wrote, not by whether there is room to shrink: that depends on the size the host gives the style
    val lines = if (minFontSize != null && scope.node.props["maxLines"] == null) 1.0 else scope.get<Double>("maxLines")
    val maxLines = lines?.toInt()?.takeIf { it > 0 } ?: Int.MAX_VALUE
    val raw = scope.get<String>("text") ?: ""
    // the host's link look, else M3's: the primary colour, the text's own weight
    val links = LocalTinyUIDefaults.current.textLinks ?: TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary))
    // whether the text is read for marks is the page's one declaration, never a side effect of which events it bound
    val markup = scope.get<Boolean>("markup") == true
    val text = remember(raw, links, markup) {
        shownText(raw, markup, links) { id -> if (scope.has("onLinkClick")) scope.dispatch("onLinkClick", payload("id", id)) }
    }
    val base = scope.get<String>("style")?.let { Theme.textStyle(MaterialTheme.typography, it) } ?: LocalTextStyle.current
    val style = if (scope.get<Boolean>("tabularNums") == true) withTabularNums(base) else base
    val color = scope.color("color") ?: Color.Unspecified
    val fontSize = scope["fontSize"] ?: TextUnit.Unspecified
    val autoSize = minFontSize?.let { shrinkToFit(it, if (fontSize.isSpecified) fontSize else style.fontSize) }
    val fontWeight = when (scope.get<String>("fontWeight")) { "normal" -> FontWeight.Normal; "medium" -> FontWeight.Medium; "semibold" -> FontWeight.SemiBold; "bold" -> FontWeight.Bold; else -> null }
    val align = scope.get<String>("align")
    val textAlign = when (align) { "center" -> TextAlign.Center; "end" -> TextAlign.End; else -> TextAlign.Start }
    val content = @Composable { shown: AnnotatedString, modifier: Modifier ->
        Text(
            text = shown,
            style = style,
            color = color,
            fontSize = fontSize,
            autoSize = autoSize,
            fontWeight = fontWeight,
            maxLines = maxLines,
            overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
            textAlign = textAlign,
            modifier = modifier,
        )
    }
    when (val transition = scope.get<String>("contentTransition")) {
        null -> content(text, scope.modifier())
        else -> {
            val alignment = when (align) { "center" -> Alignment.TopCenter; "end" -> Alignment.TopEnd; else -> Alignment.TopStart }
            RollingText(text, up = transition == "rollUp", alignment, scope.modifier(), content)
        }
    }
}

/**
 * [text] replacing the one before it by sliding, Compose's own counter example for `AnimatedContent` (docs/animation.md §4.1).
 * The first text composed here does not slide. Clipped to the node: `SizeTransform` clips by default.
 */
@Composable
private fun RollingText(
    text: AnnotatedString,
    up: Boolean,
    alignment: Alignment,
    modifier: Modifier,
    content: @Composable (AnnotatedString, Modifier) -> Unit,
) {
    // read through a state: AnimatedContent keeps the spec of a text that comes back halfway, and with it the direction it captured
    val rollUp by rememberUpdatedState(up)
    val motion = MaterialTheme.motionScheme
    val slide = motion.slowSpatialSpec<IntOffset>()
    val fade = motion.slowEffectsSpec<Float>()
    val resize = motion.slowSpatialSpec<IntSize>()
    AnimatedContent(
        targetState = text,
        modifier = modifier,
        transitionSpec = {
            val enter = slideInVertically(slide) { if (rollUp) it else -it } + fadeIn(fade)
            val exit = slideOutVertically(slide) { if (rollUp) -it else it } + fadeOut(fade)
            enter togetherWith exit using SizeTransform { _, _ -> resize }
        },
        contentAlignment = alignment,
        label = "text",
        // the characters only: a link's new colour (the theme changed) is the same text, shown at once
        contentKey = { it.text },
    ) { shown ->
        // the one on its way out is no longer content: a screen reader gets the new text only
        content(shown, if (shown.text == text.text) Modifier else Modifier.clearAndSetSemantics {})
    }
}

/**
 * Compose's own search for the largest size that fits, from [min] to the size the text has anyway ([size]): it shrinks
 * and never grows. Null when [size] is not above [min], where there is nothing to look for. The line height stays the
 * style's, so a line keeps its height as its text shrinks (docs/components.md §3).
 */
internal fun shrinkToFit(min: TextUnit, size: TextUnit): TextAutoSize? {
    // a style without a size is drawn at 14sp, Compose's own default
    val max = if (size.isSpecified) size else 14.sp
    return if (max.isSp && min < max) TextAutoSize.StepBased(minFontSize = min, maxFontSize = max) else null
}

/** [style] with digits of equal width, on top of the font features the host already set. */
internal fun withTabularNums(style: TextStyle): TextStyle =
    style.copy(fontFeatureSettings = listOfNotNull(style.fontFeatureSettings, "tnum").joinToString())

/**
 * What a `Text` shows for [text]: every character as given, or, with [markup], its marks read ([markedText]). Off is the
 * default because most text is data, not copy — a masked address is full of `*`, and none of it is a mark
 * (docs/components.md §3).
 */
internal fun shownText(text: String, markup: Boolean, linkStyles: TextLinkStyles, onLink: (String) -> Unit): AnnotatedString =
    if (markup) markedText(text, linkStyles, onLink) else AnnotatedString(text)

// a bold mark is exactly two stars: a longer run is content (a masked number), and must not pair up with itself
private val MARK = Regex("""(?<!\*)\*\*(?!\*)(.+?)(?<!\*)\*\*(?!\*)|\[([^\]]+)]\(([^)\s]+)\)""")

/**
 * The `**bold**` and `[label](id)` spans of [text] — the Markdown subset SwiftUI's `Text` reads, flat, no nesting; stray
 * marks stay literal, and so does any run of stars that is not exactly two. Bold is a weight on the span. A link takes [linkStyles] and reports its id through [onLink]
 * (docs/components.md §3).
 */
internal fun markedText(text: String, linkStyles: TextLinkStyles, onLink: (String) -> Unit): AnnotatedString = buildAnnotatedString {
    var at = 0
    for (m in MARK.findAll(text)) {
        val bold = m.groups[1]?.value
        append(text.substring(at, m.range.first))
        if (bold != null) {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold) }
        } else {
            val id = m.groupValues[3]
            pushLink(LinkAnnotation.Clickable(tag = id, styles = linkStyles) { onLink(id) })
            append(m.groupValues[2])
            pop()
        }
        at = m.range.last + 1
    }
    append(text.substring(at))
}
