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
fun previewIds(visible: List<String>, focused: String?, floating: String): List<String> =
    (listOfNotNull(focused?.takeIf { it in visible }) + visible)
        .distinct().filterNot { it == floating }.take(if (floating.isEmpty()) 2 else 1)

