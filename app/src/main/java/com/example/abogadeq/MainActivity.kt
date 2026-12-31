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
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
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

data class EqPreset10(
    val name: String,
    val bandsDb: List<Float>,
    val isCustom: Boolean = false
)

data class AudioTrackItem(
    val title: String,
    val uri: String
)

class MainActivity : AppCompatActivity() {

    private val bandLabels = listOf(
        "31", "62", "125", "250", "500",
        "1k", "2k", "4k", "8k", "16k"
    )

    private val colorBlack = Color.parseColor("#000000")
    private val colorSurface = Color.parseColor("#111111")
    private val colorWhite = Color.parseColor("#FFFFFF")
    private val colorYellow = Color.parseColor("#FACC15")
    private val colorGreen = Color.parseColor("#22C55E")

    private lateinit var songsTabBtn: Button
    private lateinit var eqTabBtn: Button
    private lateinit var songsPage: LinearLayout
    private lateinit var eqPage: LinearLayout

    private lateinit var searchInput: EditText
    private lateinit var tracksCountTv: TextView
    private lateinit var tracksListContainer: LinearLayout

    private lateinit var trackTitleTv: TextView
    private lateinit var statusTv: TextView
    private lateinit var presetSpinner: Spinner
    private lateinit var dropdownArrow: TextView
    private lateinit var deleteCustomBtn: Button
    private lateinit var presetsGridContainer: LinearLayout

    private val seekBars = mutableListOf<SeekBar>()
    private val valueTexts = mutableListOf<TextView>()
    private val presetButtons = mutableListOf<Pair<String, Button>>()

    private var tracks: List<AudioTrackItem> = emptyList()
    private var filteredTracks: List<AudioTrackItem> = emptyList()
    private var currentTrackIndex = 0
    private var currentTab = 0 // 0 = Songs, 1 = EQ & FX

    private var presets: MutableList<EqPreset10> = mutableListOf()
    private var activePresetName: String? = null
    private var isUpdatingUi = false

    private var bassStrength = 500
    private var virtualizerStrength = 350
    private var loudnessGainMb = 600

