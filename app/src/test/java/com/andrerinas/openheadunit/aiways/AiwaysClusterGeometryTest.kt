package com.andrerinas.openheadunit.aiways

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiwaysClusterGeometryTest {

    private val eps = 0.01f

    /** Where a pixel of the decoded frame lands in the view, the way a TextureView maps it. */
    private fun place(t: AiwaysClusterGeometry.Transform, rung: AiwaysClusterLadder.Rung, xb: Float, yb: Float): Pair<Float, Float> {
        val w = AiwaysClusterGeometry.PANEL_W.toFloat()
        val h = AiwaysClusterGeometry.PANEL_H.toFloat()
        // the default stretch of the whole frame over the view, then the transform
        val xd = xb * w / rung.codecWidth
        val yd = yb * h / rung.codecHeight
        return Pair(t.scaleX * xd + t.translateX, t.scaleY * yd + t.translateY)
    }

    @Test
    fun `the fitted rung's content fills the panel pixel for pixel`() {
        val fit = AiwaysClusterLadder.RUNGS[1]
        val t = AiwaysClusterGeometry.transform(fit)
        // the content starts 265 px in (half of the 530 px margin) and is 270 wide
        val (l, top) = place(t, fit, 265f, 0f)
        val (r, bottom) = place(t, fit, 535f, 480f)
        assertEquals(0f, l, eps)
        assertEquals(0f, top, eps)
        assertEquals(270f, r, eps)
        assertEquals(480f, bottom, eps)
    }

    @Test
    fun `the safe rung is scaled to the panel's height and cut at the sides, centred`() {
        val safe = AiwaysClusterLadder.RUNGS[0]
        val t = AiwaysClusterGeometry.transform(safe)
        val (_, top) = place(t, safe, 640f, 0f)
        val (centre, bottom) = place(t, safe, 640f, 720f)
        assertEquals(0f, top, eps)
        assertEquals(480f, bottom, eps)
        assertEquals(135f, centre, eps)   // the frame's centre on the panel's centre
        // 405 frame pixels (2/3 scale) fill the 270 px panel: 437.5 .. 842.5
        assertEquals(0f, place(t, safe, 437.5f, 0f).first, eps)
        assertEquals(270f, place(t, safe, 842.5f, 0f).first, eps)
    }

    @Test
    fun `a request without a target is for the driver's display (launcher before 4_85)`() {
        val p = AiwaysClusterGeometry.placement(true, null, -1, -1, -1, -1)
        assertEquals(AiwaysClusterGeometry.Placement(AiwaysClusterGeometry.TARGET_CLUSTER), p)
        assertEquals(AiwaysClusterGeometry.PANEL_W, p!!.w)
        assertEquals(AiwaysClusterGeometry.PANEL_H, p.h)
    }

    @Test
    fun `the home screen's card is taken as it comes`() {
        val p = AiwaysClusterGeometry.placement(true, AiwaysClusterGeometry.TARGET_HOME, 1580, 65, 302, 536)
        assertEquals(AiwaysClusterGeometry.Placement(AiwaysClusterGeometry.TARGET_HOME, 1580, 65, 302, 536), p)
        assertEquals(true, p!!.home)
    }

    @Test
    fun `no show, an unknown target or an odd place is no map`() {
        assertNull(AiwaysClusterGeometry.placement(false, AiwaysClusterGeometry.TARGET_CLUSTER, 0, 0, 0, 0))
        assertNull(AiwaysClusterGeometry.placement(true, "dashboard", 0, 0, 300, 500))
        assertNull(AiwaysClusterGeometry.placement(true, AiwaysClusterGeometry.TARGET_HOME, -1, -1, -1, -1))
        assertNull(AiwaysClusterGeometry.placement(true, AiwaysClusterGeometry.TARGET_HOME, 100, 100, 10, 500))
        assertNull(AiwaysClusterGeometry.placement(true, AiwaysClusterGeometry.TARGET_HOME, -5, 100, 300, 500))
    }

    @Test
    fun `the map fills a home card of the panel's proportions without a cut`() {
        val fit = AiwaysClusterLadder.RUNGS[1]
        val w = 302f
        val h = 536f
        val t = AiwaysClusterGeometry.transform(fit, w.toInt(), h.toInt())
        // a frame pixel through the TextureView's stretch over this view, then the transform
        fun at(xb: Float, yb: Float) = Pair(t.scaleX * xb * w / fit.codecWidth + t.translateX, t.scaleY * yb * h / fit.codecHeight + t.translateY)
        val (l, top) = at(265f, 0f)
        val (r, bottom) = at(535f, 480f)
        assertEquals(0f, l, 0.5f)
        assertEquals(0f, top, eps)
        assertEquals(w, r, 0.5f)
        assertEquals(h, bottom, eps)
    }

    @Test
    fun `a home place must lie wholly on the real screen`() {
        val card = AiwaysClusterGeometry.Placement(AiwaysClusterGeometry.TARGET_HOME, 1580, 65, 302, 536)
        assertEquals(true, AiwaysClusterGeometry.fitsScreen(card, 1920, 720))
        assertEquals(false, AiwaysClusterGeometry.fitsScreen(card.copy(x = 1700), 1920, 720))
        assertEquals(false, AiwaysClusterGeometry.fitsScreen(card.copy(x = 4000), 1920, 720))
        assertEquals(false, AiwaysClusterGeometry.fitsScreen(card.copy(y = 300), 1920, 720))
        assertEquals(true, AiwaysClusterGeometry.fitsScreen(AiwaysClusterGeometry.Placement(AiwaysClusterGeometry.TARGET_CLUSTER), 1, 1))
    }

    @Test
    fun `a strip over the driver's display puts the map under it`() {
        val p = AiwaysClusterGeometry.placement(true, AiwaysClusterGeometry.TARGET_CLUSTER, -1, -1, -1, -1, 72)!!
        assertEquals(0, p.x)
        assertEquals(72, p.y)
        assertEquals(AiwaysClusterGeometry.PANEL_W, p.w)
        assertEquals(AiwaysClusterGeometry.PANEL_H - 72, p.h)
        assertEquals(false, p.home)
    }

    @Test
    fun `no strip, or one too high, leaves the map the whole panel`() {
        val whole = AiwaysClusterGeometry.Placement(AiwaysClusterGeometry.TARGET_CLUSTER)
        assertEquals(whole, AiwaysClusterGeometry.placement(true, AiwaysClusterGeometry.TARGET_CLUSTER, -1, -1, -1, -1, 0))
        assertEquals(whole, AiwaysClusterGeometry.placement(true, AiwaysClusterGeometry.TARGET_CLUSTER, -1, -1, -1, -1, -5))
        assertEquals(whole, AiwaysClusterGeometry.placement(true, AiwaysClusterGeometry.TARGET_CLUSTER, -1, -1, -1, -1, 300))
    }

    @Test
    fun `under the strip the whole map is scaled down to the window, centred`() {
        val fit = AiwaysClusterLadder.RUNGS[1]
        val w = 270f
        val h = 408f
        val t = AiwaysClusterGeometry.transform(fit, w.toInt(), h.toInt())
        fun at(xb: Float, yb: Float) = Pair(t.scaleX * xb * w / fit.codecWidth + t.translateX, t.scaleY * yb * h / fit.codecHeight + t.translateY)
        // the content (frame x 265..535) keeps its proportions: 270 x 480 into 229.5 x 408, centred
        val (l, top) = at(265f, 0f)
        val (r, bottom) = at(535f, 480f)
        assertEquals(0f, top, eps)
        assertEquals(408f, bottom, eps)
        assertEquals(20.25f, l, eps)
        assertEquals(249.75f, r, eps)
    }
}
