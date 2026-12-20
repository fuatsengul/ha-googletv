package org.hagoogletv

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

@Composable
fun LightPad(app: HomeApp,t: Thing, close: () -> Unit) {
    val focus = remember { FocusRequester() }
    var lastStep by remember { mutableLongStateOf(0L) }
    Dialog(onDismissRequest = close,properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(.32f) }
        val shape = RoundedCornerShape(15.dp)
        Column(Modifier.width(310.dp).background(CanvasColor,shape).border(1.dp,White.copy(.35f),shape)
            .focusRequester(focus).onPreviewKeyEvent { e ->
                val key = e.nativeKeyEvent
                val direction = when (key.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> LightButton.On
                    KeyEvent.KEYCODE_DPAD_DOWN -> LightButton.Off
                    KeyEvent.KEYCODE_DPAD_LEFT -> LightButton.Dim
                    KeyEvent.KEYCODE_DPAD_RIGHT -> LightButton.Brighten
                    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                        if (key.action == KeyEvent.ACTION_UP && !key.isCanceled) close()
                        return@onPreviewKeyEvent true
                    }
                    else -> return@onPreviewKeyEvent false
                }
                val now = SystemClock.uptimeMillis()
                if (key.action == KeyEvent.ACTION_DOWN && (key.repeatCount == 0 || now - lastStep >= 85)) {
                    lastStep = now
                    val current = app.items.find { it.id == t.id }
                    if (current != null && app.online) lightPress(current,direction) { app.act(t.id,it) }
                }
                true
            }.focusable().padding(15.dp),verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Lightbulb,null,Modifier.size(18.dp),t.tint())
                Label(t.name,15,White,true,Modifier.weight(1f))
                Label(if (!app.online) "Offline" else t.value,13,t.tint(),true)
            }
            if (t.dimmable) {
                val level = (t.dimLevel ?: 0) / 100f
                Box(Modifier.fillMaxWidth().height(6.dp).background(Panel,RoundedCornerShape(4.dp))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(level).background(Sun,RoundedCornerShape(4.dp)))
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
                Label("↑ On   ↓ Off",12,White,true)
                if (t.dimmable) Label("← Dim   → Brighten",12,Sun,true)
                Label("OK  Done",12,Muted)
            }
        }
        TakeFocus(focus)
    }
}