    private var stateReceiverRegistered = false
    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == PlayerEqService.ACTION_STATE_CHANGED) {
                val title = intent.getStringExtra(PlayerEqService.EXTRA_TITLE) ?: return
                trackTitleTv.text = title
                statusTv.text = "Playing"
                statusTv.setTextColor(colorGreen)
                renderTracksList()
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
        activePresetName = prefs.getString("active_preset", presets.firstOrNull()?.name)
        bassStrength = prefs.getInt("fx_bass", 500)
        virtualizerStrength = prefs.getInt("fx_virt", 350)
        loudnessGainMb = prefs.getInt("fx_loud", 600)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(26), dp(8), dp(10))
            setBackgroundColor(colorBlack)
        }

        // Top Tabs: Songs | EQ & FX
        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            ).apply { bottomMargin = dp(8) }
        }

        songsTabBtn = Button(this).apply {
            text = "الأغاني"
            textSize = 13f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { switchTab(0) }
        }

        eqTabBtn = Button(this).apply {
            text = "المُعدّلات والمؤثرات"
            textSize = 13f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener { switchTab(1) }
        }

        tabsRow.addView(songsTabBtn)
        tabsRow.addView(eqTabBtn)

        // Page 0: Songs Library
        songsPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardDrawable(colorSurface, colorGreen)
            setPadding(dp(10), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }

        searchInput = EditText(this).apply {
            hint = "ابحث عن أغنية..."
            textSize = 13f
            setTextColor(colorWhite)
            setHintTextColor(Color.parseColor("#9CA3AF"))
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

        val rescanBtn = Button(this).apply {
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

        tracksCountTv = TextView(this).apply {
            text = "0 أغنية"
            textSize = 11.5f
            setTextColor(colorYellow)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }

        val tracksScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        tracksListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        tracksScroll.addView(tracksListContainer)

        songsPage.addView(searchRow)
        songsPage.addView(tracksCountTv)
        songsPage.addView(tracksScroll)

        // Page 1: EQ & FX Studio
        eqPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        // FX row
        val fxRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply { bottomMargin = dp(8) }
        }

        fun persistFx() {
            prefs.edit()
                .putInt("fx_bass", bassStrength)
                .putInt("fx_virt", virtualizerStrength)
                .putInt("fx_loud", loudnessGainMb)
                .apply()
            sendEqOnly()
        }

        val bassBtn = Button(this).apply {
            isAllCaps = false
            textSize = 11.5f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = dp(6)
            }
            fun sync() {
                text = if (bassStrength > 0) "Bass: ${bassStrength / 10}%" else "Bass: Off"
                background = pillDrawable(
                    if (bassStrength > 0) colorYellow else colorSurface,
                    if (bassStrength > 0) colorYellow else colorWhite
                )
                setTextColor(if (bassStrength > 0) colorBlack else colorWhite)
            }
            sync()
            setOnClickListener {
                bassStrength = when (bassStrength) { 0 -> 500; 500 -> 1000; else -> 0 }
                sync()
                persistFx()
            }
        }

        val virtBtn = Button(this).apply {
            isAllCaps = false
            textSize = 11.5f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = dp(6)
            }
            fun sync() {
                text = if (virtualizerStrength > 0) "3D: ${virtualizerStrength / 10}%" else "3D: Off"
                background = pillDrawable(
                    if (virtualizerStrength > 0) colorYellow else colorSurface,
                    if (virtualizerStrength > 0) colorYellow else colorWhite
                )
                setTextColor(if (virtualizerStrength > 0) colorBlack else colorWhite)
            }
            sync()
            setOnClickListener {
                virtualizerStrength = when (virtualizerStrength) { 0 -> 350; 350 -> 800; else -> 0 }
                sync()
                persistFx()
            }
        }

        val loudBtn = Button(this).apply {
            isAllCaps = false
            textSize = 11.5f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            fun sync() {
                text = if (loudnessGainMb > 0) "Boost: +${loudnessGainMb / 100}dB" else "Boost: Off"
                background = pillDrawable(
                    if (loudnessGainMb > 0) colorYellow else colorSurface,
                    if (loudnessGainMb > 0) colorYellow else colorWhite
                )
                setTextColor(if (loudnessGainMb > 0) colorBlack else colorWhite)
            }
            sync()
            setOnClickListener {
                loudnessGainMb = when (loudnessGainMb) { 0 -> 600; 600 -> 1200; else -> 0 }
                sync()
                persistFx()
            }
        }

        fxRow.addView(bassBtn)
        fxRow.addView(virtBtn)
        fxRow.addView(loudBtn)

        // Preset dropdown + Save + Delete
        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardDrawable(colorSurface, colorYellow)
            setPadding(dp(8), dp(2), dp(6), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            ).apply { bottomMargin = dp(8) }
        }

        presetSpinner = Spinner(this).apply {
            background = null
            setPopupBackgroundDrawable(ColorDrawable(colorSurface))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }
        dropdownArrow = TextView(this).apply {
            text = "▾"
            textSize = 16f
            setTextColor(colorYellow)
            setPadding(dp(4), 0, dp(6), 0)
        }
        val saveBtn = Button(this).apply {
            text = "Save"
            textSize = 11f
            isAllCaps = false
            background = pillDrawable(colorBlack, colorYellow)
            setTextColor(colorYellow)
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(30)).apply { marginEnd = dp(4) }
            setOnClickListener { showSavePresetDialog() }
        }
        deleteCustomBtn = Button(this).apply {
            text = "حذف"
            textSize = 11f
            isAllCaps = false
            background = pillDrawable(colorBlack, colorYellow)
            setTextColor(colorYellow)
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(30))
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
        presetRow.addView(deleteCustomBtn)

        // Presets grid
        val presetsScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(116)
            ).apply { bottomMargin = dp(8) }
        }
        presetsGridContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        presetsScroll.addView(presetsGridContainer)

        // 10-band EQ sliders
        val eqContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = cardDrawable(colorSurface, colorWhite)
            setPadding(dp(2), dp(10), dp(2), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        for (i in bandLabels.indices) {
            val bandColor = if (i < 4) colorYellow else colorGreen
            val initialDb = savedBands.getOrElse(i) { 0f }

            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            }

            val upBtn = Button(this).apply {
                text = "▲"
                textSize = 10f
                background = pillDrawable(colorBlack, bandColor)
                setTextColor(bandColor)
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { bottomMargin = dp(3) }
                setOnClickListener { stepBand(i, +0.5f) }
            }

            val valTv = TextView(this).apply {
                text = formatDb(initialDb)
                textSize = 9.5f
                gravity = Gravity.CENTER
                setTextColor(colorWhite)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(18))
            }

            val holder = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            }

            val sb = SeekBar(this).apply {
                max = 240
                progress = dbToProgress(initialDb)
                rotation = -90f
                progressDrawable = wideTrackDrawable(bandColor)
                thumb = wideThumbDrawable(colorWhite, bandColor)
                thumbTintList = ColorStateList.valueOf(colorWhite)
                splitTrack = false
                layoutParams = FrameLayout.LayoutParams(dp(220), dp(72), Gravity.CENTER)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (!fromUser || isUpdatingUi) return
                        val db = progressToDb(progress)
                        valTv.text = formatDb(db)
                        val arr = currentBandsFromUi()
                        saveBands(arr)
                        saveCustomBandProfile(arr)
                        sendEqOnly()
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            holder.addView(sb)

            val downBtn = Button(this).apply {
                text = "▼"
                textSize = 10f
                background = pillDrawable(colorBlack, bandColor)
                setTextColor(bandColor)
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                    topMargin = dp(3)
                    bottomMargin = dp(3)
                }
                setOnClickListener { stepBand(i, -0.5f) }
            }

            val labelTv = TextView(this).apply {
                text = bandLabels[i]
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(colorWhite)
            }

            col.addView(upBtn)
            col.addView(valTv)
            col.addView(holder)
            col.addView(downBtn)
            col.addView(labelTv)

            valueTexts.add(valTv)
            seekBars.add(sb)
            eqContainer.addView(col)
        }

        eqPage.addView(fxRow)
        eqPage.addView(presetRow)
        eqPage.addView(presetsScroll)
        eqPage.addView(eqContainer)

        // Persistent Mini Player Bar at bottom
        val playerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardDrawable(colorSurface, colorGreen)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val topLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        trackTitleTv = TextView(this).apply {
            text = "Pick or scan audio files"
            textSize = 14f
            maxLines = 1
            setTextColor(colorWhite)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        statusTv = TextView(this).apply {
            text = "Ready"
            textSize = 12f
            setTextColor(colorGreen)
        }

        topLine.addView(trackTitleTv)
        topLine.addView(statusTv)

        val transportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(38)
            ).apply { topMargin = dp(6) }
        }

        fun navBtn(label: String, bg: Int, fg: Int, onClick: () -> Unit) = Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            background = pillDrawable(bg, fg)
            setTextColor(fg)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = dp(4)
            }
            setOnClickListener { onClick() }
        }

        transportRow.addView(navBtn("Prev", colorBlack, colorWhite) {
            sendServiceAction(PlayerEqService.ACTION_PREV)
        })
        transportRow.addView(Button(this).apply {
            text = "Play"
            textSize = 12f
            isAllCaps = false
            background = pillDrawable(colorGreen, colorGreen)
            setTextColor(colorBlack)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.2f).apply {
                marginEnd = dp(4)
            }
            setOnClickListener {
                if (tracks.isEmpty()) loadTracksFromDevice()
                if (tracks.isNotEmpty()) {
                    startPlaylistService(currentTrackIndex)
                }
            }
        })
        transportRow.addView(navBtn("Pause", colorBlack, colorYellow) {
            sendServiceAction(PlayerEqService.ACTION_TOGGLE_PAUSE)
        })
        transportRow.addView(navBtn("Next", colorBlack, colorWhite) {
            sendServiceAction(PlayerEqService.ACTION_NEXT)
        })
        transportRow.addView(Button(this).apply {
            text = "Stop"
            textSize = 12f
            isAllCaps = false
            background = pillDrawable(colorBlack, colorYellow)
            setTextColor(colorYellow)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.9f)
            setOnClickListener {
                sendServiceAction(PlayerEqService.ACTION_STOP)
                statusTv.text = "Stopped"
                statusTv.setTextColor(colorYellow)
            }
        })

        playerCard.addView(topLine)
        playerCard.addView(transportRow)

        root.addView(tabsRow)
        root.addView(songsPage)
        root.addView(eqPage)
        root.addView(playerCard)
        setContentView(root)

        switchTab(0)
        refreshPresetControls()
        loadTracksFromDevice()
    }

    private fun switchTab(tabIndex: Int) {
        currentTab = tabIndex
        val isSongs = tabIndex == 0
        songsPage.visibility = if (isSongs) View.VISIBLE else View.GONE
        eqPage.visibility = if (isSongs) View.GONE else View.VISIBLE

        songsTabBtn.background = pillDrawable(
            if (isSongs) colorGreen else colorSurface,
            if (isSongs) colorGreen else colorWhite
        )
        songsTabBtn.setTextColor(if (isSongs) colorBlack else colorWhite)

        eqTabBtn.background = pillDrawable(
            if (!isSongs) colorYellow else colorSurface,
            if (!isSongs) colorYellow else colorWhite
        )
        eqTabBtn.setTextColor(if (!isSongs) colorBlack else colorWhite)
    }

    override fun onStart() {
        super.onStart()
        if (!stateReceiverRegistered) {
            val filter = IntentFilter(PlayerEqService.ACTION_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(stateReceiver, filter)
            }
            stateReceiverRegistered = true
        }
    }

    override fun onStop() {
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
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        try {
            contentResolver.query(collection, projection, selection, null, "${MediaStore.Audio.Media.TITLE} ASC")?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val title = cursor.getString(titleCol) ?: "Audio $id"
                    val uri = Uri.withAppendedPath(collection, id.toString()).toString()
                    list.add(AudioTrackItem(title, uri))
                }
            }
        } catch (_: Exception) {
        }
        tracks = list
        applyTrackFilter(searchInput.text?.toString().orEmpty())
        if (tracks.isNotEmpty() && trackTitleTv.text == "Pick or scan audio files") {
            trackTitleTv.text = tracks[0].title
        }
    }

    private fun applyTrackFilter(query: String) {
        val q = query.trim().lowercase()
        filteredTracks = if (q.isEmpty()) tracks else tracks.filter { it.title.lowercase().contains(q) }
        tracksCountTv.text = "${filteredTracks.size} أغنية"
        renderTracksList()
    }

    private fun renderTracksList() {
        tracksListContainer.removeAllViews()
        if (filteredTracks.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "لا توجد أغاني مطابقة أو لم يتم منح صلاحية الصوت"
                textSize = 13f
                setTextColor(colorYellow)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(24), dp(12), dp(24))
            }
            tracksListContainer.addView(emptyTv)
            return
        }

        val currentUri = tracks.getOrNull(currentTrackIndex)?.uri
        filteredTracks.forEach { item ->
            val isCurrent = item.uri == currentUri
            val row = Button(this).apply {
                text = if (isCurrent) "▶  ${item.title}" else item.title
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                maxLines = 1
                textSize = 13f
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = cardDrawable(
                    if (isCurrent) Color.parseColor("#14532D") else colorSurface,
                    if (isCurrent) colorGreen else Color.parseColor("#2A2A2A")
                )
                setTextColor(if (isCurrent) colorGreen else colorWhite)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(46)
                ).apply { bottomMargin = dp(6) }
                setOnClickListener {
                    val actualIndex = tracks.indexOfFirst { it.uri == item.uri }.coerceAtLeast(0)
                    currentTrackIndex = actualIndex
                    startPlaylistService(actualIndex)
                    renderTracksList()
                }
            }
            tracksListContainer.addView(row)
        }
    }

    private fun startPlaylistService(index: Int) {
        val intent = Intent(this, PlayerEqService::class.java).apply {
            action = PlayerEqService.ACTION_PLAY_LIST
            putStringArrayListExtra(PlayerEqService.EXTRA_PLAYLIST, ArrayList(tracks.map { it.uri }))
            putExtra(PlayerEqService.EXTRA_INDEX, index)
            putExtra(PlayerEqService.EXTRA_BANDS_DB, currentBandsFromUi())
            putExtra(PlayerEqService.EXTRA_BASS, bassStrength)
            putExtra(PlayerEqService.EXTRA_VIRT, virtualizerStrength)
            putExtra(PlayerEqService.EXTRA_LOUD, loudnessGainMb)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        trackTitleTv.text = tracks.getOrNull(index)?.title ?: "Playing"
        statusTv.text = "Playing"
        statusTv.setTextColor(colorGreen)
    }

    private fun sendEqOnly() {
        val intent = Intent(this, PlayerEqService::class.java).apply {
            action = PlayerEqService.ACTION_APPLY_EQ
            putExtra(PlayerEqService.EXTRA_BANDS_DB, currentBandsFromUi())
            putExtra(PlayerEqService.EXTRA_BASS, bassStrength)
            putExtra(PlayerEqService.EXTRA_VIRT, virtualizerStrength)
            putExtra(PlayerEqService.EXTRA_LOUD, loudnessGainMb)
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
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.READ_MEDIA_AUDIO)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
        if (perms.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, perms.toTypedArray(), 2001)
        }
    }

    private fun stepBand(index: Int, deltaDb: Float) {
        val nextDb = (progressToDb(seekBars[index].progress) + deltaDb).coerceIn(-12f, 12f)
        isUpdatingUi = true
        seekBars[index].progress = dbToProgress(nextDb)
        valueTexts[index].text = formatDb(nextDb)
        isUpdatingUi = false
        val arr = currentBandsFromUi()
        saveBands(arr)
        saveCustomBandProfile(arr)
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
                val bands = currentBandsFromUi().toList()
                val idx = presets.indexOfFirst { it.name.equals(name, ignoreCase = true) }
                val item = EqPreset10(name, bands, isCustom = true)
                if (idx >= 0) presets[idx] = item else presets.add(0, item)
                saveCustomPresets(presets.filter { it.isCustom && it.name != "Custom" })
                activePresetName = name
                getSharedPreferences("abogad_player_eq_prefs", Context.MODE_PRIVATE)
                    .edit().putString("active_preset", name).apply()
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
                if (activePresetName == name) {
                    activePresetName = presets.firstOrNull()?.name
                }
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
        deleteCustomBtn.visibility =
            if (current != null && current.isCustom && current.name != "Custom") View.VISIBLE else View.GONE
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
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(5) }
                }
                presetsGridContainer.addView(row)
            }
            val btn = Button(this).apply {
                text = if (preset.isCustom) "${preset.name} ★" else preset.name
                isAllCaps = false
                textSize = 11.5f
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f).apply {
                    if (index % 2 == 0) marginEnd = dp(6)
                }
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
        getSharedPreferences("abogad_player_eq_prefs", Context.MODE_PRIVATE)
            .edit().putString("active_preset", preset.name).apply()
        isUpdatingUi = true
        for (i in bandLabels.indices) {
            val db = preset.bandsDb.getOrElse(i) { 0f }.coerceIn(-12f, 12f)
            seekBars[i].progress = dbToProgress(db)
            valueTexts[i].text = formatDb(db)
        }
        isUpdatingUi = false
        saveBands(preset.bandsDb)
        refreshPresetControls()
        sendEqOnly()
    }

    private fun currentBandsFromUi(): FloatArray =
        FloatArray(bandLabels.size) { i -> progressToDb(seekBars[i].progress) }

    private fun saveBands(bands: List<Float>) {
        getSharedPreferences("abogad_player_eq_prefs", Context.MODE_PRIVATE)
            .edit().putString("bands_csv", bands.joinToString(",") { formatDb(it) }).apply()
    }

    private fun saveBands(bands: FloatArray) = saveBands(bands.toList())

    private fun loadSavedBands(): List<Float>? {
        val csv = getSharedPreferences("abogad_player_eq_prefs", Context.MODE_PRIVATE)
            .getString("bands_csv", null) ?: return null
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
        getSharedPreferences("abogad_player_eq_prefs", Context.MODE_PRIVATE)
            .edit().putString("custom_presets_json", arr.toString()).apply()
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
                    if (!name.equals("Custom", ignoreCase = true)) {
                        customs.add(EqPreset10(name, bands, isCustom = true))
                    }
                }
            } catch (_: Exception) {}
        }
        return customs + defaultPresets()
    }

    private fun defaultPresets() = listOf(
        EqPreset10("Flat", List(10) { 0f }),
        EqPreset10("PUBG Footsteps", listOf(1f, 2f, 1.5f, 0f, 2.5f, 4.5f, 5.5f, 6f, 5f, 3.5f)),
        EqPreset10("Cinema Warm", listOf(5f, 4.5f, 3f, 1.5f, 0.5f, 0f, 0.5f, 1.5f, 2f, 1.5f)),
        EqPreset10("Bass Boost", listOf(7.5f, 6.5f, 5f, 3f, 1f, 0f, 0.5f, 1f, 1.5f, 1f)),
        EqPreset10("Vocal Clarity", listOf(-2f, -1.5f, 0f, 2f, 4.5f, 5.5f, 5f, 3.5f, 2f, 1f)),
        EqPreset10("Rock", listOf(4.5f, 3.5f, 1.5f, -0.5f, -1f, 1f, 3f, 4.5f, 5f, 4.5f)),
        EqPreset10("Night Mode", listOf(2f, 1.5f, 0.5f, 0f, 1.5f, 2f, 1f, -1f, -2.5f, -3.5f)),
        EqPreset10("Treble Crisp", listOf(-2.5f, -1.5f, -0.5f, 0f, 1f, 2.5f, 4f, 5.5f, 6.5f, 7f)),
        EqPreset10("PUBG Pro", listOf(-2f, -1f, 0f, 0.5f, 2.5f, 4.5f, 6f, 7f, 6f, 4f)),
        EqPreset10("Gunfire & Direction", listOf(-3f, -2f, -0.5f, 1f, 3f, 5f, 6.5f, 7.5f, 7f, 5.5f)),
        EqPreset10("eFootball Stadium", listOf(4f, 4.5f, 5f, 4f, 2.5f, 3.5f, 4f, 3f, 2f, 1.5f)),
        EqPreset10("Sub-Bass Punch", listOf(9.5f, 8.5f, 5.5f, 2f, 0f, -0.5f, 0.5f, 1.5f, 2f, 1.5f)),
        EqPreset10("Hip-Hop / Trap", listOf(8f, 7f, 4f, 1f, -0.5f, 1f, 2.5f, 4.5f, 5.5f, 4f)),
        EqPreset10("EDM / Club", listOf(7f, 6f, 3.5f, 0f, -1.5f, 0.5f, 3f, 5f, 6f, 5.5f)),
        EqPreset10("Acoustic / Unplugged", listOf(2f, 2.5f, 2f, 1.5f, 2.5f, 3f, 3.5f, 3f, 2.5f, 2f)),
        EqPreset10("Jazz / Lounge", listOf(3f, 2.5f, 1.5f, 2f, 2.5f, 2f, 2.5f, 3f, 3.5f, 3f)),
        EqPreset10("Classical / Orchestra", listOf(3.5f, 3f, 2f, 1f, 1.5f, 2f, 2.5f, 3.5f, 4.5f, 4f)),
        EqPreset10("Pop / Radio", listOf(2.5f, 3f, 2f, 1f, 2.5f, 4f, 4.5f, 4f, 3.5f, 3f)),
        EqPreset10("Match / Commentary", listOf(-2f, -1.5f, 0f, 2.5f, 5f, 6.5f, 6f, 4f, 1.5f, -1f)),
        EqPreset10("Dialogue Boost", listOf(-3f, -2f, -0.5f, 2f, 4.5f, 6f, 6.5f, 5f, 2.5f, 0.5f)),
        EqPreset10("Action Cinema", listOf(8f, 7f, 4.5f, 1.5f, 1f, 2.5f, 3.5f, 4.5f, 5f, 3.5f)),
        EqPreset10("Late Night Soft", listOf(1.5f, 1f, 0.5f, 0f, 1f, 1.5f, 0.5f, -2f, -4f, -5.5f)),
        EqPreset10("Lo-Fi Chill", listOf(4f, 3.5f, 2.5f, 1.5f, 1f, 0.5f, -0.5f, -1.5f, -2.5f, -3.5f))
    )

    private fun wideTrackDrawable(activeColor: Int): LayerDrawable {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(6).toFloat()
            setColor(colorBlack)
            setSize(-1, dp(12))
        }
        val fg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(6).toFloat()
            setColor(activeColor)
            setSize(-1, dp(12))
        }
        return LayerDrawable(arrayOf(bg, ClipDrawable(fg, Gravity.START, ClipDrawable.HORIZONTAL))).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

    private fun wideThumbDrawable(fill: Int, stroke: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        setStroke(dp(2), stroke)
        setSize(dp(26), dp(26))
    }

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

    private fun dbToProgress(db: Float): Int = ((db.coerceIn(-12f, 12f) + 12f) * 10f).toInt()
    private fun progressToDb(progress: Int): Float = (progress / 10f) - 12f
    private fun formatDb(db: Float): String = String.format("%.1f", db)
}
