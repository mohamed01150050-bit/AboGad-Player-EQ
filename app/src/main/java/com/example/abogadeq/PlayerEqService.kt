package com.example.abogadeq

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import androidx.core.app.NotificationCompat

class PlayerEqService : Service() {

    private var mediaPlayer: MediaPlayer? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null

    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus: Boolean = false

    private var playlist: List<String> = emptyList()
    private var currentIndex: Int = 0
    private var currentTitle: String = "Audio"
    private var lastStoppedPositionMs: Int = 0
    private var resumePositionMs: Int = 0

    private var bandsDb: FloatArray = FloatArray(10) { 0f }
    private var bassStrength: Int = 500
    private var virtualizerStrength: Int = 350
    private var loudnessGainMb: Int = 600
    private var eqEnabled: Boolean = true

    private val progressHandler = Handler(Looper.getMainLooper())
    private val progressRunnable = object : Runnable {
        override fun run() {
            broadcastProgress()
            progressHandler.postDelayed(this, 500)
        }
    }

    @Suppress("DEPRECATION")
    private val legacyFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                mediaPlayer?.let { mp ->
                    if (mp.isPlaying) {
                        lastStoppedPositionMs = mp.currentPosition
                        mp.pause()
                        updateForegroundNotification("Paused: $currentTitle")
                        broadcastProgress()
                    }
                }
                hasAudioFocus = false
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                mediaPlayer?.let { mp ->
                    if (mp.isPlaying) {
                        lastStoppedPositionMs = mp.currentPosition
                        mp.pause()
                        updateForegroundNotification("Paused: $currentTitle")
                        broadcastProgress()
                    }
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                mediaPlayer?.let { mp ->
                    if (!mp.isPlaying && lastStoppedPositionMs > 0) {
                        try { mp.seekTo(lastStoppedPositionMs) } catch (_: Exception) {}
                        lastStoppedPositionMs = 0
                        try {
                            mp.start()
                            applyAudioEffects()
                            updateForegroundNotification("Playing: $currentTitle")
                            broadcastProgress()
                        } catch (_: Exception) {}
                    }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY

        when (action) {
            ACTION_PLAY_LIST -> {
                val list = intent.getStringArrayListExtra(EXTRA_PLAYLIST).orEmpty()
                val index = intent.getIntExtra(EXTRA_INDEX, 0)
                readEqExtras(intent)
                if (list.isNotEmpty()) {
                    val isSameTrack = playlist == list && currentIndex == index
                    playlist = list
                    currentIndex = index.coerceIn(0, playlist.lastIndex)
                    resumePositionMs = if (isSameTrack && lastStoppedPositionMs > 0) lastStoppedPositionMs else 0
                    lastStoppedPositionMs = 0
                    playCurrentTrack()
                }
            }
            ACTION_APPLY_EQ -> {
                readEqExtras(intent)
                applyAudioEffects()
            }
            ACTION_SET_EQ_ENABLED -> {
                eqEnabled = intent.getBooleanExtra(EXTRA_EQ_ENABLED, true)
                applyAudioEffects()
            }
            ACTION_TOGGLE_PAUSE -> {
                val mp = mediaPlayer
                if (mp != null) {
                    if (mp.isPlaying) {
                        lastStoppedPositionMs = try { mp.currentPosition } catch (_: Exception) { lastStoppedPositionMs }
                        try { mp.pause() } catch (_: Exception) {}
                        updateForegroundNotification("Paused: $currentTitle")
                        broadcastProgress()
                    } else {
                        if (!requestAudioFocus()) {
                            // Continue even if focus request is denied on some ROMs
                        }
                        if (lastStoppedPositionMs > 0) {
                            try { mp.seekTo(lastStoppedPositionMs) } catch (_: Exception) {}
                            lastStoppedPositionMs = 0
                        }
                        try {
                            mp.start()
                            applyAudioEffects()
                            updateForegroundNotification("Playing: $currentTitle")
                            broadcastStateChanged()
                            startProgressLoop()
                        } catch (_: Exception) {
                            resumePositionMs = lastStoppedPositionMs
                            lastStoppedPositionMs = 0
                            playCurrentTrack()
                        }
                    }
                } else if (playlist.isNotEmpty()) {
                    resumePositionMs = lastStoppedPositionMs
                    lastStoppedPositionMs = 0
                    playCurrentTrack()
                }
            }
            ACTION_NEXT -> {
                if (playlist.isNotEmpty()) {
                    lastStoppedPositionMs = 0
                    resumePositionMs = 0
                    currentIndex = (currentIndex + 1) % playlist.size
                    playCurrentTrack()
                }
            }
            ACTION_PREV -> {
                if (playlist.isNotEmpty()) {
                    lastStoppedPositionMs = 0
                    resumePositionMs = 0
                    currentIndex = if (currentIndex - 1 < 0) playlist.lastIndex else currentIndex - 1
                    playCurrentTrack()
                }
            }
            ACTION_SEEK_TO -> {
                val targetMs = intent.getIntExtra(EXTRA_SEEK_MS, 0)
                mediaPlayer?.let { mp ->
                    val dur = try { mp.duration.coerceAtLeast(0) } catch (_: Exception) { 0 }
                    val clamped = targetMs.coerceIn(0, dur)
                    try { mp.seekTo(clamped) } catch (_: Exception) {}
                    lastStoppedPositionMs = clamped
                    broadcastProgress()
                }
            }
            ACTION_SEEK_BY -> {
                val deltaMs = intent.getIntExtra(EXTRA_DELTA_MS, 0)
                mediaPlayer?.let { mp ->
                    val dur = try { mp.duration.coerceAtLeast(0) } catch (_: Exception) { 0 }
                    val cur = try { mp.currentPosition } catch (_: Exception) { 0 }
                    val clamped = (cur + deltaMs).coerceIn(0, dur)
                    try { mp.seekTo(clamped) } catch (_: Exception) {}
                    lastStoppedPositionMs = clamped
                    broadcastProgress()
                }
            }
            ACTION_STOP -> {
                lastStoppedPositionMs = try { mediaPlayer?.currentPosition ?: lastStoppedPositionMs } catch (_: Exception) { lastStoppedPositionMs }
                stopPlaybackAndService()
            }
        }

        return START_NOT_STICKY
    }

    private fun readEqExtras(intent: Intent) {
        intent.getFloatArrayExtra(EXTRA_BANDS_DB)?.let {
            if (it.size == 10) bandsDb = it.copyOf()
        }
        if (intent.hasExtra(EXTRA_BASS)) bassStrength = intent.getIntExtra(EXTRA_BASS, bassStrength)
        if (intent.hasExtra(EXTRA_VIRT)) virtualizerStrength = intent.getIntExtra(EXTRA_VIRT, virtualizerStrength)
        if (intent.hasExtra(EXTRA_LOUD)) loudnessGainMb = intent.getIntExtra(EXTRA_LOUD, loudnessGainMb)
        if (intent.hasExtra(EXTRA_EQ_ENABLED)) eqEnabled = intent.getBooleanExtra(EXTRA_EQ_ENABLED, eqEnabled)
    }

    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(true)
                    .setOnAudioFocusChangeListener(legacyFocusChangeListener)
                    .build()
                audioFocusRequest = req
                val res = am.requestAudioFocus(req)
                hasAudioFocus = res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                hasAudioFocus
            } else {
                @Suppress("DEPRECATION")
                val res = am.requestAudioFocus(
                    legacyFocusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                )
                hasAudioFocus = res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                hasAudioFocus
            }
        } catch (_: Exception) {
            true
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(legacyFocusChangeListener)
            }
        } catch (_: Exception) {}
        hasAudioFocus = false
    }

    private fun playCurrentTrack() {
        val uriStr = playlist.getOrNull(currentIndex) ?: return
        val uri = Uri.parse(uriStr)
        currentTitle = resolveTrackTitle(uri)

        releaseMediaPlayer()
        requestAudioFocus()

        val mp = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            setDataSource(this@PlayerEqService, uri)
            setOnPreparedListener { player ->
                if (resumePositionMs > 0 && resumePositionMs < player.duration) {
                    try { player.seekTo(resumePositionMs) } catch (_: Exception) {}
                }
                resumePositionMs = 0
                try { player.start() } catch (_: Exception) {}
                setupAudioEffects(player.audioSessionId)
                applyAudioEffects()
                startForeground(NOTIFICATION_ID, buildNotification("Playing: $currentTitle"))
                broadcastStateChanged()
                startProgressLoop()
            }
            setOnCompletionListener {
                lastStoppedPositionMs = 0
                resumePositionMs = 0
                if (playlist.isNotEmpty()) {
                    currentIndex = (currentIndex + 1) % playlist.size
                    playCurrentTrack()
                }
            }
            setOnErrorListener { _, _, _ ->
                true
            }
            prepareAsync()
        }
        mediaPlayer = mp
    }

    private fun setupAudioEffects(audioSessionId: Int) {
        releaseEffects()
        if (audioSessionId == 0) return

        try {
            equalizer = Equalizer(0, audioSessionId)
        } catch (_: Exception) {
            equalizer = null
        }

        try {
            bassBoost = BassBoost(0, audioSessionId)
        } catch (_: Exception) {
            bassBoost = null
        }

        try {
            virtualizer = Virtualizer(0, audioSessionId)
        } catch (_: Exception) {
            virtualizer = null
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                loudnessEnhancer = LoudnessEnhancer(audioSessionId)
            }
        } catch (_: Exception) {
            loudnessEnhancer = null
        }
    }

    private fun applyAudioEffects() {
        val eq = equalizer
        if (eq != null) {
            try {
                eq.enabled = eqEnabled
                if (eqEnabled) {
                    val numBands = eq.numberOfBands.toInt()
                    val range = eq.bandLevelRange
                    val minLevel = range[0].toInt()
                    val maxLevel = range[1].toInt()

                    for (i in 0 until numBands) {
                        val sourceIdx = ((i.toFloat() / (numBands - 1).coerceAtLeast(1)) * 9f).toInt().coerceIn(0, 9)
                        val db = bandsDb[sourceIdx]
                        val levelMb = (db * 100f).toInt().coerceIn(minLevel, maxLevel)
                        eq.setBandLevel(i.toShort(), levelMb.toShort())
                    }
                }
            } catch (_: Exception) {}
        }

        try {
            bassBoost?.apply {
                val shouldEnable = eqEnabled && bassStrength > 0
                enabled = shouldEnable
                if (shouldEnable) setStrength(bassStrength.coerceIn(0, 1000).toShort())
            }
        } catch (_: Exception) {}

        try {
            virtualizer?.apply {
                val shouldEnable = eqEnabled && virtualizerStrength > 0
                enabled = shouldEnable
                if (shouldEnable) setStrength(virtualizerStrength.coerceIn(0, 1000).toShort())
            }
        } catch (_: Exception) {}

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                loudnessEnhancer?.apply {
                    val shouldEnable = eqEnabled && loudnessGainMb > 0
                    enabled = shouldEnable
                    if (shouldEnable) setTargetGain(loudnessGainMb)
                }
            }
        } catch (_: Exception) {}
    }

    private fun resolveTrackTitle(uri: Uri): String {
        return try {
            contentResolver.query(uri, arrayOf(MediaStore.Audio.Media.TITLE), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: uri.lastPathSegment ?: "Audio"
        } catch (_: Exception) {
            uri.lastPathSegment ?: "Audio"
        }
    }

    private fun startProgressLoop() {
        progressHandler.removeCallbacks(progressRunnable)
        progressHandler.postDelayed(progressRunnable, 300)
    }

    private fun broadcastStateChanged() {
        val playing = try { mediaPlayer?.isPlaying == true } catch (_: Exception) { false }
        val intent = Intent(ACTION_STATE_CHANGED).apply {
            setPackage(packageName)
            putExtra(EXTRA_TITLE, currentTitle)
            putExtra(EXTRA_IS_PLAYING, playing)
        }
        sendBroadcast(intent)
    }

    private fun broadcastProgress() {
        val mp = mediaPlayer ?: return
        val duration = try { mp.duration.coerceAtLeast(0) } catch (_: Exception) { 0 }
        val position = try { mp.currentPosition.coerceIn(0, duration) } catch (_: Exception) { 0 }
        val playing = try { mp.isPlaying } catch (_: Exception) { false }

        val intent = Intent(ACTION_PROGRESS_TICK).apply {
            setPackage(packageName)
            putExtra(EXTRA_TITLE, currentTitle)
            putExtra(EXTRA_POSITION_MS, position)
            putExtra(EXTRA_DURATION_MS, duration)
            putExtra(EXTRA_IS_PLAYING, playing)
        }
        sendBroadcast(intent)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AboGad Player EQ",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val contentPending = PendingIntent.getActivity(this, 0, openIntent, pendingFlags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_abogad_logo)
            .setContentTitle("AboGad Player EQ")
            .setContentText(text)
            .setContentIntent(contentPending)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun updateForegroundNotification(text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun releaseEffects() {
        try { equalizer?.release() } catch (_: Exception) {}
        try { bassBoost?.release() } catch (_: Exception) {}
        try { virtualizer?.release() } catch (_: Exception) {}
        try { loudnessEnhancer?.release() } catch (_: Exception) {}
        equalizer = null
        bassBoost = null
        virtualizer = null
        loudnessEnhancer = null
    }

    private fun releaseMediaPlayer() {
        progressHandler.removeCallbacks(progressRunnable)
        releaseEffects()
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {}
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
    }

    private fun stopPlaybackAndService() {
        releaseMediaPlayer()
        abandonAudioFocus()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        releaseMediaPlayer()
        abandonAudioFocus()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "abogad_player_eq_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_PLAY_LIST = "com.example.abogadeq.action.PLAY_LIST"
        const val ACTION_APPLY_EQ = "com.example.abogadeq.action.APPLY_EQ"
        const val ACTION_TOGGLE_PAUSE = "com.example.abogadeq.action.TOGGLE_PAUSE"
        const val ACTION_NEXT = "com.example.abogadeq.action.NEXT"
        const val ACTION_PREV = "com.example.abogadeq.action.PREV"
        const val ACTION_STOP = "com.example.abogadeq.action.STOP"
        const val ACTION_SEEK_TO = "com.example.abogadeq.action.SEEK_TO"
        const val ACTION_SEEK_BY = "com.example.abogadeq.action.SEEK_BY"
        const val ACTION_SET_EQ_ENABLED = "com.example.abogadeq.action.SET_EQ_ENABLED"
        const val ACTION_STATE_CHANGED = "com.example.abogadeq.action.STATE_CHANGED"
        const val ACTION_PROGRESS_TICK = "com.example.abogadeq.action.PROGRESS_TICK"

        const val EXTRA_PLAYLIST = "extra_playlist"
        const val EXTRA_INDEX = "extra_index"
        const val EXTRA_BANDS_DB = "extra_bands_db"
        const val EXTRA_BASS = "extra_bass"
        const val EXTRA_VIRT = "extra_virt"
        const val EXTRA_LOUD = "extra_loud"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_SEEK_MS = "extra_seek_ms"
        const val EXTRA_DELTA_MS = "extra_delta_ms"
        const val EXTRA_POSITION_MS = "extra_position_ms"
        const val EXTRA_DURATION_MS = "extra_duration_ms"
        const val EXTRA_IS_PLAYING = "extra_is_playing"
        const val EXTRA_EQ_ENABLED = "extra_eq_enabled"
    }
}
