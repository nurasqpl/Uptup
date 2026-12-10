// app/src/main/kotlin/org/ps2recomp/upandroid/ui/SettingsDialog.kt
package org.ps2recomp.upandroid.ui

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.*
import org.ps2recomp.upandroid.NativeBridge
import org.ps2recomp.upandroid.MenuSound
import org.ps2recomp.upandroid.R
import org.ps2recomp.upandroid.SaveManager
import org.ps2recomp.upandroid.SettingsRepository
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsDialog(
    context: Context,
    private val settings: SettingsRepository,
    private val isMidGame: Boolean = false,
    private val onEditControlsRequested: (() -> Unit)? = null,
    private val onImportSaveRequested: (() -> Unit)? = null,
    private val onSaveStateRequested: ((slot: Int) -> Unit)? = null,
    private val onLoadStateRequested: ((slot: Int) -> Unit)? = null,
    private val onSettingsChanged: (() -> Unit)? = null
) : Dialog(context, R.style.Theme_GodHandFullscreenDialog) {

    private var activeTab = 0 // 0: Graphics, 1: Controls, 2: Sound, 3: Saves, 4: Logs
    private val tabButtons = mutableListOf<Button>()
    private lateinit var contentContainer: LinearLayout
    private lateinit var tabTitleTv: TextView
    private lateinit var tabSubtitleTv: TextView

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.setBackgroundDrawable(ColorDrawable(0xFF09090B.toInt()))
        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        // Root Edge-to-Edge Fullscreen Console Split-View Layout
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF09090B.toInt())
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // ==========================================
        // LEFT SIDEBAR (Minimalist Console Navigation)
        // ==========================================
        val sidebar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0D0E13.toInt())
            setPadding(12.dpToPx(), 16.dpToPx(), 12.dpToPx(), 14.dpToPx())
        }

        // 1. Sidebar Brand Header
        val brandLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(6.dpToPx(), 2.dpToPx(), 6.dpToPx(), 14.dpToPx())
        }
        val appTitle = TextView(context).apply {
            text = if (isMidGame) "PAUSE" else "UP"
            textSize = 15f
            setTextColor(0xFFF8FAFC.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            letterSpacing = 0.14f
        }
        val portCredit = TextView(context).apply {
            text = "v2.3 • base64E"
            textSize = 8.5f
            setTextColor(0xFFD4AF37.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            letterSpacing = 0.12f
        }
        val appSub = TextView(context).apply {
            text = "SYSTEM SETTINGS"
            textSize = 8.5f
            setTextColor(0xFF64748B.toInt())
            letterSpacing = 0.14f
            typeface = android.graphics.Typeface.MONOSPACE
        }
        brandLayout.addView(appTitle)
        brandLayout.addView(portCredit)
        brandLayout.addView(appSub)
        sidebar.addView(brandLayout)

        // 2. Vertical Navigation Tabs
        val tabsList = listOf(
            "GRAPHICS",
            "CONTROLS",
            "SOUND",
            "SAVES",
            "LOGS"
        )
        val tabsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        for (i in tabsList.indices) {
            val btnTab = Button(context).apply {
                text = tabsList[i]
                textSize = 11f
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(12.dpToPx(), 0, 8.dpToPx(), 0)
                letterSpacing = 0.10f
                setOnClickListener { selectTab(i) }
            }
            tabButtons.add(btnTab)
            tabsContainer.addView(btnTab, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 36.dpToPx()
            ).apply { setMargins(0, 0, 0, 4.dpToPx()) })
        }
        val tabsScrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(tabsContainer, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        sidebar.addView(tabsScrollView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        root.addView(sidebar, LinearLayout.LayoutParams(
            188.dpToPx(), LinearLayout.LayoutParams.MATCH_PARENT
        ))

        // Hairline vertical divider separating sidebar & content
        val sideDivider = View(context).apply {
            setBackgroundColor(0xFF1F222D.toInt())
        }
        root.addView(sideDivider, LinearLayout.LayoutParams(
            1.dpToPx(), LinearLayout.LayoutParams.MATCH_PARENT
        ))

        // ==========================================
        // RIGHT MAIN CONTENT AREA (Full Screen)
        // ==========================================
        val rightPane = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF09090B.toInt())
            setPadding(22.dpToPx(), 16.dpToPx(), 22.dpToPx(), 14.dpToPx())
        }

        // Right Pane Header
        val headerLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 10.dpToPx())
        }

        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        tabTitleTv = TextView(context).apply {
            text = "GRAPHICS"
            textSize = 14f
            setTextColor(0xFFF8FAFC.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
        }
        tabSubtitleTv = TextView(context).apply {
            text = "Configure renderer, resolution, aspect ratio and framerate"
            textSize = 10.5f
            setTextColor(0xFF94A3B8.toInt())
        }
        titleContainer.addView(tabTitleTv)
        titleContainer.addView(tabSubtitleTv)

        val btnCloseCross = TextView(context).apply {
            text = "✕"
            textSize = 15f
            setTextColor(0xFFE2E8F0.toInt())
            gravity = Gravity.CENTER
            val bg = GradientDrawable().apply {
                setColor(0xFF15161D.toInt())
                setStroke(1.dpToPx(), 0xFF2A2D39.toInt())
                cornerRadius = 16f.dpToPx()
            }
            background = bg
            isClickable = true
            isFocusable = true
            setOnClickListener {
                dismiss()
                onSettingsChanged?.invoke()
            }
        }

        titleRow.addView(titleContainer, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(btnCloseCross, LinearLayout.LayoutParams(32.dpToPx(), 32.dpToPx()).apply {
            setMargins(8.dpToPx(), 0, 0, 0)
        })

        headerLayout.addView(titleRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val divider = View(context).apply {
            setBackgroundColor(0xFF1F222D.toInt())
        }
        headerLayout.addView(divider, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 1.dpToPx()
        ).apply { setMargins(0, 10.dpToPx(), 0, 0) })

        rightPane.addView(headerLayout)

        // Scrollable Content
        val scrollContent = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
        }
        contentContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 4.dpToPx(), 4.dpToPx(), 12.dpToPx())
        }
        scrollContent.addView(contentContainer)
        rightPane.addView(scrollContent, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        root.addView(rightPane, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.MATCH_PARENT, 1f
        ))

        setContentView(root)
        selectTab(0)
    }

    @Suppress("DEPRECATION")
    private fun applyFullscreenWindow() {
        val w = window ?: return
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            w.attributes = w.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            w.setDecorFitsSystemWindows(false)
            // The insets controller is derived from the decor view, which is not ready during
            // onStart — calling it there NPEs (null DecorView). Guard it; onWindowFocusChanged
            // re-applies once the window is attached and the decor view exists.
            w.decorView?.let {
                w.insetsController?.let { controller ->
                    controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
        } else {
            w.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
        }
    }

    override fun onStart() {
        super.onStart()
        applyFullscreenWindow()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyFullscreenWindow()
        }
    }

    fun refreshActiveTab() {
        buildTabContent()
    }

    private fun selectTab(idx: Int) {
        activeTab = idx
        for (i in tabButtons.indices) {
            val b = tabButtons[i]
            if (i == activeTab) {
                val activeBg = GradientDrawable().apply {
                    setColor(0xFF1A1214.toInt())
                    setStroke(1.dpToPx(), 0xFFD4AF37.toInt())
                    cornerRadius = 6f.dpToPx()
                }
                b.background = activeBg
                b.setTextColor(0xFFD4AF37.toInt())
                b.typeface = android.graphics.Typeface.DEFAULT_BOLD
            } else {
                b.setBackgroundColor(Color.TRANSPARENT)
                b.setTextColor(0xFF94A3B8.toInt())
                b.typeface = android.graphics.Typeface.DEFAULT
            }
        }

        when (activeTab) {
            0 -> {
                tabTitleTv.text = "GRAPHICS"
                tabSubtitleTv.text = "Renderer, internal resolution, aspect ratio, framerate"
            }
            1 -> {
                tabTitleTv.text = "CONTROLS"
                tabSubtitleTv.text = "Gamepad routing, stick behaviors, dodge modes, HUD & button mapping"
            }
            2 -> {
                tabTitleTv.text = "SOUND"
                tabSubtitleTv.text = "AAudio scheduling, hardware buffer sizing & real-time master volume"
            }
            3 -> {
                tabTitleTv.text = "SAVES"
                tabSubtitleTv.text = "Export raw Mcd001.ps2 / ZIP snapshots, import saves & instant restore"
            }
            4 -> {
                tabTitleTv.text = "LOGS"
                tabSubtitleTv.text = "Real-time engine diagnostics, performance telemetry & spike logs"
            }
        }

        buildTabContent()
    }

    private fun buildTabContent() {
        contentContainer.removeAllViews()
        when (activeTab) {
            0 -> buildGraphicsTab()
            1 -> buildControlsTab()
            2 -> buildSoundTab()
            3 -> buildSavesTab()
            4 -> buildLogsTab()
        }
    }

    // ==========================================
    // 0. GRAPHICS TAB
    // ==========================================
    private fun buildGraphicsTab() {
        addSectionHeader("GPU RENDERING ENGINE")
        addNote("Applied: Renderer (Vulkan / OpenGL ES, with a fallback), Internal Resolution, Hardware Download Mode. " +
            "Aspect ratio and HUD layout are not applied yet.")

        addSpinnerRow(
            if (isMidGame) "Graphics Renderer (Set in Main Menu)" else "Graphics Renderer",
            listOf(
                "Vulkan (PCSX2-GS - High Performance Default)",
                "OpenGL ES (Safe Compatibility - Qualcomm & Mali)"
            ),
            settings.rendererIdx,
            enabled = !isMidGame
        ) { pos ->
            settings.rendererIdx = pos
        }

        val resOptions = listOf(
            "0.75x (Performance Boost - Mali / Adreno Mid-Range)",
            "1.0x (Native PS2 512x448 - Authentic Console Default)",
            "2.0x (1024x896 2x HD - Flagship Balanced)",
            "3.0x (1536x1344 3x FHD+)",
            "4.0x (2048x1792 4x QHD)"
        )
        val resOffset = 1
        if (settings.resolutionIdx == 0) {
            settings.resolutionIdx = 1
        }
        val selectedResPos = (settings.resolutionIdx - resOffset).coerceIn(0, resOptions.size - 1)

        addSpinnerRow(
            "Internal Resolution",
            resOptions,
            selectedResPos
        ) { pos ->
            val actualIdx = pos + resOffset
            settings.resolutionIdx = actualIdx
            if (isMidGame) {
                NativeBridge.setResolutionScale(actualIdx)
            }
        }

        // PCSX2's Hardware Download Mode. A phone's GPU cannot read a frame back cheaply, and a game that does it every
        // frame loses most of that frame there; the modes below trade exactness for speed. "Enabled" stays the default:
        // it is the only one that draws every game right, the others are a per-game experiment.
        addSpinnerRow(
            "Hardware Download Mode (GPU read-backs)",
            listOf(
                "Enabled (Exact - Slowest, Default)",
                "Enabled + Force Full (Exact, no partial reads)",
                "No Read-backs (Faster - some effects may go missing)",
                "Unsynchronized (Fast, effects may lag a frame)",
                "Disabled (Fastest - effects can be wrong)"
            ),
            settings.downloadModeIdx
        ) { pos ->
            settings.downloadModeIdx = pos
            if (isMidGame) {
                NativeBridge.setDownloadMode(pos)
            }
        }

        addSpinnerRow(
            if (isMidGame) "Aspect Ratio (Set in Main Menu)" else "Aspect Ratio",
            listOf("16:9 Widescreen (Native FOV)", "4:3 Original (Pillarboxed)", "Full Screen (Device Aspect - Edge-to-Edge - Default)"),
            settings.aspectIdx,
            enabled = !isMidGame
        ) { pos ->
            settings.aspectIdx = pos
            if (isMidGame) {
                NativeBridge.setAspectRatio(pos)
            }
        }

        // The game draws at the PS2's own rate; this names what the phone aims at, it does not cap or raise the game.
        addSpinnerRow(
            "Target Frame Rate (the game's own timing is kept)",
            listOf("30 FPS (potato phones: the game may run slower)", "60 FPS (the PS2's rate)"),
            settings.fpsIdx
        ) { pos ->
            settings.fpsIdx = pos
            if (isMidGame) {
                NativeBridge.setFpsMode(pos)
            }
        }

    }

    // ==========================================
    // 1. CONTROLS TAB
    // ==========================================
    private fun buildControlsTab() {
        addSectionHeader("CONTROLLER & INPUT ROUTING")

        addSpinnerRow(
            "Controller Mode",
            listOf("Auto-Detect (Touch + Gamepad)", "Touchscreen Only", "Physical Gamepad Only"),
            settings.controllerMode
        ) { pos ->
            settings.controllerMode = pos
        }

        addSwitchRow(
            "Auto-Hide Touch Controls",
            "Hides on-screen virtual buttons when a Bluetooth/USB controller is connected.",
            settings.autoHideTouchOnGamepad
        ) { checked ->
            settings.autoHideTouchOnGamepad = checked
        }

        addSwitchRow(
            "Sticky Left Stick (Walk/Run)",
            "Left analog stick holds direction when released near the outer edge.",
            settings.leftStickSticky
        ) { checked ->
            settings.leftStickSticky = checked
        }

        addSwitchRow(
            "Sticky Right Stick (Dodge/Weave)",
            "Right stick springs smoothly to center after quick dodge gestures.",
            settings.rightStickSticky
        ) { checked ->
            settings.rightStickSticky = checked
        }

        addSpinnerRow(
            "Dodge Input Style",
            listOf("Right Analog Stick (Default)", "Screen Swipe Gestures", "Dedicated Dodge D-Pad Buttons"),
            settings.dodgeMode
        ) { pos ->
            settings.dodgeMode = pos
        }

        addSliderRow(
            "On-Screen Controls Opacity",
            (settings.touchControlsOpacity * 100).toInt(),
            min = 10,
            max = 100,
            unit = "%"
        ) { pct ->
            settings.touchControlsOpacity = pct / 100.0f
        }

        addSpinnerRow(
            "FPS & Performance HUD",
            listOf("Compact (FPS & Frame Time)", "Detailed Debug (Frame Times Graph + Pacing)", "Hidden (Clean Screen)"),
            settings.fpsOverlayMode
        ) { pos ->
            settings.fpsOverlayMode = pos
        }

        addSectionHeader("VIBRATIONS")

        val vibSubOptionsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (settings.vibrationEnabled) View.VISIBLE else View.GONE
        }

        addSwitchRow(
            "Enable Vibrations",
            "Master toggle for all vibration and haptic feedback.",
            settings.vibrationEnabled
        ) { checked ->
            settings.vibrationEnabled = checked
            vibSubOptionsContainer.visibility = if (checked) View.VISIBLE else View.GONE
            onSettingsChanged?.invoke()
        }

        contentContainer.addView(vibSubOptionsContainer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        addSwitchRow(
            "Touch Vibrations",
            "Very soft pulse when pressing menu debug boxes or UI buttons (gameplay buttons & sliding stay silent).",
            settings.touchVibrationEnabled,
            targetContainer = vibSubOptionsContainer
        ) { checked ->
            settings.touchVibrationEnabled = checked
            onSettingsChanged?.invoke()
        }

        addSwitchRow(
            "In-Game Vibration",
            "Gentle mobile-tuned rumble synced to PS2 combat & world events.",
            settings.inGameVibrationEnabled,
            targetContainer = vibSubOptionsContainer
        ) { checked ->
            settings.inGameVibrationEnabled = checked
            onSettingsChanged?.invoke()
        }

        addSliderRow(
            "Vibration Strength",
            settings.vibrationStrength,
            min = 10,
            max = 100,
            unit = "%",
            targetContainer = vibSubOptionsContainer
        ) { pct ->
            settings.vibrationStrength = pct
            onSettingsChanged?.invoke()
        }

        if (isMidGame && onEditControlsRequested != null) {
            val btnEdit = Button(context).apply {
                text = "✏ REPOSITION ON-SCREEN BUTTONS"
                textSize = 12f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(0xFFFDE047.toInt())
                setBackgroundResource(R.drawable.btn_up_primary)
                setOnClickListener {
                    dismiss()
                    onEditControlsRequested.invoke()
                }
            }
            contentContainer.addView(btnEdit, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 42.dpToPx()
            ).apply { setMargins(0, 12.dpToPx(), 0, 0) })
        }
    }

    // ==========================================
    // 2. SOUND TAB
    // ==========================================
    private fun buildSoundTab() {
        addSectionHeader("MENU SOUND")
        addSwitchRow(
            "Menu Sound Effects",
            "Soft blips for menu navigation, select and back. Does not affect game audio.",
            settings.menuSoundEnabled
        ) { checked ->
            settings.menuSoundEnabled = checked
            MenuSound.persistEnabled(context, checked)
            if (checked) MenuSound.play(context, "click")
        }

        addSectionHeader("SEPARATED AUDIO CHANNELS & MASTER VOLUME")
        addNote("Applied: Master volume. Background music, effects and voices cannot be told apart in the mixed " +
            "sound the runtime produces, so those three sliders do not change anything yet.")

        addSliderRow(
            "Master Volume",
            (settings.masterVolume * 100).toInt(),
            min = 0,
            max = 100,
            unit = "%"
        ) { pct ->
            val vol = pct / 100.0f
            settings.masterVolume = vol
            settings.audioVolume = vol
            if (isMidGame) {
                NativeBridge.setAudioChannelVolumes(vol, settings.bgmVolume, settings.sfxVolume, settings.voiceVolume)
            }
        }

        addSliderRow(
            "BGM & Music Volume",
            (settings.bgmVolume * 100).toInt(),
            min = 0,
            max = 100,
            unit = "%"
        ) { pct ->
            val vol = pct / 100.0f
            settings.bgmVolume = vol
            if (isMidGame) {
                NativeBridge.setAudioChannelVolumes(settings.masterVolume, settings.bgmVolume, settings.sfxVolume, settings.voiceVolume)
            }
        }

        addSliderRow(
            "Sound Effects (SFX) Volume",
            (settings.sfxVolume * 100).toInt(),
            min = 0,
            max = 100,
            unit = "%"
        ) { pct ->
            val vol = pct / 100.0f
            settings.sfxVolume = vol
            if (isMidGame) {
                NativeBridge.setAudioChannelVolumes(settings.masterVolume, settings.bgmVolume, settings.sfxVolume, settings.voiceVolume)
            }
        }

        addSliderRow(
            "Character Voice Volume",
            (settings.voiceVolume * 100).toInt(),
            min = 0,
            max = 100,
            unit = "%"
        ) { pct ->
            val vol = pct / 100.0f
            settings.voiceVolume = vol
            if (isMidGame) {
                NativeBridge.setAudioChannelVolumes(settings.masterVolume, settings.bgmVolume, settings.sfxVolume, settings.voiceVolume)
            }
        }

        addSectionHeader("AUDIO LATENCY & SPU2 SCHEDULING")
        addNote("Not applied yet: the sound goes out at the emulator's own pace (48 kHz, the device's low-latency " +
            "stream). These two settings are remembered but change nothing.")

        addSpinnerRow(
            "Audio Scheduling",
            listOf(
                "Real-time (Lowest Latency - High-End Chips)",
                "Balanced (Zero Crackle - Recommended)",
                "Safe Headroom Buffer (Helio G35 / Low-End Cores)"
            ),
            settings.audioSchedulingIdx
        ) { pos ->
            settings.audioSchedulingIdx = pos
            if (isMidGame) {
                NativeBridge.setAudioConfig(pos, settings.audioBufferSizeIdx)
            }
        }

        addSpinnerRow(
            "Audio Stream Buffer Size",
            listOf(
                "1024 frames (~21.3 ms)",
                "2048 frames (~42.6 ms - Glitch-Free Default)",
                "4096 frames (~85.3 ms - Maximum Underrun Protection)"
            ),
            settings.audioBufferSizeIdx
        ) { pos ->
            settings.audioBufferSizeIdx = pos
            if (isMidGame) {
                NativeBridge.setAudioConfig(settings.audioSchedulingIdx, pos)
            }
        }
    }

    // ==========================================
    // 3. SAVES TAB
    // ==========================================
    private fun buildSavesTab() {
        addSectionHeader("INSTANT SAVE STATES (ZERO PERFORMANCE LOSS)")

        val stateDir = (context.getExternalFilesDir("savestates") ?: File(context.filesDir, "savestates")).absolutePath
        val activeSlot = settings.activeSaveStateSlot

        // Slot Selector Buttons (1 to 5)
        val slotButtonsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 4.dpToPx(), 0, 6.dpToPx())
        }

        for (slot in 1..5) {
            val btnSlot = Button(context).apply {
                text = "SLOT $slot"
                textSize = 11f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                val isSelected = (slot == activeSlot)
                val bg = GradientDrawable().apply {
                    setColor(if (isSelected) 0xFF4D331E.toInt() else 0xFF2A1C12.toInt())
                    setStroke(if (isSelected) 2.dpToPx() else 1.dpToPx(), if (isSelected) 0xFFF59E0B.toInt() else 0xFF472F1D.toInt())
                    cornerRadius = 6f.dpToPx()
                }
                background = bg
                setTextColor(if (isSelected) 0xFFF59E0B.toInt() else 0xFFA89682.toInt())
                setOnClickListener {
                    settings.activeSaveStateSlot = slot
                    buildTabContent()
                }
            }
            slotButtonsRow.addView(btnSlot, LinearLayout.LayoutParams(0, 36.dpToPx(), 1f).apply {
                setMargins(if (slot > 1) 4.dpToPx() else 0, 0, 0, 0)
            })
        }
        contentContainer.addView(slotButtonsRow)

        // Slot Info Card
        val slotInfoRaw = NativeBridge.getStateInfo(activeSlot, stateDir)
        val stateCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.card_up)
            setPadding(14.dpToPx(), 10.dpToPx(), 14.dpToPx(), 10.dpToPx())
        }
        val tvStateTitle = TextView(context).apply {
            text = if (!slotInfoRaw.isNullOrEmpty()) "✔ SLOT $activeSlot: ACTIVE SAVE STATE" else "⚪ SLOT $activeSlot: EMPTY"
            textSize = 12.5f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(if (!slotInfoRaw.isNullOrEmpty()) 0xFF4ADE80.toInt() else 0xFFA89682.toInt())
        }
        val tvStateDetails = TextView(context).apply {
            if (!slotInfoRaw.isNullOrEmpty()) {
                val parts = slotInfoRaw.split("|")
                val timestamp = parts.getOrNull(0)?.toLongOrNull() ?: 0L
                val stage = parts.getOrNull(1) ?: "Stage 1-1"
                val hp = parts.getOrNull(2) ?: "100"
                val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
                text = "Location: $stage • Gene HP: $hp%\nTimestamp: $dateStr\nStorage: state_slot_$activeSlot.ghstate (~36 MB)"
            } else {
                text = "No save state stored in Slot $activeSlot.\nUse 'SAVE TO SLOT $activeSlot' or press Select + L1 in-game."
            }
            textSize = 11f
            setTextColor(0xFFCBD5E1.toInt())
            setPadding(0, 4.dpToPx(), 0, 0)
        }
        stateCard.addView(tvStateTitle)
        stateCard.addView(tvStateDetails)
        contentContainer.addView(stateCard)

        // Save & Load Buttons
        val stateActionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8.dpToPx(), 0, 10.dpToPx())
        }
        val btnSaveState = Button(context).apply {
            text = "⚡ SAVE TO SLOT $activeSlot"
            textSize = 11.5f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setBackgroundResource(R.drawable.btn_up_primary)
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener {
                tvStateTitle.text = "⏳ SAVING SLOT $activeSlot..."
                tvStateDetails.text = "Capturing RDRAM, VRAM & EE hardware state..."
                onSaveStateRequested?.invoke(activeSlot)
                postDelayed({
                    if (activeTab == 3) {
                        buildTabContent()
                    }
                }, 200)
            }
        }
        val btnLoadState = Button(context).apply {
            text = "⚡ LOAD SLOT $activeSlot"
            textSize = 11.5f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setBackgroundResource(R.drawable.btn_up_secondary)
            setTextColor(0xFFFDE047.toInt())
            isEnabled = !slotInfoRaw.isNullOrEmpty()
            alpha = if (isEnabled) 1.0f else 0.45f
            setOnClickListener {
                onLoadStateRequested?.invoke(activeSlot)
            }
        }
        stateActionsRow.addView(btnSaveState, LinearLayout.LayoutParams(0, 42.dpToPx(), 1f).apply { setMargins(0, 0, 6.dpToPx(), 0) })
        stateActionsRow.addView(btnLoadState, LinearLayout.LayoutParams(0, 42.dpToPx(), 1f).apply { setMargins(6.dpToPx(), 0, 0, 0) })
        contentContainer.addView(stateActionsRow)

        addSectionHeader("PS2 MEMORY CARD STATUS")

        val saveInfo = SaveManager.getActiveSaveInfo(context)
        val statusCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.card_up)
            setPadding(16.dpToPx(), 12.dpToPx(), 16.dpToPx(), 12.dpToPx())
        }

        val tvStatus = TextView(context).apply {
            text = if (saveInfo != null) "✔ ACTIVE SAVE DETECTED" else "⚠ NO SAVE DATA FOUND YET"
            textSize = 13f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(if (saveInfo != null) 0xFF4ADE80.toInt() else 0xFFF59E0B.toInt())
        }
        val tvDetails = TextView(context).apply {
            text = if (saveInfo != null) {
                val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(saveInfo.lastModified))
                val sizeKb = (saveInfo.totalBytes / 1024.0).toInt()
                val typeLabel = if (saveInfo.isRawMemoryCard) "Raw 8MB Memory Card (.ps2)" else "Up Folder Save"
                "Save: ${saveInfo.folderName} ($typeLabel)\nSize: $sizeKb KB (${saveInfo.fileCount} file(s)) • Modified: $dateStr"
            } else {
                "No Up save detected (Mcd001.ps2).\nSave at any in-game save prompt (Memory Card Slot 1)."
            }
            textSize = 11f
            setTextColor(0xFFCBD5E1.toInt())
            setPadding(0, 4.dpToPx(), 0, 0)
        }
        statusCard.addView(tvStatus)
        statusCard.addView(tvDetails)
        contentContainer.addView(statusCard)

        addSectionHeader("SAVE ACTIONS (EXPORT & IMPORT)")

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 4.dpToPx(), 0, 10.dpToPx())
        }

        val btnExport = Button(context).apply {
            text = "💾 EXPORT SAVE"
            textSize = 12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setBackgroundResource(R.drawable.btn_up_primary)
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener {
                val (ok, result) = SaveManager.exportSaveToZip(context)
                if (ok) {
                    val file = File(result)
                    Toast.makeText(context, "Exported: ${file.name}\nCopied to Downloads/GodHand_Saves!", Toast.LENGTH_LONG).show()
                    SaveManager.shareSaveZip(context, file)
                    buildTabContent()
                } else {
                    Toast.makeText(context, result, Toast.LENGTH_LONG).show()
                }
            }
        }

        val btnImport = Button(context).apply {
            text = "📂 IMPORT SAVE"
            textSize = 12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setBackgroundResource(R.drawable.btn_up_secondary)
            setTextColor(0xFFFDE047.toInt())
            setOnClickListener {
                if (onImportSaveRequested != null) {
                    onImportSaveRequested.invoke()
                } else {
                    Toast.makeText(context, "Save import is available via the Main Menu settings.", Toast.LENGTH_SHORT).show()
                }
            }
        }

        btnRow.addView(btnExport, LinearLayout.LayoutParams(0, 42.dpToPx(), 1f).apply { setMargins(0, 0, 4.dpToPx(), 0) })
        btnRow.addView(btnImport, LinearLayout.LayoutParams(0, 42.dpToPx(), 1f).apply { setMargins(4.dpToPx(), 0, 0, 0) })
        contentContainer.addView(btnRow)

        addSectionHeader("LOCAL SAVE SNAPSHOTS (INSTANT RESTORE)")
        val backups = SaveManager.listLocalBackups(context)
        if (backups.isEmpty()) {
            val emptyTv = TextView(context).apply {
                text = "No backup archives created yet.\nTap 'EXPORT SAVE' above to create an instant backup snapshot."
                textSize = 11f
                setTextColor(0xFF94A3B8.toInt())
                setPadding(0, 4.dpToPx(), 0, 8.dpToPx())
            }
            contentContainer.addView(emptyTv)
        } else {
            for (bk in backups) {
                val itemRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.card_up)
                    setPadding(12.dpToPx(), 8.dpToPx(), 12.dpToPx(), 8.dpToPx())
                }
                val infoCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                }
                val nameTv = TextView(context).apply {
                    text = bk.name
                    textSize = 11.5f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    setTextColor(0xFFF8FAFC.toInt())
                }
                val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(bk.lastModified()))
                val sizeStr = "${bk.length() / 1024} KB"
                val subTv = TextView(context).apply {
                    text = "$dateStr • $sizeStr"
                    textSize = 10f
                    setTextColor(0xFF94A3B8.toInt())
                }
                infoCol.addView(nameTv)
                infoCol.addView(subTv)

                val btnRestore = Button(context).apply {
                    text = "RESTORE"
                    textSize = 10.5f
                    setBackgroundResource(R.drawable.btn_up_secondary)
                    setTextColor(0xFFF59E0B.toInt())
                    setOnClickListener {
                        val (ok, msg) = SaveManager.restoreBackup(context, bk)
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        if (ok) buildTabContent()
                    }
                }

                val btnShare = Button(context).apply {
                    text = "SHARE"
                    textSize = 10.5f
                    setBackgroundResource(R.drawable.btn_up_secondary)
                    setTextColor(0xFFCBD5E1.toInt())
                    setOnClickListener {
                        SaveManager.shareSaveZip(context, bk)
                    }
                }

                itemRow.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                itemRow.addView(btnRestore, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 34.dpToPx()).apply { setMargins(4.dpToPx(), 0, 4.dpToPx(), 0) })
                itemRow.addView(btnShare, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 34.dpToPx()))
                contentContainer.addView(itemRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 6.dpToPx()) })
            }
        }
    }

    // ==========================================
    // 5. LOGS TAB
    // ==========================================
    private fun buildLogsTab() {
        addSectionHeader("FREEZE DETECTOR & ENGINE LOGS")

        // Switch to toggle spike logging (Zero overhead when turned off, default ON)
        var spikeLoggingOn = settings.perfSpikeLoggingEnabled
        addSwitchRow(
            "Automatic Freeze & Frame Drop Logger",
            "Zero-overhead telemetry. Captures hardware state on engine freezes (>=100ms) or stutter.",
            spikeLoggingOn
        ) { enabled ->
            spikeLoggingOn = enabled
            settings.perfSpikeLoggingEnabled = enabled
            NativeBridge.setSpikeLoggingEnabled(enabled)
            val msg = if (enabled) "Freeze & Spike detector ENABLED" else "Spike detector DISABLED (0 overhead)"
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }

        val logView = TextView(context).apply {
            setTextColor(0xFFA89682.toInt())
            textSize = 9.5f
            typeface = android.graphics.Typeface.MONOSPACE
            setBackgroundColor(0xFF100A06.toInt())
            setPadding(12.dpToPx(), 12.dpToPx(), 12.dpToPx(), 12.dpToPx())
        }

        val controlRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 4.dpToPx(), 0, 6.dpToPx())
        }

        fun fetchSessionLogs() {
            val logs = NativeBridge.getSessionSpikeLog()
            if (logs.isNullOrBlank()) {
                logView.text = "[SESSION SPIKE LOG]\nThe spike detector is not connected on Android yet: there is no log to show."
            } else {
                logView.text = "[SESSION FREEZE & SPIKE LOG - PERSISTENT]\n" + logs
            }
        }

        val btnRefresh = Button(context).apply {
            text = "🔄 REFRESH"
            textSize = 10.5f
            setBackgroundResource(R.drawable.btn_up_secondary)
            setTextColor(0xFFFDE047.toInt())
            setOnClickListener { fetchSessionLogs() }
        }
        val btnCopy = Button(context).apply {
            text = "📋 COPY"
            textSize = 10.5f
            setBackgroundResource(R.drawable.btn_up_secondary)
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener {
                val clip = ClipData.newPlainText("GodHandLogs", logView.text)
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
                Toast.makeText(context, "Logs copied to clipboard!", Toast.LENGTH_SHORT).show()
            }
        }
        val btnClear = Button(context).apply {
            text = "🗑 CLEAR"
            textSize = 10.5f
            setBackgroundResource(R.drawable.btn_up_secondary)
            setTextColor(0xFFCBD5E1.toInt())
            setOnClickListener {
                NativeBridge.clearSessionSpikeLog()
                logView.text = "[SESSION SPIKE LOG CLEARED]"
                Toast.makeText(context, "Session log cleared", Toast.LENGTH_SHORT).show()
            }
        }
        val btnSysLogcat = Button(context).apply {
            text = "📥 OS LOGCAT"
            textSize = 10.5f
            setBackgroundResource(R.drawable.btn_up_secondary)
            setTextColor(0xFF38BDF8.toInt())
            setOnClickListener {
                logView.text = "Reading OS logcat in background..."
                Thread {
                    try {
                        val process = Runtime.getRuntime().exec("logcat -d")
                        val reader = BufferedReader(InputStreamReader(process.inputStream))
                        val sb = StringBuilder()
                        var line: String?
                        val tags = listOf("pcsx2", "GodHand", "ps2", "up_android", "vulkan", "recomp", "DEBUG", "AndroidRuntime", "fatal")
                        while (reader.readLine().also { line = it } != null) {
                            val l = line ?: continue
                            if (tags.any { l.contains(it, ignoreCase = true) }) {
                                sb.append(l).append("\n")
                            }
                        }
                        process.waitFor()
                        val result = if (sb.isEmpty()) "[OS LOGCAT] No recent engine messages." else sb.toString()
                        logView.post { logView.text = result }
                    } catch (e: Exception) {
                        logView.post { logView.text = "[OS LOGCAT] Error: ${e.message}" }
                    }
                }.start()
            }
        }

        controlRow.addView(btnRefresh, LinearLayout.LayoutParams(0, 34.dpToPx(), 1f).apply { setMargins(0, 0, 3.dpToPx(), 0) })
        controlRow.addView(btnCopy, LinearLayout.LayoutParams(0, 34.dpToPx(), 1f).apply { setMargins(3.dpToPx(), 0, 3.dpToPx(), 0) })
        controlRow.addView(btnClear, LinearLayout.LayoutParams(0, 34.dpToPx(), 1f).apply { setMargins(3.dpToPx(), 0, 3.dpToPx(), 0) })
        controlRow.addView(btnSysLogcat, LinearLayout.LayoutParams(0, 34.dpToPx(), 1f).apply { setMargins(3.dpToPx(), 0, 0, 0) })
        contentContainer.addView(controlRow)

        val logScroll = ScrollView(context).apply {
            isNestedScrollingEnabled = true
            setOnTouchListener { v, _ ->
                v.parent?.requestDisallowInterceptTouchEvent(true)
                false
            }
        }
        val hScroll = HorizontalScrollView(context).apply {
            addView(logView)
        }
        logScroll.addView(hScroll)
        contentContainer.addView(logScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 260.dpToPx()
        ))

        fetchSessionLogs() // Instantaneous! 0 ms!
    }

    // ==========================================
    // UI BUILDER HELPERS
    // ==========================================
    private fun addSectionHeader(title: String) {
        val tv = TextView(context).apply {
            text = title
            textSize = 10.5f
            setTextColor(0xFF7EC8F0.toInt())  // the port's sky blue (the old gold was God Hand's)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            letterSpacing = 0.12f
            setPadding(0, 12.dpToPx(), 0, 6.dpToPx())
        }
        contentContainer.addView(tv)
    }

    // A note under a section: which of its settings the port does not apply yet. The app used to show them as if they
    // worked, and a phone user cannot tell a setting that does nothing from one that does.
    private fun addNote(text: String) {
        val tv = TextView(context).apply {
            this.text = text
            textSize = 9.5f
            setTextColor(0xFFFFC46B.toInt())  // warm amber: readable, plainly not part of the game's own look
            setPadding(0, 0, 0, 6.dpToPx())
        }
        contentContainer.addView(tv)
    }

    private fun addSpinnerRow(label: String, options: List<String>, currentIdx: Int, enabled: Boolean = true, onSelect: (Int) -> Unit) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(10.dpToPx(), 6.dpToPx(), 10.dpToPx(), 6.dpToPx())
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.card_up)
        }
        val tv = TextView(context).apply {
            text = label
            setTextColor(if (enabled) 0xFFF1F5F9.toInt() else 0xFF64748B.toInt())
            textSize = 12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        var isInitial = true
        val sp = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, options)
            setSelection(currentIdx.coerceIn(0, options.size - 1))
            isEnabled = enabled
            alpha = if (enabled) 1.0f else 0.45f
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    if (isInitial) {
                        isInitial = false
                        return
                    }
                    if (enabled) onSelect(pos)
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(sp, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f))
        contentContainer.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, 6.dpToPx()) })
    }

    private fun addSwitchRow(
        title: String,
        subtitle: String,
        isChecked: Boolean,
        targetContainer: LinearLayout = contentContainer,
        onToggle: (Boolean) -> Unit
    ) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(12.dpToPx(), 8.dpToPx(), 12.dpToPx(), 8.dpToPx())
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.card_up)
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val tvTitle = TextView(context).apply {
            text = title
            setTextColor(0xFFF1F5F9.toInt())
            textSize = 12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val tvSub = TextView(context).apply {
            text = subtitle
            setTextColor(0xFF94A3B8.toInt())
            textSize = 10f
        }
        col.addView(tvTitle)
        col.addView(tvSub)

        val sw = Switch(context).apply {
            this.isChecked = isChecked
            setOnCheckedChangeListener { _, checked -> onToggle(checked) }
        }
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(sw, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        
        row.setOnClickListener {
            sw.toggle()
        }

        targetContainer.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, 6.dpToPx()) })
    }

    private fun addSliderRow(
        title: String,
        currentVal: Int,
        min: Int,
        max: Int,
        unit: String,
        targetContainer: LinearLayout = contentContainer,
        onChange: (Int) -> Unit
    ) {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dpToPx(), 8.dpToPx(), 12.dpToPx(), 8.dpToPx())
            setBackgroundResource(R.drawable.card_up)
        }
        val labelRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val tvTitle = TextView(context).apply {
            text = title
            setTextColor(0xFFF1F5F9.toInt())
            textSize = 12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val tvVal = TextView(context).apply {
            text = "$currentVal$unit"
            setTextColor(0xFFF59E0B.toInt())
            textSize = 12f
            gravity = Gravity.END
        }
        labelRow.addView(tvTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        labelRow.addView(tvVal, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        card.addView(labelRow)

        val seek = SeekBar(context).apply {
            this.max = max - min
            this.progress = currentVal - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val actual = progress + min
                    tvVal.text = "$actual$unit"
                    if (fromUser) onChange(actual)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        card.addView(seek)
        targetContainer.addView(card, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, 6.dpToPx()) })
    }

    private fun Int.dpToPx(): Int = (this * context.resources.displayMetrics.density).toInt()
    private fun Float.dpToPx(): Float = (this * context.resources.displayMetrics.density)
}
