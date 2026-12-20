package org.hagoogletv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import okhttp3.*
import org.json.JSONObject
import java.io.IOException

fun message(type: String) = JSONObject().put("type",type)
private typealias Callback = (JSONObject) -> Unit

// One socket per session. A dropped connection discards all outstanding requests.
// All dispatch and subscription mutations run on Main. Parse large snapshots off Main.
class Link(val account: Account, val bearer: String, val update: (List<Thing>) -> Unit) {
    private val frames = Channel<String>(256)
    private lateinit var socket: WebSocket
    private val replies = mutableMapOf<Int,Callback>()
    private val events = mutableMapOf<Int,Callback>()
    private var imageAuth = bearer
    private var renewedAt = System.nanoTime()

    // Snapshot HTTP requests can outlive the access token used to open this socket.
    @Synchronized fun imageToken(): String {
        if (!account.personal && System.nanoTime() - renewedAt > 25 * 60 * 1_000_000_000L) {
            imageAuth = account.access()
            renewedAt = System.nanoTime()
        }
        return imageAuth
    }

    // Only the authenticated same-origin proxy is used. Do not cache images on disk.
    suspend fun snapshot(id: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url(account.server+"/api/camera_proxy/"+id)
                .header("Authorization","Bearer "+imageToken()).build()
            val call = http.newCall(request)
            call.timeout().timeout(6,java.util.concurrent.TimeUnit.SECONDS)
            call.execute().use {
                if (!it.isSuccessful) null else BitmapFactory.decodeStream(it.body.byteStream(),null,
                    BitmapFactory.Options().apply { inSampleSize = 2 })
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }

    private var seq = 0
    private val registry = Registry()
    private val states = mutableMapOf<String,Thing>()
    private var orderedIds: List<String>? = null
    private var dirty = false
    private var received = false
    private fun send(obj: JSONObject): Int {
        val id = ++seq
        if (!socket.send(obj.put("id",id).toString())) throw IOException()
        return id
    }

    suspend fun ask(obj: JSONObject): JSONObject {
        val id = send(obj)
        val reply = CompletableDeferred<JSONObject>()
        replies[id] = { reply.complete(it) }
        return try {
            val result = withTimeout(15_000) { reply.await() }
            if (!result.optBoolean("success")) throw IOException()
            result
        } finally { replies.remove(id) }
    }

    fun subscribe(obj: JSONObject, callback: Callback): Int {
        val id = send(obj)
        events[id] = callback
        replies[id] = { if (!it.optBoolean("success")) callback(message("error")) }
        return id
    }

    fun unsubscribe(id: Int) {
        if (events.remove(id) != null) {
            replies.remove(id)
            runCatching { send(message("unsubscribe_events").put("subscription",id)) }
        }
    }

    fun candidate(id: String, session: String, value: JSONObject) {
        runCatching { send(message("camera/webrtc/candidate").put("entity_id",id)
            .put("session_id",session).put("candidate",value)) }
    }

    private fun loadRegistry(kind: String) {
        val req = send(message("config/${kind}_registry/list"))
        replies[req] = { response ->
            response.optJSONArray("result")?.let { registry.read(kind,it); dirty = true }
        }
    }

    private fun start() {
        subscribe(message("subscribe_events").put("event_type","state_changed")) { event ->
            val data = event.optJSONObject("data") ?: return@subscribe
            val key = data.string("entity_id")
            val t = data.optJSONObject("new_state")?.let(::parseThing)
            if (t != null) {
                val previous = states.put(key,t)
                if (previous?.name != t.name) orderedIds = null
                if (previous != t) dirty = true
            } else if (states.remove(key) != null) {
                orderedIds = null
                dirty = true
            }
        }
        val req = send(message("get_states"))
        replies[req] = { result ->
            if (!result.optBoolean("success")) throw Denied()
            states.clear()
            orderedIds = null
            received = true
            for (row in result.getJSONArray("result").objects()) parseThing(row)?.let { states[it.id] = it }
            dirty = true
        }
        for (kind in listOf("area","device","entity")) {
            loadRegistry(kind)
            subscribe(message("subscribe_events").put("event_type","${kind}_registry_updated")) {
                if (it.has("data")) loadRegistry(kind)
            }
        }
    }

    suspend fun run(): Unit = coroutineScope {
        val request = Request.Builder().url(account.server+"/api/websocket").build()
        socket = http.newWebSocket(request,object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (frames.trySend(text).isFailure) frames.close()
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { frames.close() }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { frames.close() }
        })
        val ticker = launch {
            while (isActive) {
                delay(120)
                if (received && dirty) {
                    dirty = false
                    // A sensor tick or dimmer echo should not sort the whole home again.
                    val ids = orderedIds ?: states.values.sortedBy { it.name.lowercase() }
                        .map { it.id }.also { orderedIds = it }
                    update(ids.mapNotNull { states[it]?.let(registry::locate) })
                }
            }
        }
        val timeout = launch { delay(25_000); if (!received) frames.close() }
        try {
            for (raw in frames) {
                val m = withContext(Dispatchers.Default) { JSONObject(raw) }
                val id = m.optInt("id")
                when (m.string("type")) {
                    "auth_required" -> socket.send(message("auth").put("access_token",bearer).toString())
                    "auth_invalid" -> throw Denied()
                    "auth_ok" -> start()
                    "result" -> {
                        replies.remove(id)?.invoke(m)
                    }
                    "event" -> m.optJSONObject("event")?.let { events[id]?.invoke(it) }
                }
            }
        } finally {
            timeout.cancel(); ticker.cancel()
            socket.close(1000,null)
            frames.close()
            replies.values.toList().forEach { runCatching { it(JSONObject()) } }
            replies.clear(); events.clear()
        }
    }
}
