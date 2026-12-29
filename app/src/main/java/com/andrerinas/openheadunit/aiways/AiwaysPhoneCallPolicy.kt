package com.andrerinas.openheadunit.aiways

/** Which call [AiwaysPhoneCall] tells the launcher about, when, and whether the car asks for calls. No Android, for the tests. */
internal object AiwaysPhoneCallPolicy {
    /** During a call the launcher hears at least this often (it forgets the caller after 15 s without). */
    const val HEARTBEAT_MS = 5_000L

    // PhoneStatus.State in Android Auto's protocol; 0 = the phone named none we know
    const val IN_CALL = 1
    const val ON_HOLD = 2
    const val INACTIVE = 3
    const val INCOMING = 4

    /**
     * The one of the phone's calls the driver's display is about, -1 none: the one that rings, else the one that
     * talks (in a conference or muted too), else the one on hold. [states] in the phone's order.
     */
    fun mainCall(states: List<Int>): Int {
        val live = states.indices.filter { states[it] != INACTIVE }
        return live.firstOrNull { states[it] == INCOMING }
            ?: live.firstOrNull { states[it] != ON_HOLD && states[it] != 0 }
            ?: live.firstOrNull()
            ?: -1
    }

    /** What one broadcast said, and when (elapsedRealtime). */
    data class Sent(val state: Int, val caller: String, val photoHash: Int, val sentAt: Long)

    /** Whether [now] has to go out, after [before] (null = no call told yet). The call's seconds are not in it. */
    fun due(before: Sent?, now: Sent): Boolean =
        before == null || before.copy(sentAt = now.sentAt) != now || now.sentAt - before.sentAt >= HEARTBEAT_MS

    /** Sessions in a row that may end early with the phone never opening the channel, before the car stops asking. */
    const val EARLY_ENDS = 3
    const val EARLY_END_MS = 120_000L

    /**
     * Kept between connections. Android Auto reads the whole announcement at the start of a session; should a phone
     * refuse one that asks for calls, the session ends there and would at every connection. So [EARLY_ENDS] such
     * sessions in a row stop the asking, for this app [version] only. A phone that has opened the channel is
     * [proven], and later early ends are the link's.
     */
    data class Asking(val version: Int, val proven: Boolean = false, val earlyEnds: Int = 0) {
        val asks: Boolean get() = proven || earlyEnds < EARLY_ENDS
    }

    fun forVersion(stored: Asking, version: Int): Asking = if (stored.version == version) stored else Asking(version)

    /** A session that asked has ended [ms] after the announcement, with the channel [opened] by the phone or not. */
    fun afterSession(a: Asking, ms: Long, opened: Boolean): Asking = when {
        opened -> a.copy(proven = true, earlyEnds = 0)
        a.proven -> a
        ms < EARLY_END_MS -> a.copy(earlyEnds = a.earlyEnds + 1)
        else -> a.copy(earlyEnds = 0)
    }
}
