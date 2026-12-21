package org.hagoogletv

import android.app.*
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private data class VideoSource(val link: Link?, val online: Boolean, val address: String)
private data class WindowState(
    val monitors: List<Monitor>, val link: Link?, val online: Boolean, val attempt: Int,
    val panel: Boolean, val dashboard: Boolean, val hidden: Boolean
)

class MonitorService : Service() {
    private val app get() = application as HomeApp
    private val wm get() = getSystemService(WindowManager::class.java)
    private class Player(val view: CameraView, var source: VideoSource? = null)
    private val players = mutableMapOf<String,Player>()
    private var observer: Job? = null
    private var request = -1L
    private var lastStart = 0

    override fun onBind(intent: Intent?): IBinder? = null

    private fun promote() {
        val channel = "monitor"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel,"Camera monitor",NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this,0,Intent(this,javaClass).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        startForeground(1,Notification.Builder(this,channel).setSmallIcon(R.drawable.icon)
            .setContentTitle("Camera monitor active").setOngoing(true)
            .addAction(Notification.Action.Builder(null,"Stop all",stop).build()).build())
    }

    private fun state() = WindowState(app.monitors,app.link,app.online,app.attempt,
        app.quick || (app.visible && app.managingMonitors),app.visible,
        app.visible && app.detailOpen && !app.quick && !app.managingMonitors)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Even a rapid start/stop must promote first to satisfy Android's foreground deadline.
        lastStart = startId
        val promoted = runCatching { promote() }.isSuccess
        if (intent?.action == "stop" || !promoted || !Settings.canDrawOverlays(this)) {
            if (intent?.action != "stop") app.toast("Unable to display camera over other apps")
            app.stopMonitor()
        }
        request = intent?.getLongExtra("request",-1L) ?: -1L
        if (app.monitors.isEmpty()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (observer?.isActive != true) {
            observer = app.scope.launch {
                overlayState { state() }.collect { render(it) }
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        render(state())
    }

    private fun remove(id: String) {
        val player = players.remove(id) ?: return
        runCatching { player.view.stop() }
        runCatching { wm.removeViewImmediate(player.view) }
    }

    private fun render(state: WindowState) {
        val metrics = resources.displayMetrics
        val bounds = monitorBounds(state.monitors,metrics.widthPixels,metrics.heightPixels,state.panel,state.dashboard)
        for (id in players.keys.toList()) if (id !in bounds) remove(id)
        if (bounds.isEmpty()) {
            stopSelf(lastStart)
            return
        }
        for ((id,rect) in bounds) {
            try {
                val params = WindowManager.LayoutParams(rect.width,rect.height,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_SECURE,PixelFormat.OPAQUE).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = rect.x
                    y = rect.y
                    alpha = if (state.hidden) 0f else 1f
                    title = "HA camera monitor"
                }
                val player = players[id]?.also { wm.updateViewLayout(it.view,params) }
                    ?: Player(CameraView(this)).also {
                        wm.addView(it.view,params)
                        players[id] = it
                    }
                // Geometry, opening controls and the sibling feed never restart a decoder.
                val source = VideoSource(state.link,state.online,app.rtsp(id))
                if (player.source != source) {
                    player.source = source
                    player.view.start(app,id)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                remove(id)
                app.stopMonitor(id)
                app.toast("Unable to display this camera")
            }
        }
    }

    override fun onDestroy() {
        observer?.cancel()
        players.keys.toList().forEach(::remove)
        // Do not clear the state of a newer start queued for a fresh service instance.
        if (request == app.monitorRequest && app.monitors.isNotEmpty()) app.stopMonitor()
        super.onDestroy()
    }
}
