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
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import androidx.compose.ui.input.key.*

enum class Page(val title: String, val icon: ImageVector) {
    Home("Home",Icons.Rounded.Home),
    Rooms("Rooms",Icons.Rounded.MeetingRoom),
    Cameras("Cameras",Icons.Rounded.Videocam),
    Lights("Lights",Icons.Rounded.Lightbulb),
    Sensors("Sensors",Icons.Rounded.Sensors),
    Switches("Switches",Icons.Rounded.PowerSettingsNew),
    Scenes("Scenes",Icons.Rounded.AutoAwesome),
    Settings("Settings",Icons.Rounded.Settings)
}

fun Thing.icon() = when (domain) {
    "light" -> Icons.Rounded.Lightbulb
    "camera" -> Icons.Rounded.Videocam
    "cover" -> Icons.Rounded.Blinds
    "lock" -> Icons.Rounded.Lock
    "weather" -> Icons.Rounded.Cloud
    "climate" -> Icons.Rounded.Thermostat
    "scene","script" -> Icons.Rounded.AutoAwesome
    "input_boolean","switch" -> Icons.Rounded.PowerSettingsNew
    else -> when (kind) {
        "temperature" -> Icons.Rounded.Thermostat
        "humidity" -> Icons.Rounded.WaterDrop
        "battery" -> Icons.Rounded.BatteryFull
        "door","window","opening" -> Icons.Rounded.DoorFront
        "power","energy" -> Icons.Rounded.Bolt
        "carbon_dioxide","pm25" -> Icons.Rounded.Air
        "motion","occupancy" -> Icons.Rounded.DirectionsWalk
        else -> Icons.Rounded.Sensors
    }
}
fun Thing.tint() = when {
    !available -> Muted
    domain == "light" && on -> Sun
    domain == "camera" || switch && on -> Mint
    scene -> Violet
    sensor -> Ice
    else -> Muted
}

@Composable
private fun Clock(app: HomeApp) {
    var now by remember { mutableStateOf(LocalTime.now().withSecond(0).withNano(0)) }
    // Wake once per minute, just after it turns over.
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_050L - System.currentTimeMillis() % 60_000L)
            now = LocalTime.now().withSecond(0).withNano(0)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Box(Modifier.size(7.dp).background(if (app.online) Mint else Sun,CircleShape))
        Label(when {
            app.demoMode -> "Demo"
            app.denied -> "Sign in again"
            app.online -> "Connected"
            else -> "Reconnecting"
        },13,Muted)
        Spacer(Modifier.width(6.dp))
        Label(now.format(DateTimeFormatter.ofPattern("HH:mm")),20,White,true)
    }
}

@Composable
private fun Nav(page: Page, expanded: Boolean, request: FocusRequester, select: (Page) -> Unit, enter: () -> Unit) {
    Column(Modifier.width(if (expanded) 163.dp else 58.dp).fillMaxHeight()
        .background(if (expanded) Color(0xfa131d2c) else CanvasColor).padding(10.dp,18.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(Modifier.height(42.dp).padding(start=4.dp),verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.icon),null,Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)))
            if (expanded) Label("HA Google TV",13,White,true,Modifier.padding(start=9.dp))
        }
        Page.entries.forEach { tab ->
            if (tab == Page.Settings) Spacer(Modifier.weight(1f))
            val active = tab == page
            val mod = if (active) Modifier.focusRequester(request) else Modifier
            Tile(mod.fillMaxWidth().height(38.dp).onPreviewKeyEvent {
                if (it.key == Key.DirectionRight && it.type == KeyEventType.KeyDown) {
                    if (active) enter() else select(tab)
                    true
                } else false
            }, if (active) Color(0xff33435b) else Color.Transparent,12,click = {
                if (active) enter() else select(tab)
            }) { hot ->
                Row(Modifier.fillMaxSize().background(if (hot) White else Color.Transparent).padding(horizontal=9.dp),
                    verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val tint = if (hot) Ink else if (active) Coral else Muted
                    Icon(tab.icon,tab.title,Modifier.size(20.dp),tint)
                    if (expanded) Label(tab.title,14,tint,hot || active)
                }
            }
        }
    }
}

