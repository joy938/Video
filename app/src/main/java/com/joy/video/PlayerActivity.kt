package com.joy.video

import android.app.Activity
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioAttributes
import android.content.IntentFilter
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.os.BatteryManager
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.OpenableColumns
import android.text.TextUtils
import android.util.Rational
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

class PlayerActivity : Activity(), SurfaceHolder.Callback {

    private companion object {
        const val SCALE_FIT = 0
        const val SCALE_FILL = 1
        const val SCALE_16_9 = 2
        const val SCALE_STRETCH = 3
        const val SCALE_ZOOM = 4
        const val REQ_SRT = 505
    }

    private data class SrtCue(val startMs: Long, val endMs: Long, val text: String)

    private var uris: Array<String> = emptyArray()
    private var titles: Array<String> = emptyArray()
    private var currentIndex = 0
    private var externalUri: Uri? = null

    private var mediaPlayer: MediaPlayer? = null
    private var surfaceReady = false
    private var videoWidth = 16
    private var videoHeight = 9
    private var scaleMode = SCALE_FIT
    private var manualZoom = 1.0f
    private var playbackSpeed = 1.0f
    private var isLocked = false
    private var controlsVisible = true
    private var isSeeking = false
    private var bgAudioMode = false
    private var autoNextEnabled = true
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var boostLevel = 0 // 0=100%, 1=150%, 2=200%
    private var isHolding2x = false
    private var savedSpeedBeforeHold = 1.0f

    private var sleepEndTimeMs = 0L
    private var sleepAfterCurrent = false

    private lateinit var rootFrame: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var topBar: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var bgAudioBtn: TextView
    private lateinit var sleepBtn: TextView
    private lateinit var unlockBtn: TextView
    private lateinit var hudView: TextView
    private lateinit var timeCurrentView: TextView
    private lateinit var timeTotalView: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var playPauseBtn: TextView
    private lateinit var speedBtn: TextView
    private lateinit var scaleBtn: TextView
    private lateinit var subBtn: TextView
    private lateinit var boostBtn: TextView
    private lateinit var autoNextBtn: TextView
    private lateinit var clockBatteryView: TextView
    private lateinit var subtitleView: TextView
    private var srtCues: List<SrtCue> = emptyList()
    private var subTextSp = 16f

    private lateinit var audioManager: AudioManager
    private lateinit var gestureDetector: GestureDetector
    private lateinit var scaleDetector: ScaleGestureDetector
    private val handler = Handler(Looper.getMainLooper())

    private val progressTask = object : Runnable {
        override fun run() {
            updateProgressUi()
            updateSubtitleUi()
            checkSleepTimer()
            handler.postDelayed(this, 400L)
        }
    }
    private val hideControlsTask = Runnable { setControlsVisible(false) }
    private val hideHudTask = Runnable { hudView.visibility = View.GONE }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        autoNextEnabled = VideoStore.isAutoNext(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        BgAudioService.onToggleFromNotif = {
            runOnUiThread { togglePlayPause() }
        }
        BgAudioService.onStopFromNotif = {
            runOnUiThread {
                bgAudioMode = false
                bgAudioBtn.background = ThemeHelper.roundRect(Color.parseColor("#33FFFFFF"), d(12).toFloat())
                mediaPlayer?.let {
                    if (it.isPlaying) {
                        it.pause()
                        playPauseBtn.text = "▶"
                    }
                }
                saveCurrentResume()
            }
        }

        parseIntent(intent)
        buildPlayerUi()
        setupGestures()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        saveCurrentResume()
        parseIntent(intent)
        if (surfaceReady) {
            startPlayback()
        }
    }

