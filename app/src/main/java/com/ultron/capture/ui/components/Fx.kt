package com.ultron.capture.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ultron.capture.ui.theme.LocalReducedMotion
import com.ultron.capture.ui.theme.UltronColors

/** Duration helper: animations collapse to nothing when the user (or system) asks for reduced motion. */
@Composable
fun motionMs(ms: Int): Int = if (LocalReducedMotion.current) 0 else ms

/** A shimmering placeholder block shown while data loads. Static when motion is reduced. */
@Composable
fun SkeletonBlock(modifier: Modifier = Modifier, height: Dp = 16.dp) {
    val reduced = LocalReducedMotion.current
    val x = if (reduced) 0.5f else {
        val t = rememberInfiniteTransition(label = "shimmer")
        val v by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "x")
        v
    }
    val base = UltronColors.SurfaceHigh
    val hi = UltronColors.SurfaceHighest
    Box(
        modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(8.dp))
            .background(Brush.horizontalGradient(listOf(base, hi, base), startX = -300f + 900f * x, endX = 300f + 900f * x)),
    )
}

@Composable
fun SkeletonCard(modifier: Modifier = Modifier) {
    GlassCard(modifier.fillMaxWidth().semantics { contentDescription = "Loading" }) {
        SkeletonBlock(Modifier.width(180.dp), 18.dp)
        Box(Modifier.height(10.dp))
        SkeletonBlock(height = 12.dp)
        Box(Modifier.height(6.dp))
        SkeletonBlock(Modifier.width(240.dp), 12.dp)
    }
}

/** Counts up to [value] when it first appears or changes. */
@Composable
fun AnimatedCount(value: Int, style: TextStyle, color: Color = UltronColors.Text, suffix: String = "") {
    val progress by animateFloatAsState(value.toFloat(), tween(motionMs(900)), label = "count")
    Text("${progress.toInt().coerceAtMost(maxOf(value, 0))}$suffix", style = style, color = color, maxLines = 1)
}

/** Slow, subtle drifting glow behind every screen. Drawn once (no movement) when motion is reduced. */
@Composable
fun AuraBackground(modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val p = if (reduced) 0.3f else {
        val t = rememberInfiniteTransition(label = "aura")
        val v by t.animateFloat(0f, 1f, infiniteRepeatable(tween(22000, easing = LinearEasing), RepeatMode.Reverse), label = "p")
        v
    }
    val q = if (reduced) 0.5f else {
        val t = rememberInfiniteTransition(label = "aura2")
        val v by t.animateFloat(0f, 1f, infiniteRepeatable(tween(31000, easing = LinearEasing), RepeatMode.Reverse), label = "q")
        v
    }
    Canvas(modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        drawRect(UltronColors.Black)
        fun blob(color: Color, cx: Float, cy: Float, r: Float) = drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), Offset(cx, cy), r), r, Offset(cx, cy))
        val strong = if (UltronColors.light) 0.10f else 0.20f
        blob(UltronColors.Red.copy(alpha = strong), w * (0.1f + 0.6f * p), h * (0.06f + 0.10f * q), w * 0.85f)
        blob(UltronColors.Silver.copy(alpha = if (UltronColors.light) 0.08f else 0.08f), w * (0.95f - 0.6f * p), h * (0.5f + 0.15f * q), w * 0.75f)
        blob(UltronColors.RedDeep.copy(alpha = if (UltronColors.light) 0.10f else 0.30f), w * (0.2f + 0.4f * q), h * (0.95f - 0.12f * p), w * 0.9f)
    }
}