@Composable
fun Dashboard(app: HomeApp) {
    var page by remember { mutableStateOf(Page.Home) }
    var group by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var fullscreen by remember { mutableStateOf(false) }
    var fromNav by remember { mutableStateOf(false) }
    var initialFocus by remember { mutableStateOf(true) }
    val rail = remember { FocusRequester() }
    val first = remember(page,group) { FocusRequester() }
    val grid = remember(page,group) { LazyGridState() }
    val scope = rememberCoroutineScope()
    val list = app.items
    val things = remember(list) { list.associateBy { it.id } }
    val detail = things[selected]
    DisposableEffect(detail?.id) {
        app.detailOpen = detail != null
        onDispose { app.detailOpen = false }
    }
    DisposableEffect(Unit) {
        onDispose { app.managingMonitors = false }
    }
    fun enter() {
        scope.launch {
            if (grid.firstVisibleItemIndex != 0) grid.scrollToItem(0)
            withFrameNanos {}
            runCatching { first.requestFocus() }
        }
    }
    fun open(tab: Page) { fromNav = false; page = tab; group = null }
    fun back() {
        when {
            fullscreen -> fullscreen = false
            selected != null -> selected = null
            group != null -> group = null
            !fromNav -> rail.requestFocus()
            page != Page.Home -> { page = Page.Home; fromNav = true }
        }
    }
    BackHandler(fullscreen || selected != null || group != null || !fromNav || page != Page.Home) { back() }
    LaunchedEffect(page,group) {
        if (fromNav) { withFrameNanos {}; rail.requestFocus() } else enter()
    }
    LaunchedEffect(detail) { if (detail == null) { selected = null; fullscreen = false } }
    // Loading the first snapshot can replace the temporary summary with camera cards.
    // Re-establish focus once, unless the viewer has already started navigating.
    LaunchedEffect(list.isNotEmpty()) {
        if (initialFocus && list.isNotEmpty()) {
            withFrameNanos {}
            if (initialFocus) {
                initialFocus = false
                runCatching { first.requestFocus() }
            }
        }
    }
    Box(Modifier.fillMaxSize().onPreviewKeyEvent { initialFocus = false; false }) {
        Column(Modifier.fillMaxSize().padding(start=80.dp,end=24.dp)
            .onFocusChanged { if (it.hasFocus) fromNav = false }.focusGroup()) {
            Row(Modifier.fillMaxWidth().height(66.dp),verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val subtitle = when {
                        group != null -> page.title
                        page == Page.Home -> LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM"))
                        else -> "Home Assistant"
                    }
                    Label(subtitle.uppercase(),10,Coral,true)
                    Label(group ?: page.title,24,White,true)
                }
                if (app.monitors.isNotEmpty()) {
                    Action("Floating · ${app.monitors.size}",Icons.Rounded.PictureInPicture) {
                        app.managingMonitors = true
                    }
                    Spacer(Modifier.width(16.dp))
                }
                Clock(app)
            }
            val start = Modifier.focusRequester(first)
            if (page == Page.Settings) Preferences(app,start)
            else {
                // Sensor updates arrive several times a second. Only regroup when the list changes.
                val groups = remember(list,page) {
                    when (page) {
                        Page.Rooms -> list.groupBy { it.room.ifEmpty { "Unassigned" } }.toSortedMap()
                        Page.Sensors -> list.filter { it.sensor }.groupBy {
                            it.kind.ifEmpty { if (it.domain == "binary_sensor") "other_binary" else "other" }.label()
                        }.toSortedMap()
                        else -> emptyMap()
                    }
                }
                val dashboard = page == Page.Home
                val overview = remember(list,app.pins,app.liveCards) { overviewItems(list,app.pins,app.liveCards) }
                val topVisible by remember(grid) { derivedStateOf { grid.firstVisibleItemIndex == 0 } }
                val cards = remember(list,page,group,groups,overview) {
                    when (page) {
                        Page.Rooms,Page.Sensors -> groupContents(groups, group)
                        Page.Cameras -> list.filter { it.domain == "camera" }
                        Page.Lights -> list.filter { it.domain == "light" }
                        Page.Switches -> list.filter { it.switch }
                        Page.Scenes -> list.filter { it.scene }
                        else -> overview.devices
                    }
                }
                val weather = remember(list) { list.firstOrNull { it.domain == "weather" && it.available } }
                val columns = if (dashboard || page == Page.Lights || page == Page.Switches) 4 else 3
                val grouped = group == null && groups.isNotEmpty()
                val empty = !dashboard && !grouped && cards.isEmpty()
                LaunchedEffect(empty) { if (!empty && !fromNav && selected == null) enter() }
                LazyVerticalGrid(GridCells.Fixed(columns),state = grid,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 26.dp)) {
                    if (dashboard) {
                        item(key = "overview",span = { GridItemSpan(columns) }) {
                            OverviewTop(app,overview.cameras,list,weather,start,topVisible && detail?.domain != "camera",::open) { selected = it }
                        }
                        item(key = "section",span = { GridItemSpan(columns) }) {
                            Row(Modifier.fillMaxWidth().padding(top=5.dp),verticalAlignment = Alignment.CenterVertically) {
                                Label(if (overview.suggested) "Suggested" else "Favourites",17,White,true,Modifier.weight(1f))
                                Label(if (overview.cameras.isEmpty() && app.liveCards) "Hold OK on a camera to pin it here"
                                    else "OK for controls    ·    Hold OK to pin or unpin",12,Muted)
                            }
                        }
                    }
                    if (grouped) itemsIndexed(groups.keys.toList(), key = { _,name -> name }) { index, name ->
                        val rows = groups.getValue(name)
                        Tile((if (index==0) start else Modifier).height(76.dp),click = { group = name }) {
                            Column(Modifier.fillMaxSize().padding(10.dp),verticalArrangement = Arrangement.SpaceBetween) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(if (page==Page.Rooms) Icons.Rounded.MeetingRoom else rows.first().icon(),
                                        null,Modifier.size(22.dp),Mint)
                                    Spacer(Modifier.weight(1f))
                                    Label(rows.size.toString(),15,Muted,true)
                                }
                                Label(name,14,White,true)
                            }
                        }
                    }
                    itemsIndexed(cards,key = { _,t -> t.id }) { index,t ->
                        val mod = if (!dashboard && index==0) start else Modifier
                        val pin = { app.pin(t.id); app.toast(if (t.id in app.pins) "Pinned to Home" else "Removed from Home") }
                        if (page == Page.Cameras) Preview(app,t,mod,detail == null,false,pin) { selected = t.id }
                        else DeviceCard(t,mod,t.id in app.pins,pin) { selected = t.id }
                    }
                    if (empty || (dashboard && cards.isEmpty())) item(span = { GridItemSpan(columns) }) {
                        Column(Modifier.padding(vertical=24.dp),verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Label(when {
                                app.denied -> "Sign-in expired. Sign out in Settings and reconnect."
                                !app.online -> "Waiting for Home Assistant…"
                                else -> "No matching devices. Hold OK on a device to pin it."
                            },16,Muted)
                            Action("Settings",Icons.Rounded.Settings,if (empty) start else Modifier) { open(Page.Settings) }
                        }
                    }
                }
            }
        }
        // Like the playback app, the rail expands over content without shifting the grid.
        Box(Modifier.onFocusChanged { if (it.hasFocus) fromNav = true }.focusGroup()) {
            Nav(page,fromNav,rail,::open,::enter)
        }
        if (app.managingMonitors) MonitorControls(app)
        if (detail != null) {
            if (detail.domain == "light" && detail.available) LightPad(app,detail) { selected = null }
            else Details(app,detail,fullscreen,{ fullscreen = it },{ selected = null; fullscreen = false })
        }
    }
}

