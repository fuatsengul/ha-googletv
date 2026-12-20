package org.hagoogletv

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.*
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.webrtc.SurfaceViewRenderer

// Back off when a feed keeps failing so a misconfigured camera does not flood
// Home Assistant and go2rtc with offers. A feed that delivered frames resets it.
fun retryDelay(failures: Int): Long = (2400L shl (failures - 1).coerceIn(0,4)).coerceAtMost(30_000L)

class CameraView(context: Context) : FrameLayout(context) {
    private val notice = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(13,23,33))
    }
    var onLiveChanged: ((Boolean) -> Unit)? = null
    private var watch: Job? = null
    private var rtc: Rtc? = null
    private var player: ExoPlayer? = null
    @Volatile private var last = 0L
    @Volatile private var generation = 0

    init {
        setBackgroundColor(Color.BLACK)
        addView(notice)
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
    }
    fun stop() {
        onLiveChanged?.invoke(false)
        watch?.cancel()
        watch = null
        release()
    }

    private fun release() {
        generation++
        rtc?.close()
        rtc = null
        player?.release()
        player = null
        if (childCount > 1) removeViewAt(0)
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun start(app: HomeApp, id: String, audio: Boolean = false) {
        stop()
        notice.visibility = View.VISIBLE
        if (onLiveChanged != null) notice.textSize = 12f
        notice.text = "Connecting…"
        if (id == SAMPLE_MONITOR) {
            watch = app.scope.launch {
                while (isActive) {
                    notice.setTextColor(Color.rgb(137,237,208))
                    notice.text = "Test monitor   ·   " + java.time.LocalTime.now()
                        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
                    delay(500)
                }
            }
            return
        }
        if (app.demoMode) { notice.text = "Sample camera  •  Demo"; return }
        val link = app.link
        if (link == null || !app.online) { notice.text = "Camera offline"; return }
        watch = app.scope.launch {
            val direct = app.rtsp(id)
            val types = runCatching {
                val r = link.ask(message("camera/capabilities").put("entity_id",id))
                val arr = r.getJSONObject("result").getJSONArray("frontend_stream_types")
                (0 until arr.length()).map { arr.getString(it) }
            }.getOrDefault(listOf("web_rtc","hls"))
            val routes = if (direct.isNotBlank()) listOf("rtsp") else
                listOf("web_rtc","hls").filter { it in types }.ifEmpty { listOf("hls") }
            var i = 0
            var failures = 0
            while (isActive) {
                val route = routes[i++ % routes.size]
                last = 0
                val token = generation
                var failed = false
                val fail = { if (token == generation) failed = true }
                val frame: () -> Unit = { if (generation == token) last = SystemClock.elapsedRealtime() }
                try {
                    notice.text = if (i == 1) "Connecting…" else "Reconnecting…"
                    if (route == "web_rtc") {
                        val renderer = SurfaceViewRenderer(context)
                        addView(renderer,0)
                        rtc = Rtc(link,id,renderer,audio,frame,fail)
                        rtc!!.start()
                    } else {
                        val media = if (route == "rtsp") {
                            RtspMediaSource.Factory().setForceUseRtpTcp(true)
                                .createMediaSource(MediaItem.fromUri(direct))
                        } else {
                            val result = link.ask(message("camera/stream").put("entity_id",id).put("format","hls"))
                            val base = link.account.server.toHttpUrl()
                            val url = checkNotNull(base.resolve(result.getJSONObject("result").getString("url")))
                            require(url.scheme == base.scheme && url.host == base.host && url.port == base.port)
                            // HA returns a signed playlist URL. Never forward the bearer to a playlist host.
                            HlsMediaSource.Factory(OkHttpDataSource.Factory(http))
                                .createMediaSource(MediaItem.fromUri(url.toString()))
                        }
                        val exo = ExoPlayer.Builder(context).build()
                        player = exo
                        addView(PlayerView(context).also { it.useController = false; it.player = exo },0)
                        exo.volume = if (audio) 1f else 0f
                        exo.addListener(object : Player.Listener {
                            override fun onPlayerError(error: PlaybackException) { fail() }
                        })
                        exo.setVideoFrameMetadataListener { _,_,_,_ -> frame() }
                        exo.setMediaSource(media)
                        exo.prepare()
                        exo.play()
                    }
                    val started = SystemClock.elapsedRealtime()
                    while (!failed) {
                        delay(250)
                        val tick = last
                        if (SystemClock.elapsedRealtime() - (if (tick == 0L) started else tick) >
                            (if (tick == 0L) 16_000 else 5_000)) break
                        if (tick != 0L && notice.visibility != View.GONE) {
                            notice.visibility = View.GONE
                            onLiveChanged?.invoke(true)
                        }
                    }
                } catch (_: TimeoutCancellationException) { /* Try the next stream route. */ }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* Camera URLs and stream errors may contain secrets. */ }
                catch (_: LinkageError) { /* The native WebRTC library is unavailable on this TV. */ }
                finally { if (token == generation) release() }
                failures = if (last != 0L) 1 else failures + 1
                onLiveChanged?.invoke(false)
                notice.text = "Feed lost · Retrying…"
                notice.visibility = View.VISIBLE
                delay(retryDelay(failures))
            }
        }
    }
}

