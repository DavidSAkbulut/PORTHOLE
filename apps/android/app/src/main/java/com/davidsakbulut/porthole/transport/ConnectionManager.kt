package com.davidsakbulut.porthole.transport

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.SystemClock
import com.davidsakbulut.porthole.R
import com.davidsakbulut.porthole.i18n.Localized
import com.davidsakbulut.porthole.model.DisplayInfo
import com.davidsakbulut.porthole.model.InputEvent
import com.davidsakbulut.porthole.model.Notice
import com.davidsakbulut.porthole.model.NowPlaying
import com.davidsakbulut.porthole.model.PcStatus
import com.davidsakbulut.porthole.model.RemoteCommand
import com.davidsakbulut.porthole.model.ServerMessage
import com.davidsakbulut.porthole.model.SystemSnapshot
import com.davidsakbulut.porthole.model.toDisplayInfo
import com.davidsakbulut.porthole.model.toNotice
import com.davidsakbulut.porthole.model.toNowPlaying
import com.davidsakbulut.porthole.model.toSnapshot
import com.davidsakbulut.porthole.model.toStatus
import com.davidsakbulut.porthole.pairing.Pairing
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlin.concurrent.thread

sealed class ConnState {
    data object Unpaired : ConnState()
    data object Idle : ConnState()
    data class Connecting(val pairing: Pairing) : ConnState()
    data class Connected(val pairing: Pairing, val handshakeMs: Long) : ConnState()
    data class Failed(val pairing: Pairing, val reason: String, val unauthorized: Boolean) : ConnState()
}

private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }

/** Owns the single WebSocket link to the PC agent and exposes its data as flows. */
class ConnectionManager(context: Context, private val bluetooth: BluetoothBridge) {
    private val context = context.applicationContext
    private val transport = WsTransport { str(R.string.ws_invalid_address) }

    /** Failure reasons are user-visible: resolved in the language the app shows now. */
    private fun str(id: Int, vararg args: Any): String = Localized.string(context, id, *args)

    private val _state = MutableStateFlow<ConnState>(ConnState.Unpaired)
    val state: StateFlow<ConnState> = _state.asStateFlow()

    private val _snapshots = MutableStateFlow<SystemSnapshot?>(null)
    val snapshots: StateFlow<SystemSnapshot?> = _snapshots.asStateFlow()

    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()

    private val _status = MutableStateFlow<PcStatus?>(null)
    val status: StateFlow<PcStatus?> = _status.asStateFlow()

    private val _display = MutableStateFlow<DisplayInfo?>(null)
    val display: StateFlow<DisplayInfo?> = _display.asStateFlow()

    private val _frame = MutableStateFlow<Bitmap?>(null)
    val frame: StateFlow<Bitmap?> = _frame.asStateFlow()

    // Binary messages start with a kind byte:
    // 0x01 = screen JPEG from PC · 0x02 = camera JPEG to PC
    // 0x03 = speaker PCM from PC · 0x04 = mic PCM to PC
    private val _commands = MutableSharedFlow<RemoteCommand>(extraBufferCapacity = 8)
    val commands: SharedFlow<RemoteCommand> = _commands

    private val _speakerPcm = MutableSharedFlow<ByteArray>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val speakerPcm: SharedFlow<ByteArray> = _speakerPcm

    private val _notices = MutableSharedFlow<Notice>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val notices: SharedFlow<Notice> = _notices

    /** Bumped on every connect/disconnect, so a slow Bluetooth attempt that
     *  finishes after the user moved on is dropped. */
    @Volatile
    private var generation = 0

    fun connect(pairing: Pairing) {
        val started = SystemClock.elapsedRealtime()
        val attempt = ++generation
        _state.value = ConnState.Connecting(pairing)
        val device = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        if (!pairing.isBluetooth) {
            bluetooth.stop()
            openSocket(pairing, device, null, started, attempt)
            return
        }
        // The RFCOMM connect blocks for seconds; the WebSocket dials the
        // loopback bridge only once the PC has actually answered.
        thread(name = "bt-connect", isDaemon = true) {
            val port = runCatching { bluetooth.start(pairing.host, pairing.channel) }.getOrElse { e ->
                if (attempt == generation) {
                    _state.value = ConnState.Failed(pairing, e.message ?: e.javaClass.simpleName, unauthorized = false)
                }
                return@thread
            }
            if (attempt == generation) openSocket(pairing, device, port, started, attempt)
        }
    }

