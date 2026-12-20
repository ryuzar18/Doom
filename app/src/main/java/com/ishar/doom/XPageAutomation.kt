package com.ishar.doom

/**
 * Page automation for X (x.com) inside the WebView.
 *
 * Two jobs:
 * 1. Keep exactly one video audible: the on-screen one. X's timelines can
 *    hold several videos at once; without this they buffer and talk over
 *    each other on the TV.
 * 2. Make the remote work inside X's immersive video viewer: the viewer is
 *    a vertical scroll-snap strip, and real remote keys reach the page as
 *    trusted keydown events, so a capture-phase listener can turn
 *    ArrowDown/ArrowUp into a one-video scroll and OK into play/pause.
 *    (Synthetic events dispatched from JS would be untrusted and ignored —
 *    that is why navigation rides on the real key events instead.)
 *
 * Everything is detected structurally (scroll containers, computed styles,
 * URL path), never by X's obfuscated class names, which change constantly.
 *
 * The tunable numbers (viewer path, search depth, thresholds, volume cap)
 * live in the versioned remote config ([SelectorConfig]): [installScript]
 * builds this script from a config, and [INSTALL] is the script built from
 * the bundled default. The structure stays in code; only the values move.
 */
internal object XPageAutomation {

    /** The install script built from the bundled default config. */
    val INSTALL: String = installScript(SelectorConfig.DEFAULT)

