package com.andrerinas.openheadunit.aiways

/**
 * Which Android Auto audio this unit takes from the phone.
 *
 * The audio sink is off in Settings on this car: the phone's music comes over the car's own
 * Bluetooth (A2DP on Adayo's module), which the launcher keeps open (Aiways_Luncher AaBtAudio).
 * With no sink at all the phone also had no speech channel, and Android Auto then plays the
 * assistant on the phone's own speaker: on 15 December Gemini, opened by a double press of the
 * wheel's voice key (AiwaysAssistant), answered from the phone instead of the car.
 *
 * So while the sink is off, the unit still announces the speech channel (assistant and navigation
 * prompts) and only that one; music stays on Bluetooth. The speech channel then runs the regular
 * audio path, including the audio focus request that ducks the Bluetooth music while it speaks.
 * Settings → audio sink on still announces both channels, as upstream does.
 */
object AiwaysAudio {
    /** Announce the speech channel when the audio sink is off (see above). */
    const val SPEECH_WITHOUT_SINK = true
}
