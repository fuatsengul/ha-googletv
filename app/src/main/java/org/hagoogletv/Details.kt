package org.hagoogletv

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.*
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun Preview(app: HomeApp,t: Thing,mod: Modifier,show: Boolean,hero: Boolean,hold: () -> Unit,autoPlay: Boolean = false,click: () -> Unit) {
    var image by remember(t.id) { mutableStateOf<Bitmap?>(null) }
    val link = app.link
    var focused by remember(t.id) { mutableStateOf(false) }
    var streaming by remember(t.id) { mutableStateOf(false) }
    var live by remember(t.id) { mutableStateOf(false) }
    val enabled = app.visible && app.online && t.available && show && !app.quick
    val play = (if (hero) autoPlay else focused) && enabled && app.liveCards && t.id !in app.floating &&
        app.monitors.size < MAX_MONITORS && link != null
    LaunchedEffect(play) {
        streaming = false
        live = false
        if (play) {
            delay(if (hero) 80 else 300)
            streaming = true
        }
    }
    LaunchedEffect(link,t.id,enabled,live) {
        image = null
        if (!enabled || live || link == null) return@LaunchedEffect
        while (isActive) {
            image = link.snapshot(t.id,if (hero) 960 else 640)
            delay(10_000)
        }
    }
    Tile(mod.onFocusChanged { focused = it.isFocused }.height(if (hero) 166.dp else 144.dp),hold = hold,click = click) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().height(if (hero) 166.dp else 105.dp).background(Color.Black.copy(.35f)),Alignment.Center) {
                if (streaming && play) key(link,t.id,app.attempt) {
                    AndroidView(factory = { CameraView(it).apply {
                        onLiveChanged = { live = it }
                        start(app,t.id)
                    } }, modifier = Modifier.fillMaxSize(),onRelease = {
                        it.onLiveChanged = null
                        it.stop()
                        live = false
                    },update = {})
                }
                val bitmap = image
                if (bitmap != null && !live) Image(bitmap.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale = ContentScale.Crop)
                else if (!streaming || !play) Icon(Icons.Rounded.Videocam,null,Modifier.size(34.dp),Muted)
                Label(if (t.id in app.floating) "Floating" else if (play && live) "● LIVE" else if (bitmap != null) "Snapshot" else t.value,11,White,true,Modifier.align(Alignment.TopStart)
                    .padding(9.dp).background(CanvasColor.copy(.85f),RoundedCornerShape(6.dp)).padding(6.dp,3.dp))
            }
            val shade = if (hero) Modifier.background(Brush.verticalGradient(
                listOf(Color.Transparent,Color.Black.copy(.88f)))) else Modifier
            Row(Modifier.fillMaxWidth().align(Alignment.BottomCenter).then(shade)
                .padding(horizontal = 11.dp,vertical = 8.dp),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Label(t.name,15,White,true,Modifier.weight(1f))
                if (t.id in app.pins) Icon(Icons.Rounded.Star,null,Modifier.size(16.dp),Sun)
            }
        }
    }
}

