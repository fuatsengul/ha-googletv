package org.hagoogletv

import android.app.Application
import android.content.Intent
import android.net.LocalServerSocket
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

class HomeApp : Application() {
    // A failed background task must not take down the dashboard, panel or monitor.
    // Release builds log only the type, because messages can contain stream URLs.
    private val failures = CoroutineExceptionHandler { _, e ->
        if (BuildConfig.DEBUG) Log.e("HaGoogleTv","Background task failed",e)
        else Log.e("HaGoogleTv","Background task failed: "+e.javaClass.name)
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + failures)
    private val vault by lazy { Vault(this) }
    private var data = JSONObject()
    private var account: Account? = null
    var link by mutableStateOf<Link?>(null)
        private set
    var online by mutableStateOf(false)
    var denied by mutableStateOf(false)
    var demoMode by mutableStateOf(false)
    private var reported by mutableStateOf(listOf<Thing>())
    private val lights = LightControls(scope,
        { id -> reported.find { it.id == id } },
        { toast("Light change not confirmed") },
        { if (!visible && !quick && monitors.isEmpty()) sync() })
    var hiddenCameras by mutableStateOf(emptySet<String>())
        private set
    val items by derivedStateOf { lights.display(visibleDevices(reported,hiddenCameras)) }
    fun cameraName(id: String) = reported.find { it.id == id }?.name ?: id
    fun hideCamera(id: String, hidden: Boolean) {
        if (!id.startsWith("camera.") || (hidden && id in floating)) return
        hiddenCameras = if (hidden) hiddenCameras + id else hiddenCameras - id
        data.put("hiddenCameras",JSONArray(hiddenCameras.toList()))
        save()
    }
    var pinsConfigured by mutableStateOf(false)
        private set
    var pins by mutableStateOf(listOf<String>())
        private set
    var liveCards by mutableStateOf(true)
        private set
    var server by mutableStateOf("")
    var busy by mutableStateOf(true)
    var issue by mutableStateOf("")
    var monitors by mutableStateOf(emptyList<Monitor>())
        private set
    val floating by derivedStateOf { monitors.map { it.id }.toSet() }
    var monitorRequest = 0L
        private set
    var managingMonitors by mutableStateOf(false)
    var detailOpen by mutableStateOf(false)
    var corner by mutableIntStateOf(0)
    var quick by mutableStateOf(false)
    var shortcut by mutableStateOf<ShortcutService?>(null)
    var learning by mutableStateOf(false)
    var learntKey by mutableIntStateOf(0)
    val shortcutCode get() = learntKey.takeIf { it > 0 } ?: shortcutKeys[shortcutIndex].second
    val shortcutName get() = shortcutKeys.find { it.second == shortcutCode }?.first ?: "Button $shortcutCode"
    fun assignShortcut(code: Int) {
        learntKey = code
        controls.edit().putInt("button",code).apply()
        learning = false
        toast("Shortcut saved · $shortcutName")
    }
    fun testMonitor() {
        if (monitors.isNotEmpty() || !startMonitor(SAMPLE_MONITOR)) return
        val request = monitorRequest
        scope.launch {
            delay(90_000)
            if (request == monitorRequest && SAMPLE_MONITOR in floating) stopMonitor(SAMPLE_MONITOR)
        }
    }
    private val controls by lazy { getSharedPreferences("controls",MODE_PRIVATE) }
    var shortcutIndex by mutableIntStateOf(0)
    fun nextShortcut() {
        learntKey = 0
        controls.edit().remove("button").apply()
        shortcutIndex = (shortcutIndex+1)%shortcutKeys.size
        controls.edit().putInt("shortcut",shortcutIndex).apply()
    }
    var visible by mutableStateOf(false)
    var setupCode by mutableStateOf("")
    var attempt by mutableIntStateOf(0)
    private var connection: Job? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val needsSession get() = visible || quick || monitors.isNotEmpty() || lights.busy
    private val idle = SessionIdle(scope) { if (!needsSession) disconnect() }
    private var setup: Job? = null
    private var listener: LocalServerSocket? = null
    private val disk = Dispatchers.IO.limitedParallelism(1)

    override fun onCreate() {
        super.onCreate()
        learntKey = controls.getInt("button",0)
        shortcutIndex = controls.getInt("shortcut",0).coerceIn(shortcutKeys.indices)
        scope.launch {
            try {
                data = withContext(disk) { vault.read() }
                if (data.has("server")) {
                    account = Account(data.getString("server"),data.getString("key"),data.getBoolean("personal"))
                    server = account!!.server
                    corner = data.optInt("corner").coerceIn(0,3)
                    pinsConfigured = data.has("pins")
                    val a = data.optJSONArray("pins") ?: JSONArray()
                    pins = (0 until a.length()).map { a.getString(it) }.distinct()
                    val hidden = data.optJSONArray("hiddenCameras") ?: JSONArray()
                    hiddenCameras = (0 until hidden.length()).map { hidden.getString(it) }.toSet()
                    liveCards = data.optBoolean("liveCards",true)
                    sync()
                }
            } catch (_: Exception) { issue = "Could not read the saved session. Please sign in again." }
            busy = false
        }
    }

