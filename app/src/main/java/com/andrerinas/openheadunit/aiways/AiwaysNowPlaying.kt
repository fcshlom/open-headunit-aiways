package com.andrerinas.openheadunit.aiways

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.andrerinas.openheadunit.aap.protocol.proto.MediaPlayback
import com.andrerinas.openheadunit.utils.protoUint32ToLong
import java.io.ByteArrayOutputStream

/**
 * What the phone plays, for the launcher's page on the driver's display (4.0.0-aiways.34).
 *
 * Android Auto sends the car the title, the artist (YouTube: the channel), the cover, the length and, about once
 * a second, the position, on the media playback channel. That channel is separate from the music's sound, so it also
 * works on this car, where the sound goes over Bluetooth. Until now it only fed this app's own MediaSession, and
 * only with "sync media session" switched on.
 *
 * Sent to the launcher as [ACTION], under the signature permission [AiwaysCarPower.PERMISSION]: at once on a new
 * track, a new cover, play, pause and a jump in the song, and every [AiwaysNowPlayingPolicy.HEARTBEAT_MS] while
 * playing, so a launcher that restarted has it again within seconds and one that hears nothing knows this app is
 * gone. Every broadcast is complete, the cover included (scaled down to [AiwaysNowPlayingPolicy.ART_MAX_PX], a few
 * tens of KB). The end of the session sends `ended`.
 *
 * All state lives on one worker thread, which also decodes the covers. Logged as `[nowplaying]`; titles and artists
 * are not written, only how long they are, as the logs are copied to GitHub.
 */
internal object AiwaysNowPlaying {
    const val ACTION = "com.adayo.radio.NOW_PLAYING"
    private const val TAG = "nowplaying"
    private const val JPEG_QUALITY = 85

    private val worker by lazy {
        Handler(HandlerThread("aiways-nowplaying").also { it.start() }.looper)
    }

    // worker thread only
    private var context: Context? = null
    private var title = ""
    private var artist = ""
    private var album = ""
    private var app = ""
    private var durationMs = 0L
    private var art: ByteArray? = null
    /** Hash of the cover as the phone sent it, 0 = none: the same one is not scaled again. */
    private var artHash = 0
    private var playing = false
    private var positionMs = -1L
    private var positionAt = 0L
    private var sent: AiwaysNowPlayingPolicy.Sent? = null

    /** A new track, or the same one again with its cover. Any thread. */
    fun onMetadata(ctx: Context, meta: MediaPlayback.MediaMetaData) {
        val appContext = ctx.applicationContext
        worker.post {
            context = appContext
            val newTitle = meta.song.trim()
            val newArtist = meta.artist.trim()
            if (newTitle != title || newArtist != artist) {
                positionMs = -1L   // the old track's; the next status brings the new one's
            }
            title = newTitle
            artist = newArtist
            album = meta.album.trim()
            durationMs = if (meta.hasDurationSeconds()) meta.durationSeconds.protoUint32ToLong() * 1000L else 0L
            takeArt(if (meta.hasAlbumArt() && !meta.albumArt.isEmpty) meta.albumArt.toByteArray() else null)
            sendIfDue()
        }
    }

    /** Playing or not, and where; about once a second while playing. Any thread. */
    fun onStatus(ctx: Context, status: MediaPlayback.MediaPlaybackStatus, isPlaying: Boolean) {
        val appContext = ctx.applicationContext
        val now = SystemClock.elapsedRealtime()
        worker.post {
            context = appContext
            if (status.hasMediaSource()) app = status.mediaSource.trim()
            if (status.hasPlaybackSeconds()) {
                positionMs = status.playbackSeconds.protoUint32ToLong() * 1000L
                positionAt = now
            }
            playing = isPlaying
            sendIfDue()
        }
    }

