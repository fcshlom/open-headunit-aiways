package com.andrerinas.openheadunit.aiways

/**
 * Where the phone's cluster map goes (the driver's display, or the launcher's card on the home screen), and how it
 * is cut to fit. Pure, so the
 * arithmetic is unit-tested.
 *
 * The driver's display shows the top-left [PANEL_W] x [PANEL_H] of the head unit's second display, one
 * pixel for one pixel, in portrait (launcher `ClusterNav.PANEL_W` / `PANEL_H`, calibration grid of
 * 18 November). The phone draws its map into the codec frame minus the announced margins, centred
 * ([AiwaysClusterLadder.Rung.contentWidth] x [contentHeight]). The map window fills the panel with that
 * content: scaled so its height fills the panel, centred, and cut at the sides when it is wider.
 *
 * Under the launcher's strip (4.0.0-aiways.29) the window is shorter, so the same rule scales the map down to the
 * window's height: the whole map stays visible, narrower, with the frame's margins (black) at the sides.
 */
internal object AiwaysClusterGeometry {
    const val PANEL_W = 270
    const val PANEL_H = 480

    /** Where the launcher asks for the map: the driver's display, or a card on the home screen. */
    const val TARGET_CLUSTER = "cluster"
    const val TARGET_HOME = "home"
    /** A home-screen card smaller than this on either side is not a real place: no map there. */
    const val HOME_MIN = 64
    /** And none larger than the head unit's screen (1920 x 720). */
    const val HOME_MAX = 4096
    /**
     * The most of the driver's display the launcher may keep above the map for its song or call strip
     * (4.0.0-aiways.29; the launcher asks for 72). A third of the panel: more would leave the map too small to read,
     * so a larger request is taken as no strip rather than shrinking the map that far.
     */
    const val STRIP_MAX = PANEL_H / 3

    /**
     * Where the map window goes (4.0.0-aiways.24). [TARGET_CLUSTER]: the panel's corner of the second display, as
     * before; from [y] down when the launcher keeps a strip above the map (4.0.0-aiways.29). [TARGET_HOME]: [w] x [h] at ([x], [y]) on the head unit's own screen, where the launcher lays its card
     * while the driver's display shows something else.
     */
    data class Placement(val target: String, val x: Int = 0, val y: Int = 0, val w: Int = PANEL_W, val h: Int = PANEL_H) {
        val home: Boolean get() = target == TARGET_HOME
        fun describe(): String = when {
            home -> "the home screen at $x,$y ${w}x$h"
            y > 0 -> "the driver's display under a $y px strip"
            else -> "the driver's display"
        }
    }

    /** On the driver's display, [top] pixels kept free above the map (0 = the whole panel). */
    fun cluster(top: Int = 0): Placement =
        if (top in 1..STRIP_MAX) Placement(TARGET_CLUSTER, 0, top, PANEL_W, PANEL_H - top) else Placement(TARGET_CLUSTER)

    /**
     * The launcher's request ([AiwaysClusterMap.ACTION_SHOW] extras) as a placement, null for no map. A request
     * without a target is from a launcher before 4.85.0, which only knew the driver's display. A home target without
     * a sensible place is no request: the map stays away rather than land somewhere odd. [top] is the launcher's
     * strip over the driver's display (4.0.0-aiways.29); outside 1..[STRIP_MAX] the map takes the whole panel.
     */
    fun placement(show: Boolean, target: String?, x: Int, y: Int, w: Int, h: Int, top: Int = 0): Placement? = when {
        !show -> null
        target == null || target == TARGET_CLUSTER -> cluster(top)
        target == TARGET_HOME && w in HOME_MIN..HOME_MAX && h in HOME_MIN..HOME_MAX && x in 0..HOME_MAX && y in 0..HOME_MAX ->
            Placement(TARGET_HOME, x, y, w, h)
        else -> null
    }

    /**
     * Whether a home placement lies wholly on a screen of [screenW] x [screenH] pixels (4.0.0-aiways.25). [placement]
     * only knows a generic bound; this checks the real screen before the window is added, so a stale or wrong
     * place cannot put the map off the screen or half over its edge. The driver's display's placement always fits.
     */
    fun fitsScreen(p: Placement, screenW: Int, screenH: Int): Boolean =
        !p.home || (p.x >= 0 && p.y >= 0 && p.x + p.w <= screenW && p.y + p.h <= screenH)

    /** A TextureView transform: scale about the view's origin, then translate, in view pixels. */
    data class Transform(val scaleX: Float, val scaleY: Float, val translateX: Float, val translateY: Float)

    /**
     * The transform for a TextureView of [viewW] x [viewH] that shows a decoded frame of the rung's codec
     * size. A TextureView first stretches the whole frame over the view; this undoes that and maps the
     * content as described above.
     */
    fun transform(rung: AiwaysClusterLadder.Rung, viewW: Int = PANEL_W, viewH: Int = PANEL_H): Transform {
        val bw = rung.codecWidth.toFloat()
        val bh = rung.codecHeight.toFloat()
        val cw = rung.contentWidth.toFloat()
        val ch = rung.contentHeight.toFloat()
        val cx = (bw - cw) / 2f
        val cy = (bh - ch) / 2f
        val s = viewH / ch
        // the frame's x that lands on the view's left edge: the content's centre minus half the view
        val x0 = cx + cw / 2f - viewW / (2f * s)
        return Transform(
            scaleX = s * bw / viewW,
            scaleY = s * bh / viewH,
            translateX = -s * x0,
            translateY = -s * cy,
        )
    }
}
