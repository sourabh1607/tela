package app.tela.browser

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.media.MediaCodecList
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.ui.PlayerView
import java.io.File

data class StreamCandidate(
    val url: String,
    val kind: Urls.StreamKind,
    val pageUrl: String,
    val title: String
)

/**
 * Native fullscreen player for streams sniffed from web pages.
 *
 * This is the anti-buffering core: ExoPlayer fetches segments natively (no
 * JavaScript player), the TV's hardware decoder does the work, the buffer is
 * big and tuned, and track selection prefers hardware-decoded codecs.
 */
@UnstableApi
class PlayerController(
    private val context: Context,
    private val container: FrameLayout,
    private val store: Store,
    private val isTv: Boolean = true,
    private val onExit: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var cache: SimpleCache? = null
    private var current: StreamCandidate? = null

    private val playerView = PlayerView(context).apply {
        useController = false
        setShutterBackgroundColor(Color.BLACK)
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private fun rounded(fill: Int, radius: Int = 999): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radius).toFloat()
            setColor(fill)
        }

    private val titleView = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = if (isTv) 24f else 18f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setSingleLine(true)
        ellipsize = android.text.TextUtils.TruncateAt.END
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    private val qualityBadge = TextView(context).apply {
        text = "Auto"
        setTextColor(0xFFFFFFFF.toInt())
        textSize = 13f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = rounded(0xFF8B7CFF.toInt())
        setPadding(dp(12), dp(4), dp(12), dp(4))
    }
    private val seekBar = SeekBar(context).apply {
        isFocusable = false
        isClickable = !isTv
        splitTrack = false
        max = 1000
        val track = rounded(0x59FFFFFF, radius = 999)
        val progress = ClipDrawable(
            rounded(0xFF8B7CFF.toInt(), radius = 999),
            Gravity.START,
            ClipDrawable.HORIZONTAL
        )
        progressDrawable = LayerDrawable(arrayOf(track, progress)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
        thumb = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xFF8B7CFF.toInt())
            setStroke(dp(2), Color.WHITE)
            setSize(dp(16), dp(16))
        }
        thumbOffset = dp(8)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(16)
        ).apply { setMargins(0, dp(14), 0, dp(6)) }
    }
    private val timeView = TextView(context).apply {
        setTextColor(0xFFCBD5E1.toInt())
        textSize = 15f
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    private val bufferingView = TextView(context).apply {
        text = "Buffering…"
        setTextColor(0xFFFFC9A8.toInt())
        textSize = 13f
        background = rounded(0xFF3A2415.toInt())
        setPadding(dp(12), dp(4), dp(12), dp(4))
        visibility = View.GONE
    }
    private fun hintChip(key: String, action: String): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = key
                setTextColor(0xFFF2F4F8.toInt())
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(8).toFloat()
                    setColor(0xFF1B2340.toInt())
                    setStroke(dp(1), 0xFF2E3A5F.toInt())
                }
                setPadding(dp(10), dp(4), dp(10), dp(4))
            })
            addView(TextView(context).apply {
                text = action
                setTextColor(0xFF8A97A5.toInt())
                textSize = 13f
                setPadding(dp(8), 0, dp(20), 0)
            })
        }
    private val diagnosticsView = TextView(context).apply {
        setTextColor(0xFF7EE2A0.toInt())
        textSize = 13f
        background = rounded(0xB30B0F14.toInt(), radius = 12)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        visibility = View.GONE
    }
    private val bufferingSpinner = ProgressBar(context).apply {
        indeterminateTintList = ColorStateList.valueOf(0xFF8B7CFF.toInt())
        layoutParams = FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER)
        visibility = View.GONE
    }
    private val overlay = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x00000000, 0x99000000.toInt(), 0xE6000000.toInt())
        )
        if (isTv) setPadding(dp(48), dp(56), dp(48), dp(30))
        else setPadding(dp(20), dp(28), dp(20), dp(18))
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        )
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(titleView)
            addView(qualityBadge)
        }
        val timeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(timeView)
            addView(bufferingView)
        }
        val hints = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14), 0, 0)
            if (isTv) {
                addView(hintChip("OK", "play / pause"))
                addView(hintChip("◀ ▶", "seek 10s"))
                addView(hintChip("▲", "quality · audio · subtitles"))
                addView(hintChip("Back", "exit"))
            } else {
                addView(hintChip("Tap", "play / pause"))
                addView(hintChip("Double-tap sides", "seek 10s"))
                addView(hintChip("Swipe", "brightness · volume"))
            }
        }
        addView(titleRow)
        addView(seekBar)
        addView(timeRow)
        addView(hints)
    }

    private val tick = object : Runnable {
        override fun run() {
            updateOverlay()
            handler.postDelayed(this, 500)
        }
    }
    private val hideOverlay = Runnable { overlay.visibility = View.GONE }

    val isActive: Boolean get() = player != null

    private val fullscreenButton = TextView(context).apply {
        text = "⛶ Fullscreen"
        setTextColor(0xFFFFFFFF.toInt())
        textSize = 14f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = rounded(0xFF8B7CFF.toInt())
        setPadding(dp(16), dp(8), dp(16), dp(8))
        contentDescription = "Fullscreen"
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ).apply { setMargins(0, dp(18), dp(18), 0) }
        visibility = View.GONE
        setOnClickListener { toggleLandscape() }
    }

    private fun toggleLandscape() {
        val activity = context as? Activity ?: return
        activity.requestedOrientation =
            if (activity.resources.configuration.orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE
            ) {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            } else {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
        showOverlay()
    }

    /**
     * Phone touch controls: tap = play/pause, double-tap left/right
     * third = seek ∓10s, vertical swipe left half = brightness,
     * right half = volume. TV ignores all of this (remote keys).
     */
    private fun installTouchControls() {
        if (isTv) return
        fullscreenButton.visibility = View.VISIBLE
        seekBar.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    bar: SeekBar, progress: Int, fromUser: Boolean
                ) {
                    val exoPlayer = player ?: return
                    if (fromUser && exoPlayer.duration > 0) {
                        exoPlayer.seekTo(exoPlayer.duration * progress / 1000)
                    }
                }

                override fun onStartTrackingTouch(bar: SeekBar) {
                    handler.removeCallbacks(hideOverlay)
                }

                override fun onStopTrackingTouch(bar: SeekBar) {
                    scheduleHideOverlay()
                }
            }
        )
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        var swipeStartY = 0f
        var swipeStartBrightness = -1f
        var swipeStartVolume = -1
        val detector = GestureDetector(
            context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    val exoPlayer = player ?: return true
                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                    showOverlay()
                    return true
                }

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    val exoPlayer = player ?: return true
                    val third = container.width / 3f
                    when {
                        e.x < third -> exoPlayer.seekTo(
                            (exoPlayer.currentPosition - 10_000).coerceAtLeast(0)
                        )
                        e.x > third * 2 -> {
                            val target = exoPlayer.currentPosition + 10_000
                            exoPlayer.seekTo(
                                if (exoPlayer.duration > 0) {
                                    minOf(target, exoPlayer.duration)
                                } else target
                            )
                        }
                        else -> if (exoPlayer.isPlaying) {
                            exoPlayer.pause()
                        } else exoPlayer.play()
                    }
                    showOverlay()
                    return true
                }
            }
        )
        container.setOnTouchListener { _, event ->
            detector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    swipeStartY = event.y
                    val activity = context as? Activity
                    swipeStartBrightness =
                        activity?.window?.attributes?.screenBrightness ?: -1f
                    swipeStartVolume = audio?.getStreamVolume(
                        AudioManager.STREAM_MUSIC
                    ) ?: -1
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = swipeStartY - event.y
                    if (kotlin.math.abs(dy) > dp(24) && container.height > 0) {
                        val fraction = dy / container.height
                        if (event.x < container.width / 2f) {
                            val activity = context as? Activity
                            if (activity != null) {
                                val start = if (swipeStartBrightness < 0) {
                                    0.5f
                                } else swipeStartBrightness
                                val attrs = activity.window.attributes
                                attrs.screenBrightness =
                                    (start + fraction).coerceIn(0.05f, 1f)
                                activity.window.attributes = attrs
                            }
                        } else if (audio != null && swipeStartVolume >= 0) {
                            val max = audio.getStreamMaxVolume(
                                AudioManager.STREAM_MUSIC
                            )
                            val target = (swipeStartVolume +
                                (fraction * max).toInt()).coerceIn(0, max)
                            audio.setStreamVolume(
                                AudioManager.STREAM_MUSIC, target, 0
                            )
                        }
                    }
                }
            }
            true
        }
    }

    init {
        container.addView(playerView)
        container.addView(bufferingSpinner)
        container.addView(
            diagnosticsView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply { setMargins(dp(28), dp(24), 0, 0) }
        )
        container.addView(overlay)
        container.addView(fullscreenButton)
        installTouchControls()
        UiFonts.apply(container)
        container.visibility = View.GONE
    }

    fun play(candidate: StreamCandidate, userAgent: String, cookie: String?) {
        stop(savePosition = false)
        current = candidate
        container.visibility = View.VISIBLE
        overlay.visibility = View.VISIBLE
        titleView.text = candidate.title.ifBlank { Urls.hostOf(candidate.url) }
        diagnosticsView.visibility = if (store.diagnostics) View.VISIBLE else View.GONE

        val exoPlayer = buildPlayer(userAgent, cookie, candidate)
        player = exoPlayer
        playerView.player = exoPlayer
        exoPlayer.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(
                    context,
                    "Player error: ${error.errorCodeName}. The web player may still work.",
                    Toast.LENGTH_LONG
                ).show()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) exit()
            }
        })
        exoPlayer.setMediaItem(MediaItem.fromUri(candidate.url))
        val resume = store.resumePosition(candidate.url)
        if (resume > 0) exoPlayer.seekTo(resume)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
        handler.removeCallbacks(tick)
        handler.post(tick)
        scheduleHideOverlay()
    }

    fun exit() {
        stop(savePosition = true)
        container.visibility = View.GONE
        if (!isTv) {
            (context as? Activity)?.let { activity ->
                activity.requestedOrientation =
                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                val attrs = activity.window.attributes
                attrs.screenBrightness = -1f
                activity.window.attributes = attrs
            }
        }
        onExit()
    }

    fun release() {
        stop(savePosition = true)
        try {
            cache?.release()
        } catch (e: Exception) {
            // Cache release is best-effort on shutdown.
        }
        cache = null
    }

    private fun stop(savePosition: Boolean) {
        handler.removeCallbacks(tick)
        handler.removeCallbacks(hideOverlay)
        val exoPlayer = player ?: return
        val candidate = current
        if (savePosition && candidate != null && exoPlayer.duration > 0) {
            val position = exoPlayer.currentPosition
            // Near the end counts as finished; restart next time.
            val toSave = if (position > exoPlayer.duration - 30_000) 0 else position
            store.saveResumePosition(candidate.url, toSave)
        }
        playerView.player = null
        bufferingSpinner.visibility = View.GONE
        exoPlayer.release()
        player = null
        current = null
    }

    private fun buildPlayer(
        userAgent: String,
        cookie: String?,
        candidate: StreamCandidate
    ): ExoPlayer {
        // Big VOD buffer: start after ~2.5s, keep ~30-75s ahead, resume after
        // a rebuffer only once ~5s is refilled. Capped by bytes for RAM.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 75_000, 2_500, 5_000)
            .setBackBuffer(10_000, true)
            .setTargetBufferBytes(64 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val trackSelector = DefaultTrackSelector(context, AdaptiveTrackSelection.Factory())
        val cap = store.qualityCap
        trackSelector.parameters = trackSelector.buildUponParameters()
            .setMaxVideoSize(
                if (cap > 0) cap * 16 / 9 else Int.MAX_VALUE,
                if (cap > 0) cap else Int.MAX_VALUE
            )
            .setPreferredVideoMimeTypes(*preferredVideoMimeTypes())
            .setTunnelingEnabled(true)
            .build()

        val headers = mutableMapOf<String, String>()
        if (candidate.pageUrl.isNotBlank()) headers["Referer"] = candidate.pageUrl
        if (!cookie.isNullOrBlank()) headers["Cookie"] = cookie
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(headers)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)

        // Bounded segment cache: seeks back and replays don't re-download.
        val cacheDataSource = CacheDataSource.Factory()
            .setCache(obtainCache())
            .setUpstreamDataSourceFactory(httpFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val bandwidthMeter = DefaultBandwidthMeter.Builder(context)
            .setInitialBitrateEstimate(6_000_000)
            .build()

        return ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .setTrackSelector(trackSelector)
            .setBandwidthMeter(bandwidthMeter)
            .setMediaSourceFactory(DefaultMediaSourceFactory(cacheDataSource))
            .build()
    }

    private fun obtainCache(): SimpleCache {
        cache?.let { return it }
        val dir = File(context.cacheDir, "video-cache")
        val created = SimpleCache(
            dir,
            LeastRecentlyUsedCacheEvictor(192L * 1024 * 1024),
            StandaloneDatabaseProvider(context)
        )
        cache = created
        return created
    }

    /**
     * Hardware-decoded codecs first. A 1080p H.264 stream the TV decodes in
     * hardware plays smoother than a lower-bitrate VP9/AV1 stream it would
     * have to software-decode — the classic random-TV-browser trap.
     */
    private fun preferredVideoMimeTypes(): Array<String> {
        val candidates = listOf(
            MimeTypes.VIDEO_H264,
            MimeTypes.VIDEO_H265,
            MimeTypes.VIDEO_VP9,
            MimeTypes.VIDEO_AV1
        )
        val hardware = mutableSetOf<String>()
        try {
            for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
                if (info.isEncoder) continue
                val isHardware = if (Build.VERSION.SDK_INT >= 29) {
                    info.isHardwareAccelerated
                } else {
                    !info.name.startsWith("OMX.google") && !info.name.startsWith("c2.android")
                }
                if (!isHardware) continue
                for (type in info.supportedTypes) {
                    if (type !in candidates) continue
                    try {
                        val caps = info.getCapabilitiesForType(type).videoCapabilities
                        if (caps != null && caps.isSizeSupported(1920, 1080)) {
                            hardware.add(type)
                        }
                    } catch (e: Exception) {
                        // Unsupported profile; ignore this codec.
                    }
                }
            }
        } catch (e: Exception) {
            // Probing is an optimisation; defaults still work.
        }
        val ordered = candidates.filter { it in hardware } +
            candidates.filter { it !in hardware }
        return ordered.toTypedArray()
    }

    // ---- Remote -------------------------------------------------------------

    /** Returns true when the key was handled by the player. */
    fun handleKey(event: KeyEvent): Boolean {
        val exoPlayer = player ?: return false
        if (event.action != KeyEvent.ACTION_DOWN) return true
        when (event.keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> exit()
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
                if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                showOverlay()
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> exoPlayer.play()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> exoPlayer.pause()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                val step = 10_000L + event.repeatCount * 5_000L
                exoPlayer.seekTo((exoPlayer.currentPosition - step).coerceAtLeast(0))
                showOverlay()
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                val step = 10_000L + event.repeatCount * 5_000L
                val target = exoPlayer.currentPosition + step
                exoPlayer.seekTo(
                    if (exoPlayer.duration > 0) minOf(target, exoPlayer.duration) else target
                )
                showOverlay()
            }
            KeyEvent.KEYCODE_DPAD_UP -> showTrackDialog()
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (overlay.visibility == View.VISIBLE) {
                    overlay.visibility = View.GONE
                } else {
                    showOverlay()
                }
            }
            else -> return false
        }
        return true
    }

    private fun showOverlay() {
        overlay.visibility = View.VISIBLE
        updateOverlay()
        scheduleHideOverlay()
    }

    private fun scheduleHideOverlay() {
        handler.removeCallbacks(hideOverlay)
        handler.postDelayed(hideOverlay, 4_000)
    }

    private fun updateOverlay() {
        val exoPlayer = player ?: return
        val position = exoPlayer.currentPosition
        val duration = exoPlayer.duration
        val buffering = exoPlayer.playbackState == Player.STATE_BUFFERING
        bufferingView.visibility = if (buffering) View.VISIBLE else View.GONE
        bufferingSpinner.visibility = if (buffering) View.VISIBLE else View.GONE
        val height = exoPlayer.videoFormat?.height ?: 0
        qualityBadge.text = if (height > 0) "${height}p" else "Auto"
        if (duration > 0) {
            seekBar.progress = (position * 1000 / duration).toInt()
            timeView.text = "${formatTime(position)}  /  ${formatTime(duration)}" +
                "   ·   ${formatTime(duration - position)} left"
        } else {
            seekBar.progress = 0
            timeView.text = formatTime(position) + "   ·   live"
        }
        if (store.diagnostics) {
            val format = exoPlayer.videoFormat
            val buffered = (exoPlayer.bufferedPosition - position) / 1000
            diagnosticsView.text = buildString {
                append("buffer ${buffered}s")
                if (format != null) {
                    append("  ${format.width}x${format.height}")
                    append("  ${format.sampleMimeType ?: ""}")
                    if (format.bitrate > 0) append("  ${format.bitrate / 1000} kbps")
                    if (format.frameRate > 0) append("  ${format.frameRate} fps")
                }
                append("  state ${exoPlayer.playbackState}")
            }
        }
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = ms / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }

    // ---- Quality / audio / subtitle selection --------------------------------

    private data class TrackChoice(
        val label: String,
        val type: Int,
        val group: Tracks.Group?,
        val trackIndex: Int
    )

    private fun showTrackDialog() {
        val exoPlayer = player ?: return
        val choices = mutableListOf<TrackChoice>()
        choices.add(TrackChoice("Quality: Auto (adaptive)", C.TRACK_TYPE_VIDEO, null, -1))
        for (group in exoPlayer.currentTracks.groups) {
            val type = group.type
            if (type != C.TRACK_TYPE_VIDEO && type != C.TRACK_TYPE_AUDIO &&
                type != C.TRACK_TYPE_TEXT
            ) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i)) continue
                val format = group.getTrackFormat(i)
                val label = when (type) {
                    C.TRACK_TYPE_VIDEO -> {
                        val bitrate = if (format.bitrate > 0) {
                            " • ${format.bitrate / 1_000_000.0} Mbps"
                        } else ""
                        "Quality: ${format.width}x${format.height}$bitrate" +
                            " • ${codecName(format.sampleMimeType)}" +
                            if (group.isTrackSelected(i)) "  ✓" else ""
                    }
                    C.TRACK_TYPE_AUDIO ->
                        "Audio: ${format.language ?: format.label ?: "track ${i + 1}"}" +
                            if (group.isTrackSelected(i)) "  ✓" else ""
                    else ->
                        "Subtitles: ${format.language ?: format.label ?: "track ${i + 1}"}" +
                            if (group.isTrackSelected(i)) "  ✓" else ""
                }
                choices.add(TrackChoice(label, type, group, i))
            }
        }
        choices.add(TrackChoice("Subtitles: Off", C.TRACK_TYPE_TEXT, null, -2))

        AlertDialog.Builder(context)
            .setTitle("Playback")
            .setItems(choices.map { it.label }.toTypedArray()) { _, which ->
                applyChoice(choices[which])
            }
            .show()
        showOverlay()
    }

    private fun applyChoice(choice: TrackChoice) {
        val exoPlayer = player ?: return
        val builder = exoPlayer.trackSelectionParameters.buildUpon()
        when {
            choice.group == null && choice.trackIndex == -1 ->
                builder.clearOverridesOfType(choice.type)
            choice.group == null && choice.trackIndex == -2 ->
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            choice.group != null -> {
                builder.setTrackTypeDisabled(choice.type, false)
                builder.setOverrideForType(
                    TrackSelectionOverride(choice.group.mediaTrackGroup, choice.trackIndex)
                )
            }
        }
        exoPlayer.trackSelectionParameters = builder.build()
    }

    private fun codecName(mime: String?): String = when (mime) {
        MimeTypes.VIDEO_H264 -> "H.264"
        MimeTypes.VIDEO_H265 -> "HEVC"
        MimeTypes.VIDEO_VP9 -> "VP9"
        MimeTypes.VIDEO_AV1 -> "AV1"
        else -> mime ?: ""
    }
}
