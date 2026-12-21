package org.hagoogletv

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private data class PanelState(
    val online: Boolean, val monitors: List<Monitor>, val pins: List<String>,
    val cards: List<Thing>, val server: Boolean, val link: Link?, val live: Boolean,
    val sourceVersion: Int, val configured: Boolean, val denied: Boolean
)

private data class Entry(
    val key: String, val title: String, val value: String = "",
    val active: Boolean = false, val device: Thing? = null, val video: Boolean = false,
)

private val mint = Color.rgb(137,237,208)
private val muted = Color.rgb(174,194,212)
private val amber = Color.rgb(255,215,146)
private val ink = Color.rgb(13,31,40)

internal class QuickPanel(
    context: Context, private val app: HomeApp,
    private val keepOpen: () -> Unit, private val dismiss: () -> Unit,
) : LinearLayout(context) {
    private val scale = resources.displayMetrics.widthPixels / 960f
    private fun px(n: Int) = (scale*n).roundToInt()
    private var editing = false
    private var slots = emptyList<String>()
    private val sessionPins = mutableSetOf<String>()
    // Retain a stopped camera's row until dismissal. Repeated OK presses stay
    // on that camera and a live preview cannot restart it immediately.
    private val monitorSlots = linkedMapOf<String,String>()
    private var observer: Job? = null
    private val status = text(10,mint,true)
    private val heading = text(17,Color.WHITE,true)
    private val hint = text(11,muted)
    private val pane = ScrollView(context)
    private val rows = LinearLayout(context)
    private var targets = listOf<Card>()
    private var panelVisible = false
    private val checkPreviews = Runnable { if (panelVisible && observer != null) syncPreviews() }
    private var lastStep = 0L

    init {
        orientation = VERTICAL
        setPadding(px(12),px(13),px(12),px(10))
        setBackgroundColor(Color.argb(250,13,23,35))
        addView(status)
        heading.setPadding(0,0,0,px(7))
        addView(heading)
        pane.isFocusable = false
        pane.isVerticalScrollBarEnabled = false
        pane.isSmoothScrollingEnabled = false
        rows.orientation = VERTICAL
        pane.addView(rows)
        addView(pane,LayoutParams(-1,0,1f))
        hint.setPadding(0,px(5),0,0)
        addView(hint)
        pane.setOnScrollChangeListener { _,_,_,_,_ -> schedulePreviews() }
    }

    private fun text(size: Int, tint: Int, bold: Boolean = false) = TextView(context).apply {
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,px(size).toFloat())
        setTextColor(tint)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private fun fill(tint: Int, radius: Int = 8) = GradientDrawable().apply {
        setColor(tint)
        cornerRadius = px(radius).toFloat()
    }

    private fun state(): PanelState {
        val pinned = app.pins
        val cards = app.items.filter {
            it.domain == "camera" || it.domain == "light" || it.id in pinned || it.id in sessionPins
        }
        return PanelState(app.online,app.monitors,pinned,cards,
            app.server.isNotBlank(),app.link,app.liveCards,app.attempt,app.pinsConfigured,app.denied)
    }

    fun start() {
        observer = app.scope.launch {
            overlayState { state() }.collect { if (it.server) render(it) else dismiss() }
        }
        // Main.immediate can deliver the first snapshot before observer is assigned.
        schedulePreviews()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        panelVisible = isVisible
        if (isVisible) schedulePreviews() else {
            removeCallbacks(checkPreviews)
            targets.forEach { it.stopVideo() }
        }
    }

    fun stop() {
        observer?.cancel()
        observer = null
        removeCallbacks(checkPreviews)
        targets.forEach { it.release() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        keepOpen()
        when (event.keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                if (event.action == KeyEvent.ACTION_UP) {
                    if (editing) edit(false) else dismiss()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN && targets.isNotEmpty()) {
                    val index = targets.indexOf(findFocus())
                    val step = if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                    val target = targets[(index + step).coerceIn(0,targets.lastIndex)]
                    target.requestFocus()
                    reveal(target)
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val row = findFocus() as? Card ?: return super.dispatchKeyEvent(event)
                val entry = row.entry
                val delta = if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                if (entry.key.startsWith("monitor/")) {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        val now = SystemClock.uptimeMillis()
                        if (event.repeatCount == 0 || now - lastStep >= 95) {
                            lastStep = now
                            app.resizeMonitor(entry.key.substringAfter('/'),delta)
                        }
                    }
                    return true
                }
                val move = editing && entry.key in app.pins
                if (!move && (editing || entry.device?.dimLevel == null)) return true
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val now = SystemClock.uptimeMillis()
                    if (event.repeatCount == 0 || now - lastStep >= if (move) 170 else 75) {
                        lastStep = now
                        if (move) app.movePin(entry.key,delta) else row.adjust(delta)
                    }
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun edit(enabled: Boolean) {
        editing = enabled
        slots = emptyList()
        sessionPins.clear()
        if (enabled) sessionPins.addAll(app.pins)
        render(state(),if (enabled) "done" else app.pins.firstOrNull() ?: "edit")
    }

    private fun activate(row: Card) {
        val key = row.entry.key
        when (key.substringBefore('/')) {
            "done" -> edit(false)
            "edit" -> edit(true)
            "open" -> {
                dismiss()
                context.startActivity(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            "monitor" -> {
                val id = key.substringAfter('/')
                if (id in app.floating) app.cycleMonitor(id) else app.floatCamera(id)
            }
            "close" -> app.stopMonitor(key.substringAfter('/'))
            else -> {
                val t = app.items.find { it.id == key } ?: return
                when {
                    editing -> app.pin(key,slots)
                    !app.online || !t.available -> app.toast("Device unavailable")
                    t.domain == "camera" -> {
                        if (app.floatCamera(key)) dismiss()
                    }
                    t.domain == "light" -> app.act(key)
                    else -> app.toast("Open the dashboard for details")
                }
            }
        }
    }

    private fun entries(s: PanelState): List<Entry> = buildList {
        val byId = s.cards.associateBy { it.id }
        val pinned = s.pins.mapNotNull { byId[it] }
        if (editing) {
            add(Entry("done","Done","✓",true))
            slots = editorOrder(slots,s.cards,s.pins)
            val numbers = pinned.mapIndexed { index,t -> t.id to index + 1 }.toMap()
            for (id in slots) {
                val t = byId.getValue(id)
                val number = numbers[id]
                add(Entry(id,t.name,if (number == null) "＋ Pin" else "✓  $number",number != null,t))
            }
            return@buildList
        }
        val floating = s.monitors.associateBy { it.id }
        if (SAMPLE_MONITOR !in floating) monitorSlots.remove(SAMPLE_MONITOR)
        for (id in floating.keys) {
            monitorSlots[id] = byId[id]?.name ?: monitorSlots[id] ?:
                if (id == SAMPLE_MONITOR) "Test monitor" else "Camera"
        }
        for ((id,name) in monitorSlots) {
            val window = floating[id]
            val value = window?.let { "${corners[it.corner]} · ${it.percent}%" } ?: "Off"
            add(Entry("monitor/"+id,name,value,window != null))
        }
        for (window in s.monitors) {
            val name = byId[window.id]?.name ?: "monitor"
            add(Entry("close/"+window.id,"Close · $name","×"))
        }
        val suggested = !s.configured && pinned.isEmpty()
        val shown = if (suggested) {
            s.cards.filter { it.domain == "camera" && it.id !in monitorSlots }.take(2) + s.cards.filter { it.domain == "light" }.take(2)
        } else pinned
        for (t in shown) {
            val camera = t.domain == "camera"
            if (t.id in monitorSlots) continue
            val full = floating.size >= MAX_MONITORS
            val value = when {
                !s.online -> "Offline"
                !t.available -> "Unavailable"
                camera && full -> "Limit reached"
                camera -> "Float"
                t.dimLevel != null && t.on -> "${t.dimLevel}%"
                else -> t.value
            }
            // Never auto-open an unpinned feed from suggestions.
            add(Entry(t.id,t.name,value,t.on,t,
                camera && !suggested && s.live && !full && t.available && s.online))
        }
        add(Entry("edit","Edit pins","＋"))
        add(Entry("open","Open dashboard","›"))
    }

    private fun render(model: PanelState, focus: String? = null) {
        val previous = focus ?: (findFocus() as? Card)?.entry?.key
        val initialLoad = targets.firstOrNull()?.entry?.key == "edit" && !editing
        val entries = entries(model)
        status.text = when {
            editing -> "${entries.count { it.active && it.device != null }} PINNED  ·  AUTO-SAVE"
            model.denied -> "SIGN IN AGAIN"
            !model.online -> "CONNECTING…"
            model.monitors.isNotEmpty() -> "${model.monitors.size} FLOATING  ·  OK CYCLES CORNERS + OFF"
            !model.configured && model.pins.isEmpty() -> "SUGGESTED"
            else -> "FAVOURITES"
        }
        heading.text = if (editing) "Edit pins" else "Home controls"
        // Update device values in place. Recreating the tree on every state event
        // would tear down the video surfaces while dimming a light.
        val changed = entries.size != targets.size || entries.indices.any {
            targets[it].entry.key != entries[it].key || targets[it].entry.video != entries[it].video
        }
        if (changed) {
            // Keep existing video surfaces attached when a light or another camera changes.
            val keep = entries.associateBy { it.key }
            val saved = targets.filter { row ->
                val same = keep[row.entry.key]?.video == row.entry.video
                if (!same) {
                    row.release()
                    rows.removeView(row)
                }
                same
            }.associateBy { it.entry.key }
            targets = entries.mapIndexed { index,entry ->
                val row = saved[entry.key] ?: Card(entry)
                if (rows.getChildAt(index) !== row) {
                    if (row.parent != null) rows.removeView(row)
                    rows.addView(row,index,LayoutParams(-1,px(if (entry.video) 80 else 29)).apply {
                        bottomMargin = px(4)
                    })
                }
                row
            }
        }
        targets.forEachIndexed { i,row -> row.bind(entries[i]) }
        if (changed || focus != null || findFocus() == null) {
            val target = if (initialLoad && focus == null && previous == "edit") targets.first()
                else targets.firstOrNull { it.entry.key == previous } ?: targets.first()
            target.requestFocus()
            pane.post { reveal(target) }
        }
        updateHint()
        schedulePreviews()
    }

    private fun reveal(target: Card) {
        if (target.isFocused && target.parent === rows) {
            pane.scrollTo(0,cardScroll(pane.scrollY,pane.height,target.top,target.bottom))
        }
    }

    private fun updateHint() {
        val entry = (findFocus() as? Card)?.entry
        hint.text = when {
            editing && entry?.key in app.pins -> "← Earlier    → Later    ·    OK unpins"
            editing && entry?.device != null -> "OK pins this device    ·    Back to finish"
            editing -> "OK or Back to finish"
            entry?.key?.startsWith("monitor/") == true -> {
                val window = app.monitors.find { it.id == entry.key.substringAfter('/') }
                if (window == null) "OK to float again    ·    Back to return"
                else "← → Resize    ·    OK → ${window.nextLabel}"
            }
            entry?.key?.startsWith("close/") == true -> "OK closes this camera"
            !app.online -> if (app.denied) "Open dashboard to sign in" else "Waiting for Home Assistant"
            entry?.device?.domain == "camera" && app.monitors.size >= MAX_MONITORS -> "Close a floating camera first"
            app.online && entry?.device?.dimLevel != null -> "← Dim    → Brighten    ·    OK on/off"
            entry?.device?.domain == "camera" -> "OK to float    ·    Back to return"
            else -> "Back to return    ·    ${app.shortcutName} to close"
        }
    }

    private fun schedulePreviews() {
        if (observer != null && panelVisible && handler?.hasCallbacks(checkPreviews) == false)
            postDelayed(checkPreviews,100)
    }

    private fun syncPreviews() {
        val visible = targets.filter {
            it.entry.video && it.height > 0 &&
                minOf(it.bottom,pane.scrollY + pane.height) - maxOf(it.top,pane.scrollY) >= it.height / 4
        }
        val priority = visible.sortedByDescending { it.playing }
        val ids = previewIds(priority.map { it.entry.key },(findFocus() as? Card)?.entry?.key,app.floating)
        targets.filter { it.entry.key !in ids }.forEach { it.stopVideo() }
        visible.filter { it.entry.key in ids }.forEach { it.playVideo() }
    }

    private inner class Card(initial: Entry) : FrameLayout(this@QuickPanel.context) {
        var entry = initial
            private set
        private val name = text(if (initial.video) 13 else 12,Color.WHITE,true)
        private val detail = text(11,muted,true)
        private val base = fill(ink)
        private val bar = ClipDrawable(fill(Color.rgb(117,86,42),0),Gravity.START,ClipDrawable.HORIZONTAL)
        private val border = fill(Color.TRANSPARENT)
        private val preview = if (initial.video) FrameLayout(context) else null
        private var camera: CameraView? = null
        private var fallback: Job? = null
        private var source: Pair<Link?,Int>? = null
        init {
            isFocusable = true
            isClickable = true
            background = LayerDrawable(arrayOf(base,bar))
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            foreground = border
            val line = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(px(10),0,px(10),0)
            }
            if (preview != null) {
                addView(preview,FrameLayout.LayoutParams(px(136),px(76),Gravity.START or Gravity.CENTER_VERTICAL)
                    .apply { marginStart = px(2) })
                line.orientation = VERTICAL
                line.setPadding(px(147),0,px(7),0)
                name.isSingleLine = false
                name.maxLines = 2
                line.addView(name,LinearLayout.LayoutParams(-1,-2))
                line.addView(detail,LinearLayout.LayoutParams(-1,-2).apply { topMargin = px(4) })
            } else {
                detail.maxWidth = px(if (initial.key.startsWith("monitor/")) 112 else 98)
                line.addView(name,LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd = px(5) })
                line.addView(detail)
            }
            addView(line,FrameLayout.LayoutParams(-1,-1))
            setOnFocusChangeListener { _,_ -> paint(); updateHint(); schedulePreviews() }
            setOnClickListener { activate(this) }
        }

        fun bind(next: Entry) {
            if (entry == next && name.text.isNotEmpty()) return
            entry = next
            paint()
        }

        private fun paint() {
            val brightness = if (editing || !app.online) null else entry.device?.dimLevel
            if (name.text.toString() != entry.title) name.text = entry.title
            name.isSelected = isFocused && preview == null
            name.ellipsize = if (name.isSelected) android.text.TextUtils.TruncateAt.MARQUEE
                else android.text.TextUtils.TruncateAt.END
            val lit = brightness != null && brightness > 0
            if (preview == null) {
                detail.text = if (lit) "$brightness%" else entry.value
                detail.setTextColor(when {
                    lit -> amber
                    entry.active -> mint
                    else -> muted
                })
            } else if (camera == null) {
                detail.text = "Focus for live"
                detail.setTextColor(muted)
            }
            base.setColor(when {
                preview != null -> Color.rgb(19,46,54)
                entry.active && brightness == null -> Color.rgb(28,66,65)
                isFocused -> Color.rgb(43,60,78)
                else -> Color.rgb(28,42,58)
            })
            bar.level = (brightness ?: 0) * 100
            border.setStroke(if (isFocused) px(2) else 0,if (isFocused) Color.WHITE else Color.TRANSPARENT)
        }

        fun adjust(delta: Int) {
            if (!app.online) return
            val current = app.items.find { it.id == entry.key }?.dimLevel ?: return
            val next = dimStep(current,delta)
            if (next != current) app.act(entry.key,next)
        }

        val playing get() = camera != null

        fun playVideo() {
            val holder = preview ?: return
            val current = app.link to app.attempt
            if (source == current || !app.online || !app.liveCards) return
            stopVideo()
            source = current
            val view = CameraView(context)
            camera = view
            holder.addView(view)
            val still = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            holder.addView(still)
            view.onLiveChanged = { live ->
                fallback?.cancel()
                still.setImageDrawable(null)
                detail.text = if (live) "● LIVE" else if (app.demoMode) "Demo" else "Connecting…"
                detail.setTextColor(if (live) mint else muted)
                val link = app.link
                if (!live && link != null && !app.demoMode) {
                    fallback = app.scope.launch {
                        delay(1800)
                        while (isActive) {
                            val bitmap = link.snapshot(entry.key,320)
                            still.setImageBitmap(bitmap)
                            detail.text = if (bitmap == null) "Retrying…" else "Snapshot"
                            delay(4000)
                        }
                    }
                }
            }
            view.start(app,entry.key)
        }

        fun stopVideo() {
            val view = camera ?: return
            fallback?.cancel()
            fallback = null
            view.onLiveChanged = null
            view.stop()
            preview?.removeAllViews()
            source = null
            camera = null
            paint()
        }

        fun release() {
            stopVideo()
        }
    }
}