const val SAMPLE_MONITOR = "local_test_pattern"
val corners = listOf("Top right","Bottom right","Bottom left","Top left")
class MonitorService : Service() {
    private val app get() = application as HomeApp
    private val wm get() = getSystemService(WindowManager::class.java)
    private var view: CameraView? = null
    private var observer: Job? = null
    private var shown = ""
    override fun onBind(intent: Intent?): IBinder? = null

    private fun promote() {
        val channel = "monitor"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel,"Camera monitor",NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this,0,Intent(this,javaClass).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        startForeground(1,Notification.Builder(this,channel).setSmallIcon(R.drawable.icon)
            .setContentTitle("Camera monitor active").setOngoing(true)
            .addAction(Notification.Action.Builder(null,"Stop",stop).build()).build())
    }

    // Android kills the app if a service started with startForegroundService() stops before
    // calling startForeground(), so promote first and only then decide whether to stay.
    // stopSelf(startId) keeps the service when a newer float request is already queued.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val promoted = runCatching { promote() }.isSuccess
        if (intent?.action == "stop" || !promoted || !Settings.canDrawOverlays(this)) app.monitor = ""
        if (app.monitor.isEmpty()) {
            if (!promoted) app.toast("Unable to display camera over other apps")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            observer?.cancel()
            val camera = view ?: CameraView(this).also {
                wm.addView(it,params())
                view = it
            }
            observer = app.scope.launch {
                try {
                    overlayState { listOf(app.link,app.online,app.monitor,app.attempt,app.corner,app.visible,app.quick) }.collectLatest {
                        if (app.monitor.isEmpty()) { stopSelf(startId); return@collectLatest }
                        wm.updateViewLayout(camera,params())
                        if (camera.tag != it.take(4)) {
                            camera.tag = it.take(4)
                            shown = app.monitor
                            camera.start(app,app.monitor)
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { app.toast("Camera overlay closed"); app.monitor = ""; stopSelf() }
            }
        } catch (_: Exception) { app.toast("Unable to display camera over other apps"); app.monitor = ""; stopSelf() }
        return START_NOT_STICKY
    }

    private fun params(): WindowManager.LayoutParams {
        val width = resources.displayMetrics.widthPixels * 28/100
        return WindowManager.LayoutParams(width,width*9/16,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_SECURE,PixelFormat.OPAQUE).apply {
            gravity = listOf(Gravity.TOP or Gravity.END,Gravity.BOTTOM or Gravity.END,
                Gravity.BOTTOM or Gravity.START,Gravity.TOP or Gravity.START)[if (app.quick && app.corner < 2) 3-app.corner else if (app.visible && !app.quick) 1 else app.corner]
            x = width/18
            y = width/18
            title = "HA camera monitor"
        }
    }
    override fun onDestroy() {
        observer?.cancel()
        view?.let { it.stop(); runCatching { wm.removeViewImmediate(it) } }
        view = null
        // A newer float request may already be queued for a fresh instance. Leave it alone.
        if (shown.isNotEmpty() && app.monitor == shown) app.monitor = ""
        app.sync()
        super.onDestroy()
    }
}