    private fun save() {
        if (demoMode || account == null) return
        val copy = JSONObject(data.toString())
        scope.launch {
            try { withContext(disk) { vault.save(copy) } }
            catch (_: Exception) { toast("Unable to save on this TV") }
        }
    }

    fun toast(s: String) = Toast.makeText(this,s,Toast.LENGTH_SHORT).show()

    fun signIn(address: String, user: String, password: String) {
        if (busy || server.isNotEmpty()) return
        stopSetup()
        issue = ""
        val base = runCatching { serverAddress(address) }.getOrNull()
        if (base == null || password.isBlank()) {
            issue = "Enter the server URL including http:// or https:// and sign-in details."
            return
        }
        busy = true
        scope.launch {
            try {
                val a = withContext(Dispatchers.IO) { Account.login(base,user,password) }
                data = JSONObject().put("server",base).put("key",a.refresh).put("personal",a.personal)
                account = a
                server = base
                save()
                sync()
            } catch (_: Denied) {
                issue = "Sign-in failed. For MFA or single sign-on, use a long-lived token."
            } catch (_: Redirected) {
                issue = "The server redirected the request. Enter the final address, for example https:// instead of http://."
            } catch (_: Exception) { issue = "Cannot reach Home Assistant. Check the URL and network." }
            finally { busy = false }
        }
    }

    // Only opened on request during setup. ADB forwards a one-time abstract socket.
    // The app never listens on a LAN interface or accepts credentials from intents.
    fun startSetup() {
        if (server.isNotEmpty() || busy || setupCode.isNotEmpty()) return
        val code = SecureRandom().nextInt(90000000) + 10000000
        val socket = runCatching { LocalServerSocket("ha-google-tv-$code") }.getOrNull()
            ?: return toast("Unable to start pairing")
        listener = socket
        setupCode = code.toString()
        setup = scope.launch {
            try {
                val obj = withContext(Dispatchers.IO) {
                    socket.accept().use { client ->
                        check(client.peerCredentials.uid in listOf(0,2000))
                        client.soTimeout = 5000
                        val buf = ByteArray(8192)
                        var n = 0
                        while (n < buf.size) {
                            val size = client.inputStream.read(buf,n,buf.size-n)
                            if (size <= 0) break
                            n += size
                            if (buf[n-1] == 10.toByte()) break
                        }
                        check(n < buf.size)
                        JSONObject(String(buf,0,n,Charsets.UTF_8))
                    }
                }
                signIn(obj.getString("server"),obj.string("user"),obj.getString("secret"))
            } catch (_: Exception) { if (isActive) issue = "Pairing failed. Try again." }
            finally { if (listener === socket) stopSetup() }
        }
        scope.launch { delay(120_000); if (listener === socket) stopSetup() }
    }

    fun stopSetup() {
        setup?.cancel()
        setup = null
        setupCode = ""
        val old = listener
        listener = null
        if (old != null) scope.launch(Dispatchers.IO) { runCatching { old.close() } }
    }

    fun openDemo() {
        issue = ""
        stopSetup()
        demoMode = true
        server = "Sample home"
        reported = demo()
        pinsConfigured = true
        pins = items.take(6).map { it.id }
        online = true
    }

    fun signOut() {
        stopMonitor()
        val previous = account
        account = null
        sync()
        reported = emptyList()
        pinsConfigured = false
        pins = emptyList()
        hiddenCameras = emptySet()
        liveCards = true
        server = ""
        corner = 0
        data = JSONObject()
        demoMode = false
        denied = false
        online = false
        issue = ""
        if (previous != null) scope.launch {
            runCatching { withContext(disk) { vault.clear() } }
            runCatching { withContext(Dispatchers.IO) { previous.revoke() } }
                .onFailure { toast("Signed out locally. Revoke the session in Home Assistant.") }
        }
    }

    fun floatCamera(id: String): Boolean {
        if (!online || items.none { it.id == id && it.domain == "camera" && it.available }) {
            toast("Camera unavailable")
            return false
        }
        if (SAMPLE_MONITOR in floating) stopMonitor(SAMPLE_MONITOR)
        return startMonitor(id)
    }

