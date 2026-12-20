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
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions

class MainActivity : ComponentActivity() {
    private val app get() = application as HomeApp
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Secure from the first frame. Composition relaxes this only for the demo and pairing code.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val scale = minOf(constraints.maxWidth/960f,constraints.maxHeight/540f)
                CompositionLocalProvider(LocalDensity provides Density(scale)) {
                    MaterialTheme(colorScheme = darkColorScheme(primary = Mint,background = CanvasColor)) {
                        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(
                            Color(0xff101722),CanvasColor,Color(0xff1f334a))))) {
                            val secure = !app.demoMode && (app.server.isNotEmpty() || app.setupCode.isEmpty())
                            LaunchedEffect(secure) {
                                if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                            }
                            if (app.server.isBlank()) Welcome(app)
                            else Dashboard(app)
                        }
                    }
                }
            }
        }
    }

    override fun onStart() { super.onStart(); app.visible = true; app.retryNow() }
    override fun onStop() { app.visible = false; app.stopSetup(); app.sync(); super.onStop() }
}

val Coral = Color(0xffff8678)
val Mint = Color(0xff89edd0)
val Muted = Color(0xffb4c0d3)
val Panel = Color(0xff202a3a)
val CanvasColor = Color(0xff0c1018)
val Sun = Color(0xffffd383)
val Ice = Color(0xff8acbff)
val Violet = Color(0xffc7b2ff)
val Ink = Color(0xff0d2028)
val White = Color(0xfff6f9ff)

@Composable
fun Label(s: String, size: Int = 15, color: Color = White, bold: Boolean = false,
          modifier: Modifier = Modifier, lines: Int = 1) {
    Text(s, modifier, fontSize = size.sp, color = color, lineHeight = (size*1.25).sp, maxLines = lines,
        overflow = TextOverflow.Ellipsis, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
}

@Composable
fun Tile(modifier: Modifier = Modifier, color: Color = Panel, radius: Int = 14,
         hold: (() -> Unit)? = null, click: () -> Unit, content: @Composable (Boolean) -> Unit) {
    var focus by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(radius.dp)
    Box(modifier.onFocusChanged { focus = it.isFocused }
        .clip(shape).background(color)
        .then(if (focus) Modifier.border(2.5.dp,White,shape) else Modifier)
        .combinedClickable(onClick = click,onLongClick = hold)) {
        content(focus)
    }
}

@Composable
fun Action(label: String, icon: ImageVector, modifier: Modifier = Modifier, primary: Boolean = false, click: () -> Unit) {
    Tile(modifier.height(38.dp),if (primary) Mint else Color(0xff263448),12,click = click) { hot ->
        Row(Modifier.fillMaxHeight().background(if (hot) White else Color.Transparent)
            .padding(horizontal = 12.dp),verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            val tint = if (primary || hot) Ink else White
            Icon(icon,null,Modifier.size(17.dp),tint)
            Label(label,13,tint,true)
        }
    }
}

@Composable
fun Field(label: String, value: String, secret: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value, change,Modifier.fillMaxWidth(),singleLine = true,
        label = { Text(label) },shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Uri),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
}

@Composable
fun TakeFocus(target: FocusRequester) {
    LaunchedEffect(target) { withFrameNanos {}; runCatching { target.requestFocus() } }
}

@Composable
private fun Welcome(app: HomeApp) {
    var manual by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf(false) }
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val pairing = app.setupCode.isNotEmpty()
    val first = remember(manual,pairing,app.busy) { FocusRequester() }
    BackHandler(manual || pairing) { manual = false; password = ""; app.stopSetup(); app.issue = "" }
    Row(Modifier.fillMaxSize().padding(horizontal = 62.dp),verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(54.dp)) {
        Column(Modifier.width(352.dp),verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Image(painterResource(R.drawable.icon),null,Modifier.size(64.dp).clip(RoundedCornerShape(19.dp)))
            Label("HA Google TV",35,White,true)
            Label("Your Home Assistant rooms, lights and cameras on the big screen.",19,Muted,lines = 3)
            Label("Independent community app",13,Mint,true)
        }
        Column(Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(Panel.copy(alpha=.74f))
            .padding(26.dp),verticalArrangement = Arrangement.spacedBy(11.dp)) {
            val mod = Modifier.focusRequester(first)
            when {
                app.busy -> Label("Connecting…",23)
                pairing -> {
                    Label("Connect from a computer",23,White,true)
                    Label("With ADB connected to this TV, run the setup tool from the project folder.",15,Muted,lines=3)
                    Label("python3 tools/pair.py",17,Mint,true)
                    Label(app.setupCode.chunked(4).joinToString("  "),42,White,true)
                    Label("This code expires in two minutes.",14,Muted)
                    Action("Cancel",Icons.Rounded.Close,mod) { app.stopSetup() }
                }
                manual -> {
                    Label(if (token) "Personal token" else "Home Assistant account",22,White,true)
                    Field("Server URL including http:// or https://",server) { server = it }
                    if (!token) Field("Username",user) { user = it }
                    Field(if (token) "Long-lived access token" else "Password",password,true) { password = it }
                    Label("Use HTTPS or a trusted private network. HTTP is unencrypted.",13,Sun,lines = 2)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Action("Sign in",Icons.Rounded.Login,mod,true) {
                            if (!token && user.isBlank()) app.issue = "Enter a username"
                            else { app.signIn(server,if (token) "" else user,password); password = "" }
                        }
                        Action(if (token) "Use password" else "Use token",Icons.Rounded.Key) {
                            token = !token; password = ""; app.issue = ""
                        }
                    }
                }
                else -> {
                    Label("Welcome",26,White,true)
                    Label("Connect your server or explore a sample home.",15,Muted,lines = 2)
                    Spacer(Modifier.height(6.dp))
                    Action("Sign in on TV",Icons.Rounded.Tv,mod.fillMaxWidth(),true) { manual = true }
                    Action("Connect from computer",Icons.Rounded.Computer,Modifier.fillMaxWidth()) { app.startSetup() }
                    Action("Explore demo",Icons.Rounded.Widgets,Modifier.fillMaxWidth()) { app.openDemo() }
                }
            }
            if (app.issue.isNotEmpty()) Label(app.issue,14,Sun,lines = 3)
        }
    }
    if (!app.busy) TakeFocus(first)
}