    private fun openSocket(pairing: Pairing, device: String, bridgePort: Int?, started: Long, attempt: Int) {
        transport.connect(pairing.socketUrl(device, bridgePort), object : WsTransport.Listener {
            override fun onOpen() {
                if (attempt != generation) return
                _state.value = ConnState.Connected(pairing, SystemClock.elapsedRealtime() - started)
            }

            override fun onMessage(text: String) = handleMessage(text)

            override fun onBinary(bytes: ByteArray) {
                if (bytes.isEmpty()) return
                when (bytes[0]) {
                    FRAME_SCREEN -> decodeFrame(bytes, 1)
                    // Agents before v1.3 send the screen JPEG without a prefix.
                    JPEG_START -> decodeFrame(bytes, 0)
                    SPEAKER_PCM -> _speakerPcm.tryEmit(bytes.copyOfRange(1, bytes.size))
                }
            }

            override fun onClosed(error: String?, httpCode: Int?) {
                if (attempt != generation) return
                clearSession()
                val unauthorized = httpCode == 401
                _state.value = ConnState.Failed(pairing, failureReason(pairing, error, unauthorized), unauthorized)
            }
        })
    }

    private fun decodeFrame(bytes: ByteArray, offset: Int) {
        BitmapFactory.decodeByteArray(bytes, offset, bytes.size - offset)?.let { _frame.value = it }
    }

    private fun failureReason(p: Pairing, error: String?, unauthorized: Boolean): String = when {
        unauthorized -> str(R.string.conn_unauthorized)
        p.isBluetooth -> bluetooth.lastError
            ?: (error?.let { str(R.string.conn_bt_lost_detail, it) } ?: str(R.string.conn_bt_lost))
        p.isUsb -> str(R.string.conn_usb_missing)
        error == null -> str(R.string.conn_closed_by, p.name)
        else -> str(R.string.conn_unreachable, p.name, error)
    }

    private fun handleMessage(raw: String) {
        val msg = runCatching { json.decodeFromString<ServerMessage>(raw) }.getOrNull() ?: return
        when (msg.msg_type) {
            "snapshot" -> _snapshots.value = msg.toSnapshot()
            "now_playing" -> _nowPlaying.value = msg.toNowPlaying()
            "status" -> _status.value = msg.toStatus()
            "notice" -> _notices.tryEmit(msg.toNotice())
            "display_info" -> {
                _display.value = msg.toDisplayInfo()
                if (!msg.active) _frame.value = null
            }
            "camera_control" -> _commands.tryEmit(RemoteCommand.Camera(msg.action, msg.facing))
            "mic_control" -> _commands.tryEmit(RemoteCommand.Mic(msg.action))
        }
    }

    fun send(event: InputEvent): Boolean =
        _state.value is ConnState.Connected && transport.send(json.encodeToString(InputEvent.serializer(), event))

    fun sendBinary(prefix: Byte, data: ByteArray): Boolean =
        _state.value is ConnState.Connected && transport.sendBinary(prefix, data)

    private fun clearSession() {
        _snapshots.value = null
        _nowPlaying.value = null
        _status.value = null
        _display.value = null
        _frame.value = null
    }

    fun disconnect(unpaired: Boolean = false) {
        generation++
        transport.close()
        bluetooth.stop()
        clearSession()
        _state.value = if (unpaired) ConnState.Unpaired else ConnState.Idle
    }
}

const val FRAME_SCREEN: Byte = 0x01
const val FRAME_CAMERA: Byte = 0x02
const val SPEAKER_PCM: Byte = 0x03
const val MIC_PCM: Byte = 0x04
private const val JPEG_START: Byte = 0xFF.toByte()
