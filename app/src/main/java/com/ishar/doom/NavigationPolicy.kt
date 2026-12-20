package com.ishar.doom

import android.view.KeyEvent
import java.net.URI

enum class Site(val id: String, val title: String) {
    X(id = "x", title = "X");
}

enum class BrowserDestination(
    val id: String,
    val title: String,
    val site: Site,
    val url: String,
) {
    X_HOME("x_home", "Home", Site.X, "https://x.com/home");
}

internal enum class BackAction {
    CLOSE_NATIVE_VIDEO,
    HIDE_FULLSCREEN,
    GO_BACK,
    EXIT_APP,
}

internal enum class UrlNavigationDecision {
    LOAD_IN_WEBVIEW,
    LOAD_IN_WEBVIEW_WITH_NOTICE,
    BLOCK_NON_WEB_SCHEME,
}

internal class ExternalNavigationSession {
    private var userChoseContinue = false

    fun shouldShowWarningForBlockedTopLevelNavigation(): Boolean = !userChoseContinue

    fun continueInWeb() {
        userChoseContinue = true
    }

    fun reset() {
        userChoseContinue = false
    }
}

internal class GooglePlayNoticeSession {
    private var hasShownNotice = false

    fun markShownIfFirstVisit(): Boolean {
        if (hasShownNotice) return false
        hasShownNotice = true
        return true
    }

    fun reset() {
        hasShownNotice = false
    }
}

internal object NavigationPolicy {
    fun resolveBack(
        isFullscreen: Boolean,
        webViewCanGoBack: Boolean,
        isNativeVideo: Boolean = false,
    ): BackAction = when {
        // The native player sits above the frozen WebView: Back closes it
        // first, before any fullscreen or history step.
        isNativeVideo -> BackAction.CLOSE_NATIVE_VIDEO
        isFullscreen -> BackAction.HIDE_FULLSCREEN
        webViewCanGoBack -> BackAction.GO_BACK
        else -> BackAction.EXIT_APP
    }

    fun classifyUrl(url: String?, isForMainFrame: Boolean = true): UrlNavigationDecision {
        val separator = url?.indexOf(':') ?: -1
        val scheme = if (separator > 0) url!!.substring(0, separator).lowercase() else ""
        if (scheme != "http" && scheme != "https") {
            return UrlNavigationDecision.BLOCK_NON_WEB_SCHEME
        }
        if (!isForMainFrame) {
            // Subframe navigations belong to the page itself (login and captcha
            // iframes live on other hosts); the host allowlist below guards only
            // the top-level page the user actually sees and trusts.
            return UrlNavigationDecision.LOAD_IN_WEBVIEW
        }
        // Plain HTTP can never load (the manifest disables cleartext traffic),
        // so it is reported as blocked instead of failing with a raw error.
        if (scheme != "https") {
            return UrlNavigationDecision.BLOCK_NON_WEB_SCHEME
        }
        if (isGooglePlayHttpsUrl(url)) {
            return UrlNavigationDecision.LOAD_IN_WEBVIEW_WITH_NOTICE
        }
        // This app is an X viewer, not a general browser: a top-level page
        // the user is sent to must be X itself, not an arbitrary host that
        // could imitate a login screen inside the trusted WebView.
        if (isXHttpsUrl(url)) {
            return UrlNavigationDecision.LOAD_IN_WEBVIEW
        }
        return UrlNavigationDecision.BLOCK_NON_WEB_SCHEME
    }

    private fun isGooglePlayHttpsUrl(url: String?): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            host in setOf("play.google.com", "www.play.google.com")
    }

    // twitter.com is X's legacy domain: it only redirects to x.com, and a
    // login or list link copied from anywhere may still point at it, so it
    // is allowed to start the navigation (the redirect lands on x.com).
    private fun isXHttpsUrl(url: String?): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            (host == "x.com" || host.endsWith(".x.com") ||
                host == "twitter.com" || host.endsWith(".twitter.com"))
    }
}

internal object BrowserUserAgentPolicy {
    // Smartphone website (Ishar's final decision, 2026-12-01): only the
    // mobile presentation of X has the immersive video viewer whose next
    // video is chosen by the algorithm, and that feed is the whole point
    // of Doom. The WebView therefore presents itself as an Android phone.
    // The WebView's real Chrome version is kept: X only supports recent
    // browsers, and a faked version would be a lie the page can detect
    // through feature behaviour anyway. (1.0.1's desktop experiment was
    // his earlier call; he reversed it once he knew the algorithmic feed
    // is phone-only.)
    fun forPhone(defaultUserAgent: String): String {
        val chromeVersion = Regex("Chrome/([0-9][0-9A-Za-z.]*)")
            .find(defaultUserAgent)?.groupValues?.get(1)
            ?: return defaultUserAgent
        return "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/$chromeVersion Mobile Safari/537.36"
    }
}

