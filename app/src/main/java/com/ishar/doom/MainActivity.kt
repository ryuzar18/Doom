package com.ishar.doom

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.HttpURLConnection
import java.net.URL

open class MainActivity : ComponentActivity() {
    internal val browserFrames = mutableMapOf<Site, BrowserFrame>()
    internal var activeBrowserFrame: BrowserFrame? = null
    // Remote selector config (1.0.14, Fase 4): loaded once per launch on
    // a background thread; the browser reads the latest value on every
    // page load, so a config that arrives late still applies.
    internal var selectorConfig: SelectorConfig = SelectorConfig.DEFAULT
    // In-app update state (1.0.14, Fase 4). updateInfo is set only when
    // the repo's latest release is newer than this build.
    internal var updateInfo by mutableStateOf<AppUpdateInfo?>(null)
        private set
    internal var updateDownloading by mutableStateOf(false)
        private set
    internal var updateError by mutableStateOf<String?>(null)
        private set
    private val tvOkKeyGesture = TvOkKeyGesture()
    private var pendingOkDownEvent: KeyEvent? = null
    private val okPressHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingSingleOkRunnable: Runnable? = null

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // A held single OK press is delivered before any other key is
        // processed, so key order is never scrambled. A second OK DOWN
        // is exempt: it belongs to the double-press gesture.
        if (pendingSingleOkRunnable != null &&
            !(event.action == KeyEvent.ACTION_DOWN &&
                (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                    event.keyCode == KeyEvent.KEYCODE_ENTER))
        ) {
            deliverPendingOkPress()
        }
        val frame = activeBrowserFrame
        // A remote key no screen owns yet: Play/Pause toggles the current
        // video from anywhere (see RemoteKeyTranslator).
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
            RemoteKeyTranslator.globalActionFor(event.keyCode) ==
                GlobalRemoteAction.TOGGLE_PLAYBACK
        ) {
            if (frame?.isNativeVideoActive == true) frame.toggleNativePlayback()
            else frame?.toggleVideoPlayback()
            return true
        }
        // OK toggles playback in the native player, like it does in the
        // page viewer; the pointer gesture below stays disabled there.
        if (frame?.isNativeVideoActive == true &&
            event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
            (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                event.keyCode == KeyEvent.KEYCODE_ENTER)
        ) {
            frame.toggleNativePlayback()
            return true
        }
        when (
            tvOkKeyGesture.actionFor(
                action = event.action,
                keyCode = event.keyCode,
                repeatCount = event.repeatCount,
                isCanceled = event.isCanceled,
                captureEnabled = frame?.canUseOkLongPressPointerToggle() == true,
            )
        ) {
            TvOkKeyAction.BUFFER_DOWN -> {
                pendingOkDownEvent = KeyEvent(event)
                return true
            }
            TvOkKeyAction.WAIT_FOR_SECOND -> {
                val runnable = Runnable {
                    pendingSingleOkRunnable = null
                    deliverPendingOkPress()
                }
                pendingSingleOkRunnable = runnable
                okPressHandler.postDelayed(runnable, TvOkKeyGesture.DOUBLE_PRESS_WINDOW_MS)
                return true
            }
            TvOkKeyAction.TOGGLE_POINTER -> {
                cancelPendingSingleOkTimer()
                pendingOkDownEvent = null
                frame?.toggleVirtualPointer()
                return true
            }
            TvOkKeyAction.POINTER_CLICK -> {
                pendingOkDownEvent = null
                frame?.clickVirtualPointer()
                return true
            }
            TvOkKeyAction.REPLAY_NATIVE -> {
                val originalDown = pendingOkDownEvent
                pendingOkDownEvent = null
                if (originalDown != null) {
                    frame?.restoreRemoteInputFocusIfNeeded()
                    val downHandled = super.dispatchKeyEvent(originalDown)
                    val upHandled = super.dispatchKeyEvent(event)
                    return downHandled || upHandled
                }
                return super.dispatchKeyEvent(event)
            }
            TvOkKeyAction.CONSUME -> {
                // Match the directional branch below: never leave a buffered
                // DOWN event behind for a later, unrelated UP to replay.
                pendingOkDownEvent = null
                return true
            }
            TvOkKeyAction.PASS_THROUGH -> Unit
        }

        if (frame?.handleRemoteKeyEvent(event) == true) return true
        frame?.restoreRemoteInputFocusIfNeeded()
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashHandler()
        // Config + update check, off the main thread: neither may delay
        // the first paint. Failures are silent — the bundled config and
        // the current build stay in use.
        Thread {
            selectorConfig = SelectorConfigLoader.load(this)
            val found = AppUpdate.checkForUpdate(BuildConfig.VERSION_NAME, ::fetchText)
            runOnUiThread { if (found != null) updateInfo = found }
        }.start()
        applyPermanentFullscreen()
        setContent {
            DoomTheme {
                DoomApp(activity = this)
            }
        }
    }

    // Three app crashes in 60 s enter safe mode on the next launch (see
    // SafeMode). Installed once per process: the activity recreates on a
    // renderer death, and wrapping the handler again would count one
    // crash several times.
    private fun installCrashHandler() {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val store = SafeModeStore(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                if (store.recordCrash(System.currentTimeMillis())) {
                    store.setSafeMode(true)
                }
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private companion object {
        @Volatile
        private var crashHandlerInstalled = false
    }

    private fun fetchText(urlString: String): String? {
        val connection = runCatching {
            URL(urlString).openConnection() as HttpURLConnection
        }.getOrNull() ?: return null
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.setRequestProperty("User-Agent", "Doom-TV-App")
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) null
            else connection.inputStream.bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    /** User tapped "Unduh & pasang": download, verify SHA-256, then install. */
    internal fun downloadAndInstallUpdate(info: AppUpdateInfo) {
        if (updateDownloading) return
        updateDownloading = true
        updateError = null
        Thread {
            val apkBytes = AppUpdate.downloadBytes(info.apkUrl)
            val sha256Text = if (apkBytes != null) fetchText(info.sha256Url) else null
            val installed = if (apkBytes != null) {
                AppUpdate.verifySaveAndInstall(this, info, apkBytes, sha256Text)
            } else {
                false
            }
            runOnUiThread {
                updateDownloading = false
                if (installed) {
                    updateInfo = null
                } else {
                    updateError = "Unduhan gagal atau checksum tidak cocok. APK tidak dipasang."
                }
            }
        }.start()
    }

    internal fun dismissUpdate() {
        updateInfo = null
        updateError = null
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyPermanentFullscreen()
    }

    // Permanent edge-to-edge with the system bars hidden (his 1.0.10
    // choice, from the 2026-12-04 research): the window is fullscreen
    // BEFORE any page loads, so the WebView's viewport is the whole
    // screen and X sizes its viewer slides to it. Toggling this when
    // the viewer opened never reliably resized the WebView — that was
    // the bottom crop. Re-applied on focus: dialogs can restore bars.
    private fun applyPermanentFullscreen() {
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
            .hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            activeBrowserFrame?.trimMemory()
        }
    }

    override fun onResume() {
        super.onResume()
        activeBrowserFrame?.resumeBrowser()
    }

    override fun onPause() {
        cancelPendingSingleOkTimer()
        tvOkKeyGesture.cancelPending()
        pendingOkDownEvent = null
        activeBrowserFrame?.pauseBrowser()
        super.onPause()
    }

    private fun cancelPendingSingleOkTimer() {
        pendingSingleOkRunnable?.let { okPressHandler.removeCallbacks(it) }
        pendingSingleOkRunnable = null
    }

    /** Delivers the held single OK press (window expired or flushed). */
    private fun deliverPendingOkPress() {
        cancelPendingSingleOkTimer()
        val frame = activeBrowserFrame
        when (tvOkKeyGesture.flushSinglePress(pointerEnabled = frame?.virtualPointerEnabled == true)) {
            TvOkKeyAction.POINTER_CLICK -> {
                pendingOkDownEvent = null
                frame?.clickVirtualPointer()
            }
            TvOkKeyAction.REPLAY_NATIVE -> {
                val originalDown = pendingOkDownEvent
                pendingOkDownEvent = null
                if (originalDown != null) {
                    frame?.restoreRemoteInputFocusIfNeeded()
                    super.dispatchKeyEvent(originalDown)
                    super.dispatchKeyEvent(
                        KeyEvent(
                            originalDown.downTime,
                            android.os.SystemClock.uptimeMillis(),
                            KeyEvent.ACTION_UP,
                            originalDown.keyCode,
                            0,
                        ),
                    )
                }
            }
            else -> Unit
        }
    }

    override fun onDestroy() {
        activeBrowserFrame = null
        browserFrames.values.toList().forEach { it.destroy() }
        browserFrames.clear()
        super.onDestroy()
    }
}

