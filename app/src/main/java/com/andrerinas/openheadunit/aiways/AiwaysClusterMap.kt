package com.andrerinas.openheadunit.aiways

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager

/**
 * The phone's cluster map on the driver's display (4.0.0-aiways.21), or on the home screen (4.0.0-aiways.24).
 *
 * The launcher decides where the map goes during guidance: on the driver's display (its view "map", with
 * the call or the song drawn over it), on its home screen (views "default" and "arrows"), or nowhere. It
 * asks with [ACTION_SHOW] (`show` true or false) every few seconds while it wants the map; without a request for [REQUEST_STALE_MS] the map goes, so a launcher
 * that died cannot leave it standing. This app answers with [ACTION_STATE] (`showing`, `reason`) on
 * every change and every [STATE_EVERY_MS]: `showing` only while frames really reach the panel. Both
 * go under the signature permission [AiwaysCarPower.PERMISSION].
 *
 * Where (4.0.0-aiways.24): the request's `target` is "cluster" (the driver's display, also when it has no target:
 * an older launcher) or "home" with the place of the launcher's card on the head unit's own screen (`x`, `y`, `w`,
 * `h`, pixels; [AiwaysClusterGeometry.placement]). The launcher asks for "home" while the driver's display shows its
 * default page or the arrows and the home screen is in front with nothing over it; it asks again at once when that
 * changes, and "no map" when it leaves. There is one stream, so there is one window: a new place closes it and opens
 * it again there (and asks for a keyframe). Every answer says the target, which also tells the launcher that this
 * app knows the home screen.
 *
 * The strip (4.0.0-aiways.29): with "cluster" the request may carry `top`, the height the launcher keeps at the top of
 * the panel for the song or the call (launcher `ClusterNav.MAP_STRIP_H`, 4.94.0). The window then starts there and
 * is that much shorter, the map scaled down into it, so the launcher's strip covers nothing of it. A change of `top`
 * only moves and resizes the window (no new decoder, no keyframe wait), and is answered at once. Every answer on the
 * driver's display carries `top` (0 for the whole panel): a launcher that gets no `top` back knows this app does not
 * move the map and keeps its card floating over it.
 *
 * The window on the driver's display: a TextureView of the panel's size ([AiwaysClusterGeometry]) at the top-left
 * corner of the head unit's second display, the part the driver's display shows (as the launcher's ClusterNav).
 * TYPE_SYSTEM_OVERLAY puts it above Adayo's page (TYPE_SYSTEM_ALERT) and below the launcher's window
 * (TYPE_SYSTEM_ERROR), which draws the call or the song over the map. On the home screen: a TextureView exactly
 * over the launcher's card, TYPE_PHONE, above the launcher's own window and below dialogs of the system; the
 * launcher takes the map away whenever anything covers its screen. Either takes no touch and no focus: a tap goes
 * through to the launcher's card under it.
 *
 * The stream comes from [AiwaysClusterTest] (channel 14). A decoder joining a running stream needs a
 * keyframe, and the phone sends one only every minute or so, so the window asks for one with a focus
 * release and regain on channel 14, as the main screen does ([AiwaysClusterTest.requestKeyframe]); at
 * most every [KEYFRAME_RETRY_MS] while the decoder waits. A STOP from the phone (also the answer to that
 * release) keeps the window: the map is only reported as not showing until frames come again.
 *
 * Window and state live on the main thread; frames arrive on the transport's reader thread and go
 * straight to the decoder's queue. Logged as `[clustermap]`.
 */
internal object AiwaysClusterMap {
    const val ACTION_SHOW = "com.aiways.headunit.CLUSTER_MAP"
    const val ACTION_STATE = "com.adayo.radio.CLUSTER_MAP_STATE"
    private const val TAG = "clustermap"

    private const val REQUEST_STALE_MS = 10_000L
    /** No frame on the panel for this long: not showing (the launcher draws its full card again). */
    private const val FRAME_STALE_MS = 3_000L
    private const val STATE_EVERY_MS = 2_000L
    private const val KEYFRAME_RETRY_MS = 5_000L
    /** After a decoder or window failure, no new try for this long. */
    private const val RETRY_AFTER_FAILURE_MS = 60_000L
    private const val TICK_MS = 1_000L
    private const val STATS_EVERY_MS = 30_000L

    private val main = Handler(Looper.getMainLooper())
    private var context: Context? = null