/** A one-shot burst of sparks and a ring, played when [key] changes (e.g. when an entry is organised). */
@Composable
fun ParticleBurst(key: Any?, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val t = remember(key) { androidx.compose.animation.core.Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(key) { if (!reduced) t.animateTo(1f, tween(1000, easing = androidx.compose.animation.core.FastOutSlowInEasing)) }
    Canvas(modifier) {
        val v = t.value
        if (v >= 1f) return@Canvas
        val c = Offset(size.width / 2, size.height / 2)
        drawCircle(UltronColors.RedBright.copy(alpha = (1f - v) * 0.8f), size.minDimension * 0.15f + size.maxDimension * 0.5f * v, c, style = Stroke(3f))
        for (i in 0 until 24) {
            val ang = i * (2 * Math.PI / 24) + (i % 3) * 0.15
            val dist = size.minDimension * 0.1f + size.maxDimension * 0.55f * v * (0.55f + 0.45f * ((i * 7) % 5) / 4f)
            val pt = Offset(c.x + (kotlin.math.cos(ang) * dist).toFloat(), c.y + (kotlin.math.sin(ang) * dist).toFloat())
            drawCircle((if (i % 2 == 0) UltronColors.RedBright else UltronColors.Silver).copy(alpha = (1f - v)), (3f + (i % 3) * 2f) * (1f - 0.5f * v), pt)
        }
    }
}

/** Area/line chart over [values]; draws itself in from the left. */
@Composable
fun LineChart(values: List<Int>, modifier: Modifier = Modifier, color: Color = UltronColors.RedBright, description: String = "Growth chart") {
    var play by remember(values) { mutableStateOf(false) }
    LaunchedEffect(values) { play = true }
    val progress by animateFloatAsState(if (play) 1f else 0f, tween(motionMs(1100)), label = "lineprogress")
    val muted = UltronColors.Steel
    Canvas(modifier.height(120.dp).fillMaxWidth().semantics { contentDescription = description }) {
        if (values.size < 2) return@Canvas
        val max = (values.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
        val stepX = size.width / (values.size - 1)
        fun pt(i: Int) = Offset(i * stepX, size.height - 6f - (values[i] / max) * (size.height - 16f))
        for (g in 0..2) drawLine(muted.copy(alpha = 0.25f), Offset(0f, size.height * g / 2f), Offset(size.width, size.height * g / 2f), 1f)
        val line = Path(); val area = Path()
        val last = ((values.size - 1) * progress).toInt().coerceIn(1, values.size - 1)
        line.moveTo(pt(0).x, pt(0).y); area.moveTo(0f, size.height); area.lineTo(pt(0).x, pt(0).y)
        for (i in 1..last) { val a = pt(i - 1); val b = pt(i); val mx = (a.x + b.x) / 2; line.cubicTo(mx, a.y, mx, b.y, b.x, b.y); area.cubicTo(mx, a.y, mx, b.y, b.x, b.y) }
        area.lineTo(pt(last).x, size.height); area.close()
        drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent)))
        drawPath(line, color, style = Stroke(width = 4f, cap = StrokeCap.Round))
        drawCircle(color, 7f, pt(last))
    }
}

/** Ring chart of category counts using the category colours. */
@Composable
fun DonutChart(slices: List<Pair<String, Int>>, modifier: Modifier = Modifier, size: Dp = 140.dp, centerLabel: String = "") {
    val total = slices.sumOf { it.second }.coerceAtLeast(1)
    val sweepAnim by animateFloatAsState(1f, tween(motionMs(900)), label = "donut")
    Box(modifier.size(size).semantics { contentDescription = "Distribution by category: " + slices.joinToString { "${it.first} ${it.second}" } }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val stroke = this.size.minDimension * 0.16f
            val inset = stroke / 2
            var angle = -90f
            slices.forEach { (name, n) ->
                val sweep = 360f * n / total * sweepAnim
                drawArc(UltronColors.forCategory(name), angle, (sweep - 2f).coerceAtLeast(0.5f), false, Offset(inset, inset), Size(this.size.width - stroke, this.size.height - stroke), style = Stroke(stroke))
                angle += sweep
            }
        }
        if (centerLabel.isNotEmpty()) Text(centerLabel, style = MaterialTheme.typography.titleLarge, color = UltronColors.Text)
    }
}

/** Horizontal bars with animated width. */
@Composable
fun BarRows(rows: List<Pair<String, Int>>, modifier: Modifier = Modifier, colorFor: (String) -> Color = { UltronColors.forCategory(it) }, onClick: ((String) -> Unit)? = null) {
    val max = (rows.maxOfOrNull { it.second } ?: 1).coerceAtLeast(1)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { (name, n) ->
            val frac by animateFloatAsState(n.toFloat() / max, tween(motionMs(700)), label = "bar")
            Row(
                Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickableNoRipple { onClick(name) } else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(name, style = MaterialTheme.typography.bodySmall, color = UltronColors.Silver, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(112.dp))
                Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(UltronColors.SurfaceHighest)) {
                    Box(Modifier.fillMaxWidth(frac.coerceIn(0.02f, 1f)).height(10.dp).clip(RoundedCornerShape(5.dp)).background(colorFor(name)))
                }
                Text("$n", style = MaterialTheme.typography.labelMedium, color = UltronColors.TextMuted, modifier = Modifier.width(36.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
        }
    }
}

private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = this.clickable(onClick = onClick)
