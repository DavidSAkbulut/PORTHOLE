package com.davidsakbulut.porthole.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.davidsakbulut.porthole.R
import androidx.compose.ui.unit.sp
import com.davidsakbulut.porthole.keyboard.Key
import com.davidsakbulut.porthole.keyboard.OskLayout
import com.davidsakbulut.porthole.keyboard.OskState
import com.davidsakbulut.porthole.model.InputEvent
import com.davidsakbulut.porthole.ui.components.MonoText
import com.davidsakbulut.porthole.ui.components.PCard
import com.davidsakbulut.porthole.ui.theme.*
import com.davidsakbulut.porthole.viewmodel.AppViewModel

/** Windows-style on-screen keyboard plus a field for typing any Unicode text. */
@Composable
fun KeyboardPane(vm: AppViewModel, modifier: Modifier) {
    val settings by vm.settings.collectAsState()
    val haptic = LocalHapticFeedback.current
    var state by remember { mutableStateOf(OskState()) }
    val landscape = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    val keyHeight = if (landscape) 38.dp else 44.dp

    val tap: (Key) -> Unit = { key ->
        if (settings.haptics) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val (vks, next) = state.press(key)
        if (vks.isEmpty() || vm.send(InputEvent.KeyCombo(vks))) state = next
    }

    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextSender(vm)
        PCard(Modifier.fillMaxWidth(), padding = 6.dp, color = Navy950) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                KeyRow(OskLayout.function, state, keyHeight * 0.8f, tap)
                KeyRow(OskLayout.navigation, state, keyHeight * 0.8f, tap)
                OskLayout.rows.forEach { KeyRow(it, state, keyHeight, tap) }
            }
        }
        val active = buildList {
            if (state.caps) add("Caps Lock")
            state.mods.forEach { add(it.name.lowercase().replaceFirstChar(Char::uppercase)) }
        }
        MonoText(
            if (active.isEmpty()) stringResource(R.string.osk_sticky_hint)
            else stringResource(R.string.osk_held, active.joinToString(" + ")),
            if (active.isEmpty()) Slate500 else Teal500,
            10.sp,
        )
    }
}

@Composable
private fun KeyRow(keys: List<Key>, state: OskState, height: androidx.compose.ui.unit.Dp, onTap: (Key) -> Unit) {
    Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        keys.forEach { key ->
            val latched = (key.mod != null && key.mod in state.mods) || (key.isCaps && state.caps)
            val special = key.mod != null || key.isCaps || key.label.length > 1
            val shape = RoundedCornerShape(7.dp)
            Box(
                Modifier.weight(key.weight).fillMaxHeight().clip(shape)
                    .background(
                        when {
                            latched -> Teal500
                            special -> Navy700
                            else -> Navy800
                        },
                    )
                    .border(1.dp, if (latched) Teal400 else Navy600, shape)
                    .clickable { onTap(key) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    state.capLabel(key),
                    color = if (latched) Navy900 else if (special) Slate300 else Color.White,
                    fontSize = if (key.label.length > 2) 10.sp else 14.sp,
                    fontWeight = if (latched) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Sends whole strings (Turkish letters, emoji…) independent of the PC's keyboard layout. */
@Composable
private fun TextSender(vm: AppViewModel) {
    var text by remember { mutableStateOf("") }
    val send = { vm.typeText(text); text = "" }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        val shape = RoundedCornerShape(10.dp)
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
            cursorBrush = SolidColor(Teal500),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            modifier = Modifier.weight(1f).clip(shape).background(Navy800).border(1.dp, Navy600, shape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            decorationBox = { inner ->
                if (text.isEmpty()) Text(stringResource(R.string.osk_text_hint), color = Slate500, fontSize = 13.sp)
                inner()
            },
        )
        Box(
            Modifier.clip(shape).background(Teal500).clickable { send() }.padding(horizontal = 14.dp, vertical = 10.dp),
        ) { Text(stringResource(R.string.action_send), color = Navy900, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
    }
}