    /** The Android Auto session ended: the launcher takes its page away. Any thread. */
    fun onSessionEnd() {
        worker.post {
            worker.removeCallbacks(heartbeat)
            val had = sent != null
            title = ""
            artist = ""
            album = ""
            app = ""
            durationMs = 0L
            art = null
            artHash = 0
            playing = false
            positionMs = -1L
            sent = null
            if (had) {
                broadcast(Intent(ACTION).putExtra("ended", true))
                AiwaysLog.event(TAG, "session ended")
            }
        }
    }

    /** Some players report no position every second, so the repeats do not wait for the phone. */
    private val heartbeat = Runnable { sendIfDue() }

    private fun sendIfDue() {
        val now = SystemClock.elapsedRealtime()
        val state = AiwaysNowPlayingPolicy.Sent(
            track = "$title\n$artist\n$album\n$app\n$durationMs", artHash = artHash, playing = playing,
            positionMs = positionMs, positionAt = positionAt, sentAt = now
        )
        val before = sent
        if (title.isNotEmpty() && AiwaysNowPlayingPolicy.due(before, state)) {
            sent = state
            broadcast(
                Intent(ACTION).putExtra("title", title).putExtra("artist", artist).putExtra("album", album)
                    .putExtra("app", app).putExtra("playing", playing).putExtra("duration_ms", durationMs)
                    // the position and when it was true (elapsedRealtime, the same clock in both apps)
                    .putExtra("position_ms", positionMs).putExtra("position_at", positionAt)
                    .putExtra("art", art)
            )
            if (before == null || before.track != state.track || before.artHash != state.artHash) {
                AiwaysLog.event(
                    TAG, "track from '$app': title <${title.length} chars>, artist <${artist.length} chars>, " +
                        "${durationMs / 1000} s, cover ${art?.let { "${it.size} bytes" } ?: "none"}"
                )
            }
        }
        worker.removeCallbacks(heartbeat)
        if (playing) worker.postDelayed(heartbeat, AiwaysNowPlayingPolicy.HEARTBEAT_MS)
    }

    private fun broadcast(intent: Intent) {
        try {
            context?.sendBroadcast(intent, AiwaysCarPower.PERMISSION)
        } catch (e: Exception) {
            AiwaysLog.event(TAG, "broadcast failed: $e")
        }
    }

    private fun takeArt(raw: ByteArray?) {
        val hash = raw?.contentHashCode() ?: 0
        if (hash == artHash) return
        artHash = hash
        art = raw?.let { shrink(it) }
    }

    /** The cover as a small JPEG, null when it cannot be read. */
    private fun shrink(raw: ByteArray): ByteArray? {
        try {
            val opts = BitmapFactory.Options()
            opts.inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
            val sourceWidth = opts.outWidth
            val sourceHeight = opts.outHeight
            if (sourceWidth <= 0 || sourceHeight <= 0) {
                AiwaysLog.event(TAG, "cover of ${raw.size} bytes cannot be read")
                return null
            }
            opts.inJustDecodeBounds = false
            opts.inSampleSize = AiwaysNowPlayingPolicy.sampleSize(sourceWidth, sourceHeight)
            val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, opts) ?: return null
            val (w, h) = AiwaysNowPlayingPolicy.fit(decoded.width, decoded.height)
            val small = if (w == decoded.width && h == decoded.height) decoded
            else Bitmap.createScaledBitmap(decoded, w, h, true)
            val out = ByteArrayOutputStream()
            small.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            if (small !== decoded) small.recycle()
            decoded.recycle()
            AiwaysLog.event(TAG, "cover ${sourceWidth}x$sourceHeight (${raw.size} bytes) -> ${w}x$h (${out.size()} bytes)")
            return out.toByteArray()
        } catch (e: RuntimeException) {
            AiwaysLog.event(TAG, "cover failed: $e")
        } catch (e: OutOfMemoryError) {
            AiwaysLog.event(TAG, "no memory for a cover of ${raw.size} bytes")
        }
        return null
    }
}
