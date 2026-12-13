package com.davidsakbulut.porthole.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.davidsakbulut.porthole.R
import androidx.compose.ui.unit.sp
import com.davidsakbulut.porthole.transport.ConnState
import com.davidsakbulut.porthole.ui.components.*
import com.davidsakbulut.porthole.ui.theme.*
import com.davidsakbulut.porthole.viewmodel.AppViewModel

private data class DeckTile(val action: String, @StringRes val label: Int, val icon: ImageVector, val color: Color)

private val tiles = listOf(
    DeckTile("media_play_pause", R.string.deck_play_pause, Icons.Outlined.PlayArrow, Teal500),
    DeckTile("media_next", R.string.deck_next, Icons.Outlined.SkipNext, Teal500),
    DeckTile("mute_toggle", R.string.deck_mute, Icons.AutoMirrored.Outlined.VolumeOff, Cyan400),
    DeckTile("screenshot", R.string.deck_screenshot, Icons.Outlined.Screenshot, Cyan400),
    DeckTile("lock", R.string.deck_lock, Icons.Outlined.Lock, Rose400),
    DeckTile("calculator", R.string.deck_calculator, Icons.Outlined.Calculate, Amber400),
    DeckTile("task_manager", R.string.deck_task_manager, Icons.Outlined.Monitor, Amber400),
    DeckTile("start_menu", R.string.deck_start_menu, Icons.Outlined.Window, Cyan400),
    DeckTile("alt_tab", R.string.deck_alt_tab, Icons.Outlined.SwitchAccessShortcut, Teal500),
)

@Composable
fun ControlDeckScreen(vm: AppViewModel) {
    val conn by vm.connState.collectAsState()
    val status by vm.pcStatus.collectAsState()
    val np by vm.nowPlaying.collectAsState()
    var confirmLock by remember { mutableStateOf(false) }
    val connected = conn is ConnState.Connected

    LaunchedEffect(connected) { if (connected) vm.requestStatus() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle(stringResource(R.string.title_deck), stringResource(R.string.deck_subtitle))

        np?.takeIf { it.has_media }?.let { media ->
            PCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                SectionLabel(stringResource(if (media.is_playing) R.string.deck_now_playing else R.string.deck_paused))
                Text(media.title.ifBlank { stringResource(R.string.deck_unknown_track) }, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (media.artist.isNotBlank()) Text(media.artist, color = Slate400, fontSize = 12.sp, maxLines = 1)
            }
        }

        LevelSlider(
            title = stringResource(R.string.deck_volume),
            icon = if (status?.muted == true) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
            value = status?.volume,
            unavailable = stringResource(R.string.deck_volume_unavailable),
            onCommit = vm::setVolume,
            trailing = if (status?.muted == true) stringResource(R.string.badge_muted) else null,
        )
        LevelSlider(
            title = stringResource(R.string.deck_brightness),
            icon = Icons.Outlined.LightMode,
            value = status?.brightness,
            unavailable = stringResource(R.string.deck_brightness_unavailable),
            onCommit = vm::setBrightness,
        )

        tiles.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { tile ->
                    val muted = tile.action == "mute_toggle" && status?.muted == true
                    DeckButton(tile, active = muted, modifier = Modifier.weight(1f)) {
                        if (tile.action == "lock") confirmLock = true
                        else vm.button(tile.action)
                    }
                }
            }
        }
    }

    if (confirmLock) {
        AlertDialog(
            onDismissRequest = { confirmLock = false },
            containerColor = Navy800,
            title = { Text(stringResource(R.string.deck_lock_title), color = Color.White, fontSize = 16.sp) },
            text = { Text(stringResource(R.string.deck_lock_body), color = Slate300, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = { vm.button("lock"); confirmLock = false }) { Text(stringResource(R.string.deck_lock_confirm), color = Rose400, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirmLock = false }) { Text(stringResource(R.string.action_cancel), color = Slate300) } },
        )
    }
}

/** Slider that follows the PC's value and sends the new level when released. */
@Composable
private fun LevelSlider(
    title: String,
    icon: ImageVector,
    value: Int?,
    unavailable: String,
    onCommit: (Int) -> Unit,
    trailing: String? = null,
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val shown = dragging ?: value?.toFloat()
    PCard(Modifier.fillMaxWidth(), padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Teal500, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(title, color = Slate200, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (trailing != null) Badge(trailing, Rose400, Rose400.copy(alpha = 0.15f))
            Spacer(Modifier.width(6.dp))
            MonoText(shown?.let { stringResource(R.string.percent, it.toInt()) } ?: "—", Teal500, 13.sp, FontWeight.Bold)
        }
        if (shown == null) {
            Text(unavailable, color = Slate500, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
        } else {
            Slider(
                value = shown,
                onValueChange = { dragging = it },
                onValueChangeFinished = { dragging?.let { onCommit(it.toInt()) }; dragging = null },
                valueRange = 0f..100f,
                colors = SliderDefaults.colors(thumbColor = Teal500, activeTrackColor = Teal500, inactiveTrackColor = Navy600),
            )
        }
    }
}

@Composable
private fun DeckButton(tile: DeckTile, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.height(92.dp).clip(shape)
            .background(if (active) tile.color.copy(alpha = 0.25f) else Navy800)
            .border(1.dp, if (active) tile.color else Navy600, shape)
            .clickable(onClick = onClick)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(tile.color.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Icon(tile.icon, null, tint = tile.color, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(stringResource(tile.label), color = Slate200, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
