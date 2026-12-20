package org.hagoogletv

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LightControlsTest {
    private val lamp = Thing("light.a","Lamp","on",brightness=60,dimmable=true)

    @Test fun rapidDimAndPowerUseLatestLocalIntent() = runBlocking {
        var actual = lamp
        val calls = mutableListOf<JSONObject>()
        val first = CompletableDeferred<Unit>()
        val idle = CompletableDeferred<Unit>()
        val controls = LightControls(this, { actual }, { fail() }, { idle.complete(Unit) })
        fun displayed() = controls.display(listOf(actual)).single()
        fun press(percent: Int?) = controls.submit(displayed(),percent) {
            calls.add(it)
            if (calls.size == 1) first.await()
            actual = actual.copy(state = if (it.getString("service") == "turn_off") "off" else "on",
                brightness = it.getJSONObject("service_data").optInt("brightness_pct",60))
        }
        press(null)
        yield()
        assertFalse(displayed().on)
        repeat(3) { press(dimStep(displayed().dimLevel!!,1)) }
        assertEquals(15,displayed().brightness)
        assertEquals(1,calls.size)
        first.complete(Unit)
        withTimeout(3000) { idle.await() }
        assertEquals(listOf("turn_off","turn_on"), calls.map { it.getString("service") })
        assertEquals(15,actual.brightness)
        assertFalse(controls.busy)
    }

    @Test fun delayedOldBrightnessDoesNotOverrideFinalIntent() {
        val dim = LightRequest(lamp,45)
        val old = lamp.copy(brightness=55)
        assertFalse(dim.matches(old))
        assertEquals(45, dim.display(old).dimLevel)
        assertTrue(dim.matches(lamp.copy(brightness=44)))
        val unavailable = lamp.copy(state="unavailable")
        assertSame(unavailable,dim.display(unavailable))
        val off = LightRequest(dim.display(old),null)
        assertEquals("turn_off",off.payload.getString("service"))
        assertEquals("turn_on",LightRequest(off.display(old),null).payload.getString("service"))
    }

    @Test fun disconnectDiscardsUnsentChanges() = runBlocking {
        val controls = LightControls(this, { lamp }, { fail() }, { fail() })
        var sent = 0
        controls.submit(lamp,50) { sent++; awaitCancellation() }
        yield()
        controls.submit(lamp,40) { fail() }
        controls.reset()
        yield()
        assertEquals(1,sent)
        assertFalse(controls.busy)
        assertEquals(listOf(lamp),controls.display(listOf(lamp)))
    }

    @Test fun failureRestoresReportedState() = runBlocking {
        var failed = false
        val controls = LightControls(this, { lamp }, { failed = true }, {})
        controls.submit(lamp,null) { throw java.io.IOException() }
        yield()
        assertTrue(failed)
        assertTrue(controls.display(listOf(lamp)).single().on)
        assertFalse(controls.busy)
    }

    @Test fun focusedRowsStayVisibleWithoutScrollJumps() {
        assertEquals(0,cardScroll(0,100,10,90))
        assertEquals(16,cardScroll(0,100,82,116))
        assertEquals(16,cardScroll(16,100,20,100))
        assertEquals(10,cardScroll(16,100,10,90))
        assertEquals(35,cardScroll(35,0,0,0))
    }
}