    private fun startMonitor(id: String): Boolean {
        if (id in floating) return true
        val next = nextMonitor(monitors,id,corner,data.optJSONObject("layouts"))
        if (next == null) {
            toast("Close one floating camera first")
            return false
        }
        val request = monitorRequest + 1
        val intent = Intent(this,MonitorService::class.java).putExtra("request",request)
        try {
            startForegroundService(intent)
        } catch (_: Exception) {
            toast("Cannot start overlay")
            return false
        }
        monitorRequest = request
        monitors = monitors + next
        sync()
        return true
    }

    // Promote the service before stopping it, even on an immediate close.
    fun stopMonitor(id: String? = null) {
        monitors = if (id == null) emptyList() else monitors.filterNot { it.id == id }
        sync()
    }

    private fun updateMonitor(id: String, change: (Monitor) -> Monitor?) {
        val previous = monitors.find { it.id == id } ?: return
        val next = change(previous)
        if (previous == next) return
        if (next == null) stopMonitor(id)
        else monitors = monitors.map { if (it.id == id) next else it }
        if (id == SAMPLE_MONITOR) return
        val layouts = data.optJSONObject("layouts") ?: JSONObject()
        (next ?: previous.restart()).saveTo(layouts)
        data.put("layouts",layouts)
        save()
    }

    fun resizeMonitor(id: String, direction: Int) = updateMonitor(id) { it.resize(direction) }
    fun cycleMonitor(id: String) = updateMonitor(id) { it.advance() }

    private fun disconnect() {
        idle.cancel()
        lights.reset()
        connection?.cancel()
        connection = null
        link = null
        if (!demoMode) online = false
    }

    fun reconnect() {
        disconnect()
        sync()
    }

    // Skip the remaining back-off when the viewer opens the dashboard or the panel.
    fun retryNow() {
        sync()
        if (connection?.isActive == true && !online) wake.trySend(Unit)
    }

    fun sync() {
        val a = account ?: return disconnect()
        if (!needsSession) {
            if (connection?.isActive == true) idle.schedule()
            return
        }
        idle.cancel()
        if (connection?.isActive == true) return
        connection = scope.launch {
            var pause = 1500L
            denied = false
            while (isActive) {
                wake.tryReceive()
                try {
                    val token = withContext(Dispatchers.IO) { a.access() }
                    val client = Link(a,token) { next ->
                        reported = next
                        online = true
                        pause = 1500L
                    }
                    link = client
                    client.run()
                } catch (e: CancellationException) { throw e }
                catch (_: Denied) { denied = true; break }
                catch (_: Exception) { /* Network errors are retried, commands are not. */ }
                finally { if (isActive) { lights.reset(); online = false; link = null } }
                if (!needsSession) break
                withTimeoutOrNull(pause) { wake.receive() }
                if (!needsSession) break
                pause = minOf(pause*2,30_000L)
            }
        }
    }

    fun pin(id: String, editor: List<String> = emptyList()) {
        savePins(togglePin(pins,id,editor))
    }

    fun movePin(id: String, delta: Int) {
        savePins(reorderPins(pins, id, delta, items.map { it.id }.toSet()))
    }

    fun toggleLiveCards() {
        liveCards = !liveCards
        data.put("liveCards",liveCards)
        save()
    }

    private fun savePins(next: List<String>) {
        if (next == pins) return
        pinsConfigured = true
        pins = next
        data.put("pins",JSONArray(next))
        save()
    }

    fun changeCorner() {
        corner = (corner+1)%4
        data.put("corner",corner)
        save()
    }
    fun rtsp(id: String) = data.optJSONObject("rtsp")?.string(id).orEmpty()
    fun setRtsp(id: String, url: String) {
        val map = data.optJSONObject("rtsp") ?: JSONObject()
        if (url.isBlank()) map.remove(id) else map.put(id,url.trim())
        data.put("rtsp",map)
        attempt++
        save()
    }

    fun act(id: String, percent: Int? = null) {
        val t = items.find { it.id == id } ?: return
        if (!online || !t.available) return toast("Device unavailable")
        if (t.domain == "light" && !demoMode) {
            val client = link ?: return
            if (percent == null || t.dimmable)
                lights.submit(t,percent) { client.ask(it) }
            return
        }
        val cmd = runCatching { command(t,percent) }.getOrNull() ?: return toast("Not supported")
        if (demoMode) {
            if (t.scene) { toast("Sample scene activated"); return }
            reported = reported.map {
                if (it != t) it else t.copy(state = if (!t.on || percent != null) "on" else "off",
                    brightness = percent ?: t.brightness)
            }
            return
        }
        val c = link ?: return
        scope.launch {
            try {
                c.ask(cmd)
                if (t.scene) toast("Started ${t.name}")
            } catch (_: Exception) { toast("Action not confirmed. Check the device or permissions.") }
        }
    }
}
