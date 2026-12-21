package org.hagoogletv

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PanelTest {
    private val pins = listOf("light.a", "sensor.hidden", "camera.b", "sensor.c")
    private val visible = pins.toSet() - "sensor.hidden"

    @Test fun reorderSkipsMissingEntitiesAndKeepsTheirSlots() {
        val moved = reorderPins(pins, "camera.b", -1, visible)
        assertEquals(listOf("camera.b", "sensor.hidden", "light.a", "sensor.c"), moved)
        assertEquals(pins, reorderPins(moved, "camera.b", 1, visible))
    }

    @Test fun reorderNeverWrapsOrMovesHiddenPins() {
        assertSame(pins, reorderPins(pins, "light.a", -1, visible))
        assertSame(pins, reorderPins(pins, "sensor.c", 1, visible))
        assertSame(pins, reorderPins(pins, "sensor.hidden", 1, visible))
        assertSame(pins, reorderPins(pins, "light.new", 1, visible))
    }

    @Test fun dimmingKeepsOffSeparateFromMinimumBrightness() {
        assertEquals(0, dimStep(0, -1))
        assertEquals(5, dimStep(0, 1))
        assertEquals(1, dimStep(3, -1))
        assertEquals(1, dimStep(1, -1))
        assertEquals(100, dimStep(98, 1))
        assertEquals(100, dimStep(100, 1))
    }

    @Test fun onlyAvailableDimmableLightsGetABar() {
        val t = Thing("light.a", "Lamp", "on", dimmable = true, brightness = 60)
        assertEquals(60, t.dimLevel)
        assertEquals(0, t.copy(state = "off").dimLevel)
        assertNull(t.copy(state = "unavailable").dimLevel)
        assertNull(t.copy(dimmable = false).dimLevel)
        assertNull(t.copy(id = "switch.a").dimLevel)
        val raw = JSONObject("""{"entity_id":"light.a","state":"on","attributes":{"brightness":128}}""")
        assertEquals(50, parseThing(raw)?.dimLevel)
        raw.put("state", "off").put("attributes", JSONObject("""{"supported_color_modes":["brightness"]}"""))
        assertEquals(0, parseThing(raw)?.dimLevel)
    }

    @Test fun toggleAndAdjustUseDifferentServiceCalls() {
        val t = Thing("light.a", "Lamp", "on", dimmable = true, brightness = 60)
        assertEquals("turn_off", command(t).getString("service"))
        val off = t.copy(state = "off")
        assertEquals("turn_on", command(off).getString("service"))
        assertEquals(0, command(off).getJSONObject("service_data").length())
        val dim = command(t, dimStep(t.dimLevel!!, -1))
        assertEquals("turn_on", dim.getString("service"))
        assertEquals(55, dim.getJSONObject("service_data").getInt("brightness_pct"))
    }

    @Test fun previewsPrioritiseVisibleFocusAndRespectFloatingCamera() {
        val cameras = listOf("a", "b", "c")
        assertEquals(listOf("a", "b"), previewIds(cameras, "offscreen", emptySet()))
        assertEquals(listOf("c", "a"), previewIds(cameras, "c", emptySet()))
        assertEquals(listOf("b"), previewIds(cameras, "a", setOf("a")))
        assertEquals(listOf("c"), previewIds(cameras, "c", setOf("other")))
        assertTrue(previewIds(listOf("a"), null, setOf("a")).isEmpty())
    }
}
