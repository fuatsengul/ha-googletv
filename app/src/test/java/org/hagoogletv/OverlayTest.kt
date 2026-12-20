package org.hagoogletv

import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import org.junit.Assert.*
import org.junit.Test

class OverlayTest {
    @Test fun serviceOnlyReceivesLiveUpdatesWithoutAnActivity() = runBlocking {
        val state = mutableStateOf("connecting")
        val results = Channel<String>(Channel.UNLIMITED)
        val collector = launch { overlayState { state.value }.collect { results.send(it) } }
        withTimeout(3_000) {
            assertEquals("connecting",results.receive())
            state.value = "connected"
            assertEquals("connected",results.receive())
            state.value = "unpinned"
            assertEquals("unpinned",results.receive())
            state.value = "pinned"
            assertEquals("pinned",results.receive())
        }
        collector.cancelAndJoin()
        state.value = "closed"
        assertTrue(results.tryReceive().isFailure)
    }

    @Test fun closingOneWindowDoesNotSilenceTheOther() = runBlocking {
        val state = mutableStateOf(0)
        val panel = launch(start = CoroutineStart.UNDISPATCHED) { overlayState { state.value }.collect {} }
        val events = Channel<Int>(Channel.UNLIMITED)
        val monitor = launch { overlayState { state.value }.collect { events.send(it) } }
        withTimeout(3_000) {
            assertEquals(0,events.receive())
            panel.cancelAndJoin()
            state.value = 1
            assertEquals(1,events.receive())
        }
        monitor.cancelAndJoin()
    }

    @Test fun reopeningCancelsDisconnectAndOnlyOneTimerCanExpire() = runBlocking {
        var count = 0
        val idle = SessionIdle(this,30) { count++ }
        idle.schedule()
        idle.cancel()
        delay(60)
        assertEquals(0,count)
        idle.schedule()
        idle.schedule()
        delay(60)
        assertEquals(1,count)
    }

    private val devices = listOf(
        Thing("sensor.t","Temperature","21"), Thing("light.a","Lamp","on"),
        Thing("camera.b","Porch","idle"), Thing("light.c","Other","off")
    )
    private val pins = listOf("light.a","sensor.t","camera.b")

    @Test fun editorUnpinAndUndoPreserveFocusSlotAndSavedOrder() {
        val original = editorOrder(emptyList(),devices,pins)
        val removed = togglePin(pins,"sensor.t",original)
        assertEquals(listOf("light.a","camera.b"),removed)
        val rows = editorOrder(original,devices,removed)
        assertEquals(original,rows)
        assertEquals(pins,togglePin(removed,"sensor.t",rows))
        val moved = reorderPins(removed,"camera.b",-1,rows.toSet())
        assertEquals(listOf("camera.b","sensor.t","light.a","light.c"),editorOrder(rows,devices,moved))
        assertFalse("sensor.t" in editorOrder(emptyList(),devices,removed))
    }

    @Test fun editorCanRemoveLastPinAndSurvivesDeviceChanges() {
        val rows = editorOrder(emptyList(),devices,listOf("light.a"))
        val empty = togglePin(listOf("light.a"),"light.a",rows)
        assertTrue(empty.isEmpty())
        assertEquals(rows,editorOrder(rows,devices,empty))
        val remaining = devices.filterNot { it.id == "light.a" }
        assertFalse("light.a" in editorOrder(rows,remaining,pins))
        assertEquals(listOf("camera.b"),togglePin(empty,"camera.b",rows))
    }
}
