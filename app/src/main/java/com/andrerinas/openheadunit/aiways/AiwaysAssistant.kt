package com.andrerinas.openheadunit.aiways

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.connection.CommManager

/**
 * The phone's assistant (Gemini, or Google Assistant on older phones) from the steering wheel.
 *
 * The wheel's voice key reaches no Android app as a key: car control pushes it to the launcher
 * (Aiways_Luncher CarWatch, onDataChange(103, 4107, [1]), KEYCODE_ASR). One press starts the
 * launcher's own voice command; a double press makes the launcher send [ACTION] here (Aiways_Luncher
 * VoiceWatch, WheelDoublePress). Guarded by the signature permission [AiwaysCarPower.PERMISSION] on
 * both sides, so only the launcher can send it.
 *
 * It does what the assistant button on Android Auto's own rail does
 * ([CommManager.sendToggleVoiceAssistant]): KEYCODE_SEARCH to the phone opens the assistant, and
 * while it is open, BACK closes it. Without a running session there is nobody to ask; that is
 * logged, so a double press that did nothing shows up in the day file.
 */
object AiwaysAssistant {
    const val ACTION = "com.aiways.headunit.ASSISTANT"
    private const val TAG = "AiwaysAssistant"

    /** Registered by AapService next to the car power receiver. */
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION) return
            val comm = App.provide(context).commManager
            val state = comm.connectionState.value
            if (state !is CommManager.ConnectionState.TransportStarted) {
                AiwaysLog.event(TAG, "assistant asked from the wheel, but no session is running ($state)")
                return
            }
            AiwaysLog.event(TAG, "assistant asked from the wheel: " + intent.getStringExtra("why"))
            comm.sendToggleVoiceAssistant()
        }
    }
}
