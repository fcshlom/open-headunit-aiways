package com.andrerinas.openheadunit.aiways

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.andrerinas.openheadunit.BuildConfig
import com.andrerinas.openheadunit.aap.AapMessage
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.aap.protocol.proto.Control

/**
 * Who calls, with the contact's picture, for the launcher's page on the driver's display (4.0.0-aiways.35).
 *
 * The call itself stays on Bluetooth hands-free with the car's own Bluetooth module, which knows a name and a number
 * but no picture. Android Auto has a channel of its own for a car that shows calls behind the steering wheel, the
 * phone status service: each call's state, number, name and picture. The car has to announce it
 * ([servicesForDiscovery]), which this app did not do before.
 *
 * Sent to the launcher as [ACTION], under the signature permission [AiwaysCarPower.PERMISSION]: at once on every
 * change, and every [AiwaysPhoneCallPolicy.HEARTBEAT_MS] during the call; `ended` when it is over or the session is.
 * The launcher decides from the Bluetooth module whether there is a call; this only says who it is.
 *
 * The phone's messages are read on the transport's thread; the rest happens on one worker. Logged as `[phonecall]`.
 * Names and numbers are not written, only how long they are, as the logs are copied to GitHub.
 */
internal object AiwaysPhoneCall {
    const val ACTION = "com.adayo.radio.PHONE_CALL"
    private const val TAG = "phonecall"
    private const val PREFS = "aiways_phone_call"
    /** PhoneStatusMessageId: 32769 the phone's calls; 32770 would be the car's buttons, which we do not send. */
    private const val MSG_PHONE_STATUS = 32769

    private val worker by lazy {
        Handler(HandlerThread("aiways-phonecall").also { it.start() }.looper)
    }

    // worker thread only
    private var context: Context? = null
    private var askedAt = 0L
    private var opened = false
    private var statusSeen = false
    private var state = 0
    private var name = ""
    private var number = ""
    private var numberType = ""
    private var photo: ByteArray? = null
    /** Hash of the picture as the phone sent it, 0 = none: the same one is not scaled again. */
    private var photoHash = 0
    private var sent: AiwaysPhoneCallPolicy.Sent? = null

    /** Service discovery, the start of every connection: the service that asks the phone for its calls, or none. */
    fun servicesForDiscovery(ctx: Context): List<Control.Service> {
        val appContext = ctx.applicationContext ?: ctx
        val asking = load(appContext)
        val at = SystemClock.elapsedRealtime()
        worker.post {
            context = appContext
            askedAt = if (asking.asks) at else 0L
            opened = false
            statusSeen = false
        }
        if (!asking.asks) {
            AiwaysLog.event(TAG, "calls not asked for in this version: ${asking.earlyEnds} sessions in a row ended " +
                "early without the phone opening the channel")
            return emptyList()
        }
        return listOf(service())
    }

    internal fun service(): Control.Service = Control.Service.newBuilder()
        .setId(Channel.ID_PHONE)
        .setPhoneStatusService(Control.Service.PhoneStatusService.newBuilder())
        .build()

    /** The phone takes up the offer. Transport's thread. */
    fun onChannelOpen() {
        worker.post {
            opened = true
            AiwaysLog.event(TAG, "the phone opened the phone status channel")
        }
    }

    /** A message on the phone status channel. Transport's thread, so only read here. */
    fun onMessage(message: AapMessage) {
        if (message.type != MSG_PHONE_STATUS) return
        val status = try {
            message.parse(Control.Service.PhoneStatusService.newBuilder()).build()
        } catch (e: Exception) {
            AiwaysLog.event(TAG, "phone status of ${message.size} bytes cannot be read: ${e.javaClass.simpleName}")
            return
        }
        worker.post { take(status) }
    }

