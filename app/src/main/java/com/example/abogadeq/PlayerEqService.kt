package com.example.abogadeq

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.net.Uri
import android.os.Build
import android.os.IBinder
import kotlin.math.abs

class PlayerEqService : Service() {

    private var mediaPlayer: MediaPlayer? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var loudness: LoudnessEnhancer? = null

    private var playlist: List<String> = emptyList()
    private var currentIndex: Int = 0
    private var currentTitle: String = "No track"

    private var bandsDb = FloatArray(10) { 0f }
    private var bassStrength = 500
    private var virtStrength = 350
    private var loudGainMb = 600

    private val bandFreqsHz = intArrayOf(
        31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000
    )

    override fun onCreate() {
        super.onCreate()
        startForeground(101, buildNotification("Ready"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                releaseAll()
                @Suppress("DEPRECATION")
                stopForeground(true)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PLAY_LIST -> {
                val list = intent.getStringArrayListExtra(EXTRA_PLAYLIST).orEmpty()
                val startIdx = intent.getIntExtra(EXTRA_INDEX, 0)
                readEqExtras(intent)
                if (list.isNotEmpty()) {
                    playlist = list
                    currentIndex = startIdx.coerceIn(0, playlist.lastIndex)
                    playAt(currentIndex)
                }
            }
            ACTION_TOGGLE_PAUSE -> {
                mediaPlayer?.let { mp ->
                    if (mp.isPlaying) {
                        mp.pause()
                        updateNotification("Paused: $currentTitle")
                    } else {
                        mp.start()
                        updateNotification("Playing: $currentTitle")
                    }
                }
            }
            ACTION_NEXT -> {
                if (playlist.isNotEmpty()) {
                    currentIndex = (currentIndex + 1) % playlist.size
                    playAt(currentIndex)
                }
            }
            ACTION_PREV -> {
                if (playlist.isNotEmpty()) {
                    currentIndex = if (currentIndex - 1 < 0) playlist.lastIndex else currentIndex - 1
                    playAt(currentIndex)
                }
            }
            ACTION_APPLY_EQ -> {
                readEqExtras(intent)
                applyEffects()
            }
        }
        return START_STICKY
    }

    private fun readEqExtras(intent: Intent) {
        intent.getFloatArrayExtra(EXTRA_BANDS_DB)?.let {
            if (it.size == bandFreqsHz.size) bandsDb = it
        }
        bassStrength = intent.getIntExtra(EXTRA_BASS, bassStrength)
        virtStrength = intent.getIntExtra(EXTRA_VIRT, virtStrength)
        loudGainMb = intent.getIntExtra(EXTRA_LOUD, loudGainMb)
    }

    private fun playAt(index: Int) {
        val uriStr = playlist.getOrNull(index) ?: return
        releaseEffects()
        mediaPlayer?.release()
        mediaPlayer = null

        val uri = Uri.parse(uriStr)
        currentTitle = uri.lastPathSegment?.substringAfterLast('/') ?: "Track ${index + 1}"

        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(applicationContext, uri)
                setOnCompletionListener {
                    if (playlist.isNotEmpty()) {
                        currentIndex = (currentIndex + 1) % playlist.size
                        playAt(currentIndex)
                    }
                }
                prepare()
                start()
            }
            mediaPlayer = mp
            setupEffectsForSession(mp.audioSessionId)
            applyEffects()
            updateNotification("Playing: $currentTitle")
            sendBroadcast(Intent(ACTION_STATE_CHANGED).putExtra(EXTRA_TITLE, currentTitle))
        } catch (_: Exception) {
            updateNotification("Error playing track")
        }
    }

    private fun setupEffectsForSession(sessionId: Int) {
        if (sessionId == 0) return
        try {
            equalizer = Equalizer(0, sessionId).apply { enabled = true }
        } catch (_: Exception) {
            equalizer = null
        }
        try {
            bassBoost = BassBoost(0, sessionId).apply { enabled = true }
        } catch (_: Exception) {
            bassBoost = null
        }
        try {
            virtualizer = Virtualizer(0, sessionId).apply { enabled = true }
        } catch (_: Exception) {
            virtualizer = null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            try {
                loudness = LoudnessEnhancer(sessionId).apply { enabled = true }
            } catch (_: Exception) {
                loudness = null
            }
        }
    }

    private fun applyEffects() {
        equalizer?.let { eq ->
            try {
                val hwBands = eq.numberOfBands.toInt()
                val range = eq.bandLevelRange
                val minLevel = range[0].toInt()
                val maxLevel = range[1].toInt()
                for (i in 0 until hwBands) {
                    val hwFreqHz = eq.getCenterFreq(i.toShort()) / 1000
                    var nearestIdx = 0
                    var bestDiff = Int.MAX_VALUE
                    for (j in bandFreqsHz.indices) {
                        val diff = abs(hwFreqHz - bandFreqsHz[j])
                        if (diff < bestDiff) {
                            bestDiff = diff
                            nearestIdx = j
                        }
                    }
                    val levelMb = (bandsDb[nearestIdx] * 100f).toInt().coerceIn(minLevel, maxLevel)
                    eq.setBandLevel(i.toShort(), levelMb.toShort())
                }
                eq.enabled = true
            } catch (_: Exception) {
            }
        }

        try {
            bassBoost?.let {
                it.enabled = bassStrength > 0
                if (bassStrength > 0 && it.strengthSupported) {
                    it.setStrength(bassStrength.coerceIn(0, 1000).toShort())
                }
            }
        } catch (_: Exception) {
        }

        try {
            virtualizer?.let {
                it.enabled = virtStrength > 0
                if (virtStrength > 0 && it.strengthSupported) {
                    it.setStrength(virtStrength.coerceIn(0, 1000).toShort())
                }
            }
        } catch (_: Exception) {
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            try {
                loudness?.let {
                    it.enabled = loudGainMb > 0
                    if (loudGainMb > 0) {
                        it.setTargetGain(loudGainMb.coerceIn(0, 2000))
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun releaseEffects() {
        try { equalizer?.release() } catch (_: Exception) {}
        try { bassBoost?.release() } catch (_: Exception) {}
        try { virtualizer?.release() } catch (_: Exception) {}
        try { loudness?.release() } catch (_: Exception) {}
        equalizer = null
        bassBoost = null
        virtualizer = null
        loudness = null
    }

    private fun releaseAll() {
        releaseEffects()
        try {
            if (mediaPlayer?.isPlaying == true) mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try { mediaPlayer?.release() } catch (_: Exception) {}
        mediaPlayer = null
    }

    private fun buildNotification(text: String): Notification {
        val channelId = "abogad_player_eq_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "AboGad Player EQ",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, PlayerEqService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setContentTitle("AboGad Player EQ")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(101, buildNotification(text))
    }

    override fun onDestroy() {
        releaseAll()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_PLAY_LIST = "com.example.abogadeq.PLAY_LIST"
        const val ACTION_TOGGLE_PAUSE = "com.example.abogadeq.TOGGLE_PAUSE"
        const val ACTION_NEXT = "com.example.abogadeq.NEXT"
        const val ACTION_PREV = "com.example.abogadeq.PREV"
        const val ACTION_APPLY_EQ = "com.example.abogadeq.APPLY_EQ"
        const val ACTION_STOP = "com.example.abogadeq.STOP"
        const val ACTION_STATE_CHANGED = "com.example.abogadeq.STATE_CHANGED"

        const val EXTRA_PLAYLIST = "extra_playlist"
        const val EXTRA_INDEX = "extra_index"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_BANDS_DB = "extra_bands_db"
        const val EXTRA_BASS = "extra_bass"
        const val EXTRA_VIRT = "extra_virt"
        const val EXTRA_LOUD = "extra_loud"
    }
}
