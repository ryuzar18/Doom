package com.ishar.doom

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal data class BrowserLoadFailure(val host: String, val errorCode: Int)

internal class BrowserFrame(
    private val hostActivity: Activity,
    initialDestination: BrowserDestination,
) : FrameLayout(hostActivity) {
    private val site = initialDestination.site
    private var pointerX = 0f
    private var pointerY = 0f
    val webView = WebView(hostActivity)
    private val deviceDefaultUserAgent = webView.settings.userAgentString
    private val pointerOverlay = VirtualPointerOverlay(hostActivity)
    var currentDestination: BrowserDestination = initialDestination
        private set
    var isShowingFullscreenVideo: Boolean = false
        private set
    var loadFailure by mutableStateOf<BrowserLoadFailure?>(null)
        private set
    var externalLinkBlocked by mutableStateOf(false)
        private set
    var googlePlayNoticeVisible by mutableStateOf(false)
        private set
    var remoteControlsVisible by mutableStateOf(false)
        private set
    var virtualPointerEnabled by mutableStateOf(false)
        private set

    // Whether X's immersive video viewer is currently open, as last
    // reported by the page automation. While it is open, Up/Down belong
    // to the page (one press = one video); everywhere else the app
    // consumes them to scroll the timeline. Refreshed after page loads,
    // pointer clicks and scroll presses, so a stale value self-corrects
    // within one press.
    @Volatile
    private var viewerActive: Boolean = false
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var previousSystemUiVisibility: Int = 0
    private var destroyed: Boolean = false
    private var pausedByLifecycle: Boolean = false
    private var wasPlayingWhenPaused: Boolean = false
    private val renderProcessGoneTimes = mutableListOf<Long>()
    private val externalNavigationSession = ExternalNavigationSession()
    private val googlePlayNoticeSession = GooglePlayNoticeSession()

    init {
        setBackgroundColor(AndroidColor.BLACK)
        isFocusable = true
        isFocusableInTouchMode = true

        webView.apply {
            setBackgroundColor(AndroidColor.BLACK)
            isFocusable = true
            isFocusableInTouchMode = true
            contentDescription = "Situs ${site.title}"
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.javaScriptCanOpenWindowsAutomatically = true
            // Multiple windows are "supported" only so onCreateWindow can
            // intercept them: X's login flow finishes through a window it
            // opens itself, and with windows disabled that final step was
            // silently dropped and the login never redirected (1.0.0 field
            // test). The popup's URL is loaded into this same WebView
            // instead, through the same X-only navigation policy.
            settings.setSupportMultipleWindows(true)
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setGeolocationEnabled(false)
            settings.cacheMode = WebViewSettings.LOAD_DEFAULT
            settings.setSupportZoom(false)
            // Back/forward cache (research, 2026-12-04): Back from the
            // viewer restores the frozen timeline instead of rebuilding
            // it — the biggest navigation win on this TV's CPU.
            if (androidx.webkit.WebViewFeature.isFeatureSupported(
                    androidx.webkit.WebViewFeature.BACK_FORWARD_CACHE,
                )
            ) {
                androidx.webkit.WebSettingsCompat.setBackForwardCacheEnabled(settings, true)
            }
            @Suppress("DEPRECATION")
            settings.saveFormData = false
            settings.userAgentString = BrowserUserAgentPolicy.forPhone(deviceDefaultUserAgent)
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean = handleNavigationRequest(request.url.toString(), request.isForMainFrame)

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                handleNavigationRequest(url, isForMainFrame = true)

            // Refuse the requests the viewing experience never needs
            // (third-party trackers/ads): every refused request is one less
            // download and parse on the TV's CPU and connection.
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): android.webkit.WebResourceResponse? {
                if (RequestBlockPolicy.isBlocked(request.url?.toString())) {
                    return android.webkit.WebResourceResponse("text/plain", "utf-8", null)
                }
                return null
            }

            // SPA navigations (opening/closing the viewer) surface here
            // with the new URL — the cheap native viewer-state signal
            // that replaces most of the old 2.5 s polling (research,
            // 2026-12-04). The slow DOM heartbeat below still corrects
            // any miss.
            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (url != null) {
                    val inViewerByUrl = url.contains("/mediaviewer")
                    if (inViewerByUrl != viewerActive) viewerActive = inViewerByUrl
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (site == Site.X && isXUrl(url)) {
                    view.evaluateJavascript(XPageAutomation.INSTALL, null)
                    view.postDelayed({ refreshViewerState() }, 1_500)
                }
                if (loadFailure == null && !remoteControlsVisible) view.requestFocus()
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                loadFailure = null
                externalLinkBlocked = false
            }

            // A dead renderer must not take the whole app down (or leave a half-alive
            // WebView that keeps producing audio). Rebuild the activity and its WebView,
            // but cap the rebuilds: a renderer that keeps dying (e.g. the device is out
            // of memory) would otherwise restart the app forever. Past the cap, show
            // the load-failure screen with Retry instead.
            override fun onRenderProcessGone(
                view: WebView,
                detail: android.webkit.RenderProcessGoneDetail,
            ): Boolean {
                if (!destroyed) {
                    hostActivity.runOnUiThread {
                        if (destroyed) return@runOnUiThread
                        val now = SystemClock.uptimeMillis()
                        renderProcessGoneTimes.removeAll { now - it > RENDER_GONE_WINDOW_MILLIS }
                        if (renderProcessGoneTimes.size >= MAX_RENDER_GONE_RECREATES) {
                            loadFailure = BrowserLoadFailure(
                                host = view.url?.let {
                                    runCatching { android.net.Uri.parse(it).host }.getOrNull()
                                } ?: "x.com",
                                errorCode = WebViewClient.ERROR_UNKNOWN,
                            )
                        } else {
                            renderProcessGoneTimes.add(now)
                            hostActivity.recreate()
                        }
                    }
                }
                return true
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (request.isForMainFrame) {
                    loadFailure = BrowserLoadFailure(
                        host = request.url.host ?: "unknown",
                        errorCode = error.errorCode,
                    )
                }
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: android.os.Message,
            ): Boolean {
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                val popup = WebView(hostActivity)
                popup.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        popupView: WebView,
                        request: WebResourceRequest,
                    ): Boolean {
                        val target = request.url.toString()
                        webView.post { popup.destroy() }
                        if (!handleNavigationRequest(target, isForMainFrame = true)) {
                            webView.loadUrl(target)
                        }
                        return true
                    }
                }
                transport.webView = popup
                resultMsg.sendToTarget()
                return true
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                showFullscreenVideo(view, callback)
            }

            override fun onHideCustomView() {
                endFullscreenVideo(notifyWebView = false)
            }
        }

        addView(
            webView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        // Keep the viewer state fresh on its own: leaving the immersive
        // viewer via Back is an in-page navigation with no page-finish
        // callback, and a stale "viewer open" state silently disables
        // timeline scrolling (his 1.0.3 field test).
        val viewerStateLoop = object : Runnable {
            override fun run() {
                if (destroyed) return
                refreshViewerState()
                webView.postDelayed(this, 12_000)
            }
        }
        webView.postDelayed(viewerStateLoop, 12_000)
        pointerOverlay.visibility = View.GONE
        addView(
            pointerOverlay,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        webView.loadUrl(initialDestination.url)
    }

    fun canGoBack(): Boolean = webView.canGoBack()

    fun retry() {
        loadFailure = null
        // A manual retry starts a fresh navigation session: the external-link
        // warning and the Google Play notice may be shown again.
        resetExternalLinkSession()
        webView.reload()
    }

    fun continueInWeb() {
        externalNavigationSession.continueInWeb()
        externalLinkBlocked = false
        webView.requestFocus()
    }

    fun resetExternalLinkSession() {
        externalNavigationSession.reset()
        googlePlayNoticeSession.reset()
        externalLinkBlocked = false
        googlePlayNoticeVisible = false
    }

    fun dismissGooglePlayNotice() {
        googlePlayNoticeVisible = false
    }

    fun handleRemoteKeyEvent(event: KeyEvent): Boolean {
        // Page scrolling owns Up/Down whenever nothing else needs the keys:
        // no pointer, no control panel, no fullscreen player, no overlay —
        // and not while the immersive viewer is open, where Up/Down are
        // the page's own one-video steps.
        if (!isShowingFullscreenVideo && !viewerActive && loadFailure == null &&
            !externalLinkBlocked && !googlePlayNoticeVisible
        ) {
            val scrollAction = BrowserRemotePolicy.scrollActionFor(
                keyCode = event.keyCode,
                virtualPointerEnabled = virtualPointerEnabled,
                controlsVisible = remoteControlsVisible,
            )
            if (scrollAction != null) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val step = (webView.height * 0.9f).toInt().coerceAtLeast(1)
                    webView.scrollBy(
                        0,
                        if (scrollAction == BrowserRemoteAction.SCROLL_DOWN) step else -step,
                    )
                    // If that press actually happened inside the viewer
                    // (the state was stale), learn it now so the next
                    // press reaches the page instead.
                    webView.postDelayed({ refreshViewerState() }, 500)
                }
                return true
            }
        }

        val action = BrowserRemotePolicy.actionFor(
            keyCode = event.keyCode,
            virtualPointerEnabled = virtualPointerEnabled && !isShowingFullscreenVideo,
            controlsVisible = remoteControlsVisible,
        ) ?: return false

        if (event.action == KeyEvent.ACTION_DOWN) {
            when (action) {
                BrowserRemoteAction.TOGGLE_CONTROLS -> {
                    if (event.repeatCount == 0) remoteControlsVisible = !remoteControlsVisible
                }
                BrowserRemoteAction.POINTER_UP,
                BrowserRemoteAction.POINTER_DOWN,
                BrowserRemoteAction.POINTER_LEFT,
                BrowserRemoteAction.POINTER_RIGHT,
                -> moveVirtualPointer(action)
                BrowserRemoteAction.POINTER_CLICK -> {
                    if (event.repeatCount == 0) clickVirtualPointer()
                }
                // Scroll actions are consumed earlier in this function and
                // never reach this branch; listed only for exhaustiveness.
                BrowserRemoteAction.SCROLL_UP,
                BrowserRemoteAction.SCROLL_DOWN,
                -> Unit
            }
        }
        return true
    }

    fun canUseOkLongPressPointerToggle(): Boolean =
        !remoteControlsVisible && !isShowingFullscreenVideo

    fun toggleVirtualPointer() {
        virtualPointerEnabled = !virtualPointerEnabled
        pointerOverlay.visibility = if (virtualPointerEnabled) View.VISIBLE else View.GONE
        if (virtualPointerEnabled) {
            post {
                pointerX = (webView.width.takeIf { it > 0 } ?: width) / 2f
                pointerY = (webView.height.takeIf { it > 0 } ?: height) / 2f
                pointerOverlay.invalidate()
            }
        }
    }

    fun toggleVideoPlayback() {
        if (destroyed) return
        webView.evaluateJavascript(
            """(() => {
                const videos = Array.from(document.querySelectorAll('video'));
                const video = videos.find(item => !item.paused && !item.ended) || videos[0];
                if (!video) return;
                if (video.paused || video.ended) {
                    const playRequest = video.play();
                    if (playRequest && typeof playRequest.catch === 'function') {
                        playRequest.catch(() => {});
                    }
                } else {
                    video.pause();
                }
            })();""".trimIndent(),
            null,
        )
    }

    fun restoreWebViewFocus() {
        webView.post {
            restoreRemoteInputFocusIfNeeded()
        }
    }

    fun restoreRemoteInputFocusIfNeeded(): Boolean {
        if (destroyed || remoteControlsVisible || loadFailure != null || externalLinkBlocked ||
            googlePlayNoticeVisible
        ) {
            return false
        }
        val target = customView ?: webView
        if (target.hasFocus()) return false
        target.isFocusable = true
        target.isFocusableInTouchMode = true
        return target.requestFocus()
    }

    fun closeRemoteControls() {
        remoteControlsVisible = false
    }

    fun goBack() {
        if (webView.canGoBack()) webView.goBack()
    }

    fun resumeBrowser() {
        if (!destroyed) {
            webView.onResume()
            webView.resumeTimers()
            if (pausedByLifecycle) {
                pausedByLifecycle = false
                // Only restart playback that was actually running when the app
                // was paused; a video the user paused by hand stays paused.
                if (wasPlayingWhenPaused) {
                    webView.evaluateJavascript(XPageAutomation.RESUME_ACTIVE_VIDEO, null)
                }
            }
            restoreRemoteInputFocusIfNeeded()
        }
    }

    fun pauseBrowser() {
        if (destroyed) return
        // Silence playback when the app leaves the foreground, otherwise audio keeps
        // running (and overlaps with a freshly launched instance) after pressing Home.
        // The script also reports whether anything was playing, for resumeBrowser().
        webView.evaluateJavascript(
            "(() => { let playing = false; " +
                "document.querySelectorAll('video').forEach(v => { " +
                "if (!v.paused && !v.ended) playing = true; " +
                "try { v.pause(); } catch (e) {} }); " +
                "return playing ? '1' : '0'; })();",
        ) { result -> wasPlayingWhenPaused = result == "\"1\"" }
        pausedByLifecycle = true
        // Persist cookies (the login session) to disk while the process is
        // still guaranteed alive; without a flush they can be lost when the
        // system kills a backgrounded process.
        CookieManager.getInstance().flush()
        webView.onPause()
        webView.pauseTimers()
    }

    fun destroy() {
        if (destroyed) return
        hideFullscreenVideo()
        destroyed = true
        webView.stopLoading()
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    private fun handleNavigationRequest(url: String, isForMainFrame: Boolean): Boolean {
        when (NavigationPolicy.classifyUrl(url, isForMainFrame)) {
            UrlNavigationDecision.LOAD_IN_WEBVIEW -> return false
            UrlNavigationDecision.LOAD_IN_WEBVIEW_WITH_NOTICE -> {
                if (isForMainFrame && googlePlayNoticeSession.markShownIfFirstVisit()) {
                    googlePlayNoticeVisible = true
                }
                return false
            }
            UrlNavigationDecision.BLOCK_NON_WEB_SCHEME -> Unit
        }
        if (isForMainFrame) {
            externalLinkBlocked = externalNavigationSession
                .shouldShowWarningForBlockedTopLevelNavigation()
        }
        return true
    }

    private fun isXUrl(url: String?): Boolean {
        val host = url?.let {
            runCatching { android.net.Uri.parse(it).host?.lowercase() }.getOrNull()
        }
        return host == "x.com" || host?.endsWith(".x.com") == true ||
            host == "twitter.com" || host?.endsWith(".twitter.com") == true
    }

    private fun moveVirtualPointer(action: BrowserRemoteAction) {
        if (width <= 0 || height <= 0) return
        if (pointerX == 0f && pointerY == 0f) {
            pointerX = width / 2f
            pointerY = height / 2f
        }
        val oldX = pointerX
        val oldY = pointerY
        val position = VirtualPointerMotion.move(
            x = pointerX,
            y = pointerY,
            action = action,
            width = width,
            height = height,
            density = resources.displayMetrics.density,
        )
        pointerX = position.x
        pointerY = position.y
        // Redraw only the area the pointer left and entered; a full-screen
        // invalidate on every key repeat makes the TV redraw the transparent
        // overlay over the playing video for nothing.
        val margin = (16f * resources.displayMetrics.density).toInt() + 4
        pointerOverlay.invalidate(
            (minOf(oldX, pointerX) - margin).toInt().coerceAtLeast(0),
            (minOf(oldY, pointerY) - margin).toInt().coerceAtLeast(0),
            (maxOf(oldX, pointerX) + margin).toInt().coerceAtMost(width),
            (maxOf(oldY, pointerY) + margin).toInt().coerceAtMost(height),
        )
    }

    fun clickVirtualPointer() {
        if (!canDispatchPointerTouch()) return
        val downTime = SystemClock.uptimeMillis()
        dispatchPointerTap(pointerX, pointerY, downTime)
        // A tap is how the immersive viewer gets opened; check shortly
        // after whether it did, so Up/Down switch to video stepping.
        webView.postDelayed({ refreshViewerState() }, 700)
    }

    fun refreshViewerStateSoon() {
        webView.postDelayed({ refreshViewerState() }, 400)
    }

    private fun refreshViewerState() {
        if (destroyed) return
        webView.evaluateJavascript(
            "((window.__doomX && window.__doomX.isInViewer()) ? '1' : '0');",
        ) { result ->
            val nowInViewer = result == "\"1\""
            if (nowInViewer != viewerActive) {
                viewerActive = nowInViewer
            }
        }
    }


    private fun canDispatchPointerTouch(): Boolean =
        virtualPointerEnabled && !isShowingFullscreenVideo && !destroyed && width > 0 && height > 0

    private fun dispatchPointerTap(x: Float, y: Float, downTime: Long) {
        dispatchPointerTouch(MotionEvent.ACTION_DOWN, downTime, downTime, x, y)
        // A 1 ms tap is rejected as a click by some web controls; ~50 ms is
        // still instant to the user but reads as a real press.
        webView.postDelayed({
            if (!destroyed) {
                dispatchPointerTouch(MotionEvent.ACTION_UP, downTime, downTime + 50, x, y)
            }
        }, 50)
    }

    private fun dispatchPointerTouch(action: Int, downTime: Long, eventTime: Long, x: Float, y: Float) {
        val event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        webView.dispatchTouchEvent(event)
        event.recycle()
    }

    fun hideFullscreenVideo() {
        if (isShowingFullscreenVideo) endFullscreenVideo(notifyWebView = true)
    }

    private fun showFullscreenVideo(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }

        (view.parent as? ViewGroup)?.removeView(view)
        customView = view
        customViewCallback = callback
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        webView.visibility = View.GONE
        addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        setImmersiveSystemUi(enabled = true)
        isShowingFullscreenVideo = true
        view.requestFocus()
    }

    private fun endFullscreenVideo(notifyWebView: Boolean) {
        val oldView = customView ?: return
        val oldCallback = customViewCallback
        customView = null
        customViewCallback = null
        removeView(oldView)
        webView.visibility = View.VISIBLE
        // The system bars stay hidden (permanent fullscreen, 1.0.10).
        isShowingFullscreenVideo = false
        if (notifyWebView) oldCallback?.onCustomViewHidden()
    }

    private fun setImmersiveSystemUi(enabled: Boolean) {
        val window = hostActivity.window
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val controller = window.insetsController ?: return
            if (enabled) {
                controller.hide(
                    android.view.WindowInsets.Type.statusBars() or
                        android.view.WindowInsets.Type.navigationBars(),
                )
                controller.systemBarsBehavior =
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(
                    android.view.WindowInsets.Type.statusBars() or
                        android.view.WindowInsets.Type.navigationBars(),
                )
            }
            return
        }
        @Suppress("DEPRECATION")
        val decorView = window.decorView
        if (enabled) {
            previousSystemUiVisibility = decorView.systemUiVisibility
            @Suppress("DEPRECATION")
            decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                )
        } else {
            @Suppress("DEPRECATION")
            decorView.systemUiVisibility = previousSystemUiVisibility
        }
    }

    private inner class VirtualPointerOverlay(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 3f * density
        }
        private val pointerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.WHITE
            style = Paint.Style.FILL
        }
        private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.BLACK
            style = Paint.Style.FILL
        }

        init {
            isFocusable = false
            isClickable = false
            isSaveEnabled = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (!virtualPointerEnabled) return
            val radius = 12f * density
            canvas.drawCircle(pointerX, pointerY, radius, outlinePaint)
            canvas.drawCircle(pointerX, pointerY, radius - outlinePaint.strokeWidth, pointerPaint)
            canvas.drawCircle(pointerX, pointerY, 3f * density, centerPaint)
        }
    }

    private companion object WebViewSettings {
        const val LOAD_DEFAULT = android.webkit.WebSettings.LOAD_DEFAULT
        const val RENDER_GONE_WINDOW_MILLIS = 60_000L
        const val MAX_RENDER_GONE_RECREATES = 3
    }
}