    /** The Android Auto session ended (or never got far). Any thread. */
    fun onSessionEnd() {
        val now = SystemClock.elapsedRealtime()
        worker.post {
            val ctx = context
            if (askedAt > 0 && ctx != null) {
                val before = load(ctx)
                val after = AiwaysPhoneCallPolicy.afterSession(before, now - askedAt, opened)
                if (after != before) save(ctx, after)
            }
            askedAt = 0L
            end("the session ended")
        }
    }

    private fun take(status: Control.Service.PhoneStatusService) {
        if (!statusSeen) {
            statusSeen = true
            AiwaysLog.event(TAG, "the phone sends its status (${status.callsCount} calls)")
        }
        val calls = status.callsList
        val n = AiwaysPhoneCallPolicy.mainCall(calls.map { if (it.hasState()) it.state.number else 0 })
        if (n < 0) {
            end("the call is over")
            return
        }
        val call = calls[n]
        state = if (call.hasState()) call.state.number else 0
        val sameCaller = name == call.callerId.trim() && number == call.callerNumber.trim()
        name = call.callerId.trim()
        number = call.callerNumber.trim()
        numberType = call.callerNumberType.trim()
        val raw = if (call.hasThumbnail() && !call.thumbnail.isEmpty) call.thumbnail.toByteArray() else null
        // a later message about the same caller may leave the picture out: it still holds
        if (raw != null || !sameCaller) takePhoto(raw)
        sendIfDue(calls.size)
    }

    private fun takePhoto(raw: ByteArray?) {
        val hash = raw?.contentHashCode() ?: 0
        if (hash == photoHash) return
        photoHash = hash
        photo = raw?.let { AiwaysPicture.shrink(it, TAG, "caller's picture") }
    }

    /** The phone need not repeat itself during a call, so the repeats do not wait for it. */
    private val heartbeat = Runnable { sendIfDue(0) }

    private fun sendIfDue(calls: Int) {
        val now = AiwaysPhoneCallPolicy.Sent(state, "$name\n$number\n$numberType", photoHash, SystemClock.elapsedRealtime())
        val before = sent
        if (AiwaysPhoneCallPolicy.due(before, now)) {
            sent = now
            broadcast(
                Intent(ACTION).putExtra("state", state).putExtra("name", name).putExtra("number", number)
                    .putExtra("number_type", numberType).putExtra("photo", photo)
            )
            if (before == null || before.copy(sentAt = 0) != now.copy(sentAt = 0)) {
                AiwaysLog.event(
                    TAG, "call state $state (of $calls): name <${name.length} chars>, number <${number.length} chars>, " +
                        "picture ${photo?.let { "${it.size} bytes" } ?: "none"}"
                )
            }
        }
        worker.removeCallbacks(heartbeat)
        worker.postDelayed(heartbeat, AiwaysPhoneCallPolicy.HEARTBEAT_MS)
    }

    private fun end(why: String) {
        worker.removeCallbacks(heartbeat)
        state = 0
        name = ""
        number = ""
        numberType = ""
        photo = null
        photoHash = 0
        if (sent == null) return
        sent = null
        broadcast(Intent(ACTION).putExtra("ended", true))
        AiwaysLog.event(TAG, why)
    }

    private fun broadcast(intent: Intent) {
        try {
            context?.sendBroadcast(intent, AiwaysCarPower.PERMISSION)
        } catch (e: Exception) {
            AiwaysLog.event(TAG, "broadcast failed: $e")
        }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun load(ctx: Context): AiwaysPhoneCallPolicy.Asking {
        val p = prefs(ctx)
        val stored = AiwaysPhoneCallPolicy.Asking(
            p.getInt("version", 0), p.getBoolean("proven", false), p.getInt("early_ends", 0)
        )
        return AiwaysPhoneCallPolicy.forVersion(stored, BuildConfig.VERSION_CODE)
    }

    private fun save(ctx: Context, a: AiwaysPhoneCallPolicy.Asking) {
        prefs(ctx).edit().putInt("version", a.version).putBoolean("proven", a.proven).putInt("early_ends", a.earlyEnds).apply()
    }
}
