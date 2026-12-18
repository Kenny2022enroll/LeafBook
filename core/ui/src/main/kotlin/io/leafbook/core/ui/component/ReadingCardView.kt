package io.leafbook.core.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.leafbook.core.model.ReadingCard
import io.leafbook.core.model.ReadingCards
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.Radii
import io.leafbook.core.ui.theme.Spacing

/**
 * The reading card: a sheet of paper that says what the reader did with one book.
 *
 * It is set the way a title page is set - the name of the book large, the rest of it quiet - and
 * it is printed in the app's own colours, so that it looks like it came out of the same book as
 * the reading itself.
 */
@Composable
fun LeafReadingCard(
    card: ReadingCard,
    modifier: Modifier = Modifier,
) {
    val colors = Leaf.colors
    val type = Leaf.type
    val shape = RoundedCornerShape(Radii.xl)
    Column(
        modifier
            .shadow(
                elevation = 16.dp,
                shape = shape,
                clip = false,
                ambientColor = colors.shadow,
                spotColor = colors.shadow,
            )
            .clip(shape)
            .background(colors.leaf)
            .border(1.dp, colors.rule, shape)
            .padding(Spacing.xl),
    ) {
        PrinterMark()
        Spacer(Modifier.height(Spacing.m))
        LeafText(
            text = "《" + card.title + "》",
            style = type.display,
            color = colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (card.author.isNotBlank()) {
            LeafText(
                text = card.author,
                style = type.bodySmall,
                color = colors.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(Spacing.l))
        LeafDivider()
        Spacer(Modifier.height(Spacing.l))

        Row(Modifier.fillMaxWidth()) {
            CardStat("用了", ReadingCards.durationLabel(card.readingMillis), Modifier.weight(1f))
            CardStat("划了", card.highlightCount.toString() + " 处", Modifier.weight(1f))
        }
        Spacer(Modifier.height(Spacing.s))
        LeafText(
            text = (if (card.isFinished) "读完于 " else "读到 ") + ReadingCards.dateLabel(card.finishedAt),
            style = type.labelSmall,
            color = colors.inkFaint,
        )

        if (card.quote.isNotBlank()) {
            Spacer(Modifier.height(Spacing.l))
            CardQuote(card.quote)
        }

        Spacer(Modifier.height(Spacing.l))
        LeafDivider()
        Spacer(Modifier.height(Spacing.s))
        LeafText(
            text = "用叶舟读的 · 书不上传 · 不需要账号",
            style = type.labelSmall,
            color = colors.inkFaint,
        )
    }
}

/** One number on the card: a quiet label over a plain value. */
@Composable
private fun CardStat(label: String, value: String, modifier: Modifier = Modifier) {
    val colors = Leaf.colors
    Column(modifier) {
        LeafText(text = label, style = Leaf.type.labelSmall, color = colors.inkFaint)
        Spacer(Modifier.height(2.dp))
        LeafText(
            text = value,
            style = Leaf.type.titleSmall,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The words the reader kept, set as an extract with a rule beside it. */
@Composable
private fun CardQuote(quote: String) {
    val colors = Leaf.colors
    Row(Modifier.fillMaxWidth()) {
        Canvas(Modifier.size(width = 2.dp, height = 44.dp)) {
            drawLine(
                color = colors.river,
                start = Offset(size.width / 2f, 0f),
                end = Offset(size.width / 2f, size.height),
                strokeWidth = size.width,
            )
        }
        Spacer(Modifier.width(Spacing.m))
        LeafText(
            text = quote,
            style = Leaf.type.excerpt,
            color = colors.inkMuted,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The mark at the top of the card: a thin rule with a small diamond in the middle, the way a
 * printed title page carries one.
 */
@Composable
private fun PrinterMark() {
    val colors = Leaf.colors
    Canvas(Modifier.fillMaxWidth().height(12.dp)) {
        val centre = size.width / 2f
        val half = size.width * 0.16f
        val diamond = 4.dp.toPx()
        drawLine(
            color = colors.rule,
            start = Offset(0f, size.height / 2f),
            end = Offset(centre - diamond, size.height / 2f),
            strokeWidth = 1f,
        )
        drawLine(
            color = colors.rule,
            start = Offset(centre + diamond, size.height / 2f),
            end = Offset(size.width, size.height / 2f),
            strokeWidth = 1f,
        )
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(centre, size.height / 2f - diamond)
            lineTo(centre + diamond, size.height / 2f)
            lineTo(centre, size.height / 2f + diamond)
            lineTo(centre - diamond, size.height / 2f)
            close()
        }
        drawPath(path, color = colors.river)
    }
}
