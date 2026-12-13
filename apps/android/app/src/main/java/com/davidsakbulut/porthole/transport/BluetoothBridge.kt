package com.davidsakbulut.porthole.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.davidsakbulut.porthole.R
import com.davidsakbulut.porthole.i18n.Localized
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
     * Connects to the PC over RFCOMM first, then opens a loopback port that
     * serves exactly that link; returns the port. Blocks for the Bluetooth
     * connect, so call it off the main thread. Throws with the real reason
     * (every attempt's error) when the PC cannot be reached, so the WebSocket
     * never dials a port that has nothing behind it.
     * The caller checks BLUETOOTH_CONNECT first (see AppViewModel.connectTo).
     */
    @SuppressLint("MissingPermission")
    fun start(address: String, channel: Int = 0): Int {
        stop()
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw IOException(Localized.string(context, R.string.bt_no_adapter))
        if (!adapter.isEnabled) throw IOException(Localized.string(context, R.string.bt_phone_off))
        val device = adapter.getRemoteDevice(address.uppercase())
        val remote = try {
            open(adapter, device, channel)
        } catch (e: IOException) {
            throw IOException(Localized.string(context, R.string.bt_unreachable, e.message ?: ""), e)
        }
        val listener = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        synchronized(this) {
            server = listener
            open += remote
            lastError = null
        }
        thread(name = "bt-bridge", isDaemon = true) {
            // One RFCOMM link serves one WebSocket: the first local client gets it.
            val local = runCatching { listener.accept() }.getOrNull()
            runCatching { listener.close() }
            if (local == null) {
                runCatching { remote.close() }
            } else {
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
            add("SDP insecure" to { device.createInsecureRfcommSocketToServiceRecord(SERVICE_UUID) })
            if (channel > 0) {
                add("channel $channel" to { onChannel(device, "createRfcommSocket", channel) })
                add("channel $channel insecure" to { onChannel(device, "createInsecureRfcommSocket", channel) })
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
                lastError = Localized.string(context, R.string.bt_pc_closed) +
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
