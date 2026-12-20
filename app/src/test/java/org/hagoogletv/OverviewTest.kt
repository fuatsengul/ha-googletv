package org.hagoogletv

import org.junit.Assert.*
import org.junit.Test

class OverviewTest {
    private val a = Thing("camera.main","Studio","idle")
    private val b = Thing("camera.alternate","Studio","idle")
    private val c = Thing("camera.kitchen","Kitchen","idle")
    private val lamp = Thing("light.strip","Shelf","on",brightness=40,dimmable=true)
    private val all = listOf(a,b,c,lamp)
    private val pins = listOf(b.id,lamp.id,a.id,c.id)

    @Test fun pinnedOrderPicksTwoFeedsWithoutRepeatingThem() {
        val top = overviewItems(all,pins)
        assertEquals(listOf(b,a),top.cameras)
        assertEquals(listOf(lamp,c),top.devices)
        assertFalse(top.suggested)
    }

    @Test fun hidingOneDuplicatePreservesOtherCamerasAndRestoresInPlace() {
        val filtered = visibleDevices(all,setOf(b.id,lamp.id))
        assertEquals(listOf(a,c,lamp),filtered)
        assertEquals(listOf(a,c),overviewItems(filtered,pins).cameras)
        assertEquals(listOf(b,a),overviewItems(visibleDevices(all,emptySet()),pins).cameras)
    }

    @Test fun unpinnedCamerasNeverStartAndLivePreferenceIsRespected() {
        assertTrue(overviewItems(all,emptyList()).cameras.isEmpty())
        assertEquals(listOf(lamp),overviewItems(all,emptyList()).devices)
        val off = overviewItems(all,pins,live=false)
        assertTrue(off.cameras.isEmpty())
        assertEquals(pins,off.devices.map { it.id })
    }

    @Test fun powerKeysAreAbsoluteAndDimmingUsesFivePointSteps() {
        val actions = mutableListOf<Int?>()
        fun press(t: Thing,key: LightButton) = lightPress(t,key) { actions.add(it) }
        press(lamp,LightButton.On)
        press(lamp.copy(state="off"),LightButton.Off)
        press(lamp.copy(state="unavailable"),LightButton.On)
        press(lamp.copy(dimmable=false),LightButton.Dim)
        assertTrue(actions.isEmpty())
        press(lamp,LightButton.Off)
        press(lamp.copy(state="off"),LightButton.On)
        press(lamp,LightButton.Dim)
        press(lamp,LightButton.Brighten)
        assertEquals(listOf(null,null,35,45),actions)
    }
}
