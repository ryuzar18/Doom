package com.ishar.doom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationPolicyTest {

    @Test
    fun onlyXHomeIsTheApplicationDestination() {
        assertEquals(1, BrowserDestination.entries.size)
        assertEquals("https://x.com/home", BrowserDestination.X_HOME.url)
        assertEquals(Site.X, BrowserDestination.X_HOME.site)
    }

    @Test
    fun specialSchemesAreBlockedInsteadOfLeavingTheWebView() {
        listOf(
            "intent://x.com/#Intent;scheme=https;end",
            "market://details?id=com.twitter.android",
            "tel:+123",
            "mailto:a@b.c",
            "file:///sdcard/x",
            "http://x.com/home",
        ).forEach { url ->
            assertEquals(url, UrlNavigationDecision.BLOCK_NON_WEB_SCHEME,
                NavigationPolicy.classifyUrl(url))
        }
    }

    @Test
    fun xHttpsPagesStayInTheWebView() {
        listOf(
            "https://x.com/i/lists",
            "https://x.com/home",
            "https://mobile.x.com/i/lists",
            "https://twitter.com/i/lists",
            "https://www.twitter.com/home",
        ).forEach { url ->
            assertEquals(url, UrlNavigationDecision.LOAD_IN_WEBVIEW,
                NavigationPolicy.classifyUrl(url))
        }
    }

    @Test
    fun nonXHttpsHostsAreBlockedForTheMainFrame() {
        listOf(
            "https://example.com/",
            "https://x.com.evil.example/",
            "https://notx.com/",
            "https://twimg.com/",
            "https://t.co/abc",
            "https://accounts.google.com/",
        ).forEach { url ->
            assertEquals(url, UrlNavigationDecision.BLOCK_NON_WEB_SCHEME,
                NavigationPolicy.classifyUrl(url))
        }
    }

    @Test
    fun subframeNavigationsAreNotHostFiltered() {
        assertEquals(
            UrlNavigationDecision.LOAD_IN_WEBVIEW,
            NavigationPolicy.classifyUrl("https://accounts.google.com/gsi/iframe", isForMainFrame = false),
        )
        assertEquals(
            UrlNavigationDecision.LOAD_IN_WEBVIEW,
            NavigationPolicy.classifyUrl("https://example.com/embed", isForMainFrame = false),
        )
    }

    @Test
    fun googlePlayHttpsLinksStayInTheWebViewAndAreMarkedForNotice() {
        assertEquals(
            UrlNavigationDecision.LOAD_IN_WEBVIEW_WITH_NOTICE,
            NavigationPolicy.classifyUrl("https://play.google.com/store/apps"),
        )
    }

    @Test
    fun externalNavigationWarningCanBeContinuedUntilTheSessionResets() {
        val session = ExternalNavigationSession()
        assertTrue(session.shouldShowWarningForBlockedTopLevelNavigation())
        session.continueInWeb()
        assertFalse(session.shouldShowWarningForBlockedTopLevelNavigation())
        session.reset()
        assertTrue(session.shouldShowWarningForBlockedTopLevelNavigation())
    }

    @Test
    fun googlePlayNoticeIsShownOnceUntilTheWebSessionResets() {
        val session = GooglePlayNoticeSession()
        assertTrue(session.markShownIfFirstVisit())
        assertFalse(session.markShownIfFirstVisit())
        session.reset()
        assertTrue(session.markShownIfFirstVisit())
    }

    @Test
    fun backHidesFullscreenBeforeHistoryThenExitsWhenHistoryIsEmpty() {
        assertEquals(BackAction.HIDE_FULLSCREEN,
            NavigationPolicy.resolveBack(isFullscreen = true, webViewCanGoBack = true))
        assertEquals(BackAction.GO_BACK,
            NavigationPolicy.resolveBack(isFullscreen = false, webViewCanGoBack = true))
        assertEquals(BackAction.EXIT_APP,
            NavigationPolicy.resolveBack(isFullscreen = false, webViewCanGoBack = false))
    }

    @Test
    fun phoneUserAgentKeepsTheInstalledChromeVersion() {
        val tvUa = "Mozilla/5.0 (Linux; Android 12; BRAVIA) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.6478.71 Safari/537.36"
        val phoneUa = BrowserUserAgentPolicy.forPhone(tvUa)
        assertTrue(phoneUa, phoneUa.contains("Chrome/126.0.6478.71"))
        assertTrue(phoneUa, phoneUa.contains("Mobile Safari/"))
        assertTrue(phoneUa, phoneUa.contains("(Linux; Android"))
        assertFalse(phoneUa, phoneUa.contains("BRAVIA"))
        assertFalse(phoneUa, phoneUa.contains("Windows"))
    }

    @Test
    fun userAgentWithoutAChromeTokenIsReturnedUnchanged() {
        val odd = "SomeWebView/1.0"
        assertEquals(odd, BrowserUserAgentPolicy.forPhone(odd))
    }

    @Test
    fun aNullOrMalformedUrlIsBlocked() {
        assertEquals(UrlNavigationDecision.BLOCK_NON_WEB_SCHEME, NavigationPolicy.classifyUrl(null))
        assertEquals(UrlNavigationDecision.BLOCK_NON_WEB_SCHEME, NavigationPolicy.classifyUrl(""))
        assertEquals(UrlNavigationDecision.BLOCK_NON_WEB_SCHEME, NavigationPolicy.classifyUrl("x.com"))
    }

    @Test
    fun trackerAndAdHostsAreBlockedIncludingSubdomains() {
        listOf(
            "https://www.google-analytics.com/collect",
            "https://googletagmanager.com/gtm.js",
            "https://ads.doubleclick.net/x",
            "https://sub.moatads.com/y",
        ).forEach { url -> assertTrue(url, RequestBlockPolicy.isBlocked(url)) }
    }

    @Test
    fun xHostsAndMediaHostsAreNeverBlocked() {
        listOf(
            "https://x.com/i/lists",
            "https://abs.twimg.com/emoji/v2/svg/1f600.svg",
            "https://video.twimg.com/amplify_video/123/720x720/abc.mp4",
            "https://pbs.twimg.com/media/xyz.jpg",
            "https://t.co/abc",
            "https://fonts.gstatic.com/s/roboto.woff2",
            null,
            "",
        ).forEach { url -> assertFalse(url.toString(), RequestBlockPolicy.isBlocked(url)) }
    }

    @Test
    fun gifImagesAreReplacedButVideoRequestsAreNot() {
        val imageAccept = "image/avif,image/webp,image/apng,image/*,*/*;q=0.8"
        assertTrue(
            RequestBlockPolicy.shouldReplaceGifWithPlaceholder(
                "https://pbs.twimg.com/media/xyz.gif", imageAccept,
            ),
        )
        assertTrue(
            RequestBlockPolicy.shouldReplaceGifWithPlaceholder(
                "https://pbs.twimg.com/media/xyz.GIF?format=gif", imageAccept,
            ),
        )
        // A video request for the same URL must reach the network.
        assertFalse(
            RequestBlockPolicy.shouldReplaceGifWithPlaceholder(
                "https://pbs.twimg.com/media/xyz.gif", "video/mp4, video/*",
            ),
        )
        // No image in Accept, or no Accept at all: leave it alone.
        assertFalse(
            RequestBlockPolicy.shouldReplaceGifWithPlaceholder(
                "https://pbs.twimg.com/media/xyz.gif", "*/*",
            ),
        )
        assertFalse(
            RequestBlockPolicy.shouldReplaceGifWithPlaceholder(
                "https://pbs.twimg.com/media/xyz.gif", null,
            ),
        )
        // Non-GIF images and video files are never replaced.
        assertFalse(
            RequestBlockPolicy.shouldReplaceGifWithPlaceholder(
                "https://pbs.twimg.com/media/xyz.jpg", imageAccept,
            ),
        )
        assertFalse(
            RequestBlockPolicy.shouldReplaceGifWithPlaceholder(
                "https://video.twimg.com/amplify_video/123/abc.mp4", imageAccept,
            ),
        )
    }

    @Test
    fun repeatKeyGatePassesFirstPressAndThrottlesHeldRepeats() {
        val gate = RepeatKeyGate()
        assertTrue(gate.accept(eventTimeMs = 1000, repeatCount = 0))
        assertFalse(gate.accept(eventTimeMs = 1100, repeatCount = 1))
        assertFalse(gate.accept(eventTimeMs = 1399, repeatCount = 2))
        assertTrue(gate.accept(eventTimeMs = 1400, repeatCount = 3))
        assertFalse(gate.accept(eventTimeMs = 1500, repeatCount = 4))
        // A fresh first press always passes.
        assertTrue(gate.accept(eventTimeMs = 2000, repeatCount = 0))
    }

    @Test
    fun playPauseKeyTranslatesGloballyAndNothingElseDoes() {
        assertEquals(
            GlobalRemoteAction.TOGGLE_PLAYBACK,
            RemoteKeyTranslator.globalActionFor(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
        )
        assertEquals(
            null,
            RemoteKeyTranslator.globalActionFor(android.view.KeyEvent.KEYCODE_DPAD_UP),
        )
        assertEquals(
            null,
            RemoteKeyTranslator.globalActionFor(android.view.KeyEvent.KEYCODE_DPAD_CENTER),
        )
    }
}
