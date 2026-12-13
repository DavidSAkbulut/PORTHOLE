package com.davidsakbulut.porthole.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.annotation.StringRes
import com.davidsakbulut.porthole.R
import com.davidsakbulut.porthole.i18n.Localized
import com.davidsakbulut.porthole.transport.ConnState
import com.davidsakbulut.porthole.ui.components.*
import com.davidsakbulut.porthole.ui.theme.*
import com.davidsakbulut.porthole.viewmodel.AppViewModel
import java.util.Locale

private data class Tile(val dest: Dest, @StringRes val title: Int, @StringRes val detail: Int, val icon: ImageVector, val color: Color)

private val tiles = listOf(
    Tile(Dest.DISPLAY, R.string.title_display, R.string.tile_display_detail, Icons.Outlined.DesktopWindows, Cyan400),
    Tile(Dest.HEALTH, R.string.title_health, R.string.tile_health_detail, Icons.Outlined.MonitorHeart, Teal500),
    Tile(Dest.INPUT, R.string.title_input, R.string.tile_input_detail, Icons.Outlined.Mouse, Amber400),
    Tile(Dest.DECK, R.string.title_deck, R.string.tile_deck_detail, Icons.Outlined.GridView, Rose400),
    Tile(Dest.CAMERA, R.string.title_camera, R.string.tile_camera_detail, Icons.Outlined.PhotoCamera, Cyan400),
    Tile(Dest.MIC, R.string.title_mic, R.string.tile_mic_detail, Icons.Outlined.Mic, Teal500),
)

/** Labels of [Localized.choices], in the same order. */
private val languageLabels = listOf(R.string.language_system, R.string.language_en, R.string.language_tr)

@Composable
fun HomeScreen(vm: AppViewModel, onScan: () -> Unit, onOpen: (Dest) -> Unit, onLanguage: (String) -> Unit) {
    val conn by vm.connState.collectAsState()
    val pairing by vm.pairing.collectAsState()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ConnectionHero(conn, paired = pairing != null, onScan = onScan, vm = vm)

        SectionLabel(stringResource(R.string.home_menus))
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { tile -> MenuTile(tile, Modifier.weight(1f)) { onOpen(tile.dest) } }
            }
        }

        SettingsCard(vm, paired = pairing != null, onLanguage = onLanguage)
        AboutCard()
    }
}

@Composable
private fun ConnectionHero(conn: ConnState, paired: Boolean, onScan: () -> Unit, vm: AppViewModel) {
    val v = conn.view()
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.linearGradient(listOf(Color(0xFF1A1050), Navy800, Color(0xFF0B3B3A))))
            .border(1.dp, v.color.copy(alpha = 0.45f), shape)
            .padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PortholeLogo(v.live, Modifier.size(112.dp))
        Text(v.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(v.subtitle, color = Slate300, fontSize = 12.sp, fontFamily = Mono)

        PrimaryButton(
            stringResource(if (paired) R.string.home_scan_new else R.string.action_connect_qr),
            Icons.Outlined.QrCodeScanner,
            Modifier.fillMaxWidth(),
            onClick = onScan,
        )
        if (paired) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (conn) {
                    is ConnState.Connected, is ConnState.Connecting ->
                        GhostButton(stringResource(R.string.home_disconnect), Icons.Outlined.LinkOff, Modifier.weight(1f), vm::disconnect)
                    else -> GhostButton(stringResource(R.string.home_reconnect), Icons.Outlined.Sync, Modifier.weight(1f), vm::reconnect)
                }
            }
        } else {
            Text(
                stringResource(R.string.home_pair_hint),
                color = Slate400, fontSize = 11.sp,
            )
        }
    }
}

@Composable
fun PrimaryButton(label: String, icon: ImageVector, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.clip(shape).background(if (enabled) Teal500 else Navy600)
            .clickable(enabled = enabled, onClick = onClick).padding(vertical = 13.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Navy900, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = Navy900, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun GhostButton(label: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.clip(shape).background(Navy900.copy(alpha = 0.6f)).border(1.dp, Navy600, shape)
            .clickable(onClick = onClick).padding(vertical = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Slate200, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = Slate200, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun MenuTile(tile: Tile, modifier: Modifier, onClick: () -> Unit) {
    PCard(modifier.height(108.dp), padding = 14.dp, onClick = onClick) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tile.color.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Icon(tile.icon, null, tint = tile.color, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.weight(1f))
        Text(stringResource(tile.title), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(tile.detail), color = Slate400, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun SettingsCard(vm: AppViewModel, paired: Boolean, onLanguage: (String) -> Unit) {
    val s by vm.settings.collectAsState()
    PCard(Modifier.fillMaxWidth()) {
        SectionLabel(stringResource(R.string.settings_title))
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.settings_pointer_speed), color = Slate200, fontSize = 13.sp, modifier = Modifier.weight(1f))
            MonoText(String.format(Locale.US, "%.1f×", s.pointerSpeed), Teal500, 12.sp)
        }
        Slider(
            value = s.pointerSpeed,
            onValueChange = { v -> vm.updateSettings { it.copy(pointerSpeed = v) } },
            valueRange = 0.6f..3.5f,
            colors = SliderDefaults.colors(thumbColor = Teal500, activeTrackColor = Teal500, inactiveTrackColor = Navy600),
        )
        SettingRow(stringResource(R.string.settings_haptics), stringResource(R.string.settings_haptics_detail), s.haptics) { vm.updateSettings { it.copy(haptics = !it.haptics) } }
        SettingRow(stringResource(R.string.settings_keep_screen), stringResource(R.string.settings_keep_screen_detail), s.keepScreenOn) { vm.updateSettings { it.copy(keepScreenOn = !it.keepScreenOn) } }
        SettingRow(stringResource(R.string.settings_auto_reconnect), stringResource(R.string.settings_auto_reconnect_detail), s.autoReconnect) { vm.updateSettings { it.copy(autoReconnect = !it.autoReconnect) } }
        Text(
            stringResource(R.string.settings_language),
            color = Slate200, fontSize = 13.sp,
            modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
        )
        Segmented(
            options = languageLabels.map { stringResource(it) },
            selected = Localized.choices.indexOf(s.language).coerceAtLeast(0),
            onSelect = { onLanguage(Localized.choices[it]) },
            modifier = Modifier.fillMaxWidth(),
            fill = true,
        )
        if (paired) {
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.settings_forget),
                color = Rose400, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = vm::forgetPairing).padding(vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun SettingRow(title: String, detail: String, checked: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Slate200, fontSize = 13.sp)
            Text(detail, color = Slate500, fontSize = 11.sp)
        }
        PillSwitch(checked, onToggle)
    }
}

@Composable
private fun AboutCard() {
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    PCard(Modifier.fillMaxWidth(), padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("PORTHOLE", color = Slate300, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            MonoText("v$version · davidsakbulut", Slate500, 10.sp)
        }
    }
}
