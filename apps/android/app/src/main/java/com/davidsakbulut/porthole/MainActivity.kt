package com.davidsakbulut.porthole

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.davidsakbulut.porthole.i18n.Localized
import com.davidsakbulut.porthole.model.Notice
import com.davidsakbulut.porthole.transport.ConnState
import com.davidsakbulut.porthole.ui.components.*
import com.davidsakbulut.porthole.ui.screens.*
import com.davidsakbulut.porthole.ui.theme.Navy900
import com.davidsakbulut.porthole.ui.theme.PortholeTheme
import com.davidsakbulut.porthole.viewmodel.AppViewModel
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    /** Below Android 13 the chosen app language is applied here (13+ does it itself). */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Localized.context(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        CrashLog.install(applicationContext)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        syncPlatformLanguage()
        if (savedInstanceState == null) handlePairingLink(intent)
        setContent { PortholeTheme { PortholeApp(vm, onLanguage = ::changeLanguage) } }
        if (savedInstanceState == null) showLastCrash()
    }

    /** Stores the new language and switches to it right away. */
    private fun changeLanguage(language: String) {
        if (Localized.normalize(language) == vm.settings.value.language) return
        vm.setLanguage(language)
        Localized.apply(this, language)
    }

    /** On Android 13+ the language can also be changed in system settings: show that choice. */
    private fun syncPlatformLanguage() {
        val platform = Localized.platformLanguage(this) ?: return
        if (platform != vm.settings.value.language) vm.setLanguage(platform)
    }

    /** "PORTHOLE crashed" with the stack trace from last time, ready to copy. */
    private fun showLastCrash() {
        val crash = CrashLog.takeLast(this) ?: return
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.crash_title)
            .setMessage(crash)
            .setPositiveButton(R.string.action_copy) { _, _ ->
                getSystemService(android.content.ClipboardManager::class.java)
                    ?.setPrimaryClip(android.content.ClipData.newPlainText("PORTHOLE crash", crash))
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handlePairingLink(intent)
    }

    /** The PC's QR code is a `porthole://pair?...` link, so the system camera can open the app too. */
    private fun handlePairingLink(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme == "porthole") vm.pairFromQr(uri.toString())
    }
}

@Composable
private fun PortholeApp(vm: AppViewModel, onLanguage: (String) -> Unit) {
    val nav = rememberNavController()
    val conn by vm.connState.collectAsState()
    val settings by vm.settings.collectAsState()
    val display by vm.displayInfo.collectAsState()

    val btPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), vm::onBluetoothPermission)
    LaunchedEffect(Unit) {
        vm.permissionRequests.collect {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) btPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }

    // Camera and microphone prompts; the answer resumes what was asked for.
    var askedMedia by remember { mutableStateOf<String?>(null) }
    val mediaPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        askedMedia?.let { vm.onMediaPermission(it, granted) }
        askedMedia = null
    }
    LaunchedEffect(Unit) {
        vm.mediaPermissions.collect { permission ->
            askedMedia = permission
            mediaPermission.launch(permission)
        }
    }

    // The "connected to PC" notice of the background camera/mic service (Android 13+).
    val context = LocalContext.current
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val connected = conn is ConnState.Connected
    LaunchedEffect(connected) {
        if (connected && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    var toast by remember { mutableStateOf<Notice?>(null) }
    LaunchedEffect(Unit) { vm.toastFlow.collect { toast = it } }
    LaunchedEffect(toast) { if (toast != null) { delay(2600); toast = null } }

    // Keep the screen awake while streaming, or always when the user asked for it.
    val view = LocalView.current
    val awake = display?.active == true || (settings.keepScreenOn && conn is ConnState.Connected)
    DisposableEffect(awake) {
        view.keepScreenOn = awake
        onDispose { view.keepScreenOn = false }
    }

    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val current = Dest.entries.firstOrNull { it.route == route }
    val scanning = route == SCAN_ROUTE

    Box(Modifier.fillMaxSize().background(Navy900)) {
        Column(Modifier.fillMaxSize().then(if (scanning) Modifier else Modifier.statusBarsPadding()).imePadding()) {
            if (!scanning) {
                TopStatusBar(conn, onHome = { nav.navigateTop(Dest.HOME) }, onScan = { nav.navigate(SCAN_ROUTE) })
            }
            NavHost(nav, startDestination = Dest.HOME.route, modifier = Modifier.weight(1f)) {
                composable(Dest.HOME.route) {
                    HomeScreen(vm, onScan = { nav.navigate(SCAN_ROUTE) }, onOpen = nav::navigateTop, onLanguage = onLanguage)
                }
                composable(Dest.DISPLAY.route) { DisplayScreen(vm) }
                composable(Dest.HEALTH.route) { SystemHealthScreen(vm) }
                composable(Dest.INPUT.route) { RemoteInputScreen(vm) }
                composable(Dest.DECK.route) { ControlDeckScreen(vm) }
                composable(Dest.CAMERA.route) { CameraScreen(vm) }
                composable(Dest.MIC.route) { MicScreen(vm) }
                composable(SCAN_ROUTE) {
                    ScannerScreen(
                        onCode = { code -> vm.pairFromQr(code).also { ok -> if (ok) nav.popBackStack() } },
                        onClose = { nav.popBackStack() },
                    )
                }
            }
            if (!scanning) BottomNav(current) { nav.navigateTop(it) }
        }
        ToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = 84.dp))
    }
}

private fun NavHostController.navigateTop(dest: Dest) {
    navigate(dest.route) {
        popUpTo(Dest.HOME.route) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
