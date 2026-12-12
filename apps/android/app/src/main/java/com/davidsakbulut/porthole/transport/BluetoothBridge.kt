package com.davidsakbulut.porthole.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Bluetooth link to the PC agent. A loopback TCP port on the phone is bridged
 * to an RFCOMM socket, so the normal WebSocket client simply connects to
 * `127.0.0.1:<port>` and every feature works unchanged over Bluetooth.
 */
class BluetoothBridge(private val context: Context) {
    @Volatile
    var lastError: String? = null
        private set

    private var server: ServerSocket? = null
    private val open = mutableListOf<Closeable>()

    /**
     * Starts (or restarts) the bridge to [address]; returns the local port.
     * The caller checks BLUETOOTH_CONNECT first (see AppViewModel.connectTo).
     */
    @SuppressLint("MissingPermission")
    @Synchronized
    fun start(address: String, channel: Int = 0): Int {
        stop()
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw IOException("Bu telefonda Bluetooth yok")
        if (!adapter.isEnabled) throw IOException("Telefonda Bluetooth kapalı")
        val device = adapter.getRemoteDevice(address.uppercase())
        val listener = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        server = listener
        lastError = null
        thread(name = "bt-bridge", isDaemon = true) {
            while (!listener.isClosed) {
                val local = runCatching { listener.accept() }.getOrNull() ?: break
                val remote = runCatching { open(adapter, device, channel) }
                    .onFailure {
                        lastError = "PC'ye Bluetooth ile ulaşılamadı (${it.message ?: it.javaClass.simpleName}). " +
                            "PC'de Bluetooth açık olmalı ve PC ajanında Bluetooth seçili olmalı"
                    }.getOrNull()
                if (remote == null) {
                    local.close()
                    continue
                }
                pump(local, remote)
            }
        }
        return listener.localPort
    }

    /**
     * Opens the PC's RFCOMM socket, trying in turn: the service found by SDP
     * (secure, then insecure, which needs no pairing prompt), then the channel
     * from the QR code directly, for PCs whose SDP record the phone cannot see.
     * Fails with every attempt's reason.
     */
    @SuppressLint("MissingPermission")
    private fun open(
        adapter: android.bluetooth.BluetoothAdapter,
        device: android.bluetooth.BluetoothDevice,
        channel: Int,
    ): BluetoothSocket {
        // Discovery slows RFCOMM down; cancelling needs BLUETOOTH_SCAN on newer phones.
        runCatching { adapter.cancelDiscovery() }
        val attempts = buildList<Pair<String, () -> BluetoothSocket>> {
            add("SDP" to { device.createRfcommSocketToServiceRecord(SERVICE_UUID) })
            add("SDP güvensiz" to { device.createInsecureRfcommSocketToServiceRecord(SERVICE_UUID) })
            if (channel > 0) {
                add("kanal $channel" to { onChannel(device, "createRfcommSocket", channel) })
                add("kanal $channel güvensiz" to { onChannel(device, "createInsecureRfcommSocket", channel) })
            }
        }
        val failures = mutableListOf<String>()
        for ((label, make) in attempts) {
            var socket: BluetoothSocket? = null
            try {
                socket = make()
                socket.connect()
                return socket
            } catch (e: Exception) {
                runCatching { socket?.close() }
                val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
                failures += "$label: ${cause.message ?: cause.javaClass.simpleName}"
            }
        }
        throw IOException(failures.joinToString("; "))
    }

    /** BluetoothDevice's hidden socket-on-a-channel factory (no SDP lookup). */
    private fun onChannel(device: android.bluetooth.BluetoothDevice, method: String, channel: Int): BluetoothSocket =
        device.javaClass.getMethod(method, Int::class.javaPrimitiveType).invoke(device, channel) as BluetoothSocket

    private fun pump(local: Socket, remote: BluetoothSocket) {
        synchronized(this) { open += local; open += remote }
        fun copy(from: InputStream, to: OutputStream, whenPcEnds: Boolean) = thread(isDaemon = true) {
            val buf = ByteArray(16 * 1024)
            val result = runCatching {
                while (true) {
                    val n = from.read(buf)
                    if (n < 0) break
                    to.write(buf, 0, n)
                    to.flush()
                }
            }
            if (whenPcEnds && lastError == null) {
                lastError = "PC Bluetooth bağlantısını kapattı" +
                    (result.exceptionOrNull()?.message?.let { " ($it)" } ?: "")
            }
            runCatching { local.close() }
            runCatching { remote.close() }
        }
        local.tcpNoDelay = true
        copy(local.getInputStream(), remote.outputStream, whenPcEnds = false)
        copy(remote.inputStream, local.getOutputStream(), whenPcEnds = true)
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
        open.forEach { runCatching { it.close() } }
        open.clear()
    }

    companion object {
        /** Must match `SERVICE_UUID` in crates/agent-core/src/bluetooth.rs. */
        val SERVICE_UUID: UUID = UUID.fromString("7a8b0c6e-5d2f-4c1a-9e3b-504f5254484f")
    }
}
