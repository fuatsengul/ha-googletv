package org.hagoogletv

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

// The in-app controls work without the optional accessibility shortcut.
@Composable
internal fun MonitorControls(app: HomeApp) {
    val monitors = app.monitors
    val first = remember(app.floating) { FocusRequester() }
    var lastStep by remember { mutableLongStateOf(0L) }
    fun close() { app.managingMonitors = false }
    if (monitors.isEmpty()) {
        LaunchedEffect(Unit) { close() }
        return
    }
    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(.25f) }
        Box(Modifier.fillMaxSize(),contentAlignment = Alignment.CenterEnd) {
            Column(Modifier.width(PANEL_WIDTH.dp).padding(end=10.dp).background(CanvasColor,RoundedCornerShape(14.dp))
                .padding(13.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("Floating cameras",18,White,true)
                Label("← → Resize   ·   OK cycles corners and Off",11,Muted)
                monitors.forEachIndexed { index,camera ->
                    key(camera.id) {
                        val name = if (camera.id == SAMPLE_MONITOR) "Test monitor" else app.cameraName(camera.id)
                        val mod = if (index == 0) Modifier.focusRequester(first) else Modifier
                        Tile(mod.fillMaxWidth().height(55.dp).onPreviewKeyEvent { e ->
                            val key = e.nativeKeyEvent
                            val step = when (key.keyCode) {
                                KeyEvent.KEYCODE_DPAD_LEFT -> -1
                                KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                                else -> return@onPreviewKeyEvent false
                            }
                            val now = SystemClock.uptimeMillis()
                            if (key.action == KeyEvent.ACTION_DOWN && (key.repeatCount == 0 || now - lastStep >= 95)) {
                                lastStep = now
                                app.resizeMonitor(camera.id,step)
                            }
                            true
                        },click = { app.cycleMonitor(camera.id) }) {
                            Row(Modifier.fillMaxSize().padding(horizontal = 10.dp),verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Label(name,13,White,true)
                                    Label("${corners[camera.corner]}  ·  OK → ${camera.nextLabel}",10,Muted)
                                }
                                Label("‹  ${camera.percent}%  ›",14,Mint,true)
                            }
                        }
                    }
                }
                monitors.forEach { camera ->
                    val name = if (camera.id == SAMPLE_MONITOR) "Test monitor" else app.cameraName(camera.id)
                    Action("Close · $name",Icons.Rounded.Close,Modifier.fillMaxWidth()) { app.stopMonitor(camera.id) }
                }
                if (monitors.size > 1) Action("Close both",Icons.Rounded.Close,Modifier.fillMaxWidth()) {
                    app.stopMonitor()
                }
            }
        }
        TakeFocus(first)
    }
}
