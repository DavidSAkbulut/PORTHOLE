package com.davidsakbulut.porthole.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.davidsakbulut.porthole.R
import androidx.compose.ui.unit.sp
import com.davidsakbulut.porthole.model.InputEvent
import com.davidsakbulut.porthole.ui.components.*
import com.davidsakbulut.porthole.ui.theme.*
import com.davidsakbulut.porthole.viewmodel.AppViewModel

/** Dp of drag on the scroll strip per wheel notch. */
private const val SCROLL_DP_PER_NOTCH = 24f

@Composable
fun RemoteInputScreen(vm: AppViewModel) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle(
            stringResource(R.string.title_input),
            stringResource(if (tab == 0) R.string.input_subtitle_mouse else R.string.input_subtitle_keyboard),
        )
        Segmented(listOf(stringResource(R.string.input_tab_mouse), stringResource(R.string.input_tab_keyboard)), tab, { tab = it }, Modifier.fillMaxWidth(), fill = true)
        if (tab == 0) MousePane(vm, Modifier.weight(1f)) else KeyboardPane(vm, Modifier.weight(1f))
    }
}

@Composable
private fun MousePane(vm: AppViewModel, modifier: Modifier) {
    val settings by vm.settings.collectAsState()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Trackpad(vm, settings.pointerSpeed, Modifier.weight(1f).fillMaxHeight())
            ScrollStrip(vm, Modifier.width(40.dp).fillMaxHeight())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MouseButton(stringResource(R.string.mouse_left), Modifier.weight(2f)) { vm.send(InputEvent.MouseClick("left")) }
            MouseButton(stringResource(R.string.mouse_middle), Modifier.weight(1f)) { vm.send(InputEvent.MouseClick("middle")) }
            MouseButton(stringResource(R.string.mouse_right), Modifier.weight(2f)) { vm.send(InputEvent.MouseClick("right")) }
        }
    }
}

@Composable
private fun Trackpad(vm: AppViewModel, speed: Float, modifier: Modifier) {
    val density = LocalDensity.current.density
    var cursor by remember { mutableStateOf<Offset?>(null) }
    var pending by remember { mutableStateOf(Offset.Zero) }
    val currentSpeed by rememberUpdatedState(speed)
    val shape = RoundedCornerShape(16.dp)

    Box(
        modifier
            .clip(shape)
            .background(Navy800)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { cursor = it },
                    onDragEnd = { cursor = null; pending = Offset.Zero },
                    onDragCancel = { cursor = null; pending = Offset.Zero },
                    onDrag = { change, drag ->
                        change.consume()
                        cursor = change.position
                        // Accumulate fractional pixels so slow, precise moves aren't lost.
                        val total = pending + drag / density * currentSpeed
                        val dx = total.x.toInt()
                        val dy = total.y.toInt()
                        pending = Offset(total.x - dx, total.y - dy)
                        if (dx != 0 || dy != 0) vm.send(InputEvent.MouseMove(dx.toFloat(), dy.toFloat()))
                    },
                )
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { vm.send(InputEvent.MouseClick("left")) },
                    onDoubleTap = { vm.send(InputEvent.MouseClick("left", double_click = true)) },
                    onLongPress = { vm.send(InputEvent.MouseClick("right")) },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            val step = 24.dp.toPx()
            var x = step
            while (x < size.width) { drawLine(Teal500.copy(alpha = 0.12f), Offset(x, 0f), Offset(x, size.height)); x += step }
            var y = step
            while (y < size.height) { drawLine(Teal500.copy(alpha = 0.12f), Offset(0f, y), Offset(size.width, y)); y += step }
            drawRoundRect(
                color = if (cursor != null) Teal500.copy(alpha = 0.6f) else Navy600,
                cornerRadius = CornerRadius(16.dp.toPx()),
                style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))),
            )
            cursor?.let {
                drawCircle(Teal500.copy(alpha = 0.3f), 10.dp.toPx(), it)
                drawCircle(Teal400, 10.dp.toPx(), it, style = Stroke(2.dp.toPx()))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Outlined.TouchApp, null, tint = Teal500.copy(alpha = 0.6f), modifier = Modifier.size(32.dp))
            Text(stringResource(R.string.touchpad), color = Slate300, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            MonoText(stringResource(R.string.touchpad_hint), Teal500, 10.sp)
        }
    }
}

@Composable
private fun ScrollStrip(vm: AppViewModel, modifier: Modifier) {
    val density = LocalDensity.current.density
    var accumulated by remember { mutableFloatStateOf(0f) }
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.clip(shape).background(Navy800).border(1.dp, Navy600, shape)
            .pointerInput(Unit) {
                detectVerticalDragGestures(onDragEnd = { accumulated = 0f }) { change, dy ->
                    change.consume()
                    accumulated += dy / density
                    val notches = (accumulated / SCROLL_DP_PER_NOTCH).toInt()
                    if (notches != 0) {
                        accumulated -= notches * SCROLL_DP_PER_NOTCH
                        // Dragging up scrolls the page up, like a touchpad.
                        vm.send(InputEvent.MouseScroll(0f, -notches.toFloat()))
                    }
                }
            }
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("▲", color = Slate400, fontSize = 12.sp, modifier = Modifier.clickable { vm.send(InputEvent.MouseScroll(0f, -3f)) })
        stringResource(R.string.scroll_strip).forEach { MonoText(it.toString(), Slate400, 9.sp) }
        Text("▼", color = Slate400, fontSize = 12.sp, modifier = Modifier.clickable { vm.send(InputEvent.MouseScroll(0f, 3f)) })
    }
}

@Composable
private fun MouseButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    PCard(modifier.height(50.dp), radius = 12.dp, padding = 0.dp, onClick = onClick) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(label, color = Slate100, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
