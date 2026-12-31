package com.example.abogadeq

import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class EqPreset10(
    val name: String,
    val bandsDb: List<Float>,
    val isCustom: Boolean = false
)

data class AudioTrackItem(
    val title: String,
    val uri: String,
    val folderPath: String,
    val folderName: String,
    val durationMs: Long
)

data class FolderGroup(
    val path: String,
    val name: String,
    val tracks: List<AudioTrackItem>
)

class MainActivity : AppCompatActivity() {

    private val bandLabels = listOf(
        "31", "62", "125", "250", "500",
        "1k", "2k", "4k", "8k", "16k"
    )

    private val colorBlack = Color.parseColor("#000000")
    private val colorSurface = Color.parseColor("#111111")
    private val colorSurface2 = Color.parseColor("#1A1A1A")
    private val colorWhite = Color.parseColor("#FFFFFF")
    private val colorMuted = Color.parseColor("#9CA3AF")
    private val colorYellow = Color.parseColor("#FACC15")
    private val colorGreen = Color.parseColor("#22C55E")

    private lateinit var songsTabBtn: Button
    private lateinit var foldersTabBtn: Button
    private lateinit var eqTabBtn: Button

    private lateinit var songsPage: LinearLayout
    private lateinit var foldersPage: LinearLayout
    private lateinit var eqPage: LinearLayout

    private lateinit var searchInput: EditText
    private lateinit var tracksCountTv: TextView
    private lateinit var tracksListContainer: LinearLayout

    private lateinit var foldersHeaderTv: TextView
    private lateinit var folderBackBtn: Button
    private lateinit var folderPlayAllBtn: Button
    private lateinit var foldersListContainer: LinearLayout

    private lateinit var miniTitleTv: TextView
    private lateinit var miniSubTv: TextView
    private lateinit var miniPlayPauseBtn: Button

    private lateinit var nowPlayingOverlay: FrameLayout
    private lateinit var npTitleTv: TextView
    private lateinit var npStatusTv: TextView
    private lateinit var npElapsedTv: TextView
    private lateinit var npDurationTv: TextView
    private lateinit var npSeekBar: SeekBar
    private lateinit var npPlayPauseBtn: Button
    private lateinit var npShuffleBtn: Button
    private lateinit var npRepeatBtn: Button

    private lateinit var presetSpinner: Spinner
    private lateinit var dropdownArrow: TextView
    private lateinit var deleteCustomBtn: Button
    private lateinit var bypassBtn: Button
    private lateinit var presetsGridContainer: LinearLayout

    private val bandDbValues = FloatArray(10) { 0f }
    private val valueTexts = mutableListOf<TextView>()
    private val presetButtons = mutableListOf<Pair<String, Button>>()

    private var allTracks: List<AudioTrackItem> = emptyList()
    private var activePlaylist: List<AudioTrackItem> = emptyList()
    private var filteredTracks: List<AudioTrackItem> = emptyList()
    private var folderGroups: List<FolderGroup> = emptyList()
    private var selectedFolder: FolderGroup? = null

    private var currentTrackIndex = 0
    private var isPlayingState = false
    private var currentTab = 0
    private var isSeekingUser = false
    private var currentPosMs = 0
    private var currentDurMs = 0
    private var shuffleEnabled = false
    private var repeatMode = 0
    private var eqEnabled = true

    private var presets: MutableList<EqPreset10> = mutableListOf()
    private var activePresetName: String? = null
    private var isUpdatingUi = false

    private var bassStrength = 500
    private var virtualizerStrength = 350
    private var loudnessGainMb = 600

    private val fallbackHandler = Handler(Looper.getMainLooper())
    private val fallbackTickRunnable = object : Runnable {
        override fun run() {
            if (isPlayingState && !isSeekingUser && currentDurMs > 0) {
                currentPosMs = (currentPosMs + 500).coerceAtMost(currentDurMs)
                syncSeekUi()
            }
            fallbackHandler.postDelayed(this, 500)
        }
    }