internal enum class BrowserRemoteAction {
    TOGGLE_CONTROLS,
    POINTER_UP,
    POINTER_DOWN,
    POINTER_LEFT,
    POINTER_RIGHT,
    POINTER_CLICK,
    SCROLL_UP,
    SCROLL_DOWN,
}

internal object RequestBlockPolicy {
    // Third-party tracker and ad hosts that X's web page pulls in but the TV
    // viewing experience never needs. The list is deliberately short and
    // external: X's own hosts (x.com, twimg.com, t.co and friends) carry the
    // feed, the media (video.twimg.com) and the login APIs, so they are
    // never blocked, and neither is anything else.
    private val BLOCKED_HOST_SUFFIXES = sortedSetOf(
        "amazon-adsystem.com",
        "ads.yahoo.com",
        "doubleclick.net",
        "google-analytics.com",
        "googlesyndication.com",
        "googletagmanager.com",
        "moatads.com",
        "scorecardresearch.com",
    )

    // Font files are NOT blocked: the Scrolling 1.0.5 experiment proved a
    // site can draw its icons from a font, and blocking fonts broke them.
    fun isBlocked(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase().orEmpty()
        return host.isNotEmpty() && (
            host in BLOCKED_HOST_SUFFIXES ||
                BLOCKED_HOST_SUFFIXES.any { suffix -> host.endsWith(".$suffix") }
            )
    }

    // Animated GIFs on X timelines decode frame by frame on the TV's CPU
    // and hold every frame in memory; a 1px transparent GIF keeps the
    // layout (the <img> still loads) while skipping all of that. Only a
    // plain image request is replaced: a request whose Accept header
    // names video is a video segment (X serves animated GIFs as mp4), so
    // it must reach the network untouched. No Accept header, or an Accept
    // without image/, is left alone too.
    fun shouldReplaceGifWithPlaceholder(url: String?, acceptHeader: String?): Boolean {
        if (url.isNullOrBlank() || acceptHeader.isNullOrBlank()) return false
        if (!acceptHeader.contains("image/", ignoreCase = true)) return false
        if (acceptHeader.contains("video/", ignoreCase = true)) return false
        val path = runCatching { URI(url).path }.getOrNull() ?: return false
        return path.lowercase().endsWith(".gif")
    }
}

// D-pad repeats while a key is held arrive far faster than the TV can
// use them: each repeat scrolls 90% of the screen or steps the pointer,
// so a held key jumps past whole timelines. First presses always pass;
// a repeat passes only after the quiet interval since the last accepted
// press. eventTimeMs is KeyEvent.eventTime (uptime millis).
internal class RepeatKeyGate(private val minIntervalMs: Long = 400L) {
    private var lastAcceptedEventTimeMs: Long? = null

    fun accept(eventTimeMs: Long, repeatCount: Int): Boolean {
        if (repeatCount == 0) {
            lastAcceptedEventTimeMs = eventTimeMs
            return true
        }
        val last = lastAcceptedEventTimeMs
        if (last == null || eventTimeMs - last >= minIntervalMs) {
            lastAcceptedEventTimeMs = eventTimeMs
            return true
        }
        return false
    }
}

internal enum class GlobalRemoteAction {
    TOGGLE_PLAYBACK,
}

internal object RemoteKeyTranslator {
    // Keys the remote sends that no screen owns yet. Play/pause is the
    // only one: every other key already has a route (OK gesture, D-pad
    // scroll/pointer, Menu panel, Back), so nothing else is translated.
    fun globalActionFor(keyCode: Int): GlobalRemoteAction? = when (keyCode) {
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> GlobalRemoteAction.TOGGLE_PLAYBACK
        else -> null
    }
}

internal object BrowserRemotePolicy {
    // With the pointer off, the WebView's own D-pad handling is spatial
    // focus navigation: Down hops to whatever focusable element happens to
    // be nearby instead of scrolling the timeline, which feels broken on
    // X's dense pages (Ishar's 1.0.0 field test). So outside pointer mode
    // the app takes Up/Down over and scrolls the page itself. OK and
    // Left/Right stay native; selecting things is the pointer's job.
    fun scrollActionFor(
        keyCode: Int,
        virtualPointerEnabled: Boolean,
        controlsVisible: Boolean,
    ): BrowserRemoteAction? {
        if (controlsVisible || virtualPointerEnabled) return null
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> BrowserRemoteAction.SCROLL_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> BrowserRemoteAction.SCROLL_DOWN
            else -> null
        }
    }

    fun actionFor(
        keyCode: Int,
        virtualPointerEnabled: Boolean,
        controlsVisible: Boolean,
    ): BrowserRemoteAction? {
        if (keyCode == KeyEvent.KEYCODE_MENU) return BrowserRemoteAction.TOGGLE_CONTROLS
        if (controlsVisible || !virtualPointerEnabled) return null
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> BrowserRemoteAction.POINTER_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> BrowserRemoteAction.POINTER_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> BrowserRemoteAction.POINTER_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> BrowserRemoteAction.POINTER_RIGHT
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            -> BrowserRemoteAction.POINTER_CLICK
            else -> null
        }
    }
}