    private fun parseIntent(i: Intent) {
        if (Intent.ACTION_VIEW == i.action && i.data != null) {
            externalUri = i.data
            uris = arrayOf(i.data.toString())
            titles = arrayOf(resolveDisplayName(i.data!!))
            currentIndex = 0
        } else {
            externalUri = null
            uris = i.getStringArrayExtra("uris") ?: emptyArray()
            titles = i.getStringArrayExtra("titles") ?: emptyArray()
            currentIndex = i.getIntExtra("index", 0).coerceIn(0, (uris.size - 1).coerceAtLeast(0))
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment ?: "Video"
    }

    private fun d(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildPlayerUi() {
        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        surfaceView = SurfaceView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
            holder.addCallback(this@PlayerActivity)
        }
        rootFrame.addView(surfaceView)

        hudView = TextView(this).apply {
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(d(20), d(12), d(20), d(12))
            background = ThemeHelper.roundRect(Color.parseColor("#B3000000"), d(18).toFloat())
            gravity = Gravity.CENTER
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        rootFrame.addView(hudView)

        subtitleView = TextView(this).apply {
            textSize = subTextSp
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(VideoStore.getSubColor(this@PlayerActivity))
            setPadding(d(12), d(6), d(12), d(6))
            background = ThemeHelper.roundRect(Color.parseColor("#A6000000"), d(10).toFloat())
            gravity = Gravity.CENTER
            visibility = View.GONE
            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            )
            lp.setMargins(d(20), 0, d(20), d(90))
            layoutParams = lp
        }
        rootFrame.addView(subtitleView)

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(12), d(14), d(12), d(14))
            setBackgroundColor(Color.parseColor("#99000000"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }

        fun topIcon(label: String, onClick: (View) -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(d(9), d(6), d(9), d(6))
                background = ThemeHelper.roundRect(Color.parseColor("#33FFFFFF"), d(12).toFloat())
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.setMargins(d(5), 0, 0, 0)
                layoutParams = lp
                setOnClickListener(onClick)
            }
        }

        val backBtn = TextView(this).apply {
            text = "←"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(d(10), d(4), d(12), d(4))
            setOnClickListener { finish() }
        }
        titleView = TextView(this).apply {
            text = titles.getOrNull(currentIndex) ?: "Video"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        subBtn = topIcon("💬") { showSubtitleMenu() }
        bgAudioBtn = topIcon("🎧") { toggleBgAudioMode() }
        sleepBtn = topIcon("🌙") { showSleepDialog() }
        val pipBtn = topIcon("⧉") { enterPipMode() }
        val rotateBtn = topIcon("🔄") { toggleOrientation() }

        clockBatteryView = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            gravity = Gravity.CENTER
            setPadding(d(6), d(4), d(6), d(4))
        }
        topBar.addView(backBtn)
        topBar.addView(titleView)
        topBar.addView(clockBatteryView)
        topBar.addView(subBtn)
        topBar.addView(bgAudioBtn)
        topBar.addView(sleepBtn)
        topBar.addView(pipBtn)
        topBar.addView(rotateBtn)
        rootFrame.addView(topBar)

        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(14), d(10), d(14), d(14))
            setBackgroundColor(Color.parseColor("#A6000000"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        val seekRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        timeCurrentView = TextView(this).apply {
            text = "00:00"
            textSize = 12f
            setTextColor(Color.WHITE)
        }
        seekBar = SeekBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        timeCurrentView.text = VideoRepo.formatDuration(progress.toLong())
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    isSeeking = true
                    handler.removeCallbacks(hideControlsTask)
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    isSeeking = false
                    mediaPlayer?.seekTo(sb?.progress ?: 0)
                    scheduleHideControls()
                }
            })
        }
        timeTotalView = TextView(this).apply {
            text = "00:00"
            textSize = 12f
            setTextColor(Color.WHITE)
        }
        seekRow.addView(timeCurrentView)
        seekRow.addView(seekBar)
        seekRow.addView(timeTotalView)
        bottomBar.addView(seekRow)

        val ctrlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, d(8), 0, 0)
        }

        fun ctrlPill(label: String, textSp: Float = 13f, onClick: (View) -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = textSp
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(d(10), d(7), d(10), d(7))
                background = ThemeHelper.roundRect(Color.parseColor("#2EFFFFFF"), d(12).toFloat())
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.setMargins(d(4), 0, d(4), 0)
                layoutParams = lp
                setOnClickListener {
                    scheduleHideControls()
                    onClick(it)
                }
            }
        }

        val lockBtn = ctrlPill("🔒", 15f) {
            isLocked = true
            setControlsVisible(false)
            unlockBtn.visibility = View.VISIBLE
            showHud("🔒 Screen Locked")
        }
        val prevBtn = ctrlPill("⏮", 15f) { switchVideo(-1) }
        val rewBtn = ctrlPill("-10s", 12f) { seekBy(-10_000) }
        playPauseBtn = ctrlPill("⏸", 17f) { togglePlayPause() }
        val fwdBtn = ctrlPill("+10s", 12f) { seekBy(10_000) }
        val nextBtn = ctrlPill("⏭", 15f) { switchVideo(1) }
        speedBtn = ctrlPill("1.0x", 11.5f) { showSpeedMenu(it) }
        boostBtn = ctrlPill("100%", 11f) { cycleVolumeBoost() }
        autoNextBtn = ctrlPill(if (autoNextEnabled) "Auto" else "Off", 11f) { toggleAutoNext() }
        scaleBtn = ctrlPill("Fit", 11.5f) { cycleScaleMode() }

        ctrlRow.addView(lockBtn)
        ctrlRow.addView(prevBtn)
        ctrlRow.addView(rewBtn)
        ctrlRow.addView(playPauseBtn)
        ctrlRow.addView(fwdBtn)
        ctrlRow.addView(nextBtn)
        ctrlRow.addView(speedBtn)
        ctrlRow.addView(boostBtn)
        ctrlRow.addView(autoNextBtn)
        ctrlRow.addView(scaleBtn)
        bottomBar.addView(ctrlRow)
        rootFrame.addView(bottomBar)

        unlockBtn = TextView(this).apply {
            text = "🔓 Unlock"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(d(16), d(10), d(16), d(10))
            background = ThemeHelper.roundRect(Color.parseColor("#B3000000"), d(16).toFloat())
            visibility = View.GONE
            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            )
            lp.setMargins(0, 0, 0, d(28))
            layoutParams = lp
            setOnClickListener {
                isLocked = false
                visibility = View.GONE
                setControlsVisible(true)
                showHud("🔓 Unlocked")
            }
        }
        rootFrame.addView(unlockBtn)

        setContentView(rootFrame)
    }

    private fun setupGestures() {
        var swipeMode = 0
        var startVol = 0
        var startBright = 0.5f

        scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (isLocked) return false
                manualZoom = (manualZoom * detector.scaleFactor).coerceIn(1.0f, 3.0f)
                scaleMode = SCALE_ZOOM
                scaleBtn.text = "Zoom"
                applyVideoScale()
                showHud(String.format("🔍 %.1fx", manualZoom))
                return true
            }
        })

        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (isLocked) {
                    unlockBtn.visibility = if (unlockBtn.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                } else {
                    setControlsVisible(!controlsVisible)
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (isLocked) return false
                val w = rootFrame.width.coerceAtLeast(1)
                if (e.x < w * 0.4f) {
                    seekBy(-10_000)
                    showHud("⏪ -10s")
                } else if (e.x > w * 0.6f) {
                    seekBy(10_000)
                    showHud("+10s ⏩")
                } else {
                    togglePlayPause()
                }
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (isLocked || scaleDetector.isInProgress) return
                val mp = mediaPlayer ?: return
                if (!mp.isPlaying) return
                isHolding2x = true
                savedSpeedBeforeHold = playbackSpeed
                try {
                    mp.playbackParams = mp.playbackParams.setSpeed(2.0f)
                } catch (_: Exception) {}
                hudView.text = "⏩ 2.0x"
                hudView.visibility = View.VISIBLE
                handler.removeCallbacks(hideHudTask)
            }

            override fun onDown(e: MotionEvent): Boolean {
                swipeMode = 0
                startVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                val b = window.attributes.screenBrightness
                startBright = if (b < 0f) 0.5f else b
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (isLocked || e1 == null || scaleDetector.isInProgress) return false
                val dy = e1.y - e2.y
                val dx = e2.x - e1.x
                if (swipeMode == 0 && abs(dy) > 25 && abs(dy) > abs(dx)) {
                    swipeMode = if (e1.x < rootFrame.width / 2f) 1 else 2
                }
                val h = rootFrame.height.coerceAtLeast(1)
                if (swipeMode == 1) {
                    val nextB = (startBright + (dy / (h * 0.65f))).coerceIn(0.02f, 1.0f)
                    val lp = window.attributes
                    lp.screenBrightness = nextB
                    window.attributes = lp
                    showHud("☀️ ${(nextB * 100).toInt()}%")
                    return true
                } else if (swipeMode == 2) {
                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val delta = ((dy / (h * 0.65f)) * maxVol).toInt()
                    val nextVol = (startVol + delta).coerceIn(0, maxVol)
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                    val pct = (nextVol * 100) / maxVol
                    showHud("🔊 $pct%")
                    return true
                }
                return false
            }
        })

        rootFrame.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            if (isHolding2x && (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)) {
                isHolding2x = false
                mediaPlayer?.let {
                    try { it.playbackParams = it.playbackParams.setSpeed(savedSpeedBeforeHold) } catch (_: Exception) {}
                }
                hudView.visibility = View.GONE
            }
            true
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        if (mediaPlayer == null) {
            startPlayback()
        } else {
            mediaPlayer?.setDisplay(holder)
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        applyVideoScale()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        mediaPlayer?.setDisplay(null)
    }

    private fun startPlayback() {
        val uriStr = uris.getOrNull(currentIndex) ?: return
        val uri = Uri.parse(uriStr)
        VideoStore.markWatched(this, uriStr)
        titleView.text = titles.getOrNull(currentIndex) ?: "Video"
        releasePlayer()

        try {
            val mp = MediaPlayer()
            mp.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            mp.setDataSource(this, uri)
            if (surfaceReady) {
                mp.setDisplay(surfaceView.holder)
            }
            mp.setOnVideoSizeChangedListener { _, w, h ->
                if (w > 0 && h > 0) {
                    videoWidth = w
                    videoHeight = h
                    applyVideoScale()
                }
            }
            mp.setOnPreparedListener { player ->
                val dur = player.duration.coerceAtLeast(0)
                seekBar.max = dur
                timeTotalView.text = VideoRepo.formatDuration(dur.toLong())

                val saved = VideoStore.getResumePos(this, uriStr)
                if (saved in 2000L until (dur - 2000L)) {
                    player.seekTo(saved.toInt())
                    showHud("Resumed ${VideoRepo.formatDuration(saved)}")
                }
                setupLoudnessEnhancer(player)
                applySpeed(player)
                player.start()
                updateClockBattery()
                playPauseBtn.text = "⏸"
                handler.post(progressTask)
                scheduleHideControls()
                syncBgService()
            }
            mp.setOnCompletionListener {
                VideoStore.saveResumePos(this, uriStr, 0L, 0L)
                if (sleepAfterCurrent) {
                    sleepAfterCurrent = false
                    finish()
                } else if (autoNextEnabled && currentIndex + 1 < uris.size) {
                    switchVideo(1)
                } else {
                    playPauseBtn.text = "▶"
                    setControlsVisible(true)
                    syncBgService()
                }
            }
            mp.setOnErrorListener { _, _, _ ->
                Toast.makeText(this, "Cannot play this video format", Toast.LENGTH_SHORT).show()
                true
            }
            mp.prepareAsync()
            mediaPlayer = mp
        } catch (_: Exception) {
            Toast.makeText(this, "Failed to open video", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleBgAudioMode() {
        bgAudioMode = !bgAudioMode
        bgAudioBtn.background = ThemeHelper.roundRect(
            if (bgAudioMode) Color.parseColor("#4F46E5") else Color.parseColor("#33FFFFFF"),
            d(12).toFloat()
        )
        showHud(if (bgAudioMode) "🎧 Background Audio ON" else "🎧 Background Audio OFF")
        syncBgService()
    }

    private fun syncBgService() {
        if (bgAudioMode) {
            val i = Intent(this, BgAudioService::class.java).apply {
                putExtra("title", titles.getOrNull(currentIndex) ?: "Video")
                putExtra("playing", mediaPlayer?.isPlaying == true)
            }
            startForegroundService(i)
        } else {
            stopService(Intent(this, BgAudioService::class.java))
        }
    }

    private fun applyVideoScale() {
        val rw = rootFrame.width
        val rh = rootFrame.height
        if (rw <= 0 || rh <= 0 || videoWidth <= 0 || videoHeight <= 0) return

        val videoRatio = videoWidth.toFloat() / videoHeight.toFloat()
        val screenRatio = rw.toFloat() / rh.toFloat()

        var targetW = rw
        var targetH = rh

        when (scaleMode) {
            SCALE_FIT -> {
                if (videoRatio > screenRatio) {
                    targetW = rw
                    targetH = (rw / videoRatio).toInt()
                } else {
                    targetH = rh
                    targetW = (rh * videoRatio).toInt()
                }
                surfaceView.scaleX = 1f
                surfaceView.scaleY = 1f
            }
            SCALE_FILL -> {
                if (videoRatio > screenRatio) {
                    targetH = rh
                    targetW = (rh * videoRatio).toInt()
                } else {
                    targetW = rw
                    targetH = (rw / videoRatio).toInt()
                }
                surfaceView.scaleX = 1f
                surfaceView.scaleY = 1f
            }
            SCALE_16_9 -> {
                val r169 = 16f / 9f
                if (r169 > screenRatio) {
                    targetW = rw
                    targetH = (rw / r169).toInt()
                } else {
                    targetH = rh
                    targetW = (rh * r169).toInt()
                }
                surfaceView.scaleX = 1f
                surfaceView.scaleY = 1f
            }
            SCALE_STRETCH -> {
                targetW = rw
                targetH = rh
                surfaceView.scaleX = 1f
                surfaceView.scaleY = 1f
            }
            SCALE_ZOOM -> {
                if (videoRatio > screenRatio) {
                    targetW = rw
                    targetH = (rw / videoRatio).toInt()
                } else {
                    targetH = rh
                    targetW = (rh * videoRatio).toInt()
                }
                surfaceView.scaleX = manualZoom
                surfaceView.scaleY = manualZoom
            }
        }

        val lp = surfaceView.layoutParams as FrameLayout.LayoutParams
        lp.width = targetW
        lp.height = targetH
        lp.gravity = Gravity.CENTER
        surfaceView.layoutParams = lp
    }

    private fun cycleScaleMode() {
        scaleMode = (scaleMode + 1) % 5
        if (scaleMode == SCALE_ZOOM && manualZoom <= 1.05f) {
            manualZoom = 1.35f
        } else if (scaleMode != SCALE_ZOOM) {
            manualZoom = 1.0f
        }
        val label = when (scaleMode) {
            SCALE_FIT -> "Fit"
            SCALE_FILL -> "Fill"
            SCALE_16_9 -> "16:9"
            SCALE_STRETCH -> "Stretch"
            else -> "Zoom"
        }
        scaleBtn.text = label
        applyVideoScale()
        showHud("Screen: $label")
    }

    private fun togglePlayPause() {
        val mp = mediaPlayer ?: return
        if (mp.isPlaying) {
            mp.pause()
            playPauseBtn.text = "▶"
            saveCurrentResume()
        } else {
            mp.start()
            playPauseBtn.text = "⏸"
        }
        syncBgService()
    }

    private fun seekBy(deltaMs: Int) {
        val mp = mediaPlayer ?: return
        val next = (mp.currentPosition + deltaMs).coerceIn(0, mp.duration.coerceAtLeast(0))
        mp.seekTo(next)
        updateProgressUi()
    }

    private fun switchVideo(step: Int) {
        if (uris.size <= 1) return
        val nextIdx = currentIndex + step
        if (nextIdx !in uris.indices) {
            Toast.makeText(this, if (step > 0) "Last video" else "First video", Toast.LENGTH_SHORT).show()
            return
        }
        saveCurrentResume()
        currentIndex = nextIdx
        startPlayback()
    }

    private fun setupLoudnessEnhancer(mp: MediaPlayer) {
        try {
            loudnessEnhancer?.release()
            loudnessEnhancer = LoudnessEnhancer(mp.audioSessionId).apply {
                val gainMb = when (boostLevel) {
                    1 -> 600
                    2 -> 1200
                    else -> 0
                }
                setTargetGain(gainMb)
                enabled = boostLevel > 0
            }
        } catch (_: Exception) {
            loudnessEnhancer = null
        }
    }

    private fun cycleVolumeBoost() {
        boostLevel = (boostLevel + 1) % 3
        val label = when (boostLevel) {
            1 -> "150%"
            2 -> "200%"
            else -> "100%"
        }
        boostBtn.text = label
        try {
            loudnessEnhancer?.let {
                val gainMb = when (boostLevel) {
                    1 -> 600
                    2 -> 1200
                    else -> 0
                }
                it.setTargetGain(gainMb)
                it.enabled = boostLevel > 0
            }
        } catch (_: Exception) {}
        showHud("🔊 Boost: $label")
    }

    private fun toggleAutoNext() {
        autoNextEnabled = !autoNextEnabled
        VideoStore.setAutoNext(this, autoNextEnabled)
        autoNextBtn.text = if (autoNextEnabled) "Auto" else "Off"
        showHud(if (autoNextEnabled) "⏭ Auto-Next ON" else "⏭ Auto-Next OFF")
    }

    private fun updateClockBattery() {
        val timeStr = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
        var pctStr = ""
        try {
            val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (intent != null) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) {
                    pctStr = " • ${(level * 100) / scale}%"
                }
            }
        } catch (_: Exception) {}
        clockBatteryView.text = "$timeStr$pctStr"
    }

    private fun showSpeedMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        speeds.forEachIndexed { idx, sp ->
            menu.menu.add(0, idx, idx, "${sp}x")
        }
        menu.setOnMenuItemClickListener { item ->
            playbackSpeed = speeds[item.itemId]
            speedBtn.text = "${playbackSpeed}x"
            mediaPlayer?.let { applySpeed(it) }
            true
        }
        menu.show()
    }

    private fun applySpeed(mp: MediaPlayer) {
        try {
            mp.playbackParams = mp.playbackParams.setSpeed(playbackSpeed)
        } catch (_: Exception) {
        }
    }

    private fun toggleOrientation() {
        val current = resources.configuration.orientation
        requestedOrientation = if (current == Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        handler.postDelayed({ applyVideoScale() }, 80L)
    }

    private fun enterPipMode() {
        try {
            val ratio = Rational(videoWidth.coerceAtLeast(1), videoHeight.coerceAtLeast(1))
            val params = PictureInPictureParams.Builder().setAspectRatio(ratio).build()
            enterPictureInPictureMode(params)
        } catch (_: Exception) {
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            topBar.visibility = View.GONE
            bottomBar.visibility = View.GONE
            unlockBtn.visibility = View.GONE
        } else {
            setControlsVisible(true)
        }
        handler.postDelayed({ applyVideoScale() }, 80L)
    }

    private fun showSleepDialog() {
        val options = arrayOf("Off", "15 Minutes", "30 Minutes", "45 Minutes", "60 Minutes", "End of Current Video")
        AlertDialog.Builder(this)
            .setTitle("🌙 Sleep Timer")
            .setItems(options) { _, idx ->
                sleepAfterCurrent = false
                sleepEndTimeMs = when (idx) {
                    1 -> System.currentTimeMillis() + 15 * 60_000L
                    2 -> System.currentTimeMillis() + 30 * 60_000L
                    3 -> System.currentTimeMillis() + 45 * 60_000L
                    4 -> System.currentTimeMillis() + 60 * 60_000L
                    5 -> {
                        sleepAfterCurrent = true
                        0L
                    }
                    else -> 0L
                }
                sleepBtn.text = if (idx == 0) "🌙" else "🌙 On"
                Toast.makeText(this, "Sleep timer: ${options[idx]}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun checkSleepTimer() {
        if (sleepEndTimeMs > 0L && System.currentTimeMillis() >= sleepEndTimeMs) {
            sleepEndTimeMs = 0L
            sleepBtn.text = "🌙"
            mediaPlayer?.pause()
            playPauseBtn.text = "▶"
            saveCurrentResume()
            syncBgService()
            finish()
        }
    }

    private fun updateProgressUi() {
        val mp = mediaPlayer ?: return
        try {
            if (!isSeeking) {
                val pos = mp.currentPosition
                seekBar.progress = pos
                timeCurrentView.text = VideoRepo.formatDuration(pos.toLong())
            }
        } catch (_: Exception) {
        }
    }

    private fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        val v = if (visible && !isLocked) View.VISIBLE else View.GONE
        topBar.visibility = v
        bottomBar.visibility = v
        if (visible && !isLocked) {
            updateClockBattery()
            scheduleHideControls()
        } else {
            handler.removeCallbacks(hideControlsTask)
        }
    }

    private fun scheduleHideControls() {
        handler.removeCallbacks(hideControlsTask)
        handler.postDelayed(hideControlsTask, 3500L)
    }

    private fun showHud(msg: String) {
        hudView.text = msg
        hudView.visibility = View.VISIBLE
        handler.removeCallbacks(hideHudTask)
        handler.postDelayed(hideHudTask, 900L)
    }

    private fun saveCurrentResume() {
        val uriStr = uris.getOrNull(currentIndex) ?: return
        val mp = mediaPlayer ?: return
        try {
            VideoStore.saveResumePos(this, uriStr, mp.currentPosition.toLong(), mp.duration.toLong())
        } catch (_: Exception) {
        }
    }

    private fun releasePlayer() {
        handler.removeCallbacks(progressTask)
        try { loudnessEnhancer?.release() } catch (_: Exception) {}
        loudnessEnhancer = null
        mediaPlayer?.let {
            try {
                it.stop()
            } catch (_: Exception) {
            }
            try {
                it.release()
            } catch (_: Exception) {
            }
        }
        mediaPlayer = null
    }


    private fun showSubtitleMenu() {
        val opts = ArrayList<String>()
        opts.add("Load Subtitle (.srt)")
        opts.add("Size: Small (14sp)")
        opts.add("Size: Medium (17sp)")
        opts.add("Size: Large (21sp)")
        opts.add("Color: White")
        opts.add("Color: Yellow")
        opts.add("Color: Cyan")
        if (srtCues.isNotEmpty()) opts.add("Clear Subtitle")

        AlertDialog.Builder(this)
            .setTitle("Subtitles")
            .setItems(opts.toTypedArray()) { _, which ->
                when (opts[which]) {
                    "Load Subtitle (.srt)" -> {
                        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "*/*"
                        }
                        startActivityForResult(i, REQ_SRT)
                    }
                    "Size: Small (14sp)" -> { subTextSp = 14f; subtitleView.textSize = subTextSp }
                    "Size: Medium (17sp)" -> { subTextSp = 17f; subtitleView.textSize = subTextSp }
                    "Size: Large (21sp)" -> { subTextSp = 21f; subtitleView.textSize = subTextSp }
                    "Color: White" -> { VideoStore.setSubColor(this, Color.WHITE); subtitleView.setTextColor(Color.WHITE) }
                    "Color: Yellow" -> { val c = Color.parseColor("#FDE047"); VideoStore.setSubColor(this, c); subtitleView.setTextColor(c) }
                    "Color: Cyan" -> { val c = Color.parseColor("#67E8F9"); VideoStore.setSubColor(this, c); subtitleView.setTextColor(c) }
                    "Clear Subtitle" -> {
                        srtCues = emptyList()
                        subtitleView.visibility = View.GONE
                    }
                }
            }
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SRT && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val raw = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                val parsed = parseSrt(raw)
                if (parsed.isNotEmpty()) {
                    srtCues = parsed
                    Toast.makeText(this, "Loaded ${parsed.size} subtitle lines", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "No valid .srt cues found", Toast.LENGTH_SHORT).show()
                }
            } catch (_: Exception) {
                Toast.makeText(this, "Could not read subtitle file", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun parseSrt(raw: String): List<SrtCue> {
        val list = ArrayList<SrtCue>()
        val blocks = raw.replace("\r\n", "\n").replace("\r", "\n").trim().split(Regex("\n\n+"))
        val timeRe = Regex("""(\d{1,2}):(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{3})""")
        for (b in blocks) {
            val lines = b.lines().filter { it.isNotBlank() }
            if (lines.size < 2) continue
            val timeLineIdx = lines.indexOfFirst { timeRe.containsMatchIn(it) }
            if (timeLineIdx < 0) continue
            val m = timeRe.find(lines[timeLineIdx]) ?: continue
            val sMs = toMs(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
            val eMs = toMs(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
            val txt = lines.drop(timeLineIdx + 1).joinToString("\n").replace(Regex("<[^>]+>"), "").trim()
            if (txt.isNotEmpty()) list.add(SrtCue(sMs, eMs, txt))
        }
        return list
    }

    private fun toMs(h: String, m: String, s: String, ms: String): Long =
        h.toLong() * 3600000L + m.toLong() * 60000L + s.toLong() * 1000L + ms.toLong()

    private fun updateSubtitleUi() {
        if (srtCues.isEmpty()) {
            if (subtitleView.visibility != View.GONE) subtitleView.visibility = View.GONE
            return
        }
        val pos = try { mediaPlayer?.currentPosition?.toLong() ?: -1L } catch (_: Exception) { -1L }
        if (pos < 0L) return
        val cue = srtCues.firstOrNull { pos in it.startMs..it.endMs }
        if (cue != null) {
            subtitleView.text = cue.text
            if (subtitleView.visibility != View.VISIBLE) subtitleView.visibility = View.VISIBLE
        } else {
            if (subtitleView.visibility != View.GONE) subtitleView.visibility = View.GONE
        }
    }

    override fun onPause() {
        super.onPause()
        saveCurrentResume()
        if (!isInPictureInPictureMode && !bgAudioMode) {
            mediaPlayer?.let {
                if (it.isPlaying) {
                    it.pause()
                    playPauseBtn.text = "▶"
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        saveCurrentResume()
        BgAudioService.onToggleFromNotif = null
        BgAudioService.onStopFromNotif = null
        stopService(Intent(this, BgAudioService::class.java))
        handler.removeCallbacksAndMessages(null)
        releasePlayer()
    }
}
