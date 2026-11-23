package com.villamediana.novelo.ui.entry

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.drawWithContent
import com.villamediana.novelo.social.Live
import com.villamediana.novelo.ui.friends.friendColor
import com.villamediana.novelo.ui.theme.onAccentFor

/**
 * A field of a shared page (1.84): what she types goes into the shared thing letter by letter, and the
 * others' cursors are drawn in it — a line in their color where they are (their selection washed in
 * it) and, over it, their name in a small tag.
 */
@Composable
internal fun LiveField(
    live: Live,
    field: String,
    textStyle: TextStyle,
    cursor: Brush,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val measurer = rememberTextMeasurer()
    // Their colors, read here (the drawing below has no composition).
    val others = live.people.filter { it.field == field }
    val colors = others.associate { it.tag to friendColor(it.hue) }
    val label = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    BasicTextField(
        value = live.value(field),
        onValueChange = { if (!readOnly) live.local(field, it) },
        readOnly = readOnly,
        textStyle = textStyle,
        cursorBrush = cursor,
        onTextLayout = { layout = it },
        modifier = modifier
            .onFocusChanged { if (it.isFocused) live.focused(field) else if (live.focus == field) live.focused(null) }
            .drawWithContent {
                drawContent()
                val l = layout ?: return@drawWithContent
                @Suppress("UNUSED_VARIABLE") val v = live.version
                val n = l.layoutInput.text.length
                for (s in others) {
                    val range = live.cursorOf(s, field) ?: continue
                    val color = colors[s.tag] ?: continue
                    val start = range.first.coerceIn(0, n)
                    val end = range.last.coerceIn(0, n)
                    if (end > start) drawPath(l.getPathForRange(start, end), color.copy(alpha = 0.22f))
                    val r = l.getCursorRect(end)
                    val w = 2.dp.toPx()
                    drawRect(color, topLeft = Offset(r.left - w / 2, r.top), size = Size(w, r.height))
                    // Their name over the line, on their color — only while they type (then just the line: no letter covered).
                    if (!s.typing) continue
                    val name = measurer.measure(s.name.take(18), label.copy(color = onAccentFor(color)))
                    val pad = 3.dp.toPx()
                    val top = (r.top - name.size.height - pad).coerceAtLeast(-name.size.height.toFloat())
                    drawRoundRect(color, topLeft = Offset(r.left - w / 2, top), size = Size(name.size.width + pad * 2, name.size.height.toFloat()), cornerRadius = CornerRadius(pad * 1.5f))
                    drawText(name, topLeft = Offset(r.left - w / 2 + pad, top))
                }
            },
    )
}
