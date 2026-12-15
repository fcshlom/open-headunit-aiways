package com.andrerinas.openheadunit.aiways

import android.content.Context
import android.net.wifi.WifiManager
import com.andrerinas.openheadunit.utils.AppLog

/**
 * Prints the Wi-Fi link to the phone once per inbound rate window (about 30 s): signal, link speed
 * and band. Diagnostic only.
 *
 * Why: on 9, 13 and 15 December the phone's frames arrived 3 to 8 s late at half the frame rate
 * while every stage on this unit was healthy, and the log could not tell a weak or 2.4 GHz link
 * from a phone that encodes too slowly. This line answers that.
 *
 * Android 4.4 has no WifiInfo.getFrequency (API 21), so the band comes from the scan result with
 * the same BSSID. It is kept once found, because a scan list is a large binder call.
 */
class AiwaysWifiLink(private val context: Context) {

    private var cachedBssid: String? = null
    private var cachedFrequencyMhz = 0

    @Synchronized
    fun onSessionStart() {
        cachedBssid = null
        cachedFrequencyMhz = 0
        AppLog.i("AiwaysWifiLink: at session start: %s", describeNow())
    }

    /** Called once per rate window from the transport's poll thread. */
    @Synchronized
    fun onWindow() {
        AppLog.i("AiwaysWifiLink: %s", describeNow())
    }

    private fun describeNow(): String = try {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val info = wifi?.connectionInfo
        if (wifi == null || info == null || info.networkId == -1) {
            "Wi-Fi link: not connected"
        } else {
            val bssid = info.bssid
            // A scan list from just after joining can miss the access point: look again on later
            // windows until it is found, then keep it for this BSSID.
            if (bssid != null && (bssid != cachedBssid || cachedFrequencyMhz == 0)) {
                cachedBssid = bssid
                cachedFrequencyMhz = wifi.scanResults
                    ?.firstOrNull { it.BSSID.equals(bssid, ignoreCase = true) }
                    ?.frequency ?: 0
            }
            describe(info.rssi, info.linkSpeed, cachedFrequencyMhz, bssid)
        }
    } catch (e: Exception) {
        "Wi-Fi link: unreadable (${e.javaClass.simpleName})"
    }

    companion object {
        /** Below this the link rate usually falls and retries climb (typical Android "1 bar"). */
        const val WEAK_RSSI_DBM = -75

        /** Pure, unit-tested. */
        fun describe(rssiDbm: Int, linkMbps: Int, frequencyMhz: Int, bssid: String?): String {
            val weak = if (rssiDbm <= WEAK_RSSI_DBM) " (weak)" else ""
            return "Wi-Fi link: rssi=${rssiDbm}dBm$weak link=${linkMbps}Mbps " +
                "freq=${if (frequencyMhz > 0) "${frequencyMhz}MHz" else "unknown"} " +
                "band=${band(frequencyMhz)} bssid=${shortBssid(bssid)}"
        }

        fun band(frequencyMhz: Int): String = when (frequencyMhz) {
            in 2400..2500 -> "2.4GHz"
            in 4900..5900 -> "5GHz"
            in 5925..7125 -> "6GHz"
            else -> "unknown"
        }

        /** The last three octets: enough to see the access point change, without the vendor part. */
        fun shortBssid(bssid: String?): String {
            if (bssid == null) return "none"
            val parts = bssid.split(':')
            return if (parts.size == 6) parts.takeLast(3).joinToString(":") else bssid
        }
    }
}
