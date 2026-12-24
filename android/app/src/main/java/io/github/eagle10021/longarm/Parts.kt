@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.eagle10021.longarm

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val OUTER = 26.dp
private val INNER = 8.dp

/** True inside an opened row: a section there shows its content without a card and title of its own. */
val LocalInRow = compositionLocalOf { false }

@Composable
fun Symbol(@DrawableRes icon: Int, tint: Color, modifier: Modifier = Modifier, description: String? = null) {
    Icon(painterResource(icon), description, modifier.size(24.dp), tint)
}

/** Things that belong together: close to each other, with only the outer corners fully round. */
@Composable
fun Group(items: List<@Composable (Shape) -> Unit>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEachIndexed { i, item ->
            val top = if (i == 0) OUTER else INNER
            val bottom = if (i == items.lastIndex) OUTER else INNER
            item(RoundedCornerShape(top, top, bottom, bottom))
        }
    }
}

/** One line with a value. Tapping it opens what belongs to it underneath. */
@Composable
fun FoldRow(
    @DrawableRes icon: Int,
    title: String,
    value: String,
    shape: Shape,
    warning: Boolean = false,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val turn by animateFloatAsState(if (open) 180f else 0f, spring(0.7f, Spring.StiffnessMediumLow), label = "arrow")
    Column(Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainer)) {
        val tap = if (content == null) Modifier else {
            Modifier.clickable(role = Role.Button) { open = !open }
                .semantics { stateDescription = if (open) "Open" else "Closed" }
        }
        Row(
            tap.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Symbol(icon, if (warning) colors.error else colors.primary)
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            if (value.isNotEmpty()) {
                Text(value, color = if (warning) colors.error else colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (content != null) Symbol(R.drawable.ic_expand_more, colors.onSurfaceVariant, Modifier.rotate(turn))
        }
        if (content != null) {
            AnimatedVisibility(open) {
                CompositionLocalProvider(LocalInRow provides true) {
                    Column(
                        Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = content,
                    )
                }
            }
        }
    }
}

/**
 * A slider as large as a row. It moves by as much as the finger does, so touching it while scrolling changes nothing.
 * The icon at its start can be a button.
 */
@Composable
fun BigSlider(
    @DrawableRes icon: Int,
    label: String,
    percent: Int,
    shape: Shape,
    value: String = "$percent%",
    iconAction: String? = null,
    onIcon: (() -> Unit)? = null,
    onChange: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var width by remember { mutableFloatStateOf(1f) }
    var held by remember { mutableStateOf<Float?>(null) }
    val current by rememberUpdatedState(percent)
    val change by rememberUpdatedState(onChange)
    val start = with(LocalDensity.current) { 60.dp.toPx() }
    val amount = (held ?: percent.toFloat()).coerceIn(0f, 100f)
    val shown by animateFloatAsState(amount, if (held != null) spring(stiffness = Spring.StiffnessHigh) else spring(0.8f, Spring.StiffnessMediumLow), label = label)
    val drag = rememberDraggableState { delta ->
        val before = held ?: current.toFloat()
        val next = (before + delta / (width - start).coerceAtLeast(1f) * 100).coerceIn(0f, 100f)
        held = next
        if (next.roundToInt() != before.roundToInt()) change(next.roundToInt())
    }
    val texts: @Composable (Color) -> Unit = { tone ->
        Row(Modifier.fillMaxSize().padding(start = 78.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), tone, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(value, Modifier.padding(start = 12.dp), tone, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
    Box(
        Modifier.fillMaxWidth().height(64.dp).clip(shape).background(colors.surfaceContainerHighest)
            .onSizeChanged { width = it.width.toFloat() }
            .draggable(drag, Orientation.Horizontal, onDragStarted = { held = current.toFloat() }, onDragStopped = { held = null })
            .semantics(mergeDescendants = true) {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(percent.toFloat(), 0f..100f)
                setProgress { change(it.roundToInt().coerceIn(0, 100)); true }
            },
    ) {
        val edge = { size: Float -> start + (size - start) * shown / 100 }
        texts(colors.onSurface)
        Box(
            Modifier.fillMaxSize().drawWithContent {
                clipRect(right = edge(size.width)) { this@drawWithContent.drawContent() }
                val x = edge(size.width) + 7.dp.toPx()
                if (x < size.width - 4.dp.toPx()) {
                    drawLine(colors.primary, Offset(x, 14.dp.toPx()), Offset(x, size.height - 14.dp.toPx()), 4.dp.toPx(), StrokeCap.Round)
                }
            }.background(colors.primary),
        ) { texts(colors.onPrimary) }
        Box(
            Modifier.width(60.dp).fillMaxHeight()
                .then(if (onIcon == null) Modifier else Modifier.clickable(onClickLabel = iconAction, role = Role.Button, onClick = onIcon)),
            contentAlignment = Alignment.Center,
        ) { Symbol(icon, colors.onPrimary, description = iconAction) }
    }
}

/** Buttons joined into one row, of which one is chosen. */
@Composable
fun Choices(options: List<Pair<String, String>>, selected: String?, onPick: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEachIndexed { i, (value, label) ->
            val on = value == selected
            val left by animateDpAsState(if (on || i == 0) 26.dp else INNER, label = "left")
            val right by animateDpAsState(if (on || i == options.lastIndex) 26.dp else INNER, label = "right")
            val back by animateColorAsState(if (on) colors.primary else colors.surfaceContainerHighest, label = "back")
            Box(
                Modifier.weight(1f).heightIn(min = 52.dp).clip(RoundedCornerShape(left, right, right, left)).background(back)
                    .selectable(on, role = Role.RadioButton) { onPick(value) }.padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (on) colors.onPrimary else colors.onSurface,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** What one dial shows; fraction is null where the device can't read the value. */
class Gauge(val value: String, val fraction: Float?, val name: String, val note: String)

@Composable
fun Dials(gauges: List<Gauge>) {
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        gauges.forEachIndexed { i, gauge ->
            val left = if (i == 0) OUTER else INNER
            val right = if (i == gauges.lastIndex) OUTER else INNER
            val part by animateFloatAsState((gauge.fraction ?: 0f).coerceIn(0f, 1f), spring(0.8f, Spring.StiffnessLow), label = gauge.name)
            val tone = if ((gauge.fraction ?: 0f) > 0.85f) colors.error else colors.primary
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(left, right, right, left)).background(colors.surfaceContainer)
                    .padding(vertical = 22.dp).semantics(mergeDescendants = true) {},
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val line = Stroke(9.dp.toPx(), cap = StrokeCap.Round)
                        val inset = line.width / 2
                        val area = Size(size.width - line.width, size.height - line.width)
                        drawArc(colors.surfaceContainerHighest, 0f, 360f, false, Offset(inset, inset), area, style = line)
                        if (part > 0) drawArc(tone, -90f, 360 * part, false, Offset(inset, inset), area, style = line)
                    }
                    Text(gauge.value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                }
                Text(gauge.name, Modifier.padding(top = 12.dp))
                Text(gauge.note, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}
