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
    Home("Overview",Icons.Rounded.Dashboard),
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
    var now by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) { while(true) { delay(5000); now = LocalTime.now() } }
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
private fun Nav(page: Page, request: FocusRequester, select: (Page) -> Unit, enter: () -> Unit) {
    Column(Modifier.width(178.dp).fillMaxHeight().background(Color(0x70060e17)).padding(16.dp,24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.padding(start=5.dp,bottom=18.dp),verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.icon),null,Modifier.size(33.dp).clip(RoundedCornerShape(9.dp)))
            Spacer(Modifier.width(9.dp))
            Label("HA Google TV",13,White,true)
        }
        Page.entries.forEach { tab ->
            if (tab == Page.Settings) Spacer(Modifier.weight(1f))
            val active = tab == page
            val mod = if (active) Modifier.focusRequester(request) else Modifier
            Tile(mod.fillMaxWidth().height(43.dp).onPreviewKeyEvent {
                if (it.key == Key.DirectionRight && it.type == KeyEventType.KeyDown) {
                    if (active) enter() else select(tab)
                    true
                } else false
            }, if (active) Color(0xff20413f) else Color.Transparent,12,click = {
                if (active) enter() else select(tab)
            }) { hot ->
                Row(Modifier.fillMaxSize().background(if (hot) White else Color.Transparent).padding(horizontal=13.dp),
                    verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val tint = if (hot) Ink else if (active) Mint else Muted
                    Icon(tab.icon,null,Modifier.size(20.dp),tint)
                    Label(tab.title,15,tint,hot || active)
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
    var fromNav by remember { mutableStateOf(true) }
    val rail = remember { FocusRequester() }
    val first = remember(page,group) { FocusRequester() }
    val grid = remember(page,group) { LazyGridState() }
    val scope = rememberCoroutineScope()
    val list = app.items
    val things = remember(list) { list.associateBy { it.id } }
    val detail = things[selected]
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
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.onFocusChanged { if (it.hasFocus) fromNav = true }.focusGroup()) {
                Nav(page,rail,::open,::enter)
            }
            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 32.dp)
                .onFocusChanged { if (it.hasFocus) fromNav = false }.focusGroup()) {
                Row(Modifier.fillMaxWidth().height(77.dp),verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val subtitle = when {
                            group != null -> page.title
                            page == Page.Home -> LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM"))
                            else -> "Home Assistant"
                        }
                        Label(subtitle.uppercase(),11,Mint,true)
                        Label(group ?: page.title,29,White,true)
                    }
                    if (app.monitor.isNotEmpty()) {
                        Action("Stop monitor",Icons.Rounded.Close) { app.stopMonitor() }
                        Spacer(Modifier.width(16.dp))
                    }
                    Clock(app)
                }
                val start = Modifier.focusRequester(first)
                if (page == Page.Settings) Preferences(app,start)
                else {
                    val groups = when (page) {
                        Page.Rooms -> list.groupBy { it.room.ifEmpty { "Unassigned" } }.toSortedMap()
                        Page.Sensors -> list.filter { it.sensor }.groupBy {
                            it.kind.ifEmpty { if (it.domain == "binary_sensor") "other_binary" else "other" }.label()
                        }.toSortedMap()
                        else -> emptyMap()
                    }
                    val cards = when (page) {
                        Page.Rooms,Page.Sensors -> groupContents(groups, group)
                        Page.Cameras -> list.filter { it.domain == "camera" }
                        Page.Lights -> list.filter { it.domain == "light" }
                        Page.Switches -> list.filter { it.switch }
                        Page.Scenes -> list.filter { it.scene }
                        else -> app.pins.mapNotNull { things[it] }.ifEmpty {
                            list.filter { it.available && (it.domain == "light" || it.kind in
                                listOf("temperature","humidity","carbon_dioxide","door","motion")) }
                                .distinctBy { it.domain+it.kind }.take(6)
                        }
                    }
                    val weather = list.firstOrNull { it.domain == "weather" && it.available }
                    val dashboard = page == Page.Home
                    val grouped = group == null && groups.isNotEmpty()
                    val empty = !dashboard && !grouped && cards.isEmpty()
                    LaunchedEffect(empty) { if (!empty && !fromNav && selected == null) enter() }
                    LazyVerticalGrid(GridCells.Fixed(3),state = grid,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 26.dp)) {
                        if (dashboard) {
                            item { Summary(start,Icons.Rounded.Lightbulb,Sun,"Lights on",
                                list.count { it.domain == "light" && it.on }.toString()) { open(Page.Lights) } }
                            item { Summary(Modifier,Icons.Rounded.Videocam,Mint,"Cameras",
                                list.count { it.domain == "camera" && it.available }.toString()) { open(Page.Cameras) } }
                            item { Summary(Modifier,Icons.Rounded.Cloud,Ice,weather?.state?.weatherLabel() ?: "Sensors",
                                weather?.temp?.ifBlank { "Weather" } ?: list.count { it.sensor }.toString()) {
                                if (weather != null) selected = weather.id else open(Page.Sensors)
                            } }
                            item(span = { GridItemSpan(3) }) {
                                Row(Modifier.fillMaxWidth().padding(top=10.dp,bottom=2.dp),verticalAlignment = Alignment.CenterVertically) {
                                    Label(if (app.pins.isEmpty()) "Suggested" else "Favourites",20,White,true,Modifier.weight(1f))
                                    Label("Hold OK to pin or unpin",13,Muted)
                                }
                            }
                        }
                        if (grouped) itemsIndexed(groups.keys.toList(), key = { _,name -> name }) { index, name ->
                            val rows = groups.getValue(name)
                            Tile((if (index==0) start else Modifier).height(102.dp),click = { group = name }) {
                                Column(Modifier.fillMaxSize().padding(15.dp),verticalArrangement = Arrangement.SpaceBetween) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(if (page==Page.Rooms) Icons.Rounded.MeetingRoom else rows.first().icon(),
                                            null,Modifier.size(22.dp),Mint)
                                        Spacer(Modifier.weight(1f))
                                        Label(rows.size.toString(),15,Muted,true)
                                    }
                                    Label(name,17,White,true)
                                }
                            }
                        }
                        itemsIndexed(cards,key = { _,t -> t.id }) { index,t ->
                            val mod = if (!dashboard && index==0) start else Modifier
                            val pin = { app.pin(t.id); app.toast(if (t.id in app.pins) "Pinned to Overview" else "Removed from Overview") }
                            if (page == Page.Cameras || (dashboard && t.domain == "camera" && app.liveCards)) Preview(app,t,mod,detail == null,dashboard,pin) { selected = t.id }
                            else DeviceCard(t,mod,t.id in app.pins,pin) {
                                if (t.domain == "light" && !t.dimmable && t.available) app.act(t.id)
                                else selected = t.id
                            }
                        }
                        if (empty || (dashboard && cards.isEmpty())) item(span = { GridItemSpan(3) }) {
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
        }
        if (detail != null) Details(app,detail,fullscreen,{ fullscreen = it },{ selected = null; fullscreen = false })
    }
}

@Composable
private fun Summary(mod: Modifier, icon: ImageVector, tint: Color, name: String, value: String, click: () -> Unit) {
    Tile(mod.height(88.dp),click=click) {
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(tint.copy(.20f),tint.copy(.035f)))).padding(16.dp)) {
            Column(Modifier.align(Alignment.BottomStart)) {
                Label(value,29,White,true)
                Label(name,14,tint,true)
            }
            Icon(icon,null,Modifier.size(32.dp).align(Alignment.TopEnd),tint)
        }
    }
}

@Composable
private fun DeviceCard(t: Thing, mod: Modifier, pinned: Boolean, hold: () -> Unit, click: () -> Unit) {
    Tile(mod.height(92.dp),hold = hold,click = click) {
        Column(Modifier.fillMaxSize().padding(10.dp),verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(t.icon(),null,Modifier.size(21.dp),t.tint())
                Label(t.value,15,t.tint(),true,Modifier.weight(1f))
                if (pinned) Icon(Icons.Rounded.Star,null,Modifier.size(14.dp),Sun)
            }
            Column {
                Label(t.name,16,White,true)
                Label(t.room.ifEmpty { t.domain.label() },13,Muted)
            }
        }
    }
}
