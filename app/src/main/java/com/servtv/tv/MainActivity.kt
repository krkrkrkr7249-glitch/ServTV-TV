package com.servtv.tv

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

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
    private lateinit var hudLiveState: TextView
    private lateinit var hudHints: TextView
    private lateinit var playerSpinner: ProgressBar

    // Cinematic Timeline & Jump Badge Views
    private lateinit var jumpBadgeOverlay: TextView
    private lateinit var seekBarWrapper: LinearLayout
    private lateinit var bufferFillView: View
    private lateinit var bufferEmptyView: View
    private lateinit var progressFillView: View
    private lateinit var progressEmptyView: View
    private lateinit var progressThumbDot: View
    private lateinit var timeCurrentText: TextView
    private lateinit var timeCenterText: TextView
    private lateinit var timeRemainingText: TextView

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

    // Accelerated Scrubbing & Keyframe Preview State
    private var isScrubbing = false
    private var scrubStartMs = 0L
    private var scrubTargetMs = 0L
    private var scrubStreakCount = 0
    private var lastScrubKeyTimeMs = 0L
    private var lastScrubDirection = 0
    private var lastPreviewSeekTimeMs = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(4)

    private val hideHudRunnable = Runnable {
        if (!isScrubbing) {
            hudOverlay.visibility = View.GONE
        }
    }

    private val hideJumpBadgeRunnable = Runnable {
        if (!isScrubbing) {
            jumpBadgeOverlay.visibility = View.GONE
        }
    }

    private val commitScrubRunnable = Runnable {
        commitScrubNow()
    }

    private val hudTicker = object : Runnable {
        override fun run() {
            if (isPlayerVisible && hudOverlay.visibility == View.VISIBLE) {
                updateTimeDisplay()
                mainHandler.postDelayed(this, 500)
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
            layoutParams = FrameLayout.LayoutParams(dp(50), dp(50), Gravity.CENTER)
        }

        // Center Floating Jump Pill (e.g. ⏩ +2:30 دقيقة)
        val jumpBg = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(Color.parseColor("#E6080F0D"))
            setStroke(dp(2), Color.parseColor("#F3D98B"))
        }
        jumpBadgeOverlay = TextView(this).apply {
            background = jumpBg
            setTextColor(Color.parseColor("#F3D98B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(26), dp(12), dp(26), dp(12))
            gravity = Gravity.CENTER
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            ).apply {
                bottomMargin = dp(165)
            }
        }

        val hudBg = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(
                Color.parseColor("#F5050908"),
                Color.parseColor("#D9050908"),
                Color.parseColor("#66050908"),
                Color.TRANSPARENT
            )
        )

        hudOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = hudBg
            setPadding(dp(38), dp(42), dp(38), dp(22))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        hudTitle = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END
        }

        hudStatus = TextView(this).apply {
            setTextColor(Color.parseColor("#10B981"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END
            setPadding(0, dp(3), 0, dp(6))
        }

        hudLiveState = TextView(this).apply {
            setTextColor(Color.parseColor("#6EE7B7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END
            setPadding(0, dp(2), 0, dp(8))
            visibility = View.GONE
        }

        // Cinematic Timeline Seek Bar (VOD / Series)
        seekBarWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(10)
            }
        }

        val trackFrame = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(20)
            )
        }

        val bgTrack = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(Color.parseColor("#38FFFFFF"))
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(6),
                Gravity.CENTER_VERTICAL
            )
        }

        val bufferRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            weightSum = 1000f
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(6),
                Gravity.CENTER_VERTICAL
            )
        }

        bufferFillView = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(Color.parseColor("#55FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f)
        }

        bufferEmptyView = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1000f)
        }
        bufferRow.addView(bufferFillView)
        bufferRow.addView(bufferEmptyView)

        val progressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            weightSum = 1000f
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(20),
                Gravity.CENTER_VERTICAL
            )
        }

        progressFillView = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(Color.parseColor("#10B981"))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(6), 0f)
        }

        progressThumbDot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#F3D98B"))
                setStroke(dp(2), Color.WHITE)
            }
            layoutParams = LinearLayout.LayoutParams(dp(15), dp(15))
        }

        progressEmptyView = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(6), 1000f)
        }

        progressRow.addView(progressFillView)
        progressRow.addView(progressThumbDot)
        progressRow.addView(progressEmptyView)

        trackFrame.addView(bgTrack)
        trackFrame.addView(bufferRow)
        trackFrame.addView(progressRow)

        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
            }
        }

        timeCurrentText = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        timeCenterText = TextView(this).apply {
            setTextColor(Color.parseColor("#F3D98B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        timeRemainingText = TextView(this).apply {
            setTextColor(Color.parseColor("#B5C4BE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        timeRow.addView(timeCurrentText)
        timeRow.addView(timeCenterText)
        timeRow.addView(timeRemainingText)

        seekBarWrapper.addView(trackFrame)
        seekBarWrapper.addView(timeRow)

        hudHints = TextView(this).apply {
            setTextColor(Color.parseColor("#D4AF5A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.END
        }

        hudOverlay.addView(hudTitle)
        hudOverlay.addView(hudStatus)
        hudOverlay.addView(hudLiveState)
        hudOverlay.addView(seekBarWrapper)
        hudOverlay.addView(hudHints)

        playerContainer.addView(playerView)
        playerContainer.addView(playerSpinner)
        playerContainer.addView(jumpBadgeOverlay)
        playerContainer.addView(hudOverlay)
    }

    private fun ensurePlayer(): ExoPlayer {
        exoPlayer?.let { return it }
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(25000)
            .setUserAgent("ServTV-TV/3.0")

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .build()

        // Fast keyframe snapping for quick scene jumps on single connection
        player.setSeekParameters(SeekParameters.PREVIOUS_SYNC)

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

            resetScrubState()
            currentType = type
            currentStreamId = streamId
            triedFallback = false
            isPlayerVisible = true
            isInputFocused = false

            val player = ensurePlayer()
            player.setSeekParameters(SeekParameters.PREVIOUS_SYNC)
            playerContainer.visibility = View.VISIBLE
            playerSpinner.visibility = View.VISIBLE
            jumpBadgeOverlay.visibility = View.GONE

            val isLive = type == "live"
            seekBarWrapper.visibility = if (isLive) View.GONE else View.VISIBLE
            hudLiveState.visibility = if (isLive) View.VISIBLE else View.GONE

            hudTitle.text = title
            hudHints.text = if (isLive) {
                "▲▼ تغيير القناة   •   OK إيقاف/تشغيل   •   رجوع للقائمة"
            } else {
                "◀▶ تقديم/ترجيع متسارع   •   ▲ أبعاد الشاشة   •   ▼ الترجمة   •   OK إيقاف/تشغيل"
            }

            player.setMediaItem(MediaItem.fromUri(primaryUrl))
            player.prepare()
            if (!isLive && resumeMs > 5000L) {
                player.seekTo(resumeMs)
            }
            player.playWhenReady = true
            showHud(if (isLive) "بث مباشر • SERV X BARQ" else "جاري التشغيل...")
        }
    }

    private fun resetScrubState() {
        mainHandler.removeCallbacks(commitScrubRunnable)
        mainHandler.removeCallbacks(hideJumpBadgeRunnable)
        isScrubbing = false
        scrubStartMs = 0L
        scrubTargetMs = 0L
        scrubStreakCount = 0
        lastScrubKeyTimeMs = 0L
        lastScrubDirection = 0
        lastPreviewSeekTimeMs = 0L
    }

    private fun handleAcceleratedSeek(direction: Int) {
        val player = exoPlayer ?: return
        if (currentType == "live") {
            showHud("بث مباشر")
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (!isScrubbing) {
            isScrubbing = true
            scrubStartMs = player.currentPosition.coerceAtLeast(0L)
            scrubTargetMs = scrubStartMs
            scrubStreakCount = 1
            lastScrubDirection = direction
        } else if (now - lastScrubKeyTimeMs < 950L && lastScrubDirection == direction) {
            scrubStreakCount++
        } else {
            scrubStreakCount = 1
            lastScrubDirection = direction
        }
        lastScrubKeyTimeMs = now

        val stepMs: Long
        val speedTag: String
        when {
            scrubStreakCount <= 3 -> { stepMs = 15_000L; speedTag = "15ث" }
            scrubStreakCount <= 6 -> { stepMs = 30_000L; speedTag = "30ث" }
            scrubStreakCount <= 10 -> { stepMs = 60_000L; speedTag = "1د" }
            scrubStreakCount <= 15 -> { stepMs = 120_000L; speedTag = "2د" }
            else -> { stepMs = 300_000L; speedTag = "5د" }
        }

        val dur = player.duration
        val maxPos = if (dur > 0L) dur else Long.MAX_VALUE
        scrubTargetMs = (scrubTargetMs + direction * stepMs).coerceIn(0L, maxPos)

        val deltaMs = scrubTargetMs - scrubStartMs
        val arrow = if (direction > 0) "⏩" else "⏪"
        val deltaText = formatDelta(deltaMs)
        val badgeText = if (scrubStreakCount >= 4) {
            "$arrow  $deltaText  •  القفزة $speedTag"
        } else {
            "$arrow  $deltaText"
        }

        jumpBadgeOverlay.text = badgeText
        jumpBadgeOverlay.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hideJumpBadgeRunnable)

        // Update HUD timeline immediately
        showHud("جاري التقديم السريع — فك الزر أو اضغط OK للتثبيت")

        // Fast Keyframe Scene Preview every ~450ms while holding the button
        if (now - lastPreviewSeekTimeMs >= 450L) {
            lastPreviewSeekTimeMs = now
            player.setSeekParameters(SeekParameters.PREVIOUS_SYNC)
            player.seekTo(scrubTargetMs)
        }

        // Commit final position once user releases button for 550ms
        mainHandler.removeCallbacks(commitScrubRunnable)
        mainHandler.postDelayed(commitScrubRunnable, 550L)
    }

    private fun commitScrubNow() {
        mainHandler.removeCallbacks(commitScrubRunnable)
        val player = exoPlayer ?: return
        if (!isScrubbing) return

        val finalTarget = scrubTargetMs
        isScrubbing = false
        scrubStreakCount = 0
        lastScrubDirection = 0

        player.setSeekParameters(SeekParameters.PREVIOUS_SYNC)
        player.seekTo(finalTarget)
        if (!player.isPlaying) {
            player.play()
        }

        showHud("تم الانتقال إلى ${formatTime(finalTarget)}")
        mainHandler.removeCallbacks(hideJumpBadgeRunnable)
        mainHandler.postDelayed(hideJumpBadgeRunnable, 900L)
    }

    private fun closePlayer() {
        val player = exoPlayer
        val pos = if (isScrubbing) scrubTargetMs else (player?.currentPosition ?: 0L)
        val dur = player?.duration ?: 0L
        val sid = currentStreamId

        resetScrubState()
        player?.stop()
        player?.clearMediaItems()
        mainHandler.removeCallbacks(hideHudRunnable)
        mainHandler.removeCallbacks(hudTicker)
        playerContainer.visibility = View.GONE
        hudOverlay.visibility = View.GONE
        jumpBadgeOverlay.visibility = View.GONE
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
        if (!isScrubbing) {
            mainHandler.postDelayed(hideHudRunnable, 4500)
        }
        mainHandler.postDelayed(hudTicker, 500)
    }

    private fun updateTimeDisplay() {
        val p = exoPlayer ?: return
        if (currentType == "live") {
            hudLiveState.text = if (p.isPlaying) "● LIVE  •  مباشر الآن" else "❚❚ متوقف مؤقتاً"
            return
        }

        val dur = p.duration
        val displayPos = if (isScrubbing) scrubTargetMs else p.currentPosition.coerceAtLeast(0L)
        val bufPos = p.bufferedPosition.coerceAtLeast(0L)

        timeCurrentText.text = formatTime(displayPos)

        if (dur > 0L) {
            val remaining = (dur - displayPos).coerceAtLeast(0L)
            timeRemainingText.text = "-${formatTime(remaining)}  /  ${formatTime(dur)}"

            val progWeight = ((displayPos * 1000L) / dur).coerceIn(0L, 1000L).toFloat()
            val bufWeight = ((bufPos * 1000L) / dur).coerceIn(0L, 1000L).toFloat()

            (progressFillView.layoutParams as LinearLayout.LayoutParams).weight = progWeight
            (progressEmptyView.layoutParams as LinearLayout.LayoutParams).weight = 1000f - progWeight
            progressFillView.requestLayout()

            (bufferFillView.layoutParams as LinearLayout.LayoutParams).weight = bufWeight
            (bufferEmptyView.layoutParams as LinearLayout.LayoutParams).weight = 1000f - bufWeight
            bufferFillView.requestLayout()

            // Highlight bar gold while actively scrubbing, emerald during normal playback
            val barColor = if (isScrubbing) "#F3D98B" else "#10B981"
            (progressFillView.background as? GradientDrawable)?.setColor(Color.parseColor(barColor))
        } else {
            timeRemainingText.text = "--:--"
        }

        timeCenterText.text = when {
            isScrubbing -> formatDelta(scrubTargetMs - scrubStartMs)
            p.isPlaying -> "▶  جاري التشغيل"
            else -> "❚❚  متوقف مؤقتاً"
        }
    }

    private fun formatDelta(deltaMs: Long): String {
        if (deltaMs == 0L) return "0 ثانية"
        val sign = if (deltaMs > 0) "+" else "-"
        val totalSec = abs(deltaMs) / 1000L
        return if (totalSec < 60L) {
            "$sign$totalSec ثانية"
        } else {
            val m = totalSec / 60L
            val s = totalSec % 60L
            String.format(Locale.US, "%s%d:%02d دقيقة", sign, m, s)
        }
    }

    private fun formatTime(ms: Long): String {
        if (ms <= 0L) return "00:00"
        val totalSec = ms / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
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
                        if (isScrubbing) {
                            commitScrubNow()
                        } else {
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
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    if (isDown) handleAcceleratedSeek(1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    if (isDown) handleAcceleratedSeek(-1)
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
        if (isScrubbing) commitScrubNow()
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
                        setRequestProperty("User-Agent", "ServTV-TV/3.0")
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
