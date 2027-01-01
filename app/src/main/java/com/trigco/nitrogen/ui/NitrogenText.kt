package com.trigco.nitrogen.ui

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import com.trigco.nitrogen.ui.theme.BalooDa2FontFamily

/**
 * Bangla auto-font (Md): ANY Bangla text anywhere in the app
 * renders in the bundled Baloo Da 2, automatically — callers
 * never pick a font for Bangla by hand. [NitrogenText] is the
 * drop-in replacement for Material3 `Text` across the ui
 * package: Bengali-block runs (U+0980–09FF plus ZWJ/ZWNJ
 * joiners) get a Baloo Da 2 span, every other character keeps
 * the ambient font/style exactly as before. Text with no
 * Bangla is forwarded untouched, so Latin UI is unchanged.
 */

internal fun Char.isBanglaRunChar(): Boolean =
    this in '\u0980'..'\u09FF' || this == '\u200C' || this == '\u200D'

internal fun String.containsBangla(): Boolean =
    any { it in '\u0980'..'\u09FF' }

/**
 * Bangla runs (Bengali block U+0980–09FF plus ZWJ/ZWNJ joiners)
 * in Baloo Da 2; every other character keeps the ambient font.
 */
internal fun banglaAnnotated(text: String): AnnotatedString =
    buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            val bangla = text[i].isBanglaRunChar()
            var j = i + 1
            while (j < text.length) {
                if (text[j].isBanglaRunChar() != bangla) break
                j++
            }
            if (bangla) {
                withStyle(SpanStyle(fontFamily = BalooDa2FontFamily)) {
                    append(text.substring(i, j))
                }
            } else {
                append(text.substring(i, j))
            }
            i = j
        }
    }

/**
 * Same Bangla spanning for an already-annotated string: the
 * original spans/annotations are preserved (append copies
 * them) and a Baloo Da 2 span is layered over each Bangla run,
 * so links/colours/weights survive and only the font of the
 * Bangla runs changes. Already-spanned input (e.g. from
 * [banglaAnnotated]) is idempotent.
 */
internal fun banglaRespan(text: AnnotatedString): AnnotatedString {
    if (!text.text.containsBangla()) return text
    return buildAnnotatedString {
        append(text)
        var i = 0
        while (i < text.length) {
            if (!text.text[i].isBanglaRunChar()) {
                i++
                continue
            }
            var j = i + 1
            while (j < text.length &&
                text.text[j].isBanglaRunChar()
            ) {
                j++
            }
            addStyle(
                SpanStyle(fontFamily = BalooDa2FontFamily),
                i,
                j,
            )
            i = j
        }
    }
}

/**
 * For text fields: typed/pasted Bangla renders in Baloo Da 2
 * while editing. Identity offset mapping — the underlying
 * value is never altered, only the display spans change.
 */
internal object BanglaVisualTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText =
        TransformedText(banglaRespan(text), OffsetMapping.Identity)
}

@Composable
fun NitrogenText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current,
) {
    val annotated = remember(text) {
        if (text.containsBangla()) banglaAnnotated(text) else null
    }
    if (annotated == null) {
        Text(
            text = text,
            modifier = modifier,
            color = color,
            fontSize = fontSize,
            fontStyle = fontStyle,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
            letterSpacing = letterSpacing,
            textDecoration = textDecoration,
            textAlign = textAlign,
            lineHeight = lineHeight,
            overflow = overflow,
            softWrap = softWrap,
            maxLines = maxLines,
            minLines = minLines,
            onTextLayout = onTextLayout,
            style = style,
        )
    } else {
        Text(
            text = annotated,
            modifier = modifier,
            color = color,
            fontSize = fontSize,
            fontStyle = fontStyle,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
            letterSpacing = letterSpacing,
            textDecoration = textDecoration,
            textAlign = textAlign,
            lineHeight = lineHeight,
            overflow = overflow,
            softWrap = softWrap,
            maxLines = maxLines,
            minLines = minLines,
            onTextLayout = onTextLayout,
            style = style,
        )
    }
}

@Composable
fun NitrogenText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    inlineContent: Map<String, InlineTextContent> = mapOf(),
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current,
) {
    val annotated = remember(text) { banglaRespan(text) }
    Text(
        text = annotated,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        inlineContent = inlineContent,
        onTextLayout = onTextLayout,
        style = style,
    )
}
