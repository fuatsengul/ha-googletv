package org.hagoogletv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

fun message(type: String) = JSONObject().put("type",type)
private typealias Callback = (JSONObject) -> Unit

// Larger responses are refused rather than decoded. Camera stills are a few hundred KB.
private const val MAX_SNAPSHOT_BYTES = 12L * 1024 * 1024

// Largest power-of-two subsample that still keeps the image at least `target` pixels wide.
fun snapshotSample(width: Int, target: Int): Int {
    var sample = 1
    while (target > 0 && width / (sample * 2) >= target) sample *= 2
    return sample
}

// One socket per session. A dropped connection discards all outstanding requests.
// All dispatch and subscription mutations run on Main. Frames are parsed on OkHttp's
// reader thread and queued without a bound, so a busy UI thread never forces a reconnect.
class Link(val account: Account, val bearer: String, val update: (List<Thing>) -> Unit) {
    private val frames = Channel<JSONObject>(Channel.UNLIMITED)
    private val changed = Channel<Unit>(Channel.CONFLATED)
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
    // Home Assistant scales JPEG stills server-side when asked, which saves bandwidth and
    // decode time. The local subsample keeps memory bounded when a camera ignores the size.
    suspend fun snapshot(id: String, width: Int = 640): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val url = account.server.toHttpUrl().newBuilder().addPathSegments("api/camera_proxy")
                .addPathSegment(id).addQueryParameter("width",width.toString())
                .addQueryParameter("height",(width*9/16).toString()).build()
            val request = Request.Builder().url(url).header("Authorization","Bearer "+imageToken()).build()
            val call = http.newCall(request)
            call.timeout().timeout(6,java.util.concurrent.TimeUnit.SECONDS)
            val bytes = call.execute().use {
                if (!it.isSuccessful || it.body.contentLength() > MAX_SNAPSHOT_BYTES) return@withContext null
                val source = it.body.source()
                if (source.request(MAX_SNAPSHOT_BYTES + 1)) return@withContext null
                source.buffer.readByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply {
                inSampleSize = snapshotSample(bounds.outWidth,width)
            })
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
        catch (_: OutOfMemoryError) { null }
    }

    private var seq = 0
    private val registry = Registry()
    private val store = EntityStore()
    // Area-resolved copies, reused between publishes so unchanged entities keep their identity.
    private val located = mutableMapOf<String,Thing>()
    private var orderedIds: List<String>? = null
    private var received = false
    private fun changed() { changed.trySend(Unit) }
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
            response.optJSONArray("result")?.let { registry.read(kind,it); located.clear(); changed() }
        }
    }

    // subscribe_entities sends the full state once, then compact differences. That is far less
    // traffic than state_changed events, which repeat both old and new states with every attribute.
    private fun start() {
        subscribe(message("subscribe_entities")) { event ->
            if (event.string("type") == "error") throw Denied()
            var any = !received
            store.apply(event) { id, before, after ->
                any = true
                located.remove(id)
                if (before?.name != after?.name) orderedIds = null
            }
            received = true
            if (any) changed()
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
                val m = try { JSONObject(text) } catch (_: JSONException) { frames.close(); return }
                frames.trySend(m)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { frames.close() }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { frames.close() }
        })
        // Coalesce bursts of events into one publish. Sleeps while nothing changes.
        val publisher = launch {
            for (signal in changed) {
                delay(120)
                changed.tryReceive()
                if (!received) continue
                // A sensor tick or dimmer echo should not sort the whole home again.
                val ids = orderedIds ?: store.things.values.sortedBy { it.name.lowercase() }
                    .map { it.id }.also { orderedIds = it }
                update(ids.mapNotNull { id ->
                    located[id] ?: store.things[id]?.let(registry::locate)?.also { located[id] = it }
                })
            }
        }
        val timeout = launch { delay(25_000); if (!received) frames.close() }
        try {
            for (m in frames) {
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
            timeout.cancel(); publisher.cancel()
            socket.close(1000,null)
            frames.close(); changed.close()
            replies.values.toList().forEach { runCatching { it(JSONObject()) } }
            replies.clear(); events.clear()
        }
    }
}
