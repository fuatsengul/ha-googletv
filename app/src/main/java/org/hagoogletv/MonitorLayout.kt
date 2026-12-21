package org.hagoogletv

import org.json.JSONObject

const val MAX_MONITORS = 2
const val MIN_CAMERA_WIDTH = 16
const val MAX_CAMERA_WIDTH = 46
const val PANEL_WIDTH = 280
val corners = listOf("Top right","Bottom right","Bottom left","Top left")

data class Monitor(val id: String, val corner: Int, val percent: Int = 28) {
    fun resize(direction: Int) = copy(
        percent = (percent + 2 * direction.coerceIn(-1,1)).coerceIn(MIN_CAMERA_WIDTH,MAX_CAMERA_WIDTH)
    )

    // A missing next window means Off. The next cycle starts at the first corner.
    fun advance(): Monitor? = if (corner == corners.lastIndex) null else copy(corner = corner + 1)
    val nextLabel get() = corners.getOrNull(corner + 1) ?: "Off"
    fun restart() = copy(corner = 0)

    fun saveTo(layouts: JSONObject) {
        layouts.put(id,JSONObject().put("corner",corner).put("width",percent))
    }
}

// Save layout only. Launching the application never restores a running camera.
fun nextMonitor(active: List<Monitor>, id: String, preferred: Int, layouts: JSONObject?): Monitor? {
    if (active.size >= MAX_MONITORS || active.any { it.id == id }) return null
    val saved = layouts?.optJSONObject(id)
    val corner = (saved?.optInt("corner",preferred) ?: preferred).coerceIn(0,3)
    val percent = (saved?.optInt("width",28) ?: 28).coerceIn(MIN_CAMERA_WIDTH,MAX_CAMERA_WIDTH)
    return Monitor(id,corner,percent)
}

data class MonitorBounds(val x: Int, val y: Int, val width: Int, val height: Int) {
    fun overlaps(other: MonitorBounds) = x < other.x + other.width && x + width > other.x &&
        y < other.y + other.height && y + height > other.y
}

// Group windows from the chosen edge inward. Fit a shared corner into the
// space beside the panel without changing either camera's saved width.
fun monitorBounds(active: List<Monitor>, width: Int, height: Int, panel: Boolean,
                  dashboard: Boolean): Map<String,MonitorBounds> {
    val margin = minOf(width / 72,height / 40)
    val right = width - margin - if (panel) (width * PANEL_WIDTH + 480) / 960 else 0
    val paired = active.size == 2 && active.first().corner == active.last().corner
    val gap = maxOf(1,width / 160)
    val widths = active.map { minOf(width * it.percent / 100, (height - 3 * margin) * 8 / 9) }
    val space = right - margin - gap
    val total = widths.sum()
    val result = linkedMapOf<String,MonitorBounds>()
    var offset = 0
    for ((index,monitor) in active.withIndex()) {
        val w = if (paired && total > space) widths[index] * space / total else widths[index]
        val h = w * 9 / 16
        // Dock below the dashboard header while the controls are closed.
        val corner = when {
            !dashboard || panel -> monitor.corner
            paired -> if (monitor.corner < 2) 1 else 2
            else -> index + 1
        }
        val x = if (corner < 2) right - w - offset else margin + offset
        val y = if (corner == 0 || corner == 3) margin else height - margin - h
        val bounds = MonitorBounds(x,y,w,h)
        // Different corners on the same row may still collide beside the panel.
        result[monitor.id] = if (result.values.any { it.overlaps(bounds) })
            bounds.copy(y = height - h - y) else bounds
        if (paired) offset += w + gap
    }
    return result
}
