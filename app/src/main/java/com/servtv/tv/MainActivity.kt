package com.servtv.tv

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {

    private val remoteUiUrl = "https://krkrkrkr7249-glitch.github.io/ServTV-TV/"
    private val localFallbackUrl = "file:///android_asset/tv.html"

    private val hostUrl: String by lazy {
        String(Base64.decode("aHR0cDovL3NlcnZ0di54eXo=", Base64.DEFAULT), Charsets.UTF_8)
    }

    private lateinit var webView: WebView
    private lateinit var playerContainer: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var hudOverlay: LinearLayout
    private lateinit var hudTitle: TextView
    private lateinit var hudStatus: TextView
    private lateinit var hudTime: TextView
    private lateinit var hudHints: TextView
    private lateinit var playerSpinner: ProgressBar

    private var exoPlayer: ExoPlayer? = null
    private var isPlayerVisible = false
    private var isInputFocused = false
    private var usedFallback = false

    private var currentStreamId = ""
    private var currentType = ""
    private var currentFallbackUrl = ""
    private var triedFallback = false
    private var currentResizeIndex = 0
    private var subsDisabled = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(4)

    private val hideHudRunnable = Runnable {
        hudOverlay.visibility = View.GONE
    }

    private val hudTicker = object : Runnable {
        override fun run() {
            if (isPlayerVisible && hudOverlay.visibility == View.VISIBLE) {
                updateTimeDisplay()
                mainHandler.postDelayed(this, 1000)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#050908"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.parseColor("#050908"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.allowFileAccess = true
            settings.loadsImagesAutomatically = true
            settings.blockNetworkImage = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            settings.mediaPlaybackRequiresUserGesture = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.textZoom = 100
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                @Suppress("DEPRECATION")
                override fun onReceivedError(view: WebView?, errorCode: Int, description: String?, failingUrl: String?) {
                    if (!usedFallback && failingUrl == remoteUiUrl) {
                        usedFallback = true
                        view?.loadUrl(localFallbackUrl)
                    }
                }

                @RequiresApi(Build.VERSION_CODES.M)
                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (!usedFallback && request?.isForMainFrame == true) {
                        usedFallback = true
                        view?.loadUrl(localFallbackUrl)
                    }
                }

                @RequiresApi(Build.VERSION_CODES.M)
                override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                    if (!usedFallback && request?.isForMainFrame == true && (errorResponse?.statusCode ?: 200) >= 400) {
                        usedFallback = true
                        view?.loadUrl(localFallbackUrl)
                    }
                }
            }
            addJavascriptInterface(TvBridge(), "ServBridge")
        }

        setupPlayerOverlay()
        root.addView(webView)
        root.addView(playerContainer)
        setContentView(root)

        webView.loadUrl(remoteUiUrl)
    }

    private fun setupPlayerOverlay() {
        playerContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        playerView = PlayerView(this).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        playerSpinner = ProgressBar(this).apply {
            isIndeterminate = true
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER)
        }

        val hudBg = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(Color.parseColor("#F0050908"), Color.parseColor("#B8050908"), Color.TRANSPARENT)
        )

        hudOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = hudBg
            setPadding(dp(36), dp(30), dp(36), dp(22))
            gravity = Gravity.END
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        hudTitle = TextView(this).apply {
            setTextColor(Color.parseColor("#F3D98B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            gravity = Gravity.END
        }

        hudStatus = TextView(this).apply {
            setTextColor(Color.parseColor("#10B981"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.END
            setPadding(0, dp(3), 0, dp(3))
        }

        hudTime = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.END
            setPadding(0, dp(2), 0, dp(6))
        }

        hudHints = TextView(this).apply {
            setTextColor(Color.parseColor("#D4AF5A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.END
        }

        hudOverlay.addView(hudTitle)
        hudOverlay.addView(hudStatus)
        hudOverlay.addView(hudTime)
        hudOverlay.addView(hudHints)

        playerContainer.addView(playerView)
        playerContainer.addView(playerSpinner)
        playerContainer.addView(hudOverlay)
    }

    private fun ensurePlayer(): ExoPlayer {
        exoPlayer?.let { return it }
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(25000)
            .setUserAgent("ServTV-TV/2.0")

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                playerSpinner.visibility =
                    if (playbackState == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                if (playbackState == Player.STATE_READY) {
                    updateTimeDisplay()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (currentType == "live" && !triedFallback && currentFallbackUrl.isNotEmpty()) {
                    triedFallback = true
                    player.setMediaItem(MediaItem.fromUri(currentFallbackUrl))
                    player.prepare()
                    player.playWhenReady = true
                    showHud("جاري إعادة الاتصال بالبث...")
                } else {
                    playerSpinner.visibility = View.GONE
                    showHud("تعذّر تشغيل البث — اضغط رجوع أو غيّر القناة")
                }
            }
        })

        playerView.player = player
        exoPlayer = player
        return player
    }

    private fun openPlayer(
        type: String,
        streamId: String,
        ext: String,
        title: String,
        username: String,
        password: String,
        resumeMs: Long
    ) {
        mainHandler.post {
            val u = URLEncoder.encode(username, "UTF-8")
            val p = URLEncoder.encode(password, "UTF-8")
            val cleanExt = if (ext.isBlank()) "mp4" else ext.trim().removePrefix(".")

            val primaryUrl: String
            currentFallbackUrl = ""
            when (type) {
                "live" -> {
                    primaryUrl = "$hostUrl/live/$u/$p/$streamId.m3u8"
                    currentFallbackUrl = "$hostUrl/live/$u/$p/$streamId.ts"
                }
                "series" -> {
                    primaryUrl = "$hostUrl/series/$u/$p/$streamId.$cleanExt"
                }
                else -> {
                    primaryUrl = "$hostUrl/movie/$u/$p/$streamId.$cleanExt"
                }
            }

            currentType = type
            currentStreamId = streamId
            triedFallback = false
            isPlayerVisible = true
            isInputFocused = false

            val player = ensurePlayer()
            playerContainer.visibility = View.VISIBLE
            playerSpinner.visibility = View.VISIBLE

            hudTitle.text = title
            hudHints.text = if (type == "live") {
                "▲▼ تغيير القناة   •   OK إيقاف/تشغيل   •   رجوع للقائمة"
            } else {
                "◀▶ تقديم/ترجيع 15ث   •   ▲ أبعاد الشاشة   •   ▼ الترجمة   •   OK إيقاف/تشغيل"
            }

            player.setMediaItem(MediaItem.fromUri(primaryUrl))
            player.prepare()
            if (type != "live" && resumeMs > 5000L) {
                player.seekTo(resumeMs)
            }
            player.playWhenReady = true
            showHud(if (type == "live") "بث مباشر • SERV X BARQ" else "جاري التشغيل...")
        }
    }

    private fun closePlayer() {
        val player = exoPlayer
        val pos = player?.currentPosition ?: 0L
        val dur = player?.duration ?: 0L
        val sid = currentStreamId

        player?.stop()
        player?.clearMediaItems()
        mainHandler.removeCallbacks(hideHudRunnable)
        mainHandler.removeCallbacks(hudTicker)
        playerContainer.visibility = View.GONE
        hudOverlay.visibility = View.GONE
        playerSpinner.visibility = View.GONE
        isPlayerVisible = false

        webView.evaluateJavascript(
            "window.__onPlayerClosed && window.__onPlayerClosed(${JSONObject.quote(sid)}, $pos, $dur)",
            null
        )
    }

    private fun showHud(statusText: String? = null) {
        if (statusText != null) hudStatus.text = statusText
        updateTimeDisplay()
        hudOverlay.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hideHudRunnable)
        mainHandler.removeCallbacks(hudTicker)
        mainHandler.postDelayed(hideHudRunnable, 4500)
        mainHandler.postDelayed(hudTicker, 1000)
    }

    private fun updateTimeDisplay() {
        val p = exoPlayer ?: return
        if (currentType == "live") {
            hudTime.text = if (p.isPlaying) "● LIVE" else "❚❚ متوقف مؤقتاً"
        } else {
            val pos = formatTime(p.currentPosition)
            val dur = if (p.duration > 0) formatTime(p.duration) else "--:--"
            val icon = if (p.isPlaying) "▶" else "❚❚"
            hudTime.text = "$icon  $pos / $dur"
        }
    }

    private fun formatTime(ms: Long): String {
        if (ms <= 0L) return "00:00"
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format("%02d:%02d:%02d", h, m, s)
        else String.format("%02d:%02d", m, s)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val isDown = event.action == KeyEvent.ACTION_DOWN

        if (isPlayerVisible) {
            when (code) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    if (isDown) closePlayer()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
                    if (isDown) {
                        exoPlayer?.let { p ->
                            if (p.isPlaying) {
                                p.pause()
                                showHud("تم الإيقاف المؤقت")
                            } else {
                                p.play()
                                showHud("جاري التشغيل")
                            }
                        }
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    if (isDown) {
                        if (currentType == "live") showHud("بث مباشر")
                        else exoPlayer?.let { p ->
                            val target = (p.currentPosition + 15000L).coerceAtMost(p.duration.coerceAtLeast(0L))
                            p.seekTo(target)
                            showHud("+15 ثانية")
                        }
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    if (isDown) {
                        if (currentType == "live") showHud("بث مباشر")
                        else exoPlayer?.let { p ->
                            val target = (p.currentPosition - 15000L).coerceAtLeast(0L)
                            p.seekTo(target)
                            showHud("-15 ثانية")
                        }
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                    if (isDown) {
                        if (currentType == "live") {
                            webView.evaluateJavascript("window.__switchChannel && window.__switchChannel(-1)", null)
                        } else {
                            val modes = intArrayOf(
                                AspectRatioFrameLayout.RESIZE_MODE_FIT,
                                AspectRatioFrameLayout.RESIZE_MODE_FILL,
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            )
                            val names = arrayOf("الأبعاد: ملائم", "الأبعاد: ملء الشاشة", "الأبعاد: تكبير")
                            currentResizeIndex = (currentResizeIndex + 1) % modes.size
                            playerView.resizeMode = modes[currentResizeIndex]
                            showHud(names[currentResizeIndex])
                        }
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    if (isDown) {
                        if (currentType == "live") {
                            webView.evaluateJavascript("window.__switchChannel && window.__switchChannel(1)", null)
                        } else {
                            exoPlayer?.let { p ->
                                subsDisabled = !subsDisabled
                                p.trackSelectionParameters = p.trackSelectionParameters
                                    .buildUpon()
                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, subsDisabled)
                                    .build()
                                showHud(if (subsDisabled) "الترجمة: متوقفة" else "الترجمة: مفعّلة")
                            }
                        }
                    }
                    return true
                }
                KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_MENU -> {
                    if (isDown) showHud()
                    return true
                }
            }
            return super.dispatchKeyEvent(event)
        }

        if (!isInputFocused) {
            val mapped = when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> "UP"
                KeyEvent.KEYCODE_DPAD_DOWN -> "DOWN"
                KeyEvent.KEYCODE_DPAD_LEFT -> "LEFT"
                KeyEvent.KEYCODE_DPAD_RIGHT -> "RIGHT"
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> "OK"
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> "BACK"
                else -> null
            }
            if (mapped != null) {
                if (isDown) {
                    webView.evaluateJavascript("window.__tvKey && window.__tvKey('$mapped')", null)
                }
                return true
            }
        }

        return super.dispatchKeyEvent(event)
    }

    override fun onPause() {
        super.onPause()
        if (isPlayerVisible) exoPlayer?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        exoPlayer?.release()
        exoPlayer = null
        executor.shutdownNow()
    }

    inner class TvBridge {

        @JavascriptInterface
        fun apiRequest(callbackId: String, username: String, password: String, extraParams: String) {
            executor.execute {
                var conn: HttpURLConnection? = null
                try {
                    val u = URLEncoder.encode(username, "UTF-8")
                    val p = URLEncoder.encode(password, "UTF-8")
                    val extra = if (extraParams.isNotBlank()) "&$extraParams" else ""
                    val url = URL("$hostUrl/player_api.php?username=$u&password=$p$extra")
                    conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 15000
                        readTimeout = 30000
                        setRequestProperty("User-Agent", "ServTV-TV/2.0")
                        instanceFollowRedirects = true
                    }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val body = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                    val ok = code in 200..299
                    val b64 = Base64.encodeToString(body.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    mainHandler.post {
                        webView.evaluateJavascript("window.__servApiDone('$callbackId', $ok, '$b64')", null)
                    }
                } catch (e: Exception) {
                    val err = Base64.encodeToString((e.message ?: "Network error").toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    mainHandler.post {
                        webView.evaluateJavascript("window.__servApiDone('$callbackId', false, '$err')", null)
                    }
                } finally {
                    conn?.disconnect()
                }
            }
        }

        @JavascriptInterface
        fun playStream(
            type: String,
            streamId: String,
            ext: String,
            title: String,
            username: String,
            password: String,
            resumeMs: Long
        ) {
            openPlayer(type, streamId, ext, title, username, password, resumeMs)
        }

        @JavascriptInterface
        fun setInputMode(active: Boolean) {
            isInputFocused = active
        }

        @JavascriptInterface
        fun savePref(key: String, value: String) {
            getSharedPreferences("servtv_tv_prefs", MODE_PRIVATE)
                .edit()
                .putString(key, value)
                .apply()
        }

        @JavascriptInterface
        fun loadPref(key: String): String {
            return getSharedPreferences("servtv_tv_prefs", MODE_PRIVATE)
                .getString(key, "") ?: ""
        }

        @JavascriptInterface
        fun exitApp() {
            mainHandler.post { finish() }
        }
    }
}