@Composable
fun Preferences(app: HomeApp, mod: Modifier) {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    var allowed by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    LaunchedEffect(app.visible) { allowed = Settings.canDrawOverlays(context) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Label(app.server,18,White,true)
        Label("Connection",14,Mint,true)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!app.demoMode) Action("Reconnect",Icons.Rounded.Refresh,mod) { app.reconnect() }
            Action(if (app.demoMode) "Exit demo" else "Sign out",Icons.Rounded.Logout,
                if (app.demoMode) mod else Modifier) {
                if (app.demoMode) app.signOut() else confirm = true
            }
        }
        HorizontalDivider(color=Muted.copy(.18f))
        Label("Floating cameras",14,Mint,true)
        Label("Float up to two cameras. Left/Right resizes. OK cycles through four corners, then Off. Choose the same corner to pair them.",15,Muted,lines=2)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Action("Default · "+corners[app.corner],Icons.Rounded.OpenWith) { app.changeCorner() }
            Action(if (allowed) "Overlay allowed" else "Allow overlay",Icons.Rounded.PictureInPicture) {
                requestOverlay(context)
            }
        }
        Action(if (app.liveCards) "Live camera cards · On" else "Live camera cards · Off",Icons.Rounded.Videocam) {
            app.toggleLiveCards()
        }
        if (app.hiddenCameras.isNotEmpty()) {
            Label("Hidden cameras",14,Mint,true)
            Label("Hidden only on this TV. Restoring a camera also restores its original pin.",13,Muted)
            for (id in app.hiddenCameras) key(id) {
                Action("Restore  ·  "+app.cameraName(id),Icons.Rounded.Visibility) {
                    app.hideCamera(id,false)
                }
            }
        }
        Label("TV shortcut",14,Mint,true)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Action("Key · "+app.shortcutName,Icons.Rounded.Tv) { app.nextShortcut() }
            Action(if (app.shortcut != null) "Shortcut enabled" else "Enable shortcut",Icons.Rounded.Tune) {
                runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    .onFailure { app.toast("Open Accessibility in TV settings") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Action("Learn button",Icons.Rounded.Gamepad) {
                if (app.shortcut == null) app.toast("Enable the shortcut in Accessibility first")
                else app.learning = true
            }
            Action("Open panel",Icons.Rounded.Dashboard) {
                app.shortcut?.preview() ?: app.toast("Enable the shortcut in Accessibility first")
            }
            if (app.monitors.isEmpty()) Action("Test monitor",Icons.Rounded.PictureInPicture) {
                if (Settings.canDrawOverlays(app)) app.testMonitor() else requestOverlay(context)
            }
        }
        Label("Enable HA Google TV shortcut under Accessibility for the side panel. Only the selected key is handled. No screen access or key recording.",13,Muted,lines=3)
        Label("Focus a camera for a silent live preview when live cards are enabled. Press OK to open it.",14,Muted,lines=2)
        Label("HA Google TV   /   ${BuildConfig.VERSION_NAME}    ·    PolyForm Noncommercial 1.0.0",12,Muted)
    }
    if (app.learning) {
        DisposableEffect(Unit) { onDispose { app.learning = false } }
        LaunchedEffect(app.visible) {
            if (app.visible) delay(45_000)
            if (app.learning) {
                app.learning = false
                app.toast("No supported button received. Try a colour key.")
            }
        }
        Dialog(onDismissRequest = { app.learning = false }) {
            Column(Modifier.background(Panel,RoundedCornerShape(18.dp)).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Label("Press a TV button",20,White,true)
                Label("Press TV, Guide, Input or a colour button once. If your TV reserves it, try a different button.",15,Muted,lines = 5)
                Label("Back to cancel · 45 seconds",14,Mint)
            }
        }
    }
    if (confirm) Dialog(onDismissRequest = { confirm = false }) {
        val first = remember { FocusRequester() }
        Column(Modifier.background(Panel,RoundedCornerShape(18.dp)).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Label("Sign out of this TV?",19,White,true)
            Label("This removes local favourites, saved camera addresses and sign-in details.",14,Muted,lines=4)
            Action("Cancel",Icons.Rounded.Close,Modifier.focusRequester(first)) { confirm = false }
            Action("Sign out",Icons.Rounded.Logout) { app.signOut() }
        }
        TakeFocus(first)
    }
}

private fun requestOverlay(context: android.content.Context) {
    runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        android.net.Uri.parse("package:"+context.packageName))) }.onFailure {
        (context.applicationContext as HomeApp).toast("Open Special app access in TV settings")
    }
}

