package io.github.colonelpanic8.freefall.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun FreefallMark(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
) {
    androidx.compose.foundation.Image(
        painter =
            androidx.compose.ui.res
                .painterResource(io.github.colonelpanic8.freefall.R.drawable.app_mark),
        contentDescription = null,
        modifier = modifier.size(size),
    )
}

@Composable
fun FreefallWordmark(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FreefallMark(size = 26.dp)
        Text(
            text =
                androidx.compose.ui.res
                    .stringResource(io.github.colonelpanic8.freefall.R.string.app_name),
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

enum class LeadGlyphKind {
    RING,
    FILLED,
    SPINNER,
    SQUARE,
}

/** Lead status glyphs carried from Freefall's desktop control bar. */
@Composable
fun LeadGlyph(
    kind: LeadGlyphKind,
    color: Color,
    modifier: Modifier = Modifier,
) {
    when (kind) {
        LeadGlyphKind.SPINNER -> {
            CircularProgressIndicator(
                modifier = modifier.size(12.dp),
                strokeWidth = 2.dp,
                color = color,
            )
        }

        LeadGlyphKind.RING -> {
            Canvas(modifier.size(10.dp)) {
                drawCircle(
                    color = color,
                    radius = size.minDimension / 2f - 1.dp.toPx(),
                    style = Stroke(width = 1.6.dp.toPx()),
                )
            }
        }

        LeadGlyphKind.FILLED -> {
            Canvas(modifier.size(10.dp)) {
                drawCircle(color = color, radius = size.minDimension / 2.2f)
            }
        }

        LeadGlyphKind.SQUARE -> {
            Canvas(modifier.size(10.dp)) {
                val side = size.minDimension * 0.85f
                val inset = (size.minDimension - side) / 2f
                drawRoundRect(
                    color = color,
                    topLeft = Offset(inset, inset),
                    size = Size(side, side),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                )
            }
        }
    }
}

internal val DictateIcon: ImageVector =
    ImageVector
        .Builder("Dictate", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes(
                "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3z" +
                    "M17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11L5,11c0,3.41 2.72,6.23 6,6.72L11,21h2v-3.28c3.28,-0.48 6,-3.3 6,-6.72h-1.7z",
            ),
            fill = SolidColor(Color.Black),
        ).build()

internal val SendIcon: ImageVector =
    ImageVector
        .Builder("Send", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes("M2.01,21L23,12 2.01,3 2,10l15,2 -15,2z"),
            fill = SolidColor(Color.Black),
        ).build()
