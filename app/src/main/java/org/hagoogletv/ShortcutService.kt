package org.hagoogletv

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlin.math.roundToInt

val shortcutKeys = listOf("TV" to KeyEvent.KEYCODE_TV, "Red" to KeyEvent.KEYCODE_PROG_RED,
    "Green" to KeyEvent.KEYCODE_PROG_GREEN, "Guide" to KeyEvent.KEYCODE_GUIDE,
    "Input" to KeyEvent.KEYCODE_TV_INPUT)

// The TCL RC902N_M3 sends HID usage 0x0c005b. TCL's input layer translates
// that to Android key 4001. Scan code 240 alone is shared by unrelated keys.
internal fun shortcutKey(code: Int, manufacturer: String): Int =
    if (code == 4001 && manufacturer.equals("TCL", ignoreCase = true)) KeyEvent.KEYCODE_TV else code

// Only learn TV-specific controls, never text, PIN, power or navigation keys.
fun isRemoteButton(code: Int) = code in KeyEvent.KEYCODE_PROG_RED..KeyEvent.KEYCODE_PROG_BLUE ||
    code in KeyEvent.KEYCODE_TV_TERRESTRIAL_ANALOG..KeyEvent.KEYCODE_TV_TIMER_PROGRAMMING ||
    code in setOf(KeyEvent.KEYCODE_TV,KeyEvent.KEYCODE_TV_INPUT,KeyEvent.KEYCODE_GUIDE,
        KeyEvent.KEYCODE_STB_INPUT,KeyEvent.KEYCODE_AVR_INPUT,KeyEvent.KEYCODE_INFO,
        KeyEvent.KEYCODE_DVR,KeyEvent.KEYCODE_BOOKMARK,KeyEvent.KEYCODE_CAPTIONS)

// Only the selected key is consumed. Navigation inside the panel uses ordinary Android
// focus handling. Screen contents and accessibility events are never requested.
class ShortcutService : AccessibilityService() {
    private val app get() = application as HomeApp
    private val wm get() = getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var window: QuickPanel? = null
    private var captured = KeyEvent.KEYCODE_UNKNOWN
    private val timeout = Runnable { dismiss() }
    private val scale get() = resources.displayMetrics.widthPixels / 960f
    private fun px(n: Int) = (scale*n).roundToInt()
    override fun onServiceConnected() { app.shortcut = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() = dismiss()
    override fun onDestroy() {
        dismiss()
        app.shortcut = null
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        // Use the same logical key for learning, matching, repeats and release.
        val key = shortcutKey(event.keyCode, Build.MANUFACTURER)
        if (key == KeyEvent.KEYCODE_UNKNOWN) return false
        if (event.action == KeyEvent.ACTION_UP && key == captured) {
            captured = KeyEvent.KEYCODE_UNKNOWN
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false
        if (app.learning && app.visible && isRemoteButton(key) && event.repeatCount == 0) {
            captured = key
            app.assignShortcut(key)
            return true
        }
        if (key != app.shortcutCode || app.learning) return false
        if (event.repeatCount > 0) return key == captured
        if (app.server.isBlank() || !Settings.canDrawOverlays(this) ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked) return false
        captured = key
        if (window != null) dismiss() else show()
        return true
    }

    fun preview() {
        if (Settings.canDrawOverlays(this)) {
            if (window == null) show() else dismiss()
        } else app.toast("Allow display over other apps first")
    }

    private fun keepOpen() {
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout,60_000)
    }

    private fun dismiss() {
        handler.removeCallbacks(timeout)
        window?.let {
            it.stop()
            runCatching { wm.removeView(it) }
        }
        window = null
        if (app.quick) { app.quick = false; app.sync() }
    }

    private fun show() {
        val root = QuickPanel(this,app,::keepOpen,::dismiss)
        val params = WindowManager.LayoutParams(px(PANEL_WIDTH),WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or
                WindowManager.LayoutParams.FLAG_SECURE,PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.END
            title = "HA quick controls"
        }
        try { wm.addView(root,params) }
        catch (_: Exception) { app.toast("Unable to open home controls"); return }
        window = root
        app.quick = true
        app.retryNow()
        keepOpen()
        root.start()
    }
}
