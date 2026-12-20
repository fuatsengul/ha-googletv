package org.hagoogletv

fun visibleDevices(devices: List<Thing>, hidden: Set<String>) =
    if (hidden.isEmpty()) devices else devices.filterNot { it.domain == "camera" && it.id in hidden }

data class OverviewItems(val cameras: List<Thing>, val devices: List<Thing>, val suggested: Boolean)

// Only show video for cameras the viewer explicitly pinned. Preserve the order of the rest.
fun overviewItems(devices: List<Thing>, pins: List<String>, live: Boolean = true): OverviewItems {
    val index = devices.associateBy { it.id }
    val favourites = pins.distinct().mapNotNull { index[it] }
    val cameras = if (live) favourites.filter { it.domain == "camera" }.take(2) else emptyList()
    val controls = favourites.filterNot { it in cameras }
    val suggestions = controls.isEmpty()
    val shown = controls.ifEmpty {
        devices.filter { it.available && (it.domain == "light" || it.kind in
            listOf("temperature","humidity","carbon_dioxide","door","motion")) }.take(8)
    }
    return OverviewItems(cameras,shown,suggestions)
}

enum class LightButton { On, Off, Dim, Brighten }

// Power arrows are absolute. Holding Up or Down never toggles the device back.
fun lightPress(t: Thing, button: LightButton, apply: (Int?) -> Unit) {
    if (!t.available || t.domain != "light") return
    when (button) {
        LightButton.On -> if (!t.on) apply(null)
        LightButton.Off -> if (t.on) apply(null)
        else -> {
            val value = t.dimLevel ?: return
            val next = dimStep(value,if (button == LightButton.Dim) -1 else 1)
            if (next != value) apply(next)
        }
    }
}
