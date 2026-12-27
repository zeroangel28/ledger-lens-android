package io.ledgerlens.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.MultiParagraph
import androidx.compose.ui.text.MultiParagraphIntrinsics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.resolveDefaults
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.text.BreakIterator
import kotlin.math.ceil

/** The smallest size an amount is reduced to. It still grows with the font size chosen in the system. */
private val smallest = 10.sp
private const val TIGHT = 1.2f

/** Pieces that a line break would tear apart. "1,234.5 BTC" has two, so the unit may move to the next line but no digit can. */
private fun pieces(text: String): List<IntRange> {
    val breaks = BreakIterator.getLineInstance().apply { setText(text) }
    return generateSequence(0) { breaks.next() }.takeWhile { it != BreakIterator.DONE }.zipWithNext { from, to -> from until from + text.substring(from, to).trimEnd().length }.filter { !it.isEmpty() }.toList()
}

/** Measures in pixels, because large system fonts do not grow in proportion to their size. */
internal class TextFitter(private val density: Density, private val fonts: FontFamily.Resolver) {
    private fun intrinsics(text: AnnotatedString, style: TextStyle) = MultiParagraphIntrinsics(text, resolveDefaults(style, LayoutDirection.Ltr), emptyList(), density, fonts)
    fun width(text: AnnotatedString, style: TextStyle) = intrinsics(text, style).maxIntrinsicWidth
    /** Most texts fit as a whole, so the pieces are only measured when they matter. */
    private fun needed(text: AnnotatedString, style: TextStyle, room: Float, singleLine: Boolean = false): Float {
        val all = width(text, style)
        return if (singleLine || all <= room) all else pieces(text.text).maxOfOrNull { width(text.subSequence(it.first, it.last + 1), style) } ?: 0f
    }
    private fun limit(style: TextStyle) = with(density) { smallest.toPx() / style.fontSize.toPx() }.coerceAtMost(1f)
    private fun TextStyle.times(factor: Float) = with(density) { copy(fontSize = (fontSize.toPx() * factor).toSp(),
        lineHeight = if (lineHeight.isSp) (lineHeight.value / fontSize.value).em else lineHeight, letterSpacing = if (letterSpacing.isSp) (letterSpacing.value / fontSize.value).em else letterSpacing) }
    /** Without shrinking. */
    fun fitsAsIs(text: AnnotatedString, style: TextStyle, room: Float) = needed(text, style, room) <= room
    fun fits(text: AnnotatedString, style: TextStyle, room: Float) = fitsAsIs(text, style, room) || needed(text, style.times(limit(style)), room) <= room
    /** Room for one full-size line or two of the smallest: a number too long even for that wraps without touching its neighbours. */
    fun frame(style: TextStyle) = with(density) { maxOf(height("餘", style), height("餘\n餘", style.times(limit(style)).copy(lineHeight = TIGHT.em))).toDp() }
    /** Measured with a Chinese character, which is taller than the line height of some styles. */
    private fun height(sample: String, style: TextStyle) = ceil(MultiParagraph(intrinsics(AnnotatedString(sample), style), Constraints()).height)
    /** Returns [style] itself when nothing has to change. */
    fun fit(text: AnnotatedString, style: TextStyle, room: Float, singleLine: Boolean): TextStyle {
        val limit = limit(style); var factor = 1f; var fitted = style
        while (factor > limit) {
            val need = needed(text, fitted, room, singleLine)
            if (need <= room) return fitted
            // Glyph widths are rounded, so the exact ratio can end up a hair too wide.
            factor = (factor * room / need * 0.995f).coerceAtLeast(limit); fitted = style.times(factor)
        }
        return if (singleLine && width(text, fitted) > room) fitted.copy(lineHeight = TIGHT.em) else fitted
    }
}
@Composable internal fun rememberTextFitter(): TextFitter {
    val density = LocalDensity.current; val fonts = LocalFontFamilyResolver.current
    return remember(density, fonts) { TextFitter(density, fonts) }
}

/**
 * Shrinks text instead of breaking a number in the middle, where digits are easily misread.
 * [singleLine] also keeps the unit on the same line if it can, and always takes the same height, so that nothing below it moves.
 */
@Composable internal fun FitText(text: AnnotatedString, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, color: Color = Color.Unspecified, textAlign: TextAlign? = null, singleLine: Boolean = false) {
    val fitter = rememberTextFitter()
    val line = if (singleLine) Modifier.height(remember(style, fitter) { fitter.frame(style) }).wrapContentHeight(Alignment.CenterVertically, unbounded = true) else Modifier
    BoxWithConstraints(modifier.then(line), propagateMinConstraints = true) {
        val room = constraints.maxWidth; val bounded = constraints.hasBoundedWidth
        val fitted = remember(text, style, room, bounded, singleLine, fitter) { if (bounded) fitter.fit(text, style, room.toFloat(), singleLine) else style }
        if (text.isNotEmpty()) Text(text, color = color, textAlign = textAlign, style = fitted)
    }
}
@Composable internal fun FitText(text: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, color: Color = Color.Unspecified, textAlign: TextAlign? = null, singleLine: Boolean = false) =
    FitText(AnnotatedString(text), modifier, style, color, textAlign, singleLine)