    private var stateReceiverRegistered = false
    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == PlayerEqService.ACTION_STATE_CHANGED) {
                val title = intent.getStringExtra(PlayerEqService.EXTRA_TITLE) ?: return
                isPlayingState = true
                updatePlayerLabels(title, "Playing")
                renderTracksList()
            } else if (action == PlayerEqService.ACTION_PROGRESS_TICK) {
                val title = intent.getStringExtra(PlayerEqService.EXTRA_TITLE)
                isPlayingState = intent.getBooleanExtra(PlayerEqService.EXTRA_IS_PLAYING, isPlayingState)
                currentPosMs = intent.getIntExtra(PlayerEqService.EXTRA_POSITION_MS, currentPosMs)
                currentDurMs = intent.getIntExtra(PlayerEqService.EXTRA_DURATION_MS, currentDurMs)
                if (!title.isNullOrBlank()) {
                    updatePlayerLabels(title, if (isPlayingState) "Playing" else "Paused")
                } else {
                    syncPlayPauseIcons()
                }
                if (!isSeekingUser) syncSeekUi()
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestAudioAndNotificationPermissions()

        presets = loadAllPresets().toMutableList()
        val prefs = getSharedPreferences("abogad_player_eq_prefs", Context.MODE_PRIVATE)
        val savedBands = loadSavedBands() ?: presets.firstOrNull()?.bandsDb ?: List(10) { 0f }
        for (i in 0 until 10) bandDbValues[i] = savedBands.getOrElse(i) { 0f }.coerceIn(-12f, 12f)

        activePresetName = prefs.getString("active_preset", presets.firstOrNull()?.name)
        bassStrength = prefs.getInt("fx_bass", 500)
        virtualizerStrength = prefs.getInt("fx_virt", 350)
        loudnessGainMb = prefs.getInt("fx_loud", 600)
        eqEnabled = prefs.getBoolean("eq_enabled", true)

        val rootFrame = FrameLayout(this).apply {
            setBackgroundColor(colorBlack)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        val mainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(26), dp(8), dp(10))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply {
                bottomMargin = dp(8)
            }
        }

        songsTabBtn = Button(this).apply {
            text = "الأغاني"
            textSize = 12.5f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(5) }
            setOnClickListener { switchTab(0) }
        }
        foldersTabBtn = Button(this).apply {
            text = "المجلدات"
            textSize = 12.5f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(5) }
            setOnClickListener { switchTab(1) }
        }
        eqTabBtn = Button(this).apply {
            text = "المُعدّلات"
            textSize = 12.5f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener { switchTab(2) }
        }
        tabsRow.addView(songsTabBtn)
        tabsRow.addView(foldersTabBtn)
        tabsRow.addView(eqTabBtn)

        songsPage = buildSongsPage()
        foldersPage = buildFoldersPage()
        eqPage = buildEqPage(prefs)

        val miniPlayer = buildMiniPlayer()

        mainCol.addView(tabsRow)
        mainCol.addView(songsPage)
        mainCol.addView(foldersPage)
        mainCol.addView(eqPage)
        mainCol.addView(miniPlayer)

        nowPlayingOverlay = buildNowPlayingOverlay()

        rootFrame.addView(mainCol)
        rootFrame.addView(nowPlayingOverlay)
        setContentView(rootFrame)

        switchTab(0)
        refreshPresetControls()
        loadTracksFromDevice()
    }

    private fun buildSongsPage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)

        val searchRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardDrawable(colorSurface, colorGreen)
            setPadding(dp(10), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        }

        searchInput = EditText(this@MainActivity).apply {
            hint = "ابحث عن أغنية..."
            textSize = 13f
            setTextColor(colorWhite)
            setHintTextColor(colorMuted)
            background = null
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    applyTrackFilter(s?.toString().orEmpty())
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }

        val rescanBtn = Button(this@MainActivity).apply {
            text = "تحديث"
            textSize = 11f
            isAllCaps = false
            background = pillDrawable(colorBlack, colorGreen)
            setTextColor(colorGreen)
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(32))
            setOnClickListener {
                loadTracksFromDevice()
                applyTrackFilter(searchInput.text?.toString().orEmpty())
            }
        }

        searchRow.addView(searchInput)
        searchRow.addView(rescanBtn)

        tracksCountTv = TextView(this@MainActivity).apply {
            text = "0 أغنية"
            textSize = 11.5f
            setTextColor(colorYellow)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        }

        val scroll = ScrollView(this@MainActivity).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        tracksListContainer = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(tracksListContainer)

        addView(searchRow)
        addView(tracksCountTv)
        addView(scroll)
    }

    private fun buildFoldersPage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)

        val headerRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardDrawable(colorSurface, colorYellow)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }

        folderBackBtn = Button(this@MainActivity).apply {
            text = "رجوع"
            textSize = 11.5f
            isAllCaps = false
            visibility = View.GONE
            background = pillDrawable(colorBlack, colorYellow)
            setTextColor(colorYellow)
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(32)).apply { marginEnd = dp(6) }
            setOnClickListener {
                selectedFolder = null
                renderFoldersView()
            }
        }

        foldersHeaderTv = TextView(this@MainActivity).apply {
            text = "مجلدات الصوت"
            textSize = 13.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(colorWhite)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        folderPlayAllBtn = Button(this@MainActivity).apply {
            text = "تشغيل الكل"
            textSize = 11f
            isAllCaps = false
            visibility = View.GONE
            background = pillDrawable(colorGreen, colorGreen)
            setTextColor(colorBlack)
            layoutParams = LinearLayout.LayoutParams(dp(82), dp(32))
            setOnClickListener {
                val f = selectedFolder ?: return@setOnClickListener
                if (f.tracks.isNotEmpty()) {
                    activePlaylist = f.tracks
                    currentTrackIndex = 0
                    startPlaylistService(activePlaylist, 0)
                    openNowPlaying()
                }
            }
        }

        headerRow.addView(folderBackBtn)
        headerRow.addView(foldersHeaderTv)
        headerRow.addView(folderPlayAllBtn)

        val scroll = ScrollView(this@MainActivity).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        foldersListContainer = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(foldersListContainer)

        addView(headerRow)
        addView(scroll)
    }

    private fun buildEqPage(prefs: android.content.SharedPreferences): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)

            fun persistFx() {
                prefs.edit()
                    .putInt("fx_bass", bassStrength)
                    .putInt("fx_virt", virtualizerStrength)
                    .putInt("fx_loud", loudnessGainMb)
                    .putBoolean("eq_enabled", eqEnabled)
                    .apply()
                sendEqOnly()
            }

            val fxRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)).apply {
                    bottomMargin = dp(8)
                }
            }

            val bassBtn = Button(this@MainActivity).apply {
                isAllCaps = false
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(4) }
                fun sync() {
                    text = if (bassStrength > 0) "Bass ${bassStrength / 10}%" else "Bass Off"
                    background = pillDrawable(if (bassStrength > 0) colorYellow else colorSurface, if (bassStrength > 0) colorYellow else colorWhite)
                    setTextColor(if (bassStrength > 0) colorBlack else colorWhite)
                }
                sync()
                setOnClickListener {
                    bassStrength = when (bassStrength) { 0 -> 500; 500 -> 1000; else -> 0 }
                    sync(); persistFx()
                }
            }

            val virtBtn = Button(this@MainActivity).apply {
                isAllCaps = false
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(4) }
                fun sync() {
                    text = if (virtualizerStrength > 0) "3D ${virtualizerStrength / 10}%" else "3D Off"
                    background = pillDrawable(if (virtualizerStrength > 0) colorYellow else colorSurface, if (virtualizerStrength > 0) colorYellow else colorWhite)
                    setTextColor(if (virtualizerStrength > 0) colorBlack else colorWhite)
                }
                sync()
                setOnClickListener {
                    virtualizerStrength = when (virtualizerStrength) { 0 -> 350; 350 -> 800; else -> 0 }
                    sync(); persistFx()
                }
            }

            val loudBtn = Button(this@MainActivity).apply {
                isAllCaps = false
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(4) }
                fun sync() {
                    text = if (loudnessGainMb > 0) "+${loudnessGainMb / 100}dB" else "Boost Off"
                    background = pillDrawable(if (loudnessGainMb > 0) colorYellow else colorSurface, if (loudnessGainMb > 0) colorYellow else colorWhite)
                    setTextColor(if (loudnessGainMb > 0) colorBlack else colorWhite)
                }
                sync()
                setOnClickListener {
                    loudnessGainMb = when (loudnessGainMb) { 0 -> 600; 600 -> 1200; else -> 0 }
                    sync(); persistFx()
                }
            }

            bypassBtn = Button(this@MainActivity).apply {
                isAllCaps = false
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.9f)
                fun sync() {
                    text = if (eqEnabled) "EQ ON" else "Bypass"
                    background = pillDrawable(if (eqEnabled) colorGreen else colorSurface2, if (eqEnabled) colorGreen else colorMuted)
                    setTextColor(if (eqEnabled) colorBlack else colorMuted)
                }
                sync()
                setOnClickListener {
                    eqEnabled = !eqEnabled
                    sync(); persistFx()
                    sendEqEnabledState()
                }
            }

            fxRow.addView(bassBtn)
            fxRow.addView(virtBtn)
            fxRow.addView(loudBtn)
            fxRow.addView(bypassBtn)

            val presetRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardDrawable(colorSurface, colorYellow)
                setPadding(dp(8), dp(2), dp(6), dp(2))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply {
                    bottomMargin = dp(8)
                }
            }

            presetSpinner = Spinner(this@MainActivity).apply {
                background = null
                setPopupBackgroundDrawable(ColorDrawable(colorSurface))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            }
            dropdownArrow = TextView(this@MainActivity).apply {
                text = "▾"
                textSize = 16f
                setTextColor(colorYellow)
                setPadding(dp(4), 0, dp(6), 0)
            }
            val saveBtn = Button(this@MainActivity).apply {
                text = "Save"
                textSize = 11f
                isAllCaps = false
                background = pillDrawable(colorBlack, colorYellow)
                setTextColor(colorYellow)
                layoutParams = LinearLayout.LayoutParams(dp(52), dp(30)).apply { marginEnd = dp(4) }
                setOnClickListener { showSavePresetDialog() }
            }
            val resetBtn = Button(this@MainActivity).apply {
                text = "Reset"
                textSize = 11f
                isAllCaps = false
                background = pillDrawable(colorBlack, colorGreen)
                setTextColor(colorGreen)
                layoutParams = LinearLayout.LayoutParams(dp(54), dp(30)).apply { marginEnd = dp(4) }
                setOnClickListener { resetBandsToFlat() }
            }
            deleteCustomBtn = Button(this@MainActivity).apply {
                text = "حذف"
                textSize = 11f
                isAllCaps = false
                background = pillDrawable(colorBlack, colorYellow)
                setTextColor(colorYellow)
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(30))
                setOnClickListener {
                    val selected = presets.find { it.name == activePresetName }
                    if (selected != null && selected.isCustom && selected.name != "Custom") {
                        confirmDeleteCustomPreset(selected.name)
                    }
                }
            }
            presetRow.addView(presetSpinner)
            presetRow.addView(dropdownArrow)
            presetRow.addView(saveBtn)
            presetRow.addView(resetBtn)
            presetRow.addView(deleteCustomBtn)

            val presetsScroll = ScrollView(this@MainActivity).apply {
                isVerticalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(104)).apply {
                    bottomMargin = dp(8)
                }
            }
            presetsGridContainer = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            presetsScroll.addView(presetsGridContainer)

            val eqScroll = ScrollView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            }
            val eqGrid = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = cardDrawable(colorSurface, colorWhite)
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }

            for (i in bandLabels.indices) {
                val bandColor = if (i < 4) colorYellow else colorGreen
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = cardDrawable(colorBlack, Color.parseColor("#242424"))
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply {
                        bottomMargin = dp(6)
                    }
                }

                val freqTv = TextView(this@MainActivity).apply {
                    text = "${bandLabels[i]} Hz"
                    textSize = 13f
                    setTextColor(bandColor)
                    layoutParams = LinearLayout.LayoutParams(dp(74), LinearLayout.LayoutParams.WRAP_CONTENT)
                }

                val dbTv = TextView(this@MainActivity).apply {
                    text = formatDb(bandDbValues[i]) + " dB"
                    textSize = 12.5f
                    gravity = Gravity.CENTER
                    setTextColor(colorWhite)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }

                val downBtn = Button(this@MainActivity).apply {
                    text = "▼"
                    textSize = 13f
                    background = pillDrawable(colorSurface2, bandColor)
                    setTextColor(bandColor)
                    layoutParams = LinearLayout.LayoutParams(dp(56), dp(34)).apply { marginEnd = dp(8) }
                    setOnClickListener { stepBand(i, -0.5f) }
                }

                val upBtn = Button(this@MainActivity).apply {
                    text = "▲"
                    textSize = 13f
                    background = pillDrawable(colorSurface2, bandColor)
                    setTextColor(bandColor)
                    layoutParams = LinearLayout.LayoutParams(dp(56), dp(34))
                    setOnClickListener { stepBand(i, +0.5f) }
                }

                row.addView(freqTv)
                row.addView(dbTv)
                row.addView(downBtn)
                row.addView(upBtn)
                eqGrid.addView(row)
                valueTexts.add(dbTv)
            }

            eqScroll.addView(eqGrid)

            addView(fxRow)
            addView(presetRow)
            addView(presetsScroll)
            addView(eqScroll)
        }

    private fun buildMiniPlayer(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = cardDrawable(colorSurface2, colorGreen)
        setPadding(dp(12), dp(8), dp(10), dp(8))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(64)).apply {
            topMargin = dp(8)
        }
        setOnClickListener { openNowPlaying() }

        val badge = ImageView(this@MainActivity).apply {
            setImageResource(R.drawable.ic_abogad_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) }
        }

        val infoCol = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        }
        miniTitleTv = TextView(this@MainActivity).apply {
            text = "اختر أغنية للتشغيل"
            textSize = 13.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(colorWhite)
        }
        miniSubTv = TextView(this@MainActivity).apply {
            text = "Ready"
            textSize = 11f
            maxLines = 1
            setTextColor(colorGreen)
        }
        infoCol.addView(miniTitleTv)
        infoCol.addView(miniSubTv)

        miniPlayPauseBtn = Button(this@MainActivity).apply {
            text = "▶"
            textSize = 14f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(colorGreen)
            }
            setTextColor(colorBlack)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(6) }
            setOnClickListener { togglePlayPause() }
        }

        val eqQuickBtn = Button(this@MainActivity).apply {
            text = "EQ"
            textSize = 11f
            isAllCaps = false
            background = pillDrawable(colorBlack, colorYellow)
            setTextColor(colorYellow)
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(36))
            setOnClickListener { switchTab(2) }
        }

        addView(badge)
        addView(infoCol)
        addView(miniPlayPauseBtn)
        addView(eqQuickBtn)
    }

    private fun buildNowPlayingOverlay(): FrameLayout = FrameLayout(this).apply {
        visibility = View.GONE
        setBackgroundColor(Color.parseColor("#E6000000"))
        isClickable = true
        isFocusable = true

        val panel = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                setColor(colorSurface)
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), colorGreen)
            }
            setPadding(dp(18), dp(20), dp(18), dp(22))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply {
                leftMargin = dp(12)
                rightMargin = dp(12)
            }
        }

        val topBar = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)).apply {
                bottomMargin = dp(12)
            }
        }

        val closeBtn = Button(this@MainActivity).apply {
            text = "▼ إغلاق"
            textSize = 12f
            isAllCaps = false
            background = pillDrawable(colorBlack, colorWhite)
            setTextColor(colorWhite)
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(34))
            setOnClickListener { nowPlayingOverlay.visibility = View.GONE }
        }

        val stopBtn = Button(this@MainActivity).apply {
            text = "إيقاف"
            textSize = 11.5f
            isAllCaps = false
            background = pillDrawable(colorBlack, colorYellow)
            setTextColor(colorYellow)
            layoutParams = LinearLayout.LayoutParams(dp(68), dp(34)).apply { marginEnd = dp(6) }
            setOnClickListener {
                sendServiceAction(PlayerEqService.ACTION_STOP)
                isPlayingState = false
                currentPosMs = 0
                syncSeekUi()
                updatePlayerLabels(npTitleTv.text.toString(), "Stopped")
            }
        }

        val eqBtn = Button(this@MainActivity).apply {
            text = "المُعدّلات"
            textSize = 11.5f
            isAllCaps = false
            background = pillDrawable(colorBlack, colorGreen)
            setTextColor(colorGreen)
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(34))
            setOnClickListener {
                nowPlayingOverlay.visibility = View.GONE
                switchTab(2)
            }
        }

        val spacer = View(this@MainActivity).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }
        topBar.addView(closeBtn)
        topBar.addView(spacer)
        topBar.addView(stopBtn)
        topBar.addView(eqBtn)

        val disc = ImageView(this@MainActivity).apply {
            setImageResource(R.drawable.ic_abogad_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(168), dp(168)).apply { bottomMargin = dp(14) }
        }

        npTitleTv = TextView(this@MainActivity).apply {
            text = "اختر أغنية"
            textSize = 17f
            maxLines = 2
            gravity = Gravity.CENTER
            setTextColor(colorWhite)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(4)
            }
        }

        npStatusTv = TextView(this@MainActivity).apply {
            text = "Ready"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(colorGreen)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        }

        npSeekBar = SeekBar(this@MainActivity).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(colorYellow)
            thumbTintList = ColorStateList.valueOf(colorGreen)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(32))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && currentDurMs > 0) {
                        val target = ((progress / 1000f) * currentDurMs).toInt()
                        npElapsedTv.text = formatTime(target)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) { isSeekingUser = true }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    val prog = seekBar?.progress ?: 0
                    if (currentDurMs > 0) {
                        val target = ((prog / 1000f) * currentDurMs).toInt()
                        currentPosMs = target
                        sendSeekTo(target)
                    }
                    isSeekingUser = false
                }
            })
        }

        val timeRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            }
        }
        npElapsedTv = TextView(this@MainActivity).apply {
            text = "00:00"
            textSize = 12f
            setTextColor(colorWhite)
        }
        val timeSpacer = View(this@MainActivity).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }
        npDurationTv = TextView(this@MainActivity).apply {
            text = "00:00"
            textSize = 12f
            setTextColor(colorMuted)
        }
        timeRow.addView(npElapsedTv)
        timeRow.addView(timeSpacer)
        timeRow.addView(npDurationTv)

        val seekStepRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)).apply {
                bottomMargin = dp(12)
            }
        }
        val back10Btn = Button(this@MainActivity).apply {
            text = "-10s"
            textSize = 12f
            isAllCaps = false
            background = pillDrawable(colorBlack, colorYellow)
            setTextColor(colorYellow)
            layoutParams = LinearLayout.LayoutParams(dp(78), dp(34)).apply { marginEnd = dp(14) }
            setOnClickListener { sendSeekBy(-10_000) }
        }
        val fwd10Btn = Button(this@MainActivity).apply {
            text = "+10s"
            textSize = 12f
            isAllCaps = false
            background = pillDrawable(colorBlack, colorYellow)
            setTextColor(colorYellow)
            layoutParams = LinearLayout.LayoutParams(dp(78), dp(34))
            setOnClickListener { sendSeekBy(+10_000) }
        }
        seekStepRow.addView(back10Btn)
        seekStepRow.addView(fwd10Btn)

        val controlsRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(74)).apply {
                bottomMargin = dp(10)
            }
        }

        val prevBtn = Button(this@MainActivity).apply {
            text = "⏮"
            textSize = 20f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(colorBlack)
                setStroke(dp(1), colorWhite)
            }
            setTextColor(colorWhite)
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginEnd = dp(16) }
            setOnClickListener { sendServiceAction(PlayerEqService.ACTION_PREV) }
        }

        npPlayPauseBtn = Button(this@MainActivity).apply {
            text = "▶"
            textSize = 24f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(colorYellow)
            }
            setTextColor(colorBlack)
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(72)).apply { marginEnd = dp(16) }
            setOnClickListener { togglePlayPause() }
        }

        val nextBtn = Button(this@MainActivity).apply {
            text = "⏭"
            textSize = 20f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(colorBlack)
                setStroke(dp(1), colorWhite)
            }
            setTextColor(colorWhite)
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
            setOnClickListener { sendServiceAction(PlayerEqService.ACTION_NEXT) }
        }

        controlsRow.addView(prevBtn)
        controlsRow.addView(npPlayPauseBtn)
        controlsRow.addView(nextBtn)

        val extrasRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        npShuffleBtn = Button(this@MainActivity).apply {
            text = "عشوائي: Off"
            textSize = 11.5f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(dp(116), dp(34)).apply { marginEnd = dp(10) }
            setOnClickListener {
                shuffleEnabled = !shuffleEnabled
                syncShuffleRepeatButtons()
            }
        }
        npRepeatBtn = Button(this@MainActivity).apply {
            text = "تكرار: Off"
            textSize = 11.5f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(dp(116), dp(34))
            setOnClickListener {
                repeatMode = (repeatMode + 1) % 3
                syncShuffleRepeatButtons()
            }
        }
        syncShuffleRepeatButtons()
        extrasRow.addView(npShuffleBtn)
        extrasRow.addView(npRepeatBtn)

        panel.addView(topBar)
        panel.addView(disc)
        panel.addView(npTitleTv)
        panel.addView(npStatusTv)
        panel.addView(npSeekBar)
        panel.addView(timeRow)
        panel.addView(seekStepRow)
        panel.addView(controlsRow)
        panel.addView(extrasRow)
        addView(panel)
    }

    private fun syncShuffleRepeatButtons() {
        npShuffleBtn.text = if (shuffleEnabled) "عشوائي: ON" else "عشوائي: Off"
        npShuffleBtn.background = pillDrawable(if (shuffleEnabled) colorGreen else colorBlack, if (shuffleEnabled) colorGreen else colorWhite)
        npShuffleBtn.setTextColor(if (shuffleEnabled) colorBlack else colorWhite)

        val label = when (repeatMode) {
            1 -> "تكرار: الكل"
            2 -> "تكرار: واحدة"
            else -> "تكرار: Off"
        }
        npRepeatBtn.text = label
        val active = repeatMode != 0
        npRepeatBtn.background = pillDrawable(if (active) colorYellow else colorBlack, if (active) colorYellow else colorWhite)
        npRepeatBtn.setTextColor(if (active) colorBlack else colorWhite)
    }

    private fun syncSeekUi() {
        npElapsedTv.text = formatTime(currentPosMs)
        npDurationTv.text = formatTime(currentDurMs)
        npSeekBar.progress = if (currentDurMs > 0) ((currentPosMs.toFloat() / currentDurMs) * 1000f).toInt().coerceIn(0, 1000) else 0
    }

    private fun formatTime(ms: Int): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        val mins = totalSec / 60
        val secs = totalSec % 60
        return String.format(Locale.US, "%02d:%02d", mins, secs)
    }

    private fun openNowPlaying() {
        syncSeekUi()
        nowPlayingOverlay.visibility = View.VISIBLE
    }

    private fun togglePlayPause() {
        if (allTracks.isEmpty()) loadTracksFromDevice()
        if (!isPlayingState && allTracks.isNotEmpty()) {
            startPlaylistService(activePlaylist.ifEmpty { allTracks }, currentTrackIndex)
        } else {
            sendServiceAction(PlayerEqService.ACTION_TOGGLE_PAUSE)
            isPlayingState = !isPlayingState
            syncPlayPauseIcons()
            miniSubTv.text = if (isPlayingState) "Playing" else "Paused"
            npStatusTv.text = if (isPlayingState) "Playing" else "Paused"
        }
    }

    private fun syncPlayPauseIcons() {
        val symbol = if (isPlayingState) "❚❚" else "▶"
        miniPlayPauseBtn.text = symbol
        npPlayPauseBtn.text = symbol
    }

    private fun updatePlayerLabels(title: String, status: String) {
        miniTitleTv.text = title
        miniSubTv.text = status
        npTitleTv.text = title
        npStatusTv.text = status
        syncPlayPauseIcons()
    }

    private fun switchTab(tabIndex: Int) {
        currentTab = tabIndex
        songsPage.visibility = if (tabIndex == 0) View.VISIBLE else View.GONE
        foldersPage.visibility = if (tabIndex == 1) View.VISIBLE else View.GONE
        eqPage.visibility = if (tabIndex == 2) View.VISIBLE else View.GONE

        fun styleTab(btn: Button, active: Boolean, activeColor: Int) {
            btn.background = pillDrawable(if (active) activeColor else colorSurface, if (active) activeColor else colorWhite)
            btn.setTextColor(if (active) colorBlack else colorWhite)
        }
        styleTab(songsTabBtn, tabIndex == 0, colorGreen)
        styleTab(foldersTabBtn, tabIndex == 1, colorYellow)
        styleTab(eqTabBtn, tabIndex == 2, colorYellow)

        if (tabIndex == 1) renderFoldersView()
    }

    override fun onStart() {
        super.onStart()
        if (!stateReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(PlayerEqService.ACTION_STATE_CHANGED)
                addAction(PlayerEqService.ACTION_PROGRESS_TICK)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(stateReceiver, filter)
            }
            stateReceiverRegistered = true
        }
        fallbackHandler.removeCallbacks(fallbackTickRunnable)
        fallbackHandler.postDelayed(fallbackTickRunnable, 500)
    }

    override fun onStop() {
        fallbackHandler.removeCallbacks(fallbackTickRunnable)
        if (stateReceiverRegistered) {
            try { unregisterReceiver(stateReceiver) } catch (_: Exception) {}
            stateReceiverRegistered = false
        }
        super.onStop()
    }

    private fun loadTracksFromDevice() {
        val list = mutableListOf<AudioTrackItem>()
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        val projection = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.DURATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection.add(MediaStore.Audio.Media.RELATIVE_PATH)
        } else {
            @Suppress("DEPRECATION")
            projection.add(MediaStore.Audio.Media.DATA)
        }
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        try {
            contentResolver.query(collection, projection.toTypedArray(), selection, null, "${MediaStore.Audio.Media.TITLE} ASC")?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val durCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH) else -1
                @Suppress("DEPRECATION")
                val dataCol = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) cursor.getColumnIndex(MediaStore.Audio.Media.DATA) else -1

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val title = cursor.getString(titleCol) ?: "Audio $id"
                    val dur = if (durCol >= 0) cursor.getLong(durCol) else 0L
                    val uri = Uri.withAppendedPath(collection, id.toString()).toString()
                    val folderPath = when {
                        relPathCol >= 0 -> (cursor.getString(relPathCol) ?: "Music/").trim('/')
                        dataCol >= 0 -> File(cursor.getString(dataCol) ?: "").parent ?: "Music"
                        else -> "Music"
                    }
                    val folderName = folderPath.substringAfterLast('/').ifEmpty { "Music" }
                    list.add(AudioTrackItem(title, uri, folderPath, folderName, dur))
                }
            }
        } catch (_: Exception) {}

        allTracks = list
        if (activePlaylist.isEmpty()) activePlaylist = allTracks

        folderGroups = allTracks
            .groupBy { it.folderPath }
            .map { (path, items) -> FolderGroup(path, items.firstOrNull()?.folderName ?: path.substringAfterLast('/'), items) }
            .sortedByDescending { it.tracks.size }

        applyTrackFilter(searchInput.text?.toString().orEmpty())
        if (allTracks.isNotEmpty() && miniTitleTv.text == "اختر أغنية للتشغيل") {
            currentDurMs = allTracks[0].durationMs.toInt()
            updatePlayerLabels(allTracks[0].title, "Ready")
            syncSeekUi()
        }
    }

    private fun applyTrackFilter(query: String) {
        val q = query.trim().lowercase()
        filteredTracks = if (q.isEmpty()) allTracks else allTracks.filter { it.title.lowercase().contains(q) }
        tracksCountTv.text = "${filteredTracks.size} أغنية"
        renderTracksList()
    }

    private fun renderTracksList() {
        tracksListContainer.removeAllViews()
        if (filteredTracks.isEmpty()) {
            tracksListContainer.addView(TextView(this).apply {
                text = "لا توجد أغاني مطابقة أو لم يتم منح صلاحية الصوت"
                textSize = 13f
                setTextColor(colorYellow)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(24), dp(12), dp(24))
            })
            return
        }

        val currentUri = activePlaylist.getOrNull(currentTrackIndex)?.uri
        filteredTracks.forEach { item ->
            val isCurrent = item.uri == currentUri
            val sub = if (item.durationMs > 0) "${item.folderName} • ${formatTime(item.durationMs.toInt())}" else item.folderName
            val row = Button(this).apply {
                text = (if (isCurrent) "▶  " else "") + "${item.title}\n$sub"
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                maxLines = 2
                textSize = 12.5f
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = cardDrawable(
                    if (isCurrent) Color.parseColor("#14532D") else colorSurface,
                    if (isCurrent) colorGreen else Color.parseColor("#2A2A2A")
                )
                setTextColor(if (isCurrent) colorGreen else colorWhite)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(54)).apply {
                    bottomMargin = dp(6)
                }
                setOnClickListener {
                    val idx = allTracks.indexOfFirst { it.uri == item.uri }.coerceAtLeast(0)
                    activePlaylist = allTracks
                    currentTrackIndex = idx
                    startPlaylistService(activePlaylist, idx)
                    renderTracksList()
                }
            }
            tracksListContainer.addView(row)
        }
    }

    private fun renderFoldersView() {
        foldersListContainer.removeAllViews()
        val chosen = selectedFolder
        if (chosen == null) {
            folderBackBtn.visibility = View.GONE
            folderPlayAllBtn.visibility = View.GONE
            foldersHeaderTv.text = "المجلدات (${folderGroups.size})"
            if (folderGroups.isEmpty()) {
                foldersListContainer.addView(TextView(this).apply {
                    text = "لا توجد مجلدات صوتية"
                    setTextColor(colorYellow)
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(24), dp(12), dp(24))
                })
                return
            }
            folderGroups.forEach { group ->
                val card = Button(this).apply {
                    text = "📁  ${group.name} (${group.tracks.size} مسار)\n${group.path}"
                    isAllCaps = false
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    maxLines = 2
                    textSize = 12.5f
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    background = cardDrawable(colorSurface, Color.parseColor("#2A2A2A"))
                    setTextColor(colorWhite)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(58)).apply {
                        bottomMargin = dp(6)
                    }
                    setOnClickListener {
                        selectedFolder = group
                        renderFoldersView()
                    }
                }
                foldersListContainer.addView(card)
            }
        } else {
            folderBackBtn.visibility = View.VISIBLE
            folderPlayAllBtn.visibility = View.VISIBLE
            foldersHeaderTv.text = "${chosen.name} (${chosen.tracks.size})"
            chosen.tracks.forEachIndexed { idx, item ->
                val row = Button(this).apply {
                    text = "♪  ${item.title}"
                    isAllCaps = false
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    maxLines = 1
                    textSize = 13f
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    background = cardDrawable(colorSurface, colorGreen)
                    setTextColor(colorWhite)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply {
                        bottomMargin = dp(6)
                    }
                    setOnClickListener {
                        activePlaylist = chosen.tracks
                        currentTrackIndex = idx
                        startPlaylistService(activePlaylist, idx)
                    }
                }
                foldersListContainer.addView(row)
            }
        }
    }

    private fun startPlaylistService(playlist: List<AudioTrackItem>, index: Int) {
        if (playlist.isEmpty()) return
        val workingList = if (shuffleEnabled) playlist.shuffled() else playlist
        val safeIdx = index.coerceIn(0, workingList.lastIndex)
        activePlaylist = workingList
        currentTrackIndex = safeIdx

        val intent = Intent(this, PlayerEqService::class.java).apply {
            action = PlayerEqService.ACTION_PLAY_LIST
            putStringArrayListExtra(PlayerEqService.EXTRA_PLAYLIST, ArrayList(workingList.map { it.uri }))
            putExtra(PlayerEqService.EXTRA_INDEX, safeIdx)
            putExtra(PlayerEqService.EXTRA_BANDS_DB, if (eqEnabled) bandDbValues else FloatArray(10) { 0f })
            putExtra(PlayerEqService.EXTRA_BASS, if (eqEnabled) bassStrength else 0)
            putExtra(PlayerEqService.EXTRA_VIRT, if (eqEnabled) virtualizerStrength else 0)
            putExtra(PlayerEqService.EXTRA_LOUD, if (eqEnabled) loudnessGainMb else 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)

        isPlayingState = true
        val track = workingList[safeIdx]
        currentPosMs = 0
        currentDurMs = track.durationMs.toInt()
        syncSeekUi()
        updatePlayerLabels(track.title, "Playing")
    }

    private fun sendEqOnly() {
        val intent = Intent(this, PlayerEqService::class.java).apply {
            action = PlayerEqService.ACTION_APPLY_EQ
            putExtra(PlayerEqService.EXTRA_BANDS_DB, if (eqEnabled) bandDbValues else FloatArray(10) { 0f })
            putExtra(PlayerEqService.EXTRA_BASS, if (eqEnabled) bassStrength else 0)
            putExtra(PlayerEqService.EXTRA_VIRT, if (eqEnabled) virtualizerStrength else 0)
            putExtra(PlayerEqService.EXTRA_LOUD, if (eqEnabled) loudnessGainMb else 0)
        }
        try { startService(intent) } catch (_: Exception) {}
    }

    private fun sendEqEnabledState() {
        val intent = Intent(this, PlayerEqService::class.java).apply {
            action = PlayerEqService.ACTION_SET_EQ_ENABLED
            putExtra(PlayerEqService.EXTRA_EQ_ENABLED, eqEnabled)
        }
        try { startService(intent) } catch (_: Exception) {}
    }

    private fun sendSeekTo(posMs: Int) {
        val intent = Intent(this, PlayerEqService::class.java).apply {
            action = PlayerEqService.ACTION_SEEK_TO
            putExtra(PlayerEqService.EXTRA_SEEK_MS, posMs)
        }
        try { startService(intent) } catch (_: Exception) {}
    }

    private fun sendSeekBy(deltaMs: Int) {
        val intent = Intent(this, PlayerEqService::class.java).apply {
            action = PlayerEqService.ACTION_SEEK_BY
            putExtra(PlayerEqService.EXTRA_DELTA_MS, deltaMs)
        }
        try { startService(intent) } catch (_: Exception) {}
    }

    private fun sendServiceAction(actionName: String) {
        val intent = Intent(this, PlayerEqService::class.java).apply { action = actionName }
        try { startService(intent) } catch (_: Exception) {}
    }

    private fun requestAudioAndNotificationPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) perms.add(Manifest.permission.READ_MEDIA_AUDIO)
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) perms.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (perms.isNotEmpty()) ActivityCompat.requestPermissions(this, perms.toTypedArray(), 2001)
    }

    private fun stepBand(index: Int, deltaDb: Float) {
        val nextDb = (bandDbValues[index] + deltaDb).coerceIn(-12f, 12f)
        bandDbValues[index] = nextDb
        valueTexts[index].text = formatDb(nextDb) + " dB"
        saveBands(bandDbValues)
        saveCustomBandProfile(bandDbValues)
        sendEqOnly()
    }

    private fun resetBandsToFlat() {
        for (i in 0 until 10) {
            bandDbValues[i] = 0f
            valueTexts[i].text = formatDb(0f) + " dB"
        }
        activePresetName = "Flat"
        getSharedPreferences("abogad_player_eq_prefs", Context.MODE_PRIVATE).edit().putString("active_preset", "Flat").apply()
        saveBands(bandDbValues)
        refreshPresetControls()
        sendEqOnly()
    }

    private fun saveCustomBandProfile(bands: FloatArray) {
        val list = bands.toList()
        getSharedPreferences("abogad_player_eq_prefs", Context.MODE_PRIVATE)
            .edit().putString("custom_bands_csv", list.joinToString(",") { formatDb(it) })
            .putString("active_preset", "Custom").apply()
        val idx = presets.indexOfFirst { it.name == "Custom" }
        val customPreset = EqPreset10("Custom", list, isCustom = true)
        if (idx >= 0) presets[idx] = customPreset else presets.add(0, customPreset)
        if (activePresetName != "Custom") {
            activePresetName = "Custom"
            refreshPresetControls()
        } else {
            refreshPresetButtonStyles()
        }
    }

    private fun showSavePresetDialog() {
        val input = EditText(this).apply {
            hint = "Preset name"
            setTextColor(colorWhite)
            setHintTextColor(colorYellow)
        }
        AlertDialog.Builder(this)
            .setTitle("Save Preset")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "My EQ" }
                val bands = bandDbValues.toList()
                val idx = presets.indexOfFirst { it.name.equals(name, ignoreCase = true) }
                val item = EqPreset10(name, bands, isCustom = true)
                if (idx >= 0) presets[idx] = item else presets.add(0, item)
                saveCustomPresets(presets.filter { it.isCustom && it.name != "Custom" })
                activePresetName = name
                getSharedPreferences("abogad_player_eq_prefs", Context.MODE_PRIVATE).edit().putString("active_preset", name).apply()
                saveBands(bands)
                refreshPresetControls()
                sendEqOnly()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDeleteCustomPreset(name: String) {
        AlertDialog.Builder(this)
            .setTitle("Delete Preset")
            .setMessage("Delete \"$name\"?")
            .setPositiveButton("Delete") { _, _ ->
                presets.removeAll { it.isCustom && it.name == name }
                saveCustomPresets(presets.filter { it.isCustom && it.name != "Custom" })
                if (activePresetName == name) activePresetName = presets.firstOrNull()?.name
                refreshPresetControls()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshPresetControls() {
        isUpdatingUi = true
        val names = presets.map { if (it.isCustom) "${it.name} ★" else it.name }
        presetSpinner.adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, names) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(colorWhite)
                v.textSize = 13f
                return v
            }
            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getDropDownView(position, convertView, parent) as TextView
                v.setBackgroundColor(colorSurface)
                v.setTextColor(colorWhite)
                v.setPadding(dp(12), dp(10), dp(12), dp(10))
                return v
            }
        }
        val idx = presets.indexOfFirst { it.name == activePresetName }.coerceAtLeast(0)
        presetSpinner.setSelection(idx, false)
        val current = presets.getOrNull(idx)
        deleteCustomBtn.visibility = if (current != null && current.isCustom && current.name != "Custom") View.VISIBLE else View.GONE
        dropdownArrow.visibility = if (presets.size > 1) View.VISIBLE else View.GONE
        presetSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val p = presets.getOrNull(position) ?: return
                deleteCustomBtn.visibility = if (p.isCustom && p.name != "Custom") View.VISIBLE else View.GONE
                if (!isUpdatingUi) selectPreset(p)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        isUpdatingUi = false

        presetsGridContainer.removeAllViews()
        presetButtons.clear()
        var row: LinearLayout? = null
        presets.forEachIndexed { index, preset ->
            if (index % 2 == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(5)
                    }
                }
                presetsGridContainer.addView(row)
            }
            val btn = Button(this).apply {
                text = if (preset.isCustom) "${preset.name} ★" else preset.name
                isAllCaps = false
                textSize = 11.5f
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f).apply { if (index % 2 == 0) marginEnd = dp(6) }
                setOnClickListener { selectPreset(preset) }
            }
            presetButtons.add(preset.name to btn)
            row?.addView(btn)
        }
        refreshPresetButtonStyles()
    }

    private fun refreshPresetButtonStyles() {
        presetButtons.forEach { (name, btn) ->
            if (name == activePresetName) {
                btn.background = pillDrawable(colorGreen, colorGreen)
                btn.setTextColor(colorBlack)
            } else {
                btn.background = pillDrawable(colorSurface, colorWhite)
                btn.setTextColor(colorWhite)
            }
        }
    }

    private fun selectPreset(preset: EqPreset10) {
        activePresetName = preset.name
        getSharedPreferences("abogad_player_eq_prefs", Context.MODE_PRIVATE).edit().putString("active_preset", preset.name).apply()
        for (i in bandLabels.indices) {
            val db = preset.bandsDb.getOrElse(i) { 0f }.coerceIn(-12f, 12f)
            bandDbValues[i] = db
            if (i < valueTexts.size) valueTexts[i].text = formatDb(db) + " dB"
        }
        saveBands(preset.bandsDb)
        refreshPresetControls()
        sendEqOnly()
    }

    private fun saveBands(bands: List<Float>) {
        getSharedPreferences("abogad_player_eq_prefs", Context.MODE_PRIVATE)
            .edit().putString("bands_csv", bands.joinToString(",") { formatDb(it) }).apply()
    }

    private fun saveBands(bands: FloatArray) = saveBands(bands.toList())

    private fun loadSavedBands(): List<Float>? {
        val csv = getSharedPreferences("abogad_player_eq_prefs", Context.MODE_PRIVATE).getString("bands_csv", null) ?: return null
        val parts = csv.split(",")
        if (parts.size != bandLabels.size) return null
        return parts.mapNotNull { it.toFloatOrNull() }.takeIf { it.size == bandLabels.size }
    }

    private fun saveCustomPresets(customs: List<EqPreset10>) {
        val arr = JSONArray()
        customs.forEach { p ->
            arr.put(JSONObject().apply {
                put("name", p.name)
                put("bandsDb", JSONArray(p.bandsDb))
            })
        }
        getSharedPreferences("abogad_player_eq_prefs", Context.MODE_PRIVATE).edit().putString("custom_presets_json", arr.toString()).apply()
    }

    private fun loadAllPresets(): List<EqPreset10> {
        val prefs = getSharedPreferences("abogad_player_eq_prefs", Context.MODE_PRIVATE)
        val customs = mutableListOf<EqPreset10>()
        prefs.getString("custom_bands_csv", null)?.split(",")?.mapNotNull { it.toFloatOrNull() }?.let {
            if (it.size == bandLabels.size) customs.add(EqPreset10("Custom", it, isCustom = true))
        }
        prefs.getString("custom_presets_json", null)?.let { raw ->
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val name = obj.optString("name", "Custom ${i + 1}")
                    val bandsArr = obj.optJSONArray("bandsDb") ?: continue
                    val bands = List(bandLabels.size) { idx -> bandsArr.optDouble(idx, 0.0).toFloat() }
                    if (!name.equals("Custom", ignoreCase = true)) customs.add(EqPreset10(name, bands, isCustom = true))
                }
            } catch (_: Exception) {}
        }
        return customs + defaultPresets()
    }

    private fun defaultPresets() = listOf(
        EqPreset10("Flat", List(10) { 0f }),
        EqPreset10("Cinema Warm", listOf(5f, 4.5f, 3f, 1.5f, 0.5f, 0f, 0.5f, 1.5f, 2f, 1.5f)),
        EqPreset10("Bass Boost", listOf(7.5f, 6.5f, 5f, 3f, 1f, 0f, 0.5f, 1f, 1.5f, 1f)),
        EqPreset10("Vocal Clarity", listOf(-2f, -1.5f, 0f, 2f, 4.5f, 5.5f, 5f, 3.5f, 2f, 1f)),
        EqPreset10("Rock", listOf(4.5f, 3.5f, 1.5f, -0.5f, -1f, 1f, 3f, 4.5f, 5f, 4.5f)),
        EqPreset10("Night Mode", listOf(2f, 1.5f, 0.5f, 0f, 1.5f, 2f, 1f, -1f, -2.5f, -3.5f)),
        EqPreset10("Treble Crisp", listOf(-2.5f, -1.5f, -0.5f, 0f, 1f, 2.5f, 4f, 5.5f, 6.5f, 7f)),
        EqPreset10("Sub-Bass Punch", listOf(9.5f, 8.5f, 5.5f, 2f, 0f, -0.5f, 0.5f, 1.5f, 2f, 1.5f)),
        EqPreset10("Hip-Hop / Trap", listOf(8f, 7f, 4f, 1f, -0.5f, 1f, 2.5f, 4.5f, 5.5f, 4f)),
        EqPreset10("EDM / Club", listOf(7f, 6f, 3.5f, 0f, -1.5f, 0.5f, 3f, 5f, 6f, 5.5f)),
        EqPreset10("Acoustic / Unplugged", listOf(2f, 2.5f, 2f, 1.5f, 2.5f, 3f, 3.5f, 3f, 2.5f, 2f)),
        EqPreset10("Jazz / Lounge", listOf(3f, 2.5f, 1.5f, 2f, 2.5f, 2f, 2.5f, 3f, 3.5f, 3f)),
        EqPreset10("Classical / Orchestra", listOf(3.5f, 3f, 2f, 1f, 1.5f, 2f, 2.5f, 3.5f, 4.5f, 4f)),
        EqPreset10("Pop / Radio", listOf(2.5f, 3f, 2f, 1f, 2.5f, 4f, 4.5f, 4f, 3.5f, 3f)),
        EqPreset10("Dialogue Boost", listOf(-3f, -2f, -0.5f, 2f, 4.5f, 6f, 6.5f, 5f, 2.5f, 0.5f)),
        EqPreset10("Action Cinema", listOf(8f, 7f, 4.5f, 1.5f, 1f, 2.5f, 3.5f, 4.5f, 5f, 3.5f)),
        EqPreset10("Late Night Soft", listOf(1.5f, 1f, 0.5f, 0f, 1f, 1.5f, 0.5f, -2f, -4f, -5.5f)),
        EqPreset10("Lo-Fi Chill", listOf(4f, 3.5f, 2.5f, 1.5f, 1f, 0.5f, -0.5f, -1.5f, -2.5f, -3.5f))
    )

    private fun pillDrawable(fill: Int, stroke: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = 999f
        setStroke(dp(1), stroke)
    }

    private fun cardDrawable(fill: Int, accent: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(14).toFloat()
        setStroke(dp(1), accent)
    }

    private fun formatDb(db: Float): String = String.format(Locale.US, "%.1f", db)
}
