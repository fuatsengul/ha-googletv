package org.hagoogletv

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MonitorLayoutTest {
    private val first = Monitor("camera.garden",0)
    private val second = Monitor("camera.porch",1)

    @Test fun bothWindowsCanStartInTheSameCorner() {
        for (corner in 0..3) {
            val a = nextMonitor(emptyList(),first.id,corner,null)!!
            val b = nextMonitor(listOf(a),second.id,corner,null)!!
            assertEquals(corner,a.corner)
            assertEquals(28,a.percent)
            assertEquals(corner,b.corner)
            assertNull(nextMonitor(listOf(a),a.id,corner,null))
            assertNull(nextMonitor(listOf(a,b),"camera.third",corner,null))
        }
    }

    @Test fun eachWindowMovesAndResizesWithoutChangingItsSibling() {
        assertEquals(1,first.advance()!!.corner)
        assertEquals(30,first.resize(1).percent)
        assertEquals(26,first.resize(-1).percent)
        assertEquals(1,second.corner)
        assertEquals(28,second.percent)
        assertEquals(46,first.copy(percent=46).resize(1).percent)
        assertEquals(16,first.copy(percent=16).resize(-1).percent)
    }

    @Test fun savedSizesAndCornersFollowCameraEvenWhenReopenedInReverseOrder() {
        val settings = JSONObject()
        first.copy(corner=2,percent=38).saveTo(settings)
        second.copy(corner=3,percent=16).saveTo(settings)
        val restored = JSONObject(settings.toString())
        val b = nextMonitor(emptyList(),second.id,0,restored)!!
        val a = nextMonitor(listOf(b),first.id,0,restored)!!
        assertEquals(first.copy(corner=2,percent=38),a)
        assertEquals(second.copy(corner=3,percent=16),b)
        val collision = nextMonitor(listOf(first.copy(corner=3)),second.id,0,restored)!!
        assertEquals(3,collision.corner)
        assertEquals(16,collision.percent)
    }

    @Test fun cycleVisitsEveryCornerThenOffAndRestartsAtTopRightWithSavedWidth() {
        val settings = JSONObject()
        var camera = first.copy(percent=34)
        for (next in 1..3) {
            assertEquals(corners[next],camera.nextLabel)
            camera = camera.advance()!!
            assertEquals(first.copy(corner=next,percent=34),camera)
        }
        assertEquals("Off",camera.nextLabel)
        assertNull(camera.advance())
        camera.restart().saveTo(settings)
        assertEquals(first.copy(percent=34),nextMonitor(listOf(second),first.id,3,settings))
    }

    @Test fun sharedCornerKeepsFirstFeedAtEdgeWithSmallHorizontalGap() {
        for (corner in 0..3) for (panel in listOf(false,true)) {
            val a = first.copy(corner=corner,percent=36)
            val b = second.copy(corner=corner,percent=22)
            val rects = monitorBounds(listOf(a,b),1920,1080,panel,false)
            val outer = rects.getValue(a.id)
            val inner = rects.getValue(b.id)
            assertEquals(monitorBounds(listOf(a),1920,1080,panel,false)[a.id],outer)
            if (corner < 2) assertEquals(outer.x,inner.x + inner.width + 12)
            else assertEquals(inner.x,outer.x + outer.width + 12)
            if (corner == 0 || corner == 3) assertEquals(outer.y,inner.y)
            else assertEquals(outer.y + outer.height,inner.y + inner.height)
        }
    }

    @Test fun allCornerPairsFitWithOrWithoutThePanel() {
        for ((width,height) in listOf(1280 to 720,1920 to 1080,3840 to 2160)) {
            for (panel in listOf(true,false)) for (dashboard in listOf(true,false)) {
                for (i in 0..3) for (j in 0..3) {
                    for (left in 16..46 step 2) for (right in 16..46 step 2) {
                        val a = first.copy(corner=i,percent=left)
                        val b = second.copy(corner=j,percent=right)
                        val rects = monitorBounds(listOf(a,b),width,height,panel,dashboard)
                        assertFalse(rects.getValue(a.id).overlaps(rects.getValue(b.id)))
                        val firstRect = rects.getValue(a.id)
                        val secondRect = rects.getValue(b.id)
                        val margin = minOf(width / 72,height / 40)
                        val gap = width / 160
                        val available = width - 2*margin - gap - if (panel) (width * PANEL_WIDTH + 480) / 960 else 0
                        val total = width * left / 100 + width * right / 100
                        if (i == j) {
                            val (l,r) = listOf(firstRect,secondRect).sortedBy { it.x }
                            assertEquals(gap,r.x - l.x - l.width)
                            assertTrue(l.y == r.y || l.y + l.height == r.y + r.height)
                        }
                        for (window in listOf(a,b)) {
                            val rect = rects.getValue(window.id)
                            val end = if (panel) width - width * PANEL_WIDTH / 960 else width
                            assertTrue(rect.x >= 0 && rect.x + rect.width <= end)
                            assertTrue(rect.y >= 0 && rect.y + rect.height <= height)
                            val requested = width * window.percent / 100
                            if (i == j && total > available) {
                                assertEquals(requested.toDouble() * available / total,rect.width.toDouble(),1.0)
                            } else assertEquals(requested,rect.width)
                            assertEquals(rect.width * 9 / 16,rect.height)
                        }
                    }
                }
            }
        }
    }

    @Test fun closingOneDoesNotMoveTheOtherDuringPlayback() {
        val both = monitorBounds(listOf(first,second),1920,1080,false,false)
        val remaining = monitorBounds(listOf(second),1920,1080,false,false)
        assertEquals(both[second.id],remaining[second.id])
    }

    @Test fun twoFloatingStreamsLeaveNoAutomaticPreviewSlots() {
        val all = listOf(first.id,second.id,"camera.third")
        assertTrue(previewIds(all,"camera.third",setOf(first.id,second.id)).isEmpty())
        assertEquals(listOf("camera.third"),previewIds(all,"camera.third",setOf(first.id)))
    }
}