    /** The install script built from [config] (remote, cached, or bundled). */
    fun installScript(config: SelectorConfig): String = """
        (() => {
          if (window.__doomXInstalled) return 'already';
          window.__doomXInstalled = true;

          // GPU saving on the TV: X layers backdrop blurs over the
          // timeline and the viewer; the blur is pure decoration and
          // costs a full-screen filter pass per frame, so it is switched
          // off once at install. (CSS animations are left alone: killing
          // them all would break X's own loading and activity
          // indicators; the heavy scrolling work is the smooth step
          // below, switched to instant instead.)
          const doomStyle = document.createElement('style');
          doomStyle.textContent = '*{backdrop-filter:none !important;' +
            '-webkit-backdrop-filter:none !important}';
          (document.head || document.documentElement).appendChild(doomStyle);

          const visibleVideos = new Set();
          let visibilityObserver = null;

          function observeVideos() {
            if (!('IntersectionObserver' in window)) return;
            if (!visibilityObserver) {
              visibilityObserver = new IntersectionObserver((entries) => {
                entries.forEach((entry) => {
                  if (entry.isIntersecting) visibleVideos.add(entry.target);
                  else visibleVideos.delete(entry.target);
                });
              }, { threshold: ${config.visibilityThreshold} });
            }
            document.querySelectorAll('video').forEach((video) => {
              if (!video.__doomObserved) {
                video.__doomObserved = true;
                visibilityObserver.observe(video);
              }
            });
          }

          function currentVideo() {
            const videos = Array.from(document.querySelectorAll('video'));
            if (!videos.length) return null;
            const playing = videos.filter((v) => !v.paused && !v.ended);
            for (const video of playing) {
              if (visibleVideos.has(video)) return video;
            }
            if (playing.length) return playing[0];
            const viewportArea = window.innerWidth * window.innerHeight;
            let best = null;
            let bestArea = 0;
            for (const video of videos) {
              const rect = video.getBoundingClientRect();
              if (!rect.width || !rect.height) continue;
              const visibleWidth = Math.max(0,
                Math.min(rect.right, window.innerWidth) - Math.max(rect.left, 0));
              const visibleHeight = Math.max(0,
                Math.min(rect.bottom, window.innerHeight) - Math.max(rect.top, 0));
              const area = visibleWidth * visibleHeight;
              if (area > bestArea) { bestArea = area; best = video; }
            }
            if (best && bestArea > viewportArea * ${config.minVisibleFraction}) return best;
            return videos[0];
          }

          function enforceSingleAudible() {
            const current = currentVideo();
            document.querySelectorAll('video').forEach((video) => {
              try {
                if (video === current) {
                  if (video.muted) video.muted = false;
                  // Ishar: full volume is too loud on his TV, so the
                  // playing video is capped at half volume. A lower
                  // volume he set himself in the player is respected.
                  if (video.volume === 0) video.volume = ${config.volumeCap};
                  else if (video.volume > ${config.volumeCap}) video.volume = ${config.volumeCap};
                } else {
                  if (!video.paused) video.pause();
                  if (!video.muted) video.muted = true;
                }
              } catch (e) {}
            });
          }

          function findSnapContainer(video) {
            let node = video;
            let scrollable = null;
            for (let depth = 0; depth < ${config.snapSearchDepth} && node; depth += 1) {
              node = node.parentElement;
              if (!node) break;
              const style = window.getComputedStyle(node);
              const overflowY = style.overflowY;
              const canScroll = node.scrollHeight > node.clientHeight + ${config.scrollSlackPx} &&
                (overflowY === 'auto' || overflowY === 'scroll' || overflowY === 'overlay');
              if (canScroll) {
                if (!scrollable) scrollable = node;
                const snap = style.scrollSnapType || '';
                if (snap.indexOf('y') >= 0 || snap.indexOf('both') >= 0) return node;
              }
            }
            return scrollable;
          }

          function isInViewer() {
            if (window.location.pathname.indexOf('${config.viewerPath}') >= 0) return true;
            const video = currentVideo();
            if (!video) return false;
            const rect = video.getBoundingClientRect();
            const fillsScreen = rect.width >= window.innerWidth * ${config.viewerFillFraction} &&
              rect.height >= window.innerHeight * ${config.viewerFillFraction};
            return fillsScreen && !!findSnapContainer(video);
          }

          function stepVideo(direction) {
            const video = currentVideo();
            if (!video) return false;
            const container = findSnapContainer(video);
            if (!container) return false;
            container.scrollBy({
              top: direction * container.clientHeight,
              behavior: 'auto',
            });
            window.setTimeout(enforceSingleAudible, 350);
            return true;
          }

          function toggleCurrentPlayback() {
            const video = currentVideo();
            if (!video) return;
            try {
              if (video.paused || video.ended) {
                const request = video.play();
                if (request && typeof request.catch === 'function') request.catch(() => {});
              } else {
                video.pause();
              }
            } catch (e) {}
          }

          window.__doomX = {
            isInViewer: isInViewer,
            next: () => stepVideo(1),
            prev: () => stepVideo(-1),
            toggle: toggleCurrentPlayback,
            // Native handoff (1.0.12): report the active video's source
            // and position so ExoPlayer can take over, and let the app
            // pause / resume-seek the page video around the handoff.
            // A blob: src means the page plays via MSE — ExoPlayer
            // cannot use it, so the caller falls back to sniffed URLs.
            activeVideo: () => {
              const video = currentVideo();
              if (!video) return '';
              const src = video.currentSrc || video.src || '';
              return src + '|' + (video.currentTime || 0);
            },
            pauseActive: () => {
              const video = currentVideo();
              if (!video) return 'none';
              try { video.pause(); } catch (e) {}
              return 'paused';
            },
            seekActive: (seconds) => {
              const video = currentVideo();
              if (!video) return 'none';
              try {
                video.currentTime = seconds;
                const request = video.play();
                if (request && typeof request.catch === 'function') request.catch(() => {});
              } catch (e) {}
              return 'playing';
            },
          };

          // Player controls auto-hide (his 1.0.6 ask: "auto hide the
          // control in the video player, we don't need it"). While the
          // immersive viewer is open, any key press or tap counts as
          // interaction and brings the controls back; after a few idle
          // seconds the viewer's own buttons and seek slider are
          // hidden. Detection is structural, never class names: the
          // overlay root is the snap container's ancestor that covers
          // the viewport, and only interactive elements that do not
          // contain the playing video are touched. Everything hidden is
          // restored exactly on the next interaction or when the viewer
          // closes. Playback itself is never touched.
          let lastInteractionAt = 0;
          let hiddenControls = [];

          function viewerRoot() {
            const video = currentVideo();
            if (!video) return null;
            const container = findSnapContainer(video);
            if (!container) return null;
            let node = container;
            let root = container;
            while (node && node !== document.body) {
              const rect = node.getBoundingClientRect();
              if (rect.width >= window.innerWidth * 0.95 &&
                rect.height >= window.innerHeight * 0.95) {
                root = node;
              }
              node = node.parentElement;
            }
            return root;
          }

          function restoreControls() {
            hiddenControls.forEach((el) => { el.style.removeProperty('display'); });
            hiddenControls = [];
          }

          function hideControls() {
            const root = viewerRoot();
            if (!root) return;
            const video = currentVideo();
            const targets = new Set();
            root.querySelectorAll('button, [role="slider"], [role="button"]').forEach((el) => {
              if (video && el.contains(video)) return;
              let node = el;
              // Lift a bare slider to the bar that holds it, unless
              // that bar also holds the video.
              if (el.getAttribute && el.getAttribute('role') === 'slider' &&
                el.parentElement && !(video && el.parentElement.contains(video))) {
                node = el.parentElement;
              }
              targets.add(node);
            });
            targets.forEach((el) => {
              if (el.style.display !== 'none') {
                el.style.setProperty('display', 'none', 'important');
                hiddenControls.push(el);
              }
            });
          }

          function noteInteraction() {
            lastInteractionAt = Date.now();
            if (hiddenControls.length) restoreControls();
          }

          document.addEventListener('keydown', noteInteraction, true);
          document.addEventListener('pointerdown', noteInteraction, true);

          // Non-critical work starts late: the first paint and the viewer
          // key handler matter at once, so the controls auto-hide loop
          // only starts once the page has settled (2 s).
          window.setTimeout(() => {
            window.setInterval(() => {
              if (!isInViewer()) {
                if (hiddenControls.length) restoreControls();
                return;
              }
              if (!lastInteractionAt) { lastInteractionAt = Date.now(); return; }
              if (Date.now() - lastInteractionAt > ${config.controlsIdleMs} && !hiddenControls.length) {
                hideControls();
              }
            }, 1000);
          }, 2000);

          document.addEventListener('keydown', (event) => {
            if (!isInViewer()) return;
            if (event.key === 'ArrowDown') {
              if (stepVideo(1)) { event.preventDefault(); event.stopPropagation(); }
            } else if (event.key === 'ArrowUp') {
              if (stepVideo(-1)) { event.preventDefault(); event.stopPropagation(); }
            } else if (event.key === 'Enter' || event.key === 'MediaPlayPause') {
              const target = event.target;
              const tag = target && target.tagName ? target.tagName.toLowerCase() : '';
              const interactive = tag === 'button' || tag === 'a' || tag === 'input' ||
                tag === 'textarea' || tag === 'select' ||
                (target && target.getAttribute && target.getAttribute('role') === 'button');
              if (!interactive) {
                toggleCurrentPlayback();
                event.preventDefault();
                event.stopPropagation();
              }
            }
          }, true);

          document.addEventListener('play', (event) => {
            if (event.target && event.target.tagName === 'VIDEO') enforceSingleAudible();
          }, true);
          document.addEventListener('playing', (event) => {
            if (event.target && event.target.tagName === 'VIDEO') enforceSingleAudible();
          }, true);

          // No MutationObserver: the 1.0.0 build watched the whole
          // document and, on the TV's CPU, competed with X's own heavy
          // rendering — the shell painted but the feed stayed blank.
          // A slow interval finds new videos at negligible cost instead.
          // It starts late (2 s): the first paint and the viewer key
          // handler matter at once; finding videos can wait until the
          // page has settled. The play listener above still enforces
          // single-audible from the very first play.
          window.setTimeout(() => {
            window.setInterval(observeVideos, 1500);
            observeVideos();
          }, 2000);
          return 'installed';
        })();
    """.trimIndent()

    /** Restart the current video after the app returns to the foreground. */
    val RESUME_ACTIVE_VIDEO: String = """
        (() => {
          const videos = Array.from(document.querySelectorAll('video'));
          const video = videos.find((item) => !item.ended) || videos[0];
          if (!video) return;
          if (video.paused) {
            const request = video.play();
            if (request && typeof request.catch === 'function') request.catch(() => {});
          }
        })();
    """.trimIndent()
}
