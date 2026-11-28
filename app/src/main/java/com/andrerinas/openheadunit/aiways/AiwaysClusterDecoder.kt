package com.andrerinas.openheadunit.aiways

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.SystemClock
import android.view.Surface
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Decodes the phone's cluster map (H.264) into [surface]: a second hardware decoder next to the main
 * screen's, on a thread of its own, with the synchronous MediaCodec API (the unit runs Android 4.4).
 *
 * A frame is never thrown away before it is decoded, except all at once with the backlog: every P-frame
 * builds on the one before, so one lost frame smears the map until the next keyframe, and the phone
 * sends one only about once a minute. 4.0.0-aiways.21 still dropped a frame whenever no input buffer
 * came free within 10 ms; on the drive of 28 November that was 5 to 10 frames every 30 s, and the
 * map smeared in sharp turns, when the frames are largest. Now a frame waits for its input buffer.
 *
 * Frames come from the transport's reader thread through [offer], which never blocks: the queue holds
 * [QUEUE] frames (about a second). Only when it is full is the backlog dropped ([lost]), and decoding
 * then waits for the next keyframe, as at the start ([waited]).
 *
 * Every frame is decoded, so the chain stays whole, but not every one is shown: when the decoder catches
 * up after a stall it hands back several frames at once, and only those at least [RenderPacer.MIN_GAP_MS]
 * after the last shown one go to the surface; the rest are released unshown ([skipped]). At the phone's
 * normal pace (about 37 ms apart) every frame is shown. Handing the burst back at once frees the
 * decoder's output buffers, whose shortage is what kept its input buffers busy.
 */
internal class AiwaysClusterDecoder(
    private val surface: Surface,
    private val width: Int,
    private val height: Int,
    private val listener: Listener,
) {
    interface Listener {
        /** The decoder failed and stopped (decoder thread). */
        fun onFailed(why: String)
    }

    private class Chunk(val data: ByteArray, val config: Boolean)

    private val queue = ArrayBlockingQueue<Chunk>(QUEUE)
    @Volatile private var running = true
    @Volatile private var needKeyframe = true
    private var thread: Thread? = null

    // counted on the decoder and reader threads, read for the log line
    /** Frames sent to the surface. */
    @Volatile var rendered = 0L
        private set
    /** Frames decoded and released unshown (faster than the display). */
    @Volatile var skipped = 0L
        private set
    /** Frames that arrived while the decoder waited for a keyframe (at the start, after a backlog). */
    @Volatile var waited = 0L
        private set
    /** Frames dropped with a backlog the decoder could not keep up with. */
    @Volatile var lost = 0L
        private set

    fun start(codecConfig: ByteArray?) {
        if (codecConfig != null) queue.offer(Chunk(codecConfig, true))
        thread = Thread({ run() }, "aiways-cluster-decoder").also { it.start() }
    }

    /** A codec config (SPS and PPS) from the phone; from the reader thread. */
    fun offerConfig(data: ByteArray, offset: Int, length: Int) {
        if (!running) return
        val chunk = Chunk(data.copyOfRange(offset, offset + length), true)
        if (!queue.offer(chunk)) {
            dropBacklog()
            queue.offer(chunk)
        }
    }

    /** One frame's Annex B data, [keyframe] when it holds an IDR; from the reader thread. Never blocks. */
    fun offer(data: ByteArray, offset: Int, length: Int, keyframe: Boolean) {
        if (!running) return
        if (needKeyframe && !keyframe) {
            waited++
            return
        }
        needKeyframe = false
        if (!queue.offer(Chunk(data.copyOfRange(offset, offset + length), false))) {
            dropBacklog()
            lost++   // this frame, too
        }
    }

    /** Behind by a whole queue: start again at the next keyframe, keeping the codec configs. */
    private fun dropBacklog() {
        val kept = ArrayList<Chunk>()
        while (true) {
            val c = queue.poll() ?: break
            if (c.config) kept += c else lost++
        }
        kept.forEach { queue.offer(it) }
        needKeyframe = true
    }

    /** True while the decoder waits for a keyframe (at the start, after a backlog). */
    fun waitingForKeyframe(): Boolean = needKeyframe

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    private fun run() {
        var codec: MediaCodec? = null
        try {
            val c = MediaCodec.createDecoderByType(MIME)
            codec = c
            val format = MediaFormat.createVideoFormat(MIME, width, height)
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT)
            c.configure(format, surface, null, 0)
            c.start()
            val inputs = c.inputBuffers
            val info = MediaCodec.BufferInfo()
            val pacer = RenderPacer()
            var pts = 0L
            var pending: Chunk? = null
            while (running) {
                // the frame that found no input buffer last time goes first: it is never thrown away
                val chunk = pending ?: queue.poll(POLL_MS, TimeUnit.MILLISECONDS)
                if (chunk != null) {
                    val index = c.dequeueInputBuffer(INPUT_WAIT_US)
                    if (index >= 0) {
                        val buf = inputs[index]
                        buf.clear()
                        val n = minOf(chunk.data.size, buf.capacity())
                        buf.put(chunk.data, 0, n)
                        val flags = if (chunk.config) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0
                        c.queueInputBuffer(index, 0, n, pts, flags)
                        if (!chunk.config) pts += FRAME_US
                        pending = null
                    } else {
                        pending = chunk
                    }
                }
                drain(c, info, pacer)
            }
        } catch (e: InterruptedException) {
            // stop()
        } catch (e: Exception) {
            if (running) listener.onFailed(e.toString())
        } finally {
            running = false
            try {
                codec?.stop()
            } catch (_: Exception) {
            }
            try {
                codec?.release()
            } catch (_: Exception) {
            }
        }
    }

    /** Hands back every decoded frame there is; only the paced ones go to the surface. */
    private fun drain(c: MediaCodec, info: MediaCodec.BufferInfo, pacer: RenderPacer) {
        while (running) {
            val index = c.dequeueOutputBuffer(info, 0)
            if (index < 0) return   // try later, format or buffers changed: nothing to hand back
            val show = pacer.shouldRender(SystemClock.elapsedRealtime())
            c.releaseOutputBuffer(index, show)
            if (show) rendered++ else skipped++
        }
    }

    companion object {
        private const val MIME = "video/avc"
        private const val QUEUE = 30
        private const val MAX_INPUT = 512 * 1024
        private const val POLL_MS = 5L
        private const val INPUT_WAIT_US = 5_000L
        private const val FRAME_US = 33_333L
    }
}

/**
 * Which decoded frames go to the screen: one at most every [MIN_GAP_MS]. That is shorter than the gap
 * between the phone's frames (about 37 ms) and the second display's refresh (22 Hz, 45 ms), so it only
 * thins a burst. Pure, so it is unit-tested.
 */
internal class RenderPacer(private val minGapMs: Long = MIN_GAP_MS) {
    private var lastMs = Long.MIN_VALUE

    fun shouldRender(nowMs: Long): Boolean {
        if (lastMs != Long.MIN_VALUE && nowMs - lastMs < minGapMs) return false
        lastMs = nowMs
        return true
    }

    companion object {
        const val MIN_GAP_MS = 25L
    }
}
