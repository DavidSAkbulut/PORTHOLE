package com.davidsakbulut.porthole.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.annotation.StringRes
import com.davidsakbulut.porthole.R
import com.davidsakbulut.porthole.model.Notice
import com.davidsakbulut.porthole.transport.ConnState
import com.davidsakbulut.porthole.ui.theme.*

enum class Dest(val route: String, @StringRes val label: Int, val icon: ImageVector) {
    HOME("home", R.string.nav_home, Icons.Outlined.Home),
    DISPLAY("display", R.string.nav_display, Icons.Outlined.DesktopWindows),
    HEALTH("health", R.string.nav_health, Icons.Outlined.MonitorHeart),
    INPUT("input", R.string.nav_input, Icons.Outlined.TouchApp),
    DECK("deck", R.string.nav_deck, Icons.Outlined.GridView),
    CAMERA("camera", R.string.nav_camera, Icons.Outlined.PhotoCamera),
    MIC("mic", R.string.nav_mic, Icons.Outlined.Mic),
}

const val SCAN_ROUTE = "scan"

data class LinkView(val title: String, val subtitle: String, val color: Color, val live: Boolean)

@Composable
fun ConnState.view(): LinkView = when (this) {
    ConnState.Unpaired -> LinkView(stringResource(R.string.link_unpaired), stringResource(R.string.scan_qr_on_pc), Slate500, false)
    ConnState.Idle -> LinkView(stringResource(R.string.link_idle), stringResource(R.string.link_idle_hint), Slate500, false)
    is ConnState.Connecting -> LinkView(pairing.name, stringResource(R.string.link_connecting, pairing.transportLabel), Amber400, false)
    is ConnState.Connected -> LinkView(
        pairing.name,
        "${pairing.transportLabel} · ${pairing.host} · $handshakeMs ms",
        Teal500,
        true,
    )
    is ConnState.Failed -> LinkView(pairing.name, reason, Rose400, false)
}

/** Slim status strip: animated logo, PC name, link state, quick QR scan. */
@Composable
fun TopStatusBar(state: ConnState, onHome: () -> Unit, onScan: () -> Unit) {
    val v = state.view()
    Row(
        Modifier.fillMaxWidth().background(Navy900).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PortholeLogo(v.live, Modifier.size(34.dp).clickable(onClick = onHome))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(v.color))
                Text(v.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(v.subtitle, color = Slate400, fontSize = 10.sp, fontFamily = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val shape = RoundedCornerShape(10.dp)
        Box(
            Modifier.clip(shape).background(Navy800).border(1.dp, Teal500.copy(alpha = 0.4f), shape)
                .clickable(onClick = onScan).padding(8.dp),
        ) { Icon(Icons.Outlined.QrCodeScanner, stringResource(R.string.action_connect_qr), tint = Teal500, modifier = Modifier.size(18.dp)) }
    }
}

@Composable
fun BottomNav(current: Dest?, onSelect: (Dest) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Navy950).navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Dest.entries.forEach { dest ->
            val active = dest == current
            val tint = if (active) Teal500 else Slate400
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .background(if (active) Teal500.copy(alpha = 0.1f) else Color.Transparent)
                    .clickable { onSelect(dest) }
                    .padding(vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val label = stringResource(dest.label)
                Icon(dest.icon, label, tint = tint, modifier = Modifier.size(18.dp))
                Text(label, color = tint, fontSize = 10.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
            }
        }
    }
}

@Composable
fun ToastHost(notice: Notice?, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = notice != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        val accent = if (notice?.ok != false) Teal500 else Rose400
        val shape = RoundedCornerShape(12.dp)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(shape)
                .background(Navy800.copy(alpha = 0.97f)).border(1.dp, accent.copy(alpha = 0.6f), shape)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
            Text(notice?.text.orEmpty(), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 3)
        }
    }
}
