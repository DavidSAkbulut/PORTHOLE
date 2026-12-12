package com.davidsakbulut.porthole

import com.davidsakbulut.porthole.pairing.Pairing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingTest {
    private val token = "0123456789abcdef0123456789abcdef"

    @Test
    fun parsesAgentQrLink() {
        val p = Pairing.parse("porthole://pair?t=wifi&host=192.168.1.5&port=7437&token=$token&name=MY%20PC")!!
        assertEquals("192.168.1.5", p.host)
        assertEquals(7437, p.port)
        assertEquals("MY PC", p.name)
        assertEquals(false, p.isUsb)
        assertTrue(p.socketUrl("Pixel 9").startsWith("ws://192.168.1.5:7437/ws?token=$token&device=Pixel"))
        assertTrue(p.socketUrl("Pixel 9").endsWith("&via=wifi"))
    }

    @Test
    fun usbAndDefaults() {
        val p = Pairing.parse("porthole://pair?t=usb&host=127.0.0.1&token=$token")!!
        assertTrue(p.isUsb)
        assertEquals(Pairing.DEFAULT_PORT, p.port)
        assertEquals("127.0.0.1", p.name)
    }

    @Test
    fun rejectsForeignOrIncompleteCodes() {
        assertNull(Pairing.parse("https://example.com"))
        assertNull(Pairing.parse("porthole://pair?host=1.2.3.4"))
        assertNull(Pairing.parse("porthole://pair?host=1.2.3.4&token=short"))
        assertNull(Pairing.parse("porthole://pair?host=a%20b&token=$token"))
    }

    @Test
    fun bluetoothUsesMacAndLoopbackBridge() {
        val p = Pairing.parse("porthole://pair?t=bluetooth&host=AA%3ABB%3ACC%3A11%3A22%3A33&port=7437&token=$token&name=PC")!!
        assertTrue(p.isBluetooth)
        assertEquals("AA:BB:CC:11:22:33", p.host)
        assertTrue(p.socketUrl("x", bridgePort = 40123).startsWith("ws://127.0.0.1:40123/ws?token="))
        assertNull(Pairing.parse("porthole://pair?t=bluetooth&host=192.168.1.5&token=$token"))
        assertEquals(0, p.channel)
        val withChannel = Pairing.parse("porthole://pair?t=bluetooth&host=AA%3ABB%3ACC%3A11%3A22%3A33&token=$token&ch=4")!!
        assertEquals(4, withChannel.channel)
        assertEquals(0, Pairing.parse("porthole://pair?t=bluetooth&host=AA%3ABB%3ACC%3A11%3A22%3A33&token=$token&ch=99")!!.channel)
    }
}
