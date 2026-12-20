package org.hagoogletv

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ModelTest {
    @Test fun groupPickerDoesNotQuerySortedMapsWithNullKeys() {
        val t = Thing("sensor.temperature","Temperature","21","temperature",room="Hall")
        for (key in listOf(t.room,t.kind)) {
            val groups = sortedMapOf(key to listOf(t))
            assertTrue(groupContents(groups,null).isEmpty())
            assertEquals(listOf(t),groupContents(groups,key))
            assertTrue(groupContents(groups,"removed").isEmpty())
        }
    }

    @Test fun tclRemoteUsesTheExistingTvShortcutAndCanBeLearned() {
        val standard = shortcutKey(170, "TCL")
        val physical = shortcutKey(4001, "TCL")
        assertEquals(170, standard)
        assertEquals(standard, physical)
        assertEquals(shortcutKeys.first().second, physical)
        assertTrue(isRemoteButton(physical))
        assertEquals(physical, shortcutKey(4001, "tcl"))
    }

    @Test fun vendorAliasDoesNotCaptureOtherButtonsOrDevices() {
        assertEquals(4001, shortcutKey(4001, "Other"))
        assertFalse(isRemoteButton(shortcutKey(4001, "Other")))
        for (code in listOf(0, 4, 7, 23, 26, 170, 178, 183, 4000, 4002)) {
            assertEquals(code, shortcutKey(code, "TCL"))
        }
        assertNotEquals(shortcutKey(4001, "TCL"), shortcutKey(178, "TCL"))
    }

    @Test fun learnOnlyAcceptsTvControls() {
        for (code in listOf(170,178,183,184,172)) assertTrue(isRemoteButton(code))
        for (code in listOf(3,4,7,19,23,26,29,66)) assertFalse(isRemoteButton(code))
    }

    @Test fun validatesOrigins() {
        assertEquals("https://home.example",serverAddress(" https://HOME.example/ "))
        assertEquals("http://localhost:8123",serverAddress("http://localhost:8123"))
        for (bad in listOf("localhost:8123","file:///tmp","https://user:pass@example.com",
            "http://example.org/a","https://example.org?token=value","https://example.org#fragment")) {
            assertTrue(runCatching { serverAddress(bad) }.isFailure)
        }
    }

    @Test fun normalizesRealStateShape() {
        val t = parseThing(JSONObject("""{"entity_id":"light.pendant", "state":"on",
            "attributes":{"friendly_name":"Reading lamp","brightness":128,
            "supported_color_modes":["color_temp","brightness"]}}"""))!!
        assertEquals("Reading lamp",t.name)
        assertTrue(t.dimmable)
        assertEquals("On · 50%",t.value)
        assertEquals(50,command(t,50).getJSONObject("service_data").getInt("brightness_pct"))
    }

    @Test fun noArbitraryEntitiesOrPaths() {
        for (id in listOf("camera.test/extra","camera../secret","alarm_control_panel.home","button.reset")) {
            assertNull(parseThing(JSONObject().put("entity_id",id)))
        }
    }

    @Test fun registryUsesEntityOverrideThenDeviceRoomAndFiltersHidden() {
        val r = Registry()
        r.read("area",JSONArray("""[{"area_id":"a","name":"Study"},{"area_id":"b","name":"Hall"}]"""))
        r.read("device",JSONArray("""[{"id":"d","area_id":"a"}]"""))
        r.read("entity",JSONArray("""[{"entity_id":"sensor.one","device_id":"d","area_id":null},
            {"entity_id":"sensor.two","area_id":"b","device_id":"d"},
            {"entity_id":"sensor.three","hidden_by":"user"}]"""))
        val t = Thing("sensor.one","Room","22")
        assertEquals("Study",r.locate(t)?.room)
        assertEquals("Hall",r.locate(t.copy(id="sensor.two"))?.room)
        assertNull(r.locate(t.copy(id="sensor.three")))
        assertEquals("",r.locate(t.copy(id="sensor.four"))?.room)
    }

    @Test fun restrictsCommandsAndRejectsUnavailableTargets() {
        val t = Thing("switch.fan","Fan","off")
        assertEquals("turn_on",command(t).getString("service"))
        assertEquals("switch.fan",command(t).getJSONObject("target").getString("entity_id"))
        assertEquals("turn_off",command(t.copy(state="on")).getString("service"))
        for (v in listOf(t.copy(state="unavailable"),t.copy(id="lock.front"),t.copy(id="camera.test"),
            t.copy(id="sensor.temp"))) {
            assertThrows(IllegalArgumentException::class.java) { command(v) }
        }
        assertThrows(IllegalArgumentException::class.java) { command(t,50) }
    }

    @Test fun invalidBrightnessRejected() {
        val t = Thing("light.lamp","Lamp","off",dimmable=true)
        for (level in listOf(-1,0,101)) assertThrows(IllegalArgumentException::class.java) { command(t,level) }
        assertEquals("turn_on",command(t.copy(state="on"),100).getString("service"))
    }

    @Test fun unusedScenesStillRun() {
        val t = Thing("scene.night","Night","unknown")
        assertEquals("turn_on",command(t).getString("service"))
    }

    @Test fun valuesIncludeUnitsAndHumanReadableStates() {
        assertEquals("19°C",Thing("sensor.temperature","Temperature","19","temperature","°C").value)
        assertEquals("Open",Thing("binary_sensor.window","Window","on","window").value)
        assertEquals("Unavailable",Thing("sensor.temperature","Temperature","unknown").value)
        assertEquals("Partly cloudy","partlycloudy".weatherLabel())
    }
}
