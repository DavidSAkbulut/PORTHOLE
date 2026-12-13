package com.davidsakbulut.porthole.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.core.os.ConfigurationCompat
import java.util.Locale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.davidsakbulut.porthole.ui.theme.*

/** Rounded navy panel with a hairline border — the basic PORTHOLE surface. */
@Composable
fun PCard(
    modifier: Modifier = Modifier,
    radius: Dp = 16.dp,
    color: Color = Navy800,
    borderColor: Color = Navy600,
    padding: Dp = 14.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    val base = modifier
        .clip(shape)
        .background(color, shape)
        .border(1.dp, borderColor, shape)
    val clickable = if (onClick != null) base.clickable(onClick = onClick) else base
    Column(clickable.padding(padding), content = content)
}

/** Small monospaced badge, e.g. "1080p60", "LIVE", "CI OK". */
@Composable
fun Badge(
    text: String,
    fg: Color = Teal500,
    bg: Color = Navy900,
    border: Color? = null,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(6.dp)
    val withBorder = if (border != null) modifier.border(1.dp, border, shape) else modifier
    Text(
        text,
        color = fg,
        fontSize = 10.sp,
        fontFamily = Mono,
        maxLines = 1,
        modifier = withBorder.background(bg, shape).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    // Upper-case by the shown language, so Turkish "i" becomes "İ".
    val locale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.ROOT
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text.uppercase(locale),
            color = Slate400,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) Text(trailing, color = Slate500, fontSize = 10.sp, fontFamily = Mono)
    }
}

@Composable
fun ScreenTitle(title: String, subtitle: String, trailing: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Slate400, fontSize = 11.sp)
        }
        trailing?.invoke()
    }
}

@Composable
fun MonoText(
    text: String,
    color: Color = Color.White,
    size: TextUnit = 12.sp,
    weight: FontWeight = FontWeight.Normal,
    modifier: Modifier = Modifier,
) {
    Text(text, color = color, fontSize = size, fontFamily = Mono, fontWeight = weight, maxLines = 1, modifier = modifier)
}

/** Thin rounded progress bar; [fraction] in 0..1. */
@Composable
fun BarMeter(
    fraction: Float,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
    brush: Brush = Brush.horizontalGradient(listOf(Teal500, Teal500)),
) {
    val animated by animateFloatAsState(fraction.coerceIn(0f, 1f), label = "bar")
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
            .background(Navy900),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(animated)
                .clip(CircleShape)
                .background(brush),
        )
    }
}

/** Mini line chart of the most recent values (0..100 scale). */
@Composable
fun Sparkline(values: List<Float>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(28.dp)) {
        if (values.size < 2) {
            drawLine(color.copy(alpha = 0.3f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2f)
            return@Canvas
        }
        val stepX = size.width / (values.size - 1)
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = i * stepX
            val y = size.height - (v.coerceIn(0f, 100f) / 100f) * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Pill-shaped on/off switch styled like the mockup. */
@Composable
fun PillSwitch(checked: Boolean, onToggle: () -> Unit) {
    Box(
        Modifier
            .size(width = 44.dp, height = 24.dp)
            .clip(CircleShape)
            .background(if (checked) Teal500 else Navy600)
            .clickable(onClick = onToggle)
            .padding(2.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(20.dp).clip(CircleShape).background(Navy900))
    }
}

/** Two-or-more option segmented control (Extend/Mirror, Developer/Automation). */
@Composable
fun Segmented(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    fill: Boolean = false,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .clip(shape)
            .background(Navy800)
            .border(1.dp, Navy600, shape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { i, label ->
            val active = i == selected
            val itemMod = if (fill) Modifier.weight(1f) else Modifier
            Box(
                itemMod
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (active) Teal500 else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (active) Navy900 else Slate400,
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Small stat tile used in 3-column grids. */
@Composable
fun StatTile(label: String, value: String, valueColor: Color = Color.White, sub: String? = null, modifier: Modifier = Modifier) {
    PCard(modifier, radius = 12.dp, color = Navy900, borderColor = Navy900, padding = 8.dp) {
        Text(label, color = Slate400, fontSize = 10.sp, maxLines = 1)
        MonoText(value, valueColor, 12.sp, FontWeight.Bold, Modifier.padding(top = 2.dp))
        if (sub != null) MonoText(sub, Slate400, 10.sp)
    }
}
