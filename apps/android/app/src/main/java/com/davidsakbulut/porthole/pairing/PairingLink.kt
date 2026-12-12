package com.davidsakbulut.porthole.pairing

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** Where and how to reach one paired PC; read from the agent's QR code. */
data class Pairing(
    val transport: String,
    val host: String,
    val port: Int,
    val token: String,
    val name: String,
    /** RFCOMM channel of the PC's Bluetooth bridge (0 = unknown, find it by SDP). */
    val channel: Int = 0,
) {
    val isUsb get() = transport == "usb"
    val isBluetooth get() = transport == "bluetooth"
    val transportLabel get() = when (transport) {
        "usb" -> "USB"
        "bluetooth" -> "Bluetooth"
        else -> "Wi-Fi"
    }

    /** Over Bluetooth the socket goes to the phone's own loopback bridge. */
    fun socketUrl(device: String, bridgePort: Int? = null): String {
        val authority = if (bridgePort != null) "127.0.0.1:$bridgePort" else "$host:$port"
        return "ws://$authority/ws?token=${enc(token)}&device=${enc(device)}&via=$transport"
    }

    companion object {
        const val DEFAULT_PORT = 7437

        /**
         * Parses `porthole://pair?t=wifi&host=192.168.1.5&port=7437&token=…&name=PC`.
         * Returns null for anything that isn't a complete PORTHOLE pairing link.
         */
        fun parse(raw: String): Pairing? {
            val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
            if (!uri.scheme.equals("porthole", true) || !uri.host.equals("pair", true)) return null
            val query = uri.rawQuery.orEmpty().split('&').mapNotNull { part ->
                val i = part.indexOf('=')
                if (i <= 0) null else dec(part.substring(0, i)) to dec(part.substring(i + 1))
            }.toMap()
            val host = query["host"]?.takeIf { it.isNotBlank() && it.none(Char::isWhitespace) } ?: return null
            val token = query["token"]?.takeIf { it.length >= 16 && it.all(Char::isLetterOrDigit) } ?: return null
            val port = query["port"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: DEFAULT_PORT
            val transport = query["t"]?.lowercase()?.takeIf { it in setOf("wifi", "usb", "bluetooth") } ?: "wifi"
            if (transport == "bluetooth" && !MAC.matches(host)) return null
            val name = query["name"]?.take(40)?.takeIf { it.isNotBlank() } ?: host
            val channel = query["ch"]?.toIntOrNull()?.takeIf { it in 1..30 } ?: 0
            return Pairing(transport, host, port, token, name, channel)
        }

        private val MAC = Regex("^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$")

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun dec(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
    }
}
