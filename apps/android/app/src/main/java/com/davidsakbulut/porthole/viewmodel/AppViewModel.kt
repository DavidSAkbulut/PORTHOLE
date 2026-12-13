package com.davidsakbulut.porthole.viewmodel

import android.app.Application
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.davidsakbulut.porthole.R
import com.davidsakbulut.porthole.audio.MicRecorder
import com.davidsakbulut.porthole.audio.peakLevel
import com.davidsakbulut.porthole.camera.CameraController
import com.davidsakbulut.porthole.camera.Facing
import com.davidsakbulut.porthole.service.MediaService
import com.davidsakbulut.porthole.data.Settings
import com.davidsakbulut.porthole.data.SettingsStore
import com.davidsakbulut.porthole.i18n.Localized
import com.davidsakbulut.porthole.model.InputEvent
import com.davidsakbulut.porthole.model.Notice
import com.davidsakbulut.porthole.model.RemoteCommand
import com.davidsakbulut.porthole.pairing.Pairing
import com.davidsakbulut.porthole.transport.BluetoothBridge
import com.davidsakbulut.porthole.transport.ConnState
import com.davidsakbulut.porthole.transport.ConnectionManager
import com.davidsakbulut.porthole.transport.FRAME_CAMERA
import com.davidsakbulut.porthole.transport.MIC_PCM
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Projection modes, in the order of the Windows Win+P panel. */
enum class ProjectionMode(val wire: String, @StringRes val title: Int, @StringRes val detail: Int) {
    PC_ONLY("pc_only", R.string.projection_pc_only, R.string.projection_pc_only_detail),
    DUPLICATE("duplicate", R.string.projection_duplicate, R.string.projection_duplicate_detail),
    EXTEND("extend", R.string.projection_extend, R.string.projection_extend_detail),
    SECOND_ONLY("second_only", R.string.projection_second_only, R.string.projection_second_only_detail),
}

/** Phone camera as shown on the Camera screen. */
data class CameraUi(
    val active: Boolean = false,
    val starting: Boolean = false,
    val facing: Facing = Facing.BACK,
    val lenses: Set<Facing> = Facing.entries.toSet(),
    val error: String? = null,
)