@Composable
private fun DoomTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFFB388FF),
            onPrimary = Color(0xFF1A0533),
            secondary = Color(0xFF7C4DFF),
            background = Color(0xFF0D0A14),
            surface = Color(0xFF1A1426),
            onSurface = Color(0xFFF3F0FA),
        ),
        content = content,
    )
}

@Composable
private fun DoomApp(activity: MainActivity) {
    val browserFrame = remember(activity) {
        BrowserFrame(activity, BrowserDestination.X_HOME).also {
            activity.browserFrames[Site.X] = it
        }
    }

    DisposableEffect(activity, browserFrame) {
        activity.activeBrowserFrame = browserFrame
        browserFrame.resumeBrowser()
        onDispose {
            if (activity.activeBrowserFrame === browserFrame) activity.activeBrowserFrame = null
            browserFrame.pauseBrowser()
        }
    }

    fun performBackNavigation() {
        when (
            NavigationPolicy.resolveBack(
                isFullscreen = browserFrame.isShowingFullscreenVideo,
                webViewCanGoBack = browserFrame.canGoBack(),
                isNativeVideo = browserFrame.isNativeVideoActive,
            )
        ) {
            BackAction.CLOSE_NATIVE_VIDEO -> browserFrame.closeNativeVideo()
            BackAction.HIDE_FULLSCREEN -> browserFrame.hideFullscreenVideo()
            BackAction.GO_BACK -> browserFrame.goBack()
            BackAction.EXIT_APP -> activity.finish()
        }
        // Leaving the viewer via Back is an in-page navigation: refresh
        // the viewer state so Up/Down scroll the timeline again at once
        // instead of waiting for the periodic refresh.
        browserFrame.refreshViewerStateSoon()
    }

    BackHandler {
        if (browserFrame.remoteControlsVisible && !browserFrame.isShowingFullscreenVideo) {
            browserFrame.closeRemoteControls()
        } else if (activity.updateInfo != null) {
            activity.dismissUpdate()
        } else {
            performBackNavigation()
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .testTag("browser_surface_x"),
        ) {
            AndroidView(
                factory = { browserFrame },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("webview_x"),
                update = {},
            )
            browserFrame.loadFailure?.let { failure ->
                BrowserLoadFailureOverlay(
                    failure = failure,
                    onRetry = browserFrame::retry,
                )
            }
            if (browserFrame.nativeVideoError) {
                NativeVideoErrorOverlay(
                    onRetry = browserFrame::retryNativeVideo,
                    onContinueInPage = browserFrame::dismissNativeVideoError,
                )
            }
            if (browserFrame.externalLinkBlocked) {
                ExternalLinkBlockedOverlay(
                    site = Site.X,
                    onContinue = browserFrame::continueInWeb,
                )
            }
            if (browserFrame.googlePlayNoticeVisible) {
                GooglePlayNoticeOverlay(onDismiss = browserFrame::dismissGooglePlayNotice)
            }
            if (browserFrame.remoteControlsVisible) {
                RemoteControlsOverlay(
                    browserFrame = browserFrame,
                    onBack = {
                        browserFrame.closeRemoteControls()
                        performBackNavigation()
                    },
                )
            }
            // Safe mode covers everything else: while it is on, the
            // update offer stays hidden (the user leaves safe mode
            // first, then the update can be offered).
            if (browserFrame.safeMode) {
                SafeModeOverlay(
                    onRetry = browserFrame::retryInSafeMode,
                    onExitSafeMode = browserFrame::exitSafeMode,
                )
            } else if (activity.updateInfo != null) {
                val info = activity.updateInfo!!
                UpdateAvailableOverlay(
                    info = info,
                    downloading = activity.updateDownloading,
                    error = activity.updateError,
                    onDownload = { activity.downloadAndInstallUpdate(info) },
                    onDismiss = activity::dismissUpdate,
                )
            }
        }
    }
}

