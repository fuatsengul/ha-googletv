package org.hagoogletv

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EntitiesTest {
    private val changes = mutableListOf<Triple<String,Thing?,Thing?>>()
    private val store = EntityStore()
    private fun apply(json: String) = store.apply(JSONObject(json)) { id, before, after ->
        changes.add(Triple(id, before, after))
    }

    private val initial = """{"a":{
        "light.pendant":{"s":"on","a":{"friendly_name":"Pendant","brightness":128,
            "supported_color_modes":["brightness"]},"c":"x","lc":1734700000.5},
        "sensor.temp":{"s":"21.4","a":{"friendly_name":"Temperature","unit_of_measurement":"°C",
            "device_class":"temperature"},"c":"y","lc":1734700000,"lu":1734700060},
        "media_player.tv":{"s":"playing","a":{"media_position":12},"c":"z","lc":1734700000},
        "sensor.Bad/Id":{"s":"1","a":{},"c":"z","lc":1734700000}}}"""

    @Test fun initialStateKeepsOnlySupportedEntities() {
        apply(initial)
        assertEquals(setOf("light.pendant","sensor.temp"), store.things.keys)
        val light = store.things.getValue("light.pendant")
        assertEquals("Pendant", light.name)
        assertEquals(50, light.brightness)
        assertTrue(light.dimmable)
        assertEquals("2024-12-20T13:06:40.500Z", light.updated)
        assertEquals("2024-12-20T13:07:40Z", store.things.getValue("sensor.temp").updated)
        assertEquals("21.4°C", store.things.getValue("sensor.temp").value)
        assertEquals(2, changes.size)
        assertTrue(changes.all { it.second == null })
    }

    @Test fun differencesUpdateStateAndAttributes() {
        apply(initial)
        changes.clear()
        apply("""{"c":{"light.pendant":{"+":{"s":"off","lc":1734700100},"-":{"a":["brightness"]}}}}""")
        val off = store.things.getValue("light.pendant")
        assertEquals("off", off.state)
        assertNull(off.brightness)
        assertTrue("Colour modes still mark it dimmable", off.dimmable)
        assertEquals(0, off.dimLevel)
        assertEquals("light.pendant", changes.single().first)
        assertEquals(50, changes.single().second?.brightness)

        apply("""{"c":{"light.pendant":{"+":{"s":"on","a":{"brightness":255},"lc":1734700200}}}}""")
        assertEquals(100, store.things.getValue("light.pendant").brightness)
        apply("""{"c":{"sensor.temp":{"+":{"s":"22.0","lu":1734700300}}}}""")
        assertEquals("22.0°C", store.things.getValue("sensor.temp").value)
        assertEquals("Temperature", store.things.getValue("sensor.temp").name)
    }

    @Test fun ignoredDomainsAndNoOpDifferencesDoNotPublish() {
        apply(initial)
        changes.clear()
        apply("""{"c":{"media_player.tv":{"+":{"a":{"media_position":13}}},
            "sensor.unknown":{"+":{"s":"5"}},
            "sensor.temp":{"+":{"c":"new-context"}}}}""")
        assertTrue(changes.isEmpty())
        assertFalse("media_player.tv" in store.things)
    }

    @Test fun removalsAndReAddsArePublished() {
        apply(initial)
        changes.clear()
        apply("""{"r":["sensor.temp","media_player.tv"]}""")
        assertFalse("sensor.temp" in store.things)
        assertEquals("sensor.temp", changes.single().first)
        assertNull(changes.single().third)
        // A later difference for a removed entity is ignored until it is added again.
        apply("""{"c":{"sensor.temp":{"+":{"s":"30"}}}}""")
        assertEquals(1, changes.size)
        apply("""{"a":{"sensor.temp":{"s":"19","a":{"friendly_name":"Hall"},"c":"q","lc":1734700400}}}""")
        assertEquals("Hall", store.things.getValue("sensor.temp").name)
        assertEquals(2, changes.size)
    }

    @Test fun timestampsRoundTripForTheDetailsView() {
        assertEquals("", isoStamp(Double.NaN))
        val stamp = isoStamp(1734700000.123)
        assertEquals(1734700000123L, java.time.Instant.parse(stamp).toEpochMilli())
    }
}