internal data class PointerPosition(val x: Float, val y: Float)

internal object VirtualPointerMotion {
    const val HORIZONTAL_STEP_DP = 20f
    const val VERTICAL_STEP_DP = 36f

    fun move(
        x: Float,
        y: Float,
        action: BrowserRemoteAction,
        width: Int,
        height: Int,
        density: Float,
    ): PointerPosition {
        if (width <= 0 || height <= 0 || density <= 0f) return PointerPosition(x, y)
        val horizontalStep = HORIZONTAL_STEP_DP * density
        val verticalStep = VERTICAL_STEP_DP * density
        val next = when (action) {
            BrowserRemoteAction.POINTER_UP -> PointerPosition(x, y - verticalStep)
            BrowserRemoteAction.POINTER_DOWN -> PointerPosition(x, y + verticalStep)
            BrowserRemoteAction.POINTER_LEFT -> PointerPosition(x - horizontalStep, y)
            BrowserRemoteAction.POINTER_RIGHT -> PointerPosition(x + horizontalStep, y)
            else -> return PointerPosition(x, y)
        }
        return PointerPosition(
            x = next.x.coerceIn(0f, (width - 1).coerceAtLeast(0).toFloat()),
            y = next.y.coerceIn(0f, (height - 1).coerceAtLeast(0).toFloat()),
        )
    }
}

internal enum class TvOkKeyAction {
    PASS_THROUGH,
    BUFFER_DOWN,
    WAIT_FOR_SECOND,
    TOGGLE_POINTER,
    POINTER_CLICK,
    REPLAY_NATIVE,
    CONSUME,
}

/**
 * OK-key gesture for the virtual pointer (his choice, 1.0.7): a DOUBLE
 * press of OK toggles the pointer, replacing the old long-press. He
 * cannot press twice quickly, so the window is a full 2 seconds.
 *
 * The first press is buffered; when it completes, this state machine
 * waits for a second press. MainActivity owns the actual timer (this
 * class stays pure so it is unit testable): when the window expires it
 * calls [flushSinglePress], and the held press is delivered as an
 * ordinary OK — a native replay, or a pointer click in pointer mode.
 * A second press inside the window toggles the pointer and both
 * presses are swallowed. Holding OK no longer toggles anything; a
 * held press is simply a slow single press.
 */
internal class TvOkKeyGesture {
    private enum class State { IDLE, FIRST_DOWN, WAITING, SECOND_DOWN }

    private var state = State.IDLE

    fun actionFor(
        action: Int,
        keyCode: Int,
        repeatCount: Int,
        isCanceled: Boolean,
        captureEnabled: Boolean,
    ): TvOkKeyAction {
        if (keyCode != KeyEvent.KEYCODE_DPAD_CENTER && keyCode != KeyEvent.KEYCODE_ENTER) {
            return TvOkKeyAction.PASS_THROUGH
        }
        return when (state) {
            State.SECOND_DOWN -> {
                if (action == KeyEvent.ACTION_UP) state = State.IDLE
                TvOkKeyAction.CONSUME
            }
            State.FIRST_DOWN -> when (action) {
                KeyEvent.ACTION_UP -> {
                    if (isCanceled) {
                        state = State.IDLE
                        TvOkKeyAction.CONSUME
                    } else {
                        state = State.WAITING
                        TvOkKeyAction.WAIT_FOR_SECOND
                    }
                }
                // Repeats while the key is held (including a long hold)
                // are swallowed; the press completes as a single one.
                KeyEvent.ACTION_DOWN -> TvOkKeyAction.CONSUME
                else -> TvOkKeyAction.PASS_THROUGH
            }
            State.WAITING -> {
                if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) {
                    state = State.SECOND_DOWN
                    TvOkKeyAction.TOGGLE_POINTER
                } else {
                    TvOkKeyAction.PASS_THROUGH
                }
            }
            State.IDLE -> {
                if (captureEnabled && action == KeyEvent.ACTION_DOWN && repeatCount == 0) {
                    state = State.FIRST_DOWN
                    TvOkKeyAction.BUFFER_DOWN
                } else {
                    TvOkKeyAction.PASS_THROUGH
                }
            }
        }
    }

    /**
     * The window expired, or another key needs the held press delivered
     * first: returns how to deliver the single press, or null if the
     * gesture is not waiting.
     */
    fun flushSinglePress(pointerEnabled: Boolean): TvOkKeyAction? {
        if (state != State.WAITING) return null
        state = State.IDLE
        return if (pointerEnabled) TvOkKeyAction.POINTER_CLICK else TvOkKeyAction.REPLAY_NATIVE
    }

    /** Drops any in-progress sequence without delivering it. */
    fun cancelPending() {
        state = State.IDLE
    }

    companion object {
        const val DOUBLE_PRESS_WINDOW_MS: Long = 2_000
    }
}