@Composable
private fun NativeVideoErrorOverlay(
    onRetry: () -> Unit,
    onContinueInPage: () -> Unit,
) {
    val retryRequester = remember { FocusRequester() }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        retryRequester.requestFocus()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(32.dp)
            .testTag("native_video_error"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "Pemutar video native gagal",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Video tetap berjalan di pemutar halaman.",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onRetry,
            modifier = Modifier
                .focusRequester(retryRequester)
                .testTag("native_video_retry"),
        ) {
            Text("Coba lagi")
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onContinueInPage,
            modifier = Modifier.testTag("native_video_continue_in_page"),
        ) {
            Text("Lanjut di halaman")
        }
    }
}

@Composable
private fun BrowserLoadFailureOverlay(
    failure: BrowserLoadFailure,
    onRetry: () -> Unit,
) {
    val retryRequester = remember { FocusRequester() }

    androidx.compose.runtime.LaunchedEffect(failure) {
        retryRequester.requestFocus()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(32.dp)
            .testTag("browser_load_failure"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "Halaman tidak dapat dimuat",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Host: ${failure.host}",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
        )
        Text(
            text = "Kode error: ${failure.errorCode}",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onRetry,
            modifier = Modifier
                .focusRequester(retryRequester)
                .testTag("browser_retry"),
        ) {
            Text("Coba lagi")
        }
    }
}