@Composable
private fun OverviewTop(app: HomeApp, cameras: List<Thing>, list: List<Thing>, weather: Thing?,
                        first: Modifier, show: Boolean, open: (Page) -> Unit, select: (String) -> Unit) {
    val live = previewIds(cameras.filter { it.available }.map { it.id },null,app.floating)
    val hasCameras = cameras.isNotEmpty()
    val lights = list.count { it.domain == "light" && it.on }
    val count = list.count { it.domain == "camera" && it.available }
    val stats: @Composable (Modifier) -> Unit = { size ->
        Summary(if (!hasCameras) size.then(first) else size,Icons.Rounded.Lightbulb,Sun,
            "Lights on",lights.toString()) { open(Page.Lights) }
        Summary(size,Icons.Rounded.Videocam,Mint,"Cameras",count.toString()) { open(Page.Cameras) }
        Summary(size,Icons.Rounded.Cloud,Ice,weather?.state?.weatherLabel() ?: "Sensors",
            weather?.temp?.ifBlank { "Weather" } ?: list.count { it.sensor }.toString()) {
            if (weather != null) select(weather.id) else open(Page.Sensors)
        }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!hasCameras) stats(Modifier.weight(1f).height(48.dp))
        else {
            cameras.forEachIndexed { index,t ->
                key(t.id) {
                    val mod = Modifier.weight(1f).then(if (index == 0) first else Modifier)
                    Preview(app,t,mod,show,true,{
                        app.pin(t.id)
                        app.toast("Removed from Home")
                    },autoPlay = t.id in live) { select(t.id) }
                }
            }
            Column(Modifier.width(if (cameras.size == 1) 310.dp else 232.dp).height(166.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                stats(Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

@Composable
private fun Summary(mod: Modifier, icon: ImageVector, tint: Color, name: String, value: String, click: () -> Unit) {
    Tile(mod,Panel,11,click=click) {
        Row(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(tint.copy(.10f),Color.Transparent)))
            .padding(horizontal=13.dp),verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Icon(icon,null,Modifier.size(18.dp),tint)
            Label(name,13,White,true,Modifier.weight(1f))
            Label(value,16,tint,true)
        }
    }
}

@Composable
private fun DeviceCard(t: Thing, mod: Modifier, pinned: Boolean, hold: () -> Unit, click: () -> Unit) {
    val lit = t.domain == "light" && t.on
    val level = t.dimLevel
    Tile(mod.height(65.dp),if (lit) Color(0xff352e26) else Panel,11,hold,click) {
        Box(Modifier.fillMaxSize()) {
            if (level != null && level > 0) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(level / 100f).background(Sun.copy(.14f)))
            }
            Column(Modifier.fillMaxSize().padding(11.dp,9.dp),verticalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(t.icon(),null,Modifier.size(16.dp),t.tint())
                    Label(if (lit && level != null) "$level%" else t.value,12,t.tint(),true,Modifier.weight(1f))
                    if (t.room.isNotEmpty()) Label(t.room,10,Muted,modifier = Modifier.widthIn(max = 74.dp))
                    if (pinned) Icon(Icons.Rounded.Star,null,Modifier.size(12.dp),Sun)
                }
                Label(t.name,14,White,true)
            }
        }
    }
}
