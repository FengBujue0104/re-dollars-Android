package mk.ry.redollars.listen

import mk.ry.redollars.BuildConfig

/**
 * Builds the official YouTube IFrame Player page used by both the listening
 * player and the queue duration meter.
 *
 * Identity: YouTube requires an embedding client to identify itself with the
 * HTTP `Referer`. A WebView loading local HTML has none unless `baseUrl` is
 * set, and the format YouTube documents for apps is `https://<app id>`, so this
 * app uses its own applicationId (never youtube.com, and not another site's
 * identity). The same value is used for `origin` and `widget_referrer`.
 *
 * Server-side check (see CHANGELOG 1.6.3): `GET /embed/ID` with no Referer is
 * answered with PLAYABILITY_ERROR_CODE_EMBEDDER_IDENTITY_MISSING_REFERRER and a
 * `youtube.com` Referer with ..._IDENTITY_DENIED; those surface in the player as
 * onError 153 / 152 (and often 150).
 */
object ListenYoutubeEmbed {
    enum class Mode { PLAYBACK, MEASURE }

    /** `https://<applicationId>` — the Referer / origin identity of this app. */
    val appOrigin: String
        get() = originFor(BuildConfig.APPLICATION_ID)

    fun originFor(applicationId: String): String = "https://" + applicationId.trim().lowercase()

    fun baseUrl(origin: String = appOrigin): String = origin.trimEnd('/') + "/"

    fun embedSrc(videoId: String, origin: String = appOrigin): String {
        val o = java.net.URLEncoder.encode(origin, "UTF-8")
        return "https://www.youtube.com/embed/$videoId" +
            "?enablejsapi=1&playsinline=1&rel=0&autoplay=0" +
            "&origin=$o&widget_referrer=$o"
    }

    /**
     * Page whose `<iframe>` is the official embed (loaded by the IFrame API via
     * `new YT.Player(<existing iframe>)`). The meta tag and the `referrerpolicy`
     * attribute keep the browser from suppressing the Referer; the iframe is
     * always a full-size, opaque player (never hidden, 1px, off-screen or
     * transparent). JS bridge object name is `Redollars`.
     *
     * In PLAYBACK mode the page box is a fixed 640×360 CSS px independent of the
     * WebView: the host is a 1 dp sliver (audio only), but the official player
     * must still believe it is full size. MEASURE mode fills the visible 200×200
     * probe instead.
     */
    fun html(
        videoId: String,
        mode: Mode,
        origin: String = appOrigin,
        transparent: Boolean = false,
    ): String {
        val bg = if (transparent) "transparent" else "#000"
        val box = if (mode == Mode.PLAYBACK) "width:640px;height:360px;" else "width:100%;height:100%;"
        val src = embedSrc(videoId, origin)
        val stateHook = if (mode == Mode.PLAYBACK) {
            "onStateChange: function(e) { Redollars.onState(e.data); },"
        } else {
            ""
        }
        val measureLoop = if (mode == Mode.MEASURE) {
            """
                function report() {
                  try {
                    var d = player && player.getDuration ? player.getDuration() : 0;
                    if (d && d > 0) { Redollars.onDuration(d); return; }
                  } catch (e) {}
                  setTimeout(report, 250);
                }
            """.trimIndent()
        } else {
            "function report() {}"
        }
        return """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="utf-8"/>
              <meta name="referrer" content="strict-origin-when-cross-origin"/>
              <meta name="viewport" content="width=device-width,initial-scale=1,user-scalable=no"/>
              <style>
                html,body{margin:0;padding:0;$box background:$bg;overflow:hidden;}
                #player{border:0;width:100%;height:100%;display:block;}
              </style>
            </head>
            <body>
              <iframe id="player" type="text/html"
                src="$src"
                referrerpolicy="strict-origin-when-cross-origin"
                allow="autoplay; encrypted-media; picture-in-picture"
                allowfullscreen></iframe>
              <script>
                var player;
                $measureLoop
                function onYouTubeIframeAPIReady() {
                  player = new YT.Player('player', {
                    events: {
                      onReady: function() { Redollars.onReady(); report(); },
                      $stateHook
                      onError: function(e) { Redollars.onError(e.data); }
                    }
                  });
                }
                try {
                  if (typeof Redollars.onRender === 'function') {
                    var ms = window.MediaSource;
                    var sup = function(t) { return ms && ms.isTypeSupported && ms.isTypeSupported(t) ? 'Y' : 'N'; };
                    Redollars.onRender('H264:' + sup('video/mp4; codecs="avc1.640028"') +
                      ' VP9:' + sup('video/webm; codecs="vp9"') +
                      ' AV1:' + sup('video/mp4; codecs="av01.0.05M.08"') +
                      ' 页面' + innerWidth + 'x' + innerHeight + ' dpr' + devicePixelRatio);
                  }
                } catch (e) {}
                try {
                  if (typeof Redollars.onVis === 'function') {
                    Redollars.onVis(document.visibilityState);
                    document.addEventListener('visibilitychange', function() { Redollars.onVis(document.visibilityState); });
                  }
                } catch (e) {}
                try { Redollars.onDiag(location.origin + ' | ' + location.href.substring(0, 60)); } catch (e) {}
                var tag = document.createElement('script');
                tag.src = 'https://www.youtube.com/iframe_api';
                document.head.appendChild(tag);
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}