    // main thread
    /** Where the launcher wants the map, null nowhere. */
    private var requested: AiwaysClusterGeometry.Placement? = null
    private var requestAt = 0L
    /** Where the open window is. */
    private var placed: AiwaysClusterGeometry.Placement? = null
    /** The home window's place was corrected once after layout (checkPlace). */
    private var placeFixed = false
    /** The last home place that was not on the screen (logged once). */
    private var placedFailed: AiwaysClusterGeometry.Placement? = null
    private var wm: WindowManager? = null
    private var view: TextureView? = null
    private var surface: Surface? = null
    private var showing = false
    /** The `top` last sent to the launcher. */
    private var reportedTop = 0
    private var stateAt = 0L
    private var keyframeAt = 0L
    private var failedAt = 0L
    private var ticking = false
    private var statsAt = 0L
    private var statsRendered = 0L
    private var noDisplayLogged = false

    @Volatile private var decoder: AiwaysClusterDecoder? = null
    @Volatile private var renderedAt = 0L
    // the stream, from the reader thread
    @Volatile private var codecConfig: ByteArray? = null
    @Volatile private var streamSeen = false

    /** Registered by AapService next to the car power receiver. */
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_SHOW) return
            val placement = AiwaysClusterGeometry.placement(
                intent.getBooleanExtra("show", false), intent.getStringExtra("target"),
                intent.getIntExtra("x", -1), intent.getIntExtra("y", -1), intent.getIntExtra("w", -1), intent.getIntExtra("h", -1),
                intent.getIntExtra("top", 0),
            )
            if (placement == null && intent.getBooleanExtra("show", false)) {
                log("a request with no usable place: target ${intent.getStringExtra("target")}, " +
                    "${intent.getIntExtra("x", -1)},${intent.getIntExtra("y", -1)} " +
                    "${intent.getIntExtra("w", -1)}x${intent.getIntExtra("h", -1)}")
            }
            onRequest(context.applicationContext ?: context, placement)
        }
    }

    private fun log(message: String) = AiwaysLog.event(TAG, message)

    private fun onRequest(ctx: Context, placement: AiwaysClusterGeometry.Placement?) {
        context = ctx
        if (placement != requested) {
            log(if (placement != null) "the launcher asks for the map on ${placement.describe()}" else "the launcher asks for no map")
        }
        requested = placement
        requestAt = SystemClock.elapsedRealtime()
        if (!ticking) {
            ticking = true
            main.post(tick)
        }
        update()
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (requested != null && now - requestAt > REQUEST_STALE_MS) {
                requested = null
                log("no request from the launcher for ${REQUEST_STALE_MS / 1000} s: map off")
            }
            update()
            val d = decoder
            if (d != null && d.waitingForKeyframe() && now - keyframeAt >= KEYFRAME_RETRY_MS) {
                keyframeAt = now
                if (AiwaysClusterTest.requestKeyframe()) log("asked the phone for a keyframe")
            }
            if (d != null && now - statsAt >= STATS_EVERY_MS) {
                log("map: ${d.rendered - statsRendered} frames to the panel in ${(now - statsAt) / 1000} s; in all " +
                    "${d.lost} lost (backlog), ${d.skipped} decoded but not shown, ${d.waited} before a keyframe")
                statsAt = now
                statsRendered = d.rendered
            }
            report(now)
            if (requested != null || view != null) {
                main.postDelayed(this, TICK_MS)
            } else {
                ticking = false
            }
        }
    }

    /** Tells the launcher whether the map is on the panel: on a change, and every STATE_EVERY_MS. */
    private fun report(now: Long) {
        val on = view != null && decoder != null && renderedAt > 0 && now - renderedAt < FRAME_STALE_MS
        val top = placed?.takeIf { !it.home }?.y ?: 0
        if (on == showing && top == reportedTop && now - stateAt < STATE_EVERY_MS) return
        val reason = when {
            on -> "frames"
            requested == null -> "not asked"
            !streamSeen -> "no stream from the phone"
            view == null -> "no window"
            renderedAt == 0L -> "waiting for the first frame"
            else -> "no frame for ${(now - renderedAt) / 1000} s"
        }
        val where = (if (on) placed else requested) ?: placed
        if (on != showing) log(if (on) "map on ${where?.describe()}" else "map not showing: $reason")
        showing = on
        reportedTop = top
        stateAt = now
        val ctx = context ?: return
        try {
            // the target always goes along: it tells the launcher this app can show the map on the home screen
            ctx.sendBroadcast(Intent(ACTION_STATE).putExtra("showing", on).putExtra("reason", reason)
                .putExtra("target", where?.target ?: AiwaysClusterGeometry.TARGET_CLUSTER)
                // where the map starts on the driver's display: the launcher draws its strip above it
                .putExtra("top", top), AiwaysCarPower.PERMISSION)
        } catch (e: Exception) {
            log("state broadcast failed: $e")
        }
    }

    /** Opens or closes the window to match the request and the stream. Main thread. */
    private fun update() {
        val where = requested
        val want = where != null && streamSeen && AiwaysClusterTest.currentRung() != null
        if (view != null && want && placed != where) {
            if (placed?.home == false && where?.home == false && resize(where)) {
                report(SystemClock.elapsedRealtime())   // the launcher draws its strip as soon as the map has moved
                return
            }
            close("moving to ${where?.describe()}")   // one stream, one window: reopened at the new place below
        }
        if (want && view == null) {
            if (failedAt > 0 && SystemClock.elapsedRealtime() - failedAt < RETRY_AFTER_FAILURE_MS) return
            open(where!!)
        } else if (!want && view != null) {
            close(if (where == null) "the launcher wants no map" else "the stream ended")
        }
    }

    private fun open(where: AiwaysClusterGeometry.Placement) {
        val ctx = context ?: return
        val rung = AiwaysClusterTest.currentRung() ?: return
        val displays = ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val display = try {
            if (where.home) displays.getDisplay(Display.DEFAULT_DISPLAY) else displays.displays.let { if (it.size > 1) it[1] else null }
        } catch (e: RuntimeException) {
            null
        }
        if (display == null) {
            if (!noDisplayLogged) log(if (where.home) "no screen of the head unit's own" else "no second display: nothing to draw on")
            noDisplayLogged = true
            return
        }
        noDisplayLogged = false
        if (where.home) {
            val m = android.util.DisplayMetrics()
            display.getRealMetrics(m)
            if (!AiwaysClusterGeometry.fitsScreen(where, m.widthPixels, m.heightPixels)) {
                // not on the screen: no window (tried again each tick, logged once per place)
                if (placedFailed != where) log("${where.describe()} is not on the ${m.widthPixels}x${m.heightPixels} screen: no map")
                placedFailed = where
                return
            }
        }
        try {
            // a context bound to that display: its WindowManager adds windows there, as Presentation does
            val dc = ctx.createDisplayContext(display)
            val w = dc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val tv = TextureView(dc)
            tv.surfaceTextureListener = textureListener
            @Suppress("DEPRECATION")
            val lp = WindowManager.LayoutParams(
                where.w, where.h,
                // home: just above the launcher's window; driver's display: above Adayo's page, below the launcher's
                if (where.home) WindowManager.LayoutParams.TYPE_PHONE else WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_FULLSCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                    // home: the unit's window manager moves and cuts overlay windows that keep to its limits (the
                    // launcher's own windows need this flag too); the place is checked after layout (checkPlace)
                    (if (where.home) WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS else 0),
                PixelFormat.OPAQUE,
            )
            lp.gravity = Gravity.TOP or Gravity.LEFT
            lp.x = where.x
            lp.y = where.y
            lp.title = "AiwaysClusterMap"
            // the picture follows the view's real size, also when the window manager changes it after the first layout
            tv.addOnLayoutChangeListener { v, l, t, r, b, ol, ot, or, ob ->
                if (r - l != or - ol || b - t != ob - ot) fitPicture(v as TextureView, r - l, b - t, "laid out")
                if (where.home) main.post { checkPlace(v as TextureView, where) }
            }
            w.addView(tv, lp)
            wm = w
            view = tv
            placed = where
            placeFixed = false
            renderedAt = 0L
            statsAt = SystemClock.elapsedRealtime()
            statsRendered = 0L
            log("window added on display #${display.displayId} (${where.describe()}) for ${rung.describe()}")
        } catch (e: RuntimeException) {
            failedAt = SystemClock.elapsedRealtime()
            log("cannot add the window: $e")
        }
    }

    /**
     * On the driver's display, the launcher's strip came or went: the same window moves and changes height, and the
     * running decoder keeps going (the layout listener fits the picture to the new size). False when the window
     * could not be changed: it is then closed and opened again at the new place.
     */
    private fun resize(where: AiwaysClusterGeometry.Placement): Boolean {
        val tv = view ?: return false
        return try {
            val lp = tv.layoutParams as WindowManager.LayoutParams
            lp.x = where.x
            lp.y = where.y
            lp.width = where.w
            lp.height = where.h
            wm?.updateViewLayout(tv, lp)
            placed = where
            log("window moved to ${where.describe()}")
            true
        } catch (e: RuntimeException) {
            log("window could not be moved: $e")
            false
        }
    }

    private fun close(reason: String) {
        decoder?.stop()
        decoder = null
        surface?.release()
        surface = null
        val tv = view
        if (tv != null) {
            try {
                wm?.removeView(tv)
            } catch (_: RuntimeException) {
                // the display is gone, and its windows with it
            }
            log("window removed: $reason")
        }
        view = null
        wm = null
        placed = null
        renderedAt = 0L
    }

    /**
     * Fits the phone's picture into the view at its real size (AiwaysClusterGeometry.transform). Before 4.0.0-aiways.26
     * this ran only once, at the first size: a window that the system laid out again at another size kept a picture
     * fitted for the old one (on the home screen on 28 November the map covered only the left half of the card).
     */
    private fun fitPicture(tv: TextureView, width: Int, height: Int, why: String?) {
        val rung = AiwaysClusterTest.currentRung() ?: return
        if (width <= 0 || height <= 0) return
        val t = AiwaysClusterGeometry.transform(rung, width, height)
        tv.setTransform(Matrix().apply {
            setScale(t.scaleX, t.scaleY)
            postTranslate(t.translateX, t.translateY)
        })
        if (why != null) log("picture fitted again to ${width}x$height ($why)")
    }

    /**
     * Where the home window really is, against the launcher's card: logged, and a different position corrected once
     * (as the launcher does for its own windows on this unit, ControlBarService.checkSheet).
     */
    private fun checkPlace(tv: TextureView, where: AiwaysClusterGeometry.Placement) {
        if (view !== tv || placed != where || tv.width == 0) return
        val at = IntArray(2)
        tv.getLocationOnScreen(at)
        val dx = where.x - at[0]
        val dy = where.y - at[1]
        val sizeOk = tv.width == where.w && tv.height == where.h
        if (Math.abs(dx) <= 2 && Math.abs(dy) <= 2 && sizeOk) return
        log("home window on the screen at ${at[0]},${at[1]} ${tv.width}x${tv.height}, meant for ${where.x},${where.y} ${where.w}x${where.h}")
        if (placeFixed) return
        placeFixed = true
        try {
            val lp = tv.layoutParams as WindowManager.LayoutParams
            lp.x += dx
            lp.y += dy
            lp.width = where.w
            lp.height = where.h
            wm?.updateViewLayout(tv, lp)
            log("home window moved by $dx,$dy")
        } catch (e: RuntimeException) {
            log("home window could not be moved: $e")
        }
    }

    private val textureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
            val rung = AiwaysClusterTest.currentRung() ?: return
            view?.let { fitPicture(it, width, height, null) }
            val s = Surface(st)
            surface = s
            val d = AiwaysClusterDecoder(s, rung.codecWidth, rung.codecHeight, decoderListener)
            decoder = d
            d.start(codecConfig)
            log("decoder started for ${rung.codecWidth}x${rung.codecHeight} into a ${width}x$height view" +
                if (codecConfig == null) ", no codec config yet" else "")
            keyframeAt = SystemClock.elapsedRealtime()
            if (AiwaysClusterTest.requestKeyframe()) log("asked the phone for a keyframe")
        }

        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
            view?.let { fitPicture(it, width, height, "resized") }
        }

        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
            decoder?.stop()
            decoder = null
            surface?.release()
            surface = null
            return true
        }

        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
            if (renderedAt == 0L) log("first frame shown")
            renderedAt = SystemClock.elapsedRealtime()
        }
    }

    private val decoderListener = object : AiwaysClusterDecoder.Listener {
        override fun onFailed(why: String) {
            main.post {
                log("decoder failed: $why")
                failedAt = SystemClock.elapsedRealtime()
                close("decoder failed")
            }
        }
    }

    // From AiwaysClusterTest, on the transport's reader thread.

    /** The phone started the cluster stream (START on channel 14). */
    fun onStreamStart() {
        streamSeen = true
        main.post { update() }
    }

    /** A CODEC_CONFIG payload: kept for the next decoder, and given to the running one. */
    fun onCodecConfig(data: ByteArray, offset: Int, length: Int) {
        codecConfig = data.copyOfRange(offset, offset + length)
        decoder?.offerConfig(data, offset, length)
    }

    /** A DATA payload's Annex B part. */
    fun onFrame(data: ByteArray, offset: Int, length: Int, keyframe: Boolean) {
        decoder?.offer(data, offset, length, keyframe)
    }

    /** The session ended: the window goes, the stream is forgotten. */
    fun onSessionEnd() {
        streamSeen = false
        codecConfig = null
        main.post { if (view != null) close("the session ended") }
    }
}