/** Phone microphone as shown on the Microphone screen; [level] is 0..1. */
data class MicUi(val active: Boolean = false, val level: Float = 0f, val error: String? = null)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SettingsStore(app)
    private val connection = ConnectionManager(app, BluetoothBridge(app))

    /** Emits when Bluetooth needs the runtime permission before connecting. */
    private val _permissionRequests = Channel<Unit>(Channel.CONFLATED)
    val permissionRequests: Flow<Unit> = _permissionRequests.receiveAsFlow()

    val connState: StateFlow<ConnState> = connection.state
    val snapshot = connection.snapshots
    val nowPlaying = connection.nowPlaying
    val pcStatus = connection.status
    val displayInfo = connection.display
    val frame = connection.frame

    private val _pairing = MutableStateFlow(store.loadPairing())
    val pairing: StateFlow<Pairing?> = _pairing.asStateFlow()

    private val _settings = MutableStateFlow(store.loadSettings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val _projection = MutableStateFlow(ProjectionMode.EXTEND)
    val projection: StateFlow<ProjectionMode> = _projection.asStateFlow()

    private val _cpuHistory = MutableStateFlow<List<Float>>(emptyList())
    val cpuHistory: StateFlow<List<Float>> = _cpuHistory.asStateFlow()

    private val _memHistory = MutableStateFlow<List<Float>>(emptyList())
    val memHistory: StateFlow<List<Float>> = _memHistory.asStateFlow()

    private val toasts = Channel<Notice>(Channel.BUFFERED)
    val toastFlow: Flow<Notice> = toasts.receiveAsFlow()

    private var reconnectJob: Job? = null
    private var userDisconnected = false

    // ── Pairing & connection ────────────────────────────────────────────────

    /** Called with the text of a scanned QR code or a `porthole://pair` link. */
    fun pairFromQr(raw: String): Boolean {
        val p = Pairing.parse(raw) ?: run {
            toast(str(R.string.toast_not_porthole_qr), ok = false)
            return false
        }
        store.savePairing(p)
        _pairing.value = p
        userDisconnected = false
        connectTo(p)
        toast(str(R.string.toast_pairing_with, p.name, p.transportLabel))
        return true
    }

    fun reconnect() {
        val p = _pairing.value ?: return toast(str(R.string.toast_scan_first), ok = false)
        userDisconnected = false
        connectTo(p)
    }

    private fun connectTo(p: Pairing) {
        if (p.isBluetooth && !hasBluetoothPermission()) {
            _permissionRequests.trySend(Unit)
            return
        }
        connection.connect(p)
    }

    private fun hasBluetoothPermission(): Boolean =
        android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S ||
            androidx.core.content.ContextCompat.checkSelfPermission(
                getApplication(), android.Manifest.permission.BLUETOOTH_CONNECT,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Called by the activity once the user answered the Bluetooth permission prompt. */
    fun onBluetoothPermission(granted: Boolean) {
        if (granted) reconnect() else toast(str(R.string.toast_bt_permission), ok = false)
    }

    fun disconnect() {
        stopCamera()
        stopMic()
        MediaService.stop(getApplication())
        userDisconnected = true
        reconnectJob?.cancel()
        connection.disconnect()
    }

    fun forgetPairing() {
        userDisconnected = true
        reconnectJob?.cancel()
        store.clearPairing()
        MediaService.stop(getApplication())
        _pairing.value = null
        connection.disconnect(unpaired = true)
        toast(str(R.string.toast_pairing_forgotten))
    }

    private fun onStateChange(state: ConnState) {
        when (state) {
            is ConnState.Connected -> {
                cameraController.lowBandwidth = state.pairing.isBluetooth
                reconnectJob?.cancel()
                retries = 0
                // Started while the app is on screen, so the PC can use the
                // camera and microphone after the user switches away.
                MediaService.start(getApplication())
                resendMediaState()
            }
            is ConnState.Failed -> scheduleReconnect(state)
            else -> Unit
        }
    }

    private var retries = 0

    /** Back-off retry (2 s → 30 s) unless the token was rejected or the user hung up. */
    private fun scheduleReconnect(state: ConnState.Failed) {
        if (state.unauthorized || userDisconnected || !_settings.value.autoReconnect) return
        reconnectJob?.cancel()
        reconnectJob = viewModelScope.launch {
            delay((2000L shl retries.coerceAtMost(4)).coerceAtMost(30_000L))
            retries++
            if (!userDisconnected) connectTo(state.pairing)
        }
    }

    // ── Sending ─────────────────────────────────────────────────────────────

    /** Sends an event; returns false (and tells the user) when there is no link. */
    fun send(event: InputEvent): Boolean {
        val sent = connection.send(event)
        if (!sent) notConnectedToast()
        return sent
    }

    private var lastOfflineToast = 0L

    /** Rate-limited so a trackpad drag doesn't flood the toast queue. */
    private fun notConnectedToast() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastOfflineToast < 2500) return
        lastOfflineToast = now
        toast(str(R.string.toast_not_connected), ok = false)
    }

    fun button(action: String) = send(InputEvent.ButtonPress(action))

    fun typeText(text: String) {
        if (text.isNotEmpty() && send(InputEvent.TypeText(text))) toast(plural(R.plurals.toast_text_sent, text.length))
    }

    fun killProcess(pid: Int) = send(InputEvent.KillProcess(pid))
    fun setVolume(level: Int) = send(InputEvent.SetVolume(level.toFloat()))
    fun setBrightness(level: Int) = send(InputEvent.SetBrightness(level.toFloat()))
    fun requestStatus() = connection.send(InputEvent.RequestStatus)

    // ── Camera & microphone ─────────────────────────────────────────────────

    private val cameraController = CameraController(app)
    private val micRecorder = MicRecorder(app)

    private val _camera = MutableStateFlow(CameraUi())
    val camera: StateFlow<CameraUi> = _camera.asStateFlow()

    private val _mic = MutableStateFlow(MicUi())
    val mic: StateFlow<MicUi> = _mic.asStateFlow()

    /** Runtime permissions the activity should ask for (CAMERA, RECORD_AUDIO). */
    private val _mediaPermissions = Channel<String>(Channel.BUFFERED)
    val mediaPermissions: Flow<String> = _mediaPermissions.receiveAsFlow()

    private var pendingCamera: Facing? = null
    private var pendingMic = false

    private fun startMediaForwarding() {
        viewModelScope.launch {
            cameraController.frames.collect { jpeg ->
                if (_camera.value.active) connection.sendBinary(FRAME_CAMERA, jpeg)
            }
        }
        viewModelScope.launch {
            micRecorder.frames.collect { pcm ->
                if (!_mic.value.active) return@collect
                connection.sendBinary(MIC_PCM, pcm)
                _mic.update { it.copy(level = peakLevel(pcm)) }
            }
        }
        viewModelScope.launch { connection.commands.collect(::onRemoteCommand) }
        cameraController.available { found -> _camera.update { it.copy(lenses = found) } }
        cameraController.onBlank = {
            viewModelScope.launch {
                val reason = str(R.string.camera_blank)
                _camera.update { it.copy(error = reason) }
                toast(reason, ok = false)
            }
        }
    }

    private fun onRemoteCommand(cmd: RemoteCommand) {
        when (cmd) {
            is RemoteCommand.Camera -> {
                val facing = Facing.fromWire(cmd.facing) ?: _camera.value.facing
                when (cmd.action) {
                    "start" -> startCamera(facing).also { toast(str(R.string.toast_pc_camera_on)) }
                    "stop" -> stopCamera().also { toast(str(R.string.toast_pc_camera_off)) }
                    "switch" -> switchCamera(facing)
                }
            }
            is RemoteCommand.Mic -> when (cmd.action) {
                "start" -> startMic().also { toast(str(R.string.toast_pc_mic_on)) }
                "stop" -> stopMic().also { toast(str(R.string.toast_pc_mic_off)) }
            }
        }
    }

    private fun hasPermission(permission: String): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(getApplication(), permission) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Called by the activity with the answer to a camera / microphone prompt. */
    fun onMediaPermission(permission: String, granted: Boolean) {
        if (granted && connState.value is ConnState.Connected) MediaService.start(getApplication())
        when (permission) {
            android.Manifest.permission.CAMERA -> {
                val facing = pendingCamera.also { pendingCamera = null } ?: return
                if (granted) startCamera(facing) else cameraFailed(str(R.string.camera_permission_denied))
            }
            android.Manifest.permission.RECORD_AUDIO -> {
                if (!pendingMic) return
                pendingMic = false
                if (granted) startMic() else micFailed(str(R.string.mic_permission_denied))
            }
        }
    }

    fun startCamera(facing: Facing = _camera.value.facing) {
        if (!hasPermission(android.Manifest.permission.CAMERA)) {
            pendingCamera = facing
            _mediaPermissions.trySend(android.Manifest.permission.CAMERA)
            return
        }
        _camera.update { it.copy(starting = true, error = null, facing = facing) }
        cameraController.start(
            facing,
            onStarted = {
                _camera.update { it.copy(active = true, starting = false) }
                sendCameraState()
            },
            onError = ::cameraFailed,
        )
    }

    /** Flips to [facing] (or the other lens); restarts the stream if it runs. */
    fun switchCamera(facing: Facing? = null) {
        val next = facing ?: if (_camera.value.facing == Facing.BACK) Facing.FRONT else Facing.BACK
        if (_camera.value.active) startCamera(next) else _camera.update { it.copy(facing = next) }
    }

    fun stopCamera() {
        pendingCamera = null
        cameraController.stop()
        val wasActive = _camera.value.active
        _camera.update { it.copy(active = false, starting = false) }
        if (wasActive) sendCameraState()
    }

    fun attachCameraPreview(surface: androidx.camera.core.Preview.SurfaceProvider?) =
        cameraController.attachPreview(surface)

    private fun cameraFailed(reason: String) {
        cameraController.stop()
        _camera.update { it.copy(active = false, starting = false, error = reason) }
        sendCameraState()
        toast(reason, ok = false)
    }

    private fun sendCameraState() {
        val c = _camera.value
        connection.send(InputEvent.CameraState(c.active, c.facing.wire))
    }

    fun startMic() {
        if (_mic.value.active) return
        if (!hasPermission(android.Manifest.permission.RECORD_AUDIO)) {
            pendingMic = true
            _mediaPermissions.trySend(android.Manifest.permission.RECORD_AUDIO)
            return
        }
        val error = micRecorder.start(viewModelScope)
        if (error != null) return micFailed(error)
        _mic.update { MicUi(active = true) }
        connection.send(InputEvent.MicState(true))
    }

    fun stopMic() {
        pendingMic = false
        micRecorder.stop()
        val wasActive = _mic.value.active
        _mic.update { MicUi() }
        if (wasActive) connection.send(InputEvent.MicState(false))
    }

    private fun micFailed(reason: String) {
        micRecorder.stop()
        _mic.update { MicUi(error = reason) }
        connection.send(InputEvent.MicState(false))
        toast(reason, ok = false)
    }

    /** After a (re)connect the agent knows nothing: tell it what runs. */
    private fun resendMediaState() {
        if (_camera.value.active) sendCameraState()
        if (_mic.value.active) connection.send(InputEvent.MicState(true))
    }

    // ── Display ─────────────────────────────────────────────────────────────

    fun setProjection(mode: ProjectionMode) {
        _projection.value = mode
        if (displayInfo.value?.active == true) startDisplay()
    }

    fun startDisplay() = send(InputEvent.DisplayStart(_projection.value.wire))
    fun stopDisplay() = send(InputEvent.DisplayStop)

    // ── Settings ────────────────────────────────────────────────────────────

    fun updateSettings(change: (Settings) -> Settings) {
        val next = change(_settings.value)
        _settings.value = next
        store.saveSettings(next)
    }

    /** Chooses the app language; the activity then applies it (see Localized.apply). */
    fun setLanguage(language: String) = updateSettings { it.copy(language = Localized.normalize(language)) }

    /** Strings are looked up on every use, so a language change applies at once. */
    private fun str(@StringRes id: Int, vararg args: Any): String = Localized.string(getApplication(), id, *args)

    private fun plural(@PluralsRes id: Int, count: Int): String =
        Localized.context(getApplication()).resources.getQuantityString(id, count, count)

    fun toast(message: String, ok: Boolean = true) {
        toasts.trySend(Notice(ok, message))
    }

    override fun onCleared() {
        super.onCleared()
        micRecorder.stop()
        cameraController.release()
        connection.disconnect()
    }

    // Last in the class on purpose: Kotlin runs initialisers top to bottom, and
    // the coroutines started here (Main.immediate) touch the camera, microphone
    // and state fields declared above, which would otherwise still be null.
    init {
        viewModelScope.launch {
            connection.snapshots.filterNotNull().collect { snap ->
                val memPct = if (snap.mem_total_mb > 0) snap.mem_used_mb * 100f / snap.mem_total_mb else 0f
                _cpuHistory.update { (it + snap.cpu_usage).takeLast(HISTORY) }
                _memHistory.update { (it + memPct).takeLast(HISTORY) }
            }
        }
        viewModelScope.launch { connection.notices.collect { toasts.trySend(it) } }
        viewModelScope.launch { connection.state.collect(::onStateChange) }
        startMediaForwarding()
        _pairing.value?.let(::connectTo)
    }

    private companion object {
        const val HISTORY = 30
    }
}
