package com.davidsakbulut.porthole.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.davidsakbulut.porthole.R
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.davidsakbulut.porthole.model.InputEvent
import com.davidsakbulut.porthole.ui.components.*
import com.davidsakbulut.porthole.ui.theme.*
import com.davidsakbulut.porthole.viewmodel.AppViewModel
import com.davidsakbulut.porthole.viewmodel.ProjectionMode

private fun ProjectionMode.icon(): ImageVector = when (this) {
    ProjectionMode.PC_ONLY -> Icons.Outlined.Computer
    ProjectionMode.DUPLICATE -> Icons.Outlined.ContentCopy
    ProjectionMode.EXTEND -> Icons.Outlined.OpenInFull
    ProjectionMode.SECOND_ONLY -> Icons.Outlined.TabletAndroid
}

@Composable
fun DisplayScreen(vm: AppViewModel) {
    val mode by vm.projection.collectAsState()
    val info by vm.displayInfo.collectAsState()
    val frame by vm.frame.collectAsState()
    val active = info?.active == true
    var fullscreen by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle(stringResource(R.string.title_display), stringResource(R.string.display_subtitle)) {
            if (active) Badge(stringResource(R.string.badge_live), Teal500, Teal500.copy(alpha = 0.15f), Teal500.copy(alpha = 0.3f))
            else Badge(stringResource(R.string.badge_off), Slate400, Navy800, Navy600)
        }

        SectionLabel(stringResource(R.string.display_mode_label))
        ProjectionMode.entries.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { m -> ModeCard(m, m == mode, Modifier.weight(1f)) { vm.setProjection(m) } }
            }
        }

        if (active) {
            if (info?.mode == ProjectionMode.DUPLICATE.wire && mode != ProjectionMode.DUPLICATE) {
                MonoText(stringResource(R.string.display_duplicate_fallback), Amber400, 10.sp)
            }
            StreamView(vm, frame, Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton(stringResource(R.string.display_fullscreen), Icons.Outlined.Fullscreen, Modifier.weight(1f)) { fullscreen = true }
                GhostButton(stringResource(R.string.display_stop), Icons.Outlined.StopCircle, Modifier.weight(1f)) { vm.stopDisplay() }
            }
            MonoText(stringResource(R.string.display_gestures), Slate400, 10.sp)
        } else {
            PrimaryButton(stringResource(R.string.display_start, stringResource(mode.title)), Icons.Outlined.Cast, Modifier.fillMaxWidth()) { vm.startDisplay() }
        }

        PCard(Modifier.fillMaxWidth(), padding = 12.dp, color = Navy900) {
            Text(stringResource(R.string.display_how_title), color = Slate200, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.display_how_body),
                color = Slate400, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp),
            )
        }
    }

    if (fullscreen && active) {
        Dialog(
            onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                StreamView(vm, frame, Modifier.fillMaxSize(), rounded = false)
                Box(
                    Modifier.align(Alignment.TopEnd).padding(16.dp).size(40.dp).clip(CircleShape)
                        .background(Navy900.copy(alpha = 0.6f)).clickable { fullscreen = false },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Outlined.FullscreenExit, stringResource(R.string.display_exit_fullscreen), tint = Color.White) }
            }
        }
    }
}

@Composable
private fun ModeCard(mode: ProjectionMode, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier.height(104.dp).clip(shape)
            .background(if (selected) Teal500.copy(alpha = 0.14f) else Navy800)
            .border(if (selected) 2.dp else 1.dp, if (selected) Teal500 else Navy600, shape)
            .clickable(onClick = onClick).padding(12.dp),
    ) {
        Icon(mode.icon(), null, tint = if (selected) Teal400 else Slate400, modifier = Modifier.size(22.dp))
        Spacer(Modifier.weight(1f))
        Text(stringResource(mode.title), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(stringResource(mode.detail), color = Slate400, fontSize = 10.sp, maxLines = 2, lineHeight = 12.sp)
    }
}

/** Live JPEG stream; touches are sent back as normalised absolute pointer events. */
@Composable
private fun StreamView(vm: AppViewModel, frame: Bitmap?, modifier: Modifier, rounded: Boolean = true) {
    val aspect = frame?.let { it.width.toFloat() / it.height } ?: (16f / 9f)
    var box by remember { mutableStateOf(IntSize.Zero) }
    val shape = RoundedCornerShape(if (rounded) 14.dp else 0.dp)

    fun norm(p: Offset) = Offset(
        (p.x / box.width.coerceAtLeast(1)).coerceIn(0f, 1f),
        (p.y / box.height.coerceAtLeast(1)).coerceIn(0f, 1f),
    )
    fun pointer(p: Offset, action: String) = norm(p).let { vm.send(InputEvent.PointerAbs(it.x, it.y, action)) }

    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier.aspectRatio(aspect).clip(shape).background(Navy950).border(1.dp, Navy600, shape)
                .onSizeChanged { box = it }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { pointer(it, "click") },
                        onLongPress = { pointer(it, "right_click") },
                    )
                }
                .pointerInput(Unit) {
                    var last = Offset.Zero
                    detectDragGestures(
                        onDragStart = { last = it; pointer(it, "down") },
                        onDragEnd = { pointer(last, "up") },
                        onDragCancel = { pointer(last, "up") },
                        onDrag = { change, _ -> change.consume(); last = change.position; pointer(last, "move") },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            if (frame != null) {
                Image(frame.asImageBitmap(), stringResource(R.string.display_pc_screen), Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            } else {
                MonoText(stringResource(R.string.display_waiting), Slate400, 12.sp)
            }
        }
    }
}
