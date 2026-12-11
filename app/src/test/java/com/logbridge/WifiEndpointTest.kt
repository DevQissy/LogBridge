package com.logbridge

import com.logbridge.wifi.WifiEndpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The Wi-Fi address is typed by hand when mDNS is unavailable, so the parser has to be strict
 * about ports and tolerant about the shapes people copy from the phone.
 */
class WifiEndpointTest {

    @Test
    fun `parses the address shown in the wireless debugging screen`() {
        assertEquals(WifiEndpoint("192.168.1.5", 37421), WifiEndpoint.parse("192.168.1.5:37421"))
    }

    @Test
    fun `ignores surrounding spaces and a pasted scheme`() {
        assertEquals(WifiEndpoint("10.0.0.7", 5555), WifiEndpoint.parse("  adb://10.0.0.7:5555 "))
        assertEquals(WifiEndpoint("10.0.0.7", 5555), WifiEndpoint.parse("tcp://10.0.0.7:5555"))
    }

    @Test
    fun `supports the legacy port 5555`() {
        assertEquals(WifiEndpoint("192.168.0.10", 5555), WifiEndpoint.parse("192.168.0.10:5555"))
    }

    @Test
    fun `keeps an IPv6 host intact`() {
        assertEquals(WifiEndpoint("fe80::1", 5555), WifiEndpoint.parse("fe80::1:5555"))
    }

    @Test
    fun `rejects input without a usable port`() {
        assertNull(WifiEndpoint.parse("192.168.1.5"))
        assertNull(WifiEndpoint.parse("192.168.1.5:"))
        assertNull(WifiEndpoint.parse(":5555"))
        assertNull(WifiEndpoint.parse("192.168.1.5:0"))
        assertNull(WifiEndpoint.parse("192.168.1.5:70000"))
        assertNull(WifiEndpoint.parse("192.168.1.5:abc"))
        assertNull(WifiEndpoint.parse(""))
    }
}
