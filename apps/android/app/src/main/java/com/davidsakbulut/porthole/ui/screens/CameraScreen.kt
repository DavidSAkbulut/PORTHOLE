package com.davidsakbulut.porthole.ui.screens

import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.davidsakbulut.porthole.R
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.davidsakbulut.porthole.camera.Facing
import com.davidsakbulut.porthole.transport.ConnState
import com.davidsakbulut.porthole.ui.components.*
import com.davidsakbulut.porthole.ui.theme.*
import com.davidsakbulut.porthole.viewmodel.AppViewModel

/** Streams the phone camera to the PC agent, with a live preview here. */
@Composable
fun CameraScreen(vm: AppViewModel) {
    val cam by vm.camera.collectAsState()
    val conn by vm.connState.collectAsState()
    val connected = conn is ConnState.Connected
    val lenses = Facing.entries.filter { it in cam.lenses }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle(stringResource(R.string.title_camera), stringResource(R.string.camera_subtitle)) {
            when {
                cam.active -> Badge(stringResource(R.string.badge_live), Teal500, Teal500.copy(alpha = 0.15f), Teal500.copy(alpha = 0.3f))
                cam.starting -> Badge(stringResource(R.string.badge_starting), Amber400, Navy800, Navy600)
                else -> Badge(stringResource(R.string.badge_off), Slate400, Navy800, Navy600)
            }
        }

        CameraPreview(vm, cam.active, cam.facing == Facing.FRONT)

        SectionLabel(stringResource(R.string.camera_choice))
        if (lenses.isNotEmpty()) {
            Segmented(
                options = lenses.map { stringResource(it.label) },
                selected = lenses.indexOf(cam.facing).coerceAtLeast(0),
                onSelect = { vm.switchCamera(lenses[it]) },
                modifier = Modifier.fillMaxWidth(),
                fill = true,
            )
        } else {
            MonoText(stringResource(R.string.camera_none), Rose400, 11.sp)
        }

        StreamToggle(
            running = cam.active,
            enabled = connected && lenses.isNotEmpty() && !cam.starting,
            startLabel = stringResource(R.string.camera_start),
            stopLabel = stringResource(R.string.camera_stop),
            startIcon = Icons.Outlined.PhotoCamera,
            stopIcon = Icons.Outlined.Stop,
        ) { if (cam.active) vm.stopCamera() else vm.startCamera() }

        if (cam.active && lenses.size > 1) {
            PCard(onClick = { vm.switchCamera() }, padding = 12.dp) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.Cameraswitch, null, tint = Teal500)
                    Text(stringResource(R.string.camera_switch), color = Slate100, fontSize = 13.sp)
                }
            }
        }

        cam.error?.let { MonoText(it, Rose400, 11.sp) }
        Text(
            stringResource(
                when {
                    !connected -> R.string.camera_hint_disconnected
                    cam.active -> R.string.camera_hint_active
                    else -> R.string.camera_hint_idle
                },
            ),
            color = Slate400,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun CameraPreview(vm: AppViewModel, active: Boolean, mirrored: Boolean) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(shape).background(Navy950)
            .border(1.dp, Teal500.copy(alpha = 0.35f), shape),
        contentAlignment = Alignment.Center,
    ) {
        if (active) {
            AndroidView(
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FIT_CENTER
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    }
                },
                modifier = Modifier.fillMaxSize(),
                update = { view -> vm.attachCameraPreview(view.surfaceProvider) },
            )
            DisposableEffect(Unit) { onDispose { vm.attachCameraPreview(null) } }
            if (mirrored) Badge(stringResource(R.string.badge_front), Teal500, Navy900, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp))
        } else {
            Text(
                stringResource(R.string.camera_off),
                color = Slate500,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}