@Composable
private fun ExternalLinkBlockedOverlay(
    site: Site,
    onContinue: () -> Unit,
) {
    val continueRequester = remember { FocusRequester() }

    androidx.compose.runtime.LaunchedEffect(site) {
        continueRequester.requestFocus()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(32.dp)
            .testTag("external_link_blocked"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "Tautan ini mencoba membuka aplikasi lain.",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Anda tetap bisa melanjutkan di ${site.title} Web.",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onContinue,
            modifier = Modifier
                .focusRequester(continueRequester)
                .testTag("continue_in_web"),
        ) {
            Text("Lanjutkan di ${site.title} Web")
        }
    }
}

@Composable
private fun SafeModeOverlay(
    onRetry: () -> Unit,
    onExitSafeMode: () -> Unit,
) {
    val retryRequester = remember { FocusRequester() }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        retryRequester.requestFocus()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(32.dp)
            .testTag("safe_mode"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "Mode aman aktif",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Aplikasi crash berulang, jadi pemutar native dan otomasi halaman dimatikan. Halaman tetap bisa dibuka seperti biasa.",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onRetry,
            modifier = Modifier
                .focusRequester(retryRequester)
                .testTag("safe_mode_retry"),
        ) {
            Text("Coba lagi")
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onExitSafeMode,
            modifier = Modifier.testTag("safe_mode_exit_normal"),
        ) {
            Text("Kembali ke mode normal")
        }
    }
}

@Composable
private fun UpdateAvailableOverlay(
    info: AppUpdateInfo,
    downloading: Boolean,
    error: String?,
    onDownload: () -> Unit,
    onDismiss: () -> Unit,
) {
    val downloadRequester = remember { FocusRequester() }

    androidx.compose.runtime.LaunchedEffect(info) {
        downloadRequester.requestFocus()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(32.dp)
            .testTag("update_available"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "Update tersedia",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Versi ${info.versionName} tersedia. Unduhan diverifikasi SHA-256 sebelum dipasang.",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
        )
        if (error != null) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = error,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 18.sp,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onDownload,
            enabled = !downloading,
            modifier = Modifier
                .focusRequester(downloadRequester)
                .testTag("update_download"),
        ) {
            Text(if (downloading) "Mengunduh…" else "Unduh & pasang")
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onDismiss,
            modifier = Modifier.testTag("update_dismiss"),
        ) {
            Text("Nanti")
        }
    }
}

@Composable
private fun GooglePlayNoticeOverlay(onDismiss: () -> Unit) {
    val dismissRequester = remember { FocusRequester() }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        dismissRequester.requestFocus()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(32.dp)
            .testTag("google_play_notice"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "Google Play dibuka di dalam aplikasi",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Halaman Play Store dimuat di X Web. Tautan HTTPS lainnya tetap terbuka seperti biasa.",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onDismiss,
            modifier = Modifier
                .focusRequester(dismissRequester)
                .testTag("dismiss_google_play_notice"),
        ) {
            Text("Mengerti")
        }
    }
}