@Composable
fun Details(app: HomeApp,t: Thing,full: Boolean,expand: (Boolean) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val camera = t.domain == "camera"
    var edit by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var audio by remember { mutableStateOf(false) }
    val first = remember(edit,full) { FocusRequester() }
    val mod = Modifier.focusRequester(first)
    val watching = t.id in app.floating
    val atLimit = !watching && app.monitors.size >= MAX_MONITORS
    fun dismiss() {
        when {
            full -> expand(false)
            edit -> edit = false
            else -> close()
        }
    }
    Dialog(onDismissRequest = ::dismiss,properties = DialogProperties(usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(CanvasColor.copy(.88f)),Alignment.Center) {
            Column(if (full) Modifier.fillMaxSize().background(Color.Black) else
                Modifier.width(if (camera) 660.dp else 490.dp).background(Panel,RoundedCornerShape(22.dp)).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!full) {
                    Label(t.room.ifBlank { t.domain.label() }.uppercase(),12,Mint,true)
                    Label(t.name,23,White,true)
                }
                if (edit) {
                    Label("Optional RTSP override for this TV. Leave empty to use Home Assistant WebRTC or HLS.",15,Muted,lines=2)
                    Field("RTSP address",url,true) { url = it }
                    Action("Save",Icons.Rounded.Check,mod) {
                        val uri = android.net.Uri.parse(url.trim())
                        if (url.isNotBlank() && (uri.scheme != "rtsp" || uri.host.isNullOrBlank()))
                            app.toast("Enter an rtsp:// address")
                        else { app.setRtsp(t.id,url); edit = false; url = "" }
                    }
                } else if (camera) {
                    Box(if (full) Modifier.fillMaxSize().focusRequester(first).clickable { expand(false) }
                        else Modifier.fillMaxWidth().height(258.dp).clip(RoundedCornerShape(12.dp)),Alignment.Center) {
                        if (watching) Label("Already floating · Manage to resize or move",16,Muted)
                        else if (atLimit) Label("Both windows are in use. Close one to watch this feed.",16,Muted)
                        else if (app.visible && !app.quick) key(app.link,app.online,app.attempt,audio) {
                            AndroidView(factory = { CameraView(it).apply { start(app,t.id,audio) } },
                                modifier = Modifier.fillMaxSize(),onRelease = { it.stop() },update = {})
                        }
                    }
                    if (!full) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (watching || atLimit) Action("Manage",Icons.Rounded.Tune,mod,true) {
                                close()
                                app.managingMonitors = true
                            } else Action("Full screen",Icons.Rounded.Fullscreen,mod,true) { expand(true) }
                            if (!atLimit) Action(if (watching) "Stop monitor" else "Float",Icons.Rounded.PictureInPicture) {
                                when {
                                    watching -> { app.stopMonitor(t.id); close() }
                                    !Settings.canDrawOverlays(app) -> requestOverlay(context)
                                    !app.online || !t.available -> app.toast("Camera unavailable")
                                    else -> {
                                        if (app.floatCamera(t.id)) close()
                                    }
                                }
                            }
                            if (!watching && !atLimit) Action(if (audio) "Mute" else "Audio",if (audio) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp) { audio = !audio }
                            if (!app.demoMode && !watching) Action("Source",Icons.Rounded.Settings) {
                                url = app.rtsp(t.id); edit = true
                            }
                            if (!watching) Action("Hide",Icons.Rounded.VisibilityOff) {
                                app.hideCamera(t.id,true)
                                close()
                                app.toast("Hidden on this TV. Restore in Settings.")
                            }
                        }
                    }
                } else {
                    Label(t.value,27,t.tint(),true,lines = 2)
                    val stamp = remember(t.updated) {
                        runCatching { Instant.parse(t.updated).atZone(ZoneId.systemDefault())
                            .format(DateTimeFormatter.ofPattern("d MMM · HH:mm")) }.getOrNull()
                    }
                    if (stamp != null) Label("Updated $stamp",14,Muted)
                    Label(t.id,13,Muted)
                    val canAct = app.online && t.available && (t.domain == "light" || t.scene || t.switch)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (canAct) Action(if (t.scene) "Run now" else if (t.on) "Turn off" else "Turn on",
                            Icons.Rounded.PowerSettingsNew,mod,true) { app.act(t.id); close() }
                        Action(if (t.id in app.pins) "Unpin" else "Pin",Icons.Rounded.Star,
                            if (canAct) Modifier else mod) { app.pin(t.id); close() }
                        Action("Back",Icons.Rounded.ArrowBack) { close() }
                    }
                }
            }
        }
        TakeFocus(first)
    }
}
