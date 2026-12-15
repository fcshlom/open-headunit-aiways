package com.andrerinas.openheadunit.aiways

import org.junit.Assert.assertEquals
import org.junit.Test

class AiwaysWifiLinkTest {

    @Test
    fun describesA5GhzLink() {
        assertEquals(
            "Wi-Fi link: rssi=-58dBm link=150Mbps freq=5180MHz band=5GHz bssid=33:44:55",
            AiwaysWifiLink.describe(-58, 150, 5180, "00:11:22:33:44:55")
        )
    }

    @Test
    fun marksAWeak2_4GhzLink() {
        assertEquals(
            "Wi-Fi link: rssi=-80dBm (weak) link=26Mbps freq=2437MHz band=2.4GHz bssid=33:44:55",
            AiwaysWifiLink.describe(-80, 26, 2437, "00:11:22:33:44:55")
        )
    }

    @Test
    fun saysUnknownWhenTheScanHadNoMatch() {
        assertEquals(
            "Wi-Fi link: rssi=-60dBm link=72Mbps freq=unknown band=unknown bssid=none",
            AiwaysWifiLink.describe(-60, 72, 0, null)
        )
    }

    @Test
    fun bandEdges() {
        assertEquals("2.4GHz", AiwaysWifiLink.band(2412))
        assertEquals("5GHz", AiwaysWifiLink.band(5825))
        assertEquals("6GHz", AiwaysWifiLink.band(5955))
        assertEquals("unknown", AiwaysWifiLink.band(0))
    }
}
