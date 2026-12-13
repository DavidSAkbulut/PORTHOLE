package com.davidsakbulut.porthole.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.davidsakbulut.porthole.R
import androidx.compose.ui.unit.sp
import com.davidsakbulut.porthole.transport.ConnState
import com.davidsakbulut.porthole.ui.components.*
import com.davidsakbulut.porthole.ui.theme.*
import com.davidsakbulut.porthole.viewmodel.AppViewModel

/** Streams the phone microphone to the PC, separate from the camera. */
@Composable
fun MicScreen(vm: AppViewModel) {
    val mic by vm.mic.collectAsState()
    val conn by vm.connState.collectAsState()
    val connected = conn is ConnState.Connected

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle(stringResource(R.string.title_mic), stringResource(R.string.mic_subtitle)) {
            if (mic.active) Badge(stringResource(R.string.badge_live), Teal500, Teal500.copy(alpha = 0.15f), Teal500.copy(alpha = 0.3f))
            else Badge(stringResource(R.string.badge_off), Slate400, Navy800, Navy600)
        }

        PCard {
            SectionLabel(
                stringResource(R.string.mic_level),
                trailing = if (mic.active) stringResource(R.string.percent, (mic.level * 100).toInt()) else "—",
            )
            Spacer(Modifier.height(8.dp))
            BarMeter(
                if (mic.active) mic.level else 0f,
                height = 12.dp,
                brush = Brush.horizontalGradient(listOf(Teal500, Amber400, Rose400)),
            )
        }

        StreamToggle(
            running = mic.active,
            enabled = connected,
            startLabel = stringResource(R.string.mic_turn_on),
            stopLabel = stringResource(R.string.mic_turn_off),
            startIcon = Icons.Outlined.Mic,
            stopIcon = Icons.Outlined.MicOff,
        ) { if (mic.active) vm.stopMic() else vm.startMic() }

        mic.error?.let { MonoText(it, Rose400, 11.sp) }
        Text(
            stringResource(if (connected) R.string.mic_hint_connected else R.string.connect_first),
            color = Slate400,
            fontSize = 11.sp,
        )
    }
}
