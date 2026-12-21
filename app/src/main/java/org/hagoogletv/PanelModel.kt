package org.hagoogletv

// Preserve unavailable pins and their relative positions when reordering the visible list.
fun reorderPins(pins: List<String>, id: String, direction: Int, visible: Set<String>): List<String> {
    val index = pins.indexOf(id)
    if (index < 0 || id !in visible || direction !in listOf(-1,1)) return pins
    var other = index + direction
    while (other in pins.indices && pins[other] !in visible) other += direction
    if (other !in pins.indices) return pins
    return pins.toMutableList().apply {
        this[index] = pins[other]
        this[other] = id
    }
}

val Thing.dimLevel: Int? get() = when {
    domain != "light" || !available || !dimmable -> null
    !on -> 0
    else -> (brightness ?: 100).coerceIn(1,100)
}

// Scroll only far enough to reveal the entire focused row.
fun cardScroll(scroll: Int, viewport: Int, top: Int, bottom: Int): Int {
    if (viewport <= 0 || bottom <= top) return scroll
    return scroll.coerceIn((bottom - viewport).coerceIn(0,top),top)
}

fun dimStep(level: Int, direction: Int): Int {
    if (level == 0 && direction < 0) return 0
    return (level + direction * 5).coerceIn(1,100)
}

// The focused camera wins over other visible cards. Never decode the floating feed twice.
fun previewIds(visible: List<String>, focused: String?, floating: Set<String>): List<String> =
    (listOfNotNull(focused?.takeIf { it in visible }) + visible)
        .distinct().filterNot { it in floating }.take((MAX_MONITORS - floating.size).coerceAtLeast(0))


// A toggle must not move the focused device to the other end of the editor.
// Keep unpinned slots (including sensors) available for undo until Done.
// Left/Right moves only numbered pins, in their saved order.
internal fun editorOrder(previous: List<String>, devices: List<Thing>, pins: List<String>): List<String> {
    val visible = devices.mapTo(mutableSetOf()) { it.id }
    val numbered = pins.filter { it in visible }
    val slots = previous.filterTo(linkedSetOf()) { it in visible }
    slots.addAll(numbered)
    devices.sortedBy { it.domain }.forEach {
        if (it.domain == "camera" || it.domain == "light") slots.add(it.id)
    }
    val pinned = numbered.toSet()
    val order = numbered.iterator()
    return slots.map { if (it in pinned) order.next() else it }
}

internal fun togglePin(pins: List<String>, id: String, editor: List<String> = emptyList()): List<String> {
    if (id in pins) return pins - id
    val position = editor.indexOf(id)
    if (position < 0) return pins + id
    val next = editor.drop(position + 1).firstOrNull { it in pins } ?: return pins + id
    return pins.toMutableList().apply { add(indexOf(next),id) }
}
