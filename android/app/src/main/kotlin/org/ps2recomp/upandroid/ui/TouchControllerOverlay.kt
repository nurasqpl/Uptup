// app/src/main/kotlin/com/lasvola/godhand/ui/TouchControllerOverlay.kt
package org.ps2recomp.upandroid.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import org.ps2recomp.upandroid.HapticController
import org.ps2recomp.upandroid.NativeBridge
import org.ps2recomp.upandroid.SettingsRepository
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

class TouchControllerOverlay(context: Context) : View(context) {

    enum class FpsOverlayMode {
        COMPACT,
        DETAILED_DEBUG,
        HIDDEN
    }

    companion object {
        const val BTN_SELECT   = 1 shl 0
        const val BTN_L3       = 1 shl 1
        const val BTN_R3       = 1 shl 2
        const val BTN_START    = 1 shl 3
        const val BTN_UP       = 1 shl 4
        const val BTN_RIGHT    = 1 shl 5
        const val BTN_DOWN     = 1 shl 6
        const val BTN_LEFT     = 1 shl 7
        const val BTN_L2       = 1 shl 8
        const val BTN_R2       = 1 shl 9
        const val BTN_L1       = 1 shl 10
        const val BTN_R1       = 1 shl 11
        const val BTN_TRIANGLE = 1 shl 12
        const val BTN_CIRCLE   = 1 shl 13
        const val BTN_CROSS    = 1 shl 14
        const val BTN_SQUARE   = 1 shl 15

        const val DODGE_MODE_STICK   = 0
        const val DODGE_MODE_SWIPE   = 1
        const val DODGE_MODE_BUTTONS = 2
    }

    data class VirtualButton(
        val id: String,
        val label: String,
        val mask: Int,
        var normX: Float,
        var normY: Float,
        var baseRadiusDp: Float,
        var scale: Float = 1.0f,
        var isDodgeButton: Boolean = false,
        var dodgeAxisX: Float = 0f,
        var dodgeAxisY: Float = 0f,
        var activePointerId: Int = -1
    ) {
        val effectiveRadiusDp: Float get() = baseRadiusDp * scale
    }

    private val density = resources.displayMetrics.density
    var hapticController: HapticController? = null
    private val handler = Handler(Looper.getMainLooper())
    private var repo: SettingsRepository = SettingsRepository(context)
    private var wasMovingForward = false
    private var lastForwardTapTime = 0L

    var onExitClicked: (() -> Unit)? = null
    var onSettingsClicked: (() -> Unit)? = null
    var onQuickSaveClicked: (() -> Unit)? = null
    var onQuickLoadClicked: (() -> Unit)? = null
    var onSaveEditLayout: ((Map<String, SettingsRepository.ButtonLayout>) -> Unit)? = null

    // Controller Configuration State
    var showTouchControls: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    fun resetVirtualControlsState() {
        for (btn in buttons) {
            btn.activePointerId = -1
        }
        buttonMask = 0
        lastRenderedButtonMask = 0
        leftStickPointerId = -1
        leftStickX = 0f
        leftStickY = 0f
        leftCenterX = 0f
        leftCenterY = 0f
        leftCurrX = 0f
        leftCurrY = 0f
        wasMovingForward = false
        rightStickPointerId = -1
        rightStickX = 0f
        rightStickY = 0f
        rightCenterX = 0f
        rightCenterY = 0f
        rightCurrX = 0f
        rightCurrY = 0f
        swipePointerId = -1
        NativeBridge.updatePadState(0, 0f, 0f, 0f, 0f)
    }
    var leftStickSticky: Boolean = true
    var rightStickSticky: Boolean = true
    var dodgeMode: Int = DODGE_MODE_STICK
    var controlsOpacity: Float = 0.50f
        set(value) {
            if (field != value) {
                field = value
                updatePaintsOpacity()
                invalidate()
            }
        }

    // Stick Base Coordinates (Normalized)
    var leftBaseNormX = 0.28f
    var leftBaseNormY = 0.80f
    var leftStickScale = 65f / 56f

    var rightBaseNormX = 0.72f
    var rightBaseNormY = 0.80f
    var rightStickScale = 65f / 48f

    // Runtime input states
    private var buttonMask: Int = 0
    private var lastTouchInvalidateMs: Long = 0L
    private var lastRenderedButtonMask: Int = 0
    private var leftStickX: Float = 0f
    private var leftStickY: Float = 0f
    private var rightStickX: Float = 0f
    private var rightStickY: Float = 0f

    private var leftStickPointerId = -1
    private var leftCenterX = 0f
    private var leftCenterY = 0f
    private var leftCurrX = 0f
    private var leftCurrY = 0f

    private var rightStickPointerId = -1
    private var rightCenterX = 0f
    private var rightCenterY = 0f
    private var rightCurrX = 0f
    private var rightCurrY = 0f

    // Swipe Dodge Tracking (Mode 1)
    private var swipePointerId = -1
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private val swipeResetRunnable = Runnable {
        rightStickX = 0f
        rightStickY = 0f
        NativeBridge.updatePadState(buttonMask, leftStickX, leftStickY, rightStickX, rightStickY)
        invalidate()
    }

    // Performance HUD State
    private var fpsMode = FpsOverlayMode.HIDDEN
    private val perfStats = FloatArray(6)
    private val perfHistory = FloatArray(64)
    private var screenFps = 60.0f
    private var avgFrametimeMs = 16.67f
    private var worstFrametimeMs = 16.67f
    private var gameFps = 60.0f
    private var gameSpeed = 100.0f
    private var totalPresents = 0L
    private var lastSpikeReport: String? = null

    private val fpsBounds = RectF()
    private val graphBgRect = RectF()

    // --- Interactive Edit Mode State ---
    var isEditMode: Boolean = false
        private set
    private var selectedElementId: String? = null
    private var dragStartNormX = 0f
    private var dragStartNormY = 0f
    private var dragTouchStartX = 0f
    private var dragTouchStartY = 0f

    // Buttons collection (defaults = ARMSX2 layout, see resetToDefaultLayout)
    private val buttons = mutableListOf(
        // Face buttons (ARMSX2 default landscape layout: triangle top, square left, circle right, cross below)
        VirtualButton("CROSS", "X", BTN_CROSS, 0.86f, 0.65f, 29f),
        VirtualButton("CIRCLE", "O", BTN_CIRCLE, 0.92f, 0.55f, 29f),
        VirtualButton("SQUARE", "□", BTN_SQUARE, 0.80f, 0.55f, 29f),
        VirtualButton("TRIANGLE", "△", BTN_TRIANGLE, 0.86f, 0.45f, 29f),
        // Shoulders: L2/R2 above L1/R1
        VirtualButton("R1", "R1", BTN_R1, 0.92f, 0.23f, 28f),
        VirtualButton("R2", "R2", BTN_R2, 0.92f, 0.10f, 28f),
        VirtualButton("L1", "L1", BTN_L1, 0.08f, 0.23f, 28f),
        VirtualButton("L2", "L2", BTN_L2, 0.08f, 0.10f, 28f),
        // Stick clicks at the outer lower corners
        VirtualButton("L3", "L3", BTN_L3, 0.18f, 0.93f, 21f),
        VirtualButton("R3", "R3", BTN_R3, 0.82f, 0.93f, 21f),
        // D-pad: centre (0.10, 0.55), arms 75 dp from the centre (aspect ~2.17 for the x offsets)
        VirtualButton("DPAD_UP", "▲", BTN_UP, 0.10f, 0.459f, 28f),
        VirtualButton("DPAD_DOWN", "▼", BTN_DOWN, 0.10f, 0.641f, 28f),
        VirtualButton("DPAD_LEFT", "◀", BTN_LEFT, 0.058f, 0.55f, 28f),
        VirtualButton("DPAD_RIGHT", "▶", BTN_RIGHT, 0.142f, 0.55f, 28f),
        // Start, Select at the bottom middle; Menu (ARMSX2) is the settings button at the top right
        VirtualButton("START", "START", BTN_START, 0.55f, 0.92f, 24f),
        VirtualButton("SELECT", "SELECT", BTN_SELECT, 0.45f, 0.92f, 24f),
        VirtualButton("MENU", "EXIT", 0, 0.44f, 0.08f, 20f),
        VirtualButton("SETTINGS", "⚙", 0, 0.83f, 0.055f, 24f),
        // Dodge buttons (dodge mode 2 only; they replace the right stick there)
        VirtualButton("DODGE_UP", "▲ DUCK", 0, 0.65f, 0.68f, 24f, isDodgeButton = true, dodgeAxisY = -1.0f),
        VirtualButton("DODGE_DOWN", "▼ FLIP", 0, 0.65f, 0.88f, 24f, isDodgeButton = true, dodgeAxisY = 1.0f),
        VirtualButton("DODGE_LEFT", "◀ SWAY", 0, 0.57f, 0.78f, 24f, isDodgeButton = true, dodgeAxisX = -1.0f),
        VirtualButton("DODGE_RIGHT", "▶ SWAY", 0, 0.73f, 0.78f, 24f, isDodgeButton = true, dodgeAxisX = 1.0f)
    )

    // Custom Texture Modding Manager for In-Game Touch Controls
    private val textureManager = CustomTouchTextureManager(context)

    // God Hand Themed Vector & Texture Paints
    private val coreDiskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val outerGoldRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
    }
    private val innerBevelRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }
    private val activeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12f * density
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val stickTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 10f * density
        textAlign = Paint.Align.CENTER
        typeface = Typeface.MONOSPACE
        isFakeBoldText = true
        color = 0xFFF59E0B.toInt()
    }
    private val texturePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val textureActivePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = PorterDuffColorFilter(0x88000000.toInt(), PorterDuff.Mode.SRC_ATOP)
    }

    // PS2 / God Hand Button Symbol Specific Paints
    private val symTrianglePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 15f * density
        textAlign = Paint.Align.CENTER
        color = 0xFF34D399.toInt() // Martial Emerald
        typeface = Typeface.DEFAULT_BOLD
    }
    private val symCirclePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 15f * density
        textAlign = Paint.Align.CENTER
        color = 0xFFF87171.toInt() // Fiery Crimson
        typeface = Typeface.DEFAULT_BOLD
    }
    private val symCrossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 15f * density
        textAlign = Paint.Align.CENTER
        color = 0xFF60A5FA.toInt() // Oceanic Azure
        typeface = Typeface.DEFAULT_BOLD
    }
    private val symSquarePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 15f * density
        textAlign = Paint.Align.CENTER
        color = 0xFFF472B6.toInt() // God Hand Violet/Pink
        typeface = Typeface.DEFAULT_BOLD
    }
    private val symDpadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 14f * density
        textAlign = Paint.Align.CENTER
        color = 0xFFFDE047.toInt() // Amber Gold
        typeface = Typeface.DEFAULT_BOLD
    }
    private val symActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 15f * density
        textAlign = Paint.Align.CENTER
        color = 0xFFFFFFFF.toInt()
        typeface = Typeface.DEFAULT_BOLD
    }

    // Edit Mode Highlight Paints
    private val editSelectedStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        color = 0xFF38BDF8.toInt()
        pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f)
    }
    private val editToolbarBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xF00F172A.toInt()
    }
    private val editToolbarBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = 0xFFF59E0B.toInt()
    }
    private val editBtnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF1E293B.toInt()
    }
    private val editBtnTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 11f * density
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val editTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF59E0B.toInt()
        textSize = 12f * density
        typeface = Typeface.MONOSPACE
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }

    // Performance HUD Paints
    private val fpsBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xD00F172A.toInt() }
    private val fpsBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * density; color = 0x6638BDF8.toInt() }
    private val fpsDebugBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xF0090D16.toInt() }
    private val fpsDebugBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * density; color = 0x9938BDF8.toInt() }
    private val fpsHiddenBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0x44000000.toInt() }
    private val fpsDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fpsTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 11.5f * density
        typeface = Typeface.MONOSPACE
        isFakeBoldText = true
        textAlign = Paint.Align.LEFT
        setShadowLayer(4f, 1f, 1f, 0xDD000000.toInt())
    }
    private val fpsTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF38BDF8.toInt()
        textSize = 10.5f * density
        typeface = Typeface.MONOSPACE
        isFakeBoldText = true
        textAlign = Paint.Align.LEFT
        setShadowLayer(3f, 1f, 1f, 0xDD000000.toInt())
    }
    private val fpsBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF94A3B8.toInt()
        textSize = 9f * density
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
        setShadowLayer(3f, 1f, 1f, 0xDD000000.toInt())
    }
    private val fpsDebugTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 10.5f * density
        typeface = Typeface.MONOSPACE
        isFakeBoldText = true
        textAlign = Paint.Align.LEFT
        setShadowLayer(4f, 1f, 1f, 0xDD000000.toInt())
    }
    private val fpsDebugSubTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFCBD5E1.toInt()
        textSize = 9.5f * density
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.LEFT
        setShadowLayer(3f, 1f, 1f, 0xDD000000.toInt())
    }
    private val fpsHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF94A3B8.toInt()
        textSize = 8.5f * density
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.LEFT
        setShadowLayer(3f, 1f, 1f, 0xDD000000.toInt())
    }
    private val fpsHiddenTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FFFFFF.toInt(); textSize = 9f * density; typeface = Typeface.MONOSPACE; textAlign = Paint.Align.CENTER }
    private val graphBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xB0000000.toInt() }
    private val graphBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * density; color = 0x33FFFFFF.toInt() }
    private val graphLine16Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * density; color = 0x9922C55E.toInt() }
    private val graphLine33Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * density; color = 0x99F59E0B.toInt() }
    private val graphLabel16Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xBB22C55E.toInt(); textSize = 7.5f * density; typeface = Typeface.MONOSPACE; textAlign = Paint.Align.LEFT }
    private val graphLabel33Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xBBF59E0B.toInt(); textSize = 7.5f * density; typeface = Typeface.MONOSPACE; textAlign = Paint.Align.LEFT }
    private val graphBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f * density }

    // Preallocated scratch geometry & FPS string cache to avoid per-frame allocations in onDraw
    private val scratchRect = RectF()
    private val scratchP0 = PointF()
    private val scratchP1 = PointF()
    private val scratchHandles = FloatArray(16)
    private var cachedFpsCompactText: String = "60.0 FPS | 16.7 ms | 100%"
    private var cachedFpsLine1: String = "PRESENT: 60.0 FPS | 16.7 ms | Worst: 16.7 ms"
    private var cachedFpsLine2: String = "GAME EE: 60.0 FPS | 100% | Presents: 0"
    private var cachedFpsLine3: String = "Port by owaissseeee"
    private var cachedFpsTextW: Float = 140f * density
    private var cachedFpsDetailedW: Float = 220f * density

    init {
        updatePaintsOpacity()
    }

    // The controls' palette: the film's sky (Up is a balloon flight over a blue sky, with a white balloon house and a
    // red-orange balloon), not the old God Hand gold. The names of the paints are kept so nothing else has to move: the
    // "gold ring" is the sky-blue rim, the "inner bevel" the lighter sky inside it.
    private fun updatePaintsOpacity() {
        val alphaNorm = controlsOpacity.coerceIn(0.10f, 1.0f)
        val fillAlpha = (0x66 * alphaNorm).toInt().coerceIn(15, 255)
        val activeAlpha = (0xDD * alphaNorm).toInt().coerceIn(30, 255)
        val rimAlpha = (0xCC * alphaNorm).toInt().coerceIn(30, 255)
        val textAlpha = (0xEE * alphaNorm).toInt().coerceIn(40, 255)

        coreDiskPaint.color = (fillAlpha shl 24) or 0x0B2A4A            // deep sky blue, translucent
        activeGlowPaint.color = (activeAlpha shl 24) or 0xF2A83B        // sunset orange: a pressed button lights up
        outerGoldRingPaint.color = (rimAlpha shl 24) or 0x7EC8F0       // light sky blue rim
        innerBevelRingPaint.color = (rimAlpha shl 24) or 0x3C8FD6      // sky blue, a step darker
        textPaint.color = (textAlpha shl 24) or 0xFFFFFF
        stickTextPaint.color = (textAlpha shl 24) or 0xE8F4FF          // the stick's letters: off-white
        texturePaint.alpha = (alphaNorm * 255).toInt().coerceIn(25, 255)
    }

    private fun getSymbolPaint(id: String, isPressed: Boolean): Paint {
        if (isPressed) return symActivePaint
        return when (id) {
            "TRIANGLE" -> symTrianglePaint
            "CIRCLE" -> symCirclePaint
            "CROSS" -> symCrossPaint
            "SQUARE" -> symSquarePaint
            "DPAD_UP", "DPAD_DOWN", "DPAD_LEFT", "DPAD_RIGHT" -> symDpadPaint
            else -> textPaint
        }
    }

    fun applySettings(repo: SettingsRepository) {
        this.repo = repo
        val layout = repo.getCustomButtonLayout()
        for (btn in buttons) {
            val cfg = layout[btn.id]
            if (cfg != null) {
                btn.normX = cfg.normX
                btn.normY = cfg.normY
                btn.scale = cfg.scale
            }
        }
        val lStickCfg = layout["LEFT_STICK"]
        if (lStickCfg != null) {
            leftBaseNormX = lStickCfg.normX
            leftBaseNormY = lStickCfg.normY
            leftStickScale = lStickCfg.scale
        }
        val rStickCfg = layout["RIGHT_STICK"]
        if (rStickCfg != null) {
            rightBaseNormX = rStickCfg.normX
            rightBaseNormY = rStickCfg.normY
            rightStickScale = rStickCfg.scale
        }

        leftStickSticky = repo.leftStickSticky
        rightStickSticky = repo.rightStickSticky
        dodgeMode = repo.dodgeMode
        controlsOpacity = repo.touchControlsOpacity
        fpsMode = when (repo.fpsOverlayMode) {
            1 -> FpsOverlayMode.DETAILED_DEBUG
            2 -> FpsOverlayMode.HIDDEN
            else -> FpsOverlayMode.COMPACT
        }
        hapticController?.updateConfig(
            repo.vibrationEnabled,
            repo.touchVibrationEnabled,
            repo.inGameVibrationEnabled,
            repo.vibrationStrength
        )
        updatePaintsOpacity()
        updateCachedFpsStrings()
        invalidate()
    }

    fun startEditMode() {
        isEditMode = true
        selectedElementId = "CROSS"
        buttonMask = 0
        leftStickX = 0f
        leftStickY = 0f
        rightStickX = 0f
        rightStickY = 0f
        NativeBridge.updatePadState(0, 0f, 0f, 0f, 0f)
        invalidate()
    }

    fun exitEditMode(save: Boolean) {
        if (save) {
            val map = mutableMapOf<String, SettingsRepository.ButtonLayout>()
            for (btn in buttons) {
                map[btn.id] = SettingsRepository.ButtonLayout(btn.normX, btn.normY, btn.scale)
            }
            map["LEFT_STICK"] = SettingsRepository.ButtonLayout(leftBaseNormX, leftBaseNormY, leftStickScale)
            map["RIGHT_STICK"] = SettingsRepository.ButtonLayout(rightBaseNormX, rightBaseNormY, rightStickScale)
            onSaveEditLayout?.invoke(map)
        }
        isEditMode = false
        selectedElementId = null
        invalidate()
    }

    private var lastDrawnFps = 0

    private fun updateCachedFpsStrings() {
        when (fpsMode) {
            FpsOverlayMode.COMPACT -> {
                val info = String.format(Locale.US, "%.1f FPS | %.1f ms | %.0f%%", gameFps, avgFrametimeMs, gameSpeed)
                cachedFpsCompactText = info
                cachedFpsTextW = fpsTextPaint.measureText(info)
            }
            FpsOverlayMode.DETAILED_DEBUG -> {
                val l1 = String.format(Locale.US, "PRESENT: %.1f FPS | %.1f ms | Worst: %.1f ms", screenFps, avgFrametimeMs, worstFrametimeMs)
                val l2 = String.format(Locale.US, "GAME EE: %.1f FPS | %.0f%% | Presents: %d", gameFps, gameSpeed, totalPresents)
                val l3 = lastSpikeReport?.let { spike ->
                    val first = spike.substringBefore('\n')
                    if (first.length > 55) first.take(55) + "..." else first
                } ?: "Port by owaissseeee"
                cachedFpsLine1 = l1
                cachedFpsLine2 = l2
                cachedFpsLine3 = l3
                cachedFpsDetailedW = maxOf(
                    fpsDebugTextPaint.measureText(l1),
                    fpsDebugSubTextPaint.measureText(l2),
                    fpsHintPaint.measureText(l3)
                )
            }
            FpsOverlayMode.HIDDEN -> {}
        }
    }

    private val fpsUpdateRunnable = object : Runnable {
        override fun run() {
            val hasHistory = (fpsMode == FpsOverlayMode.DETAILED_DEBUG)
            if (NativeBridge.getPerformanceStats(perfStats, if (hasHistory) perfHistory else null)) {
                screenFps = perfStats[0]
                avgFrametimeMs = perfStats[1]
                worstFrametimeMs = perfStats[2]
                gameFps = perfStats[3]
                gameSpeed = perfStats[4]
                totalPresents = perfStats[5].toLong()
            }
            if (hasHistory) {
                lastSpikeReport = NativeBridge.getLastSpikeReport()
            }
            if (fpsMode != FpsOverlayMode.HIDDEN) {
                val curFpsInt = if (fpsMode == FpsOverlayMode.COMPACT) gameFps.toInt() else screenFps.toInt()
                if (fpsMode == FpsOverlayMode.DETAILED_DEBUG || kotlin.math.abs(curFpsInt - lastDrawnFps) >= 1 || lastDrawnFps == 0) {
                    lastDrawnFps = curFpsInt
                    updateCachedFpsStrings()
                    invalidate()
                }
            }
            val interval = if (fpsMode == FpsOverlayMode.DETAILED_DEBUG) 250L else 1000L
            postDelayed(this, interval)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(fpsUpdateRunnable)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(fpsUpdateRunnable)
        handler.removeCallbacks(swipeResetRunnable)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        // 1. Draw Touch Controls if enabled (or in Edit Mode)
        if (showTouchControls || isEditMode) {
            // Draw Left Analog Stick
            drawLeftStick(canvas, w, h)

            // Draw Right Analog Stick ONLY if dodgeMode == DODGE_MODE_STICK
            if (dodgeMode == DODGE_MODE_STICK) {
                drawRightStick(canvas, w, h)
            }

            // Draw Buttons (Filtering dodge buttons based on dodgeMode)
            for (btn in buttons) {
                if (btn.isDodgeButton && dodgeMode != DODGE_MODE_BUTTONS) continue

                val bx = w * btn.normX
                val by = h * btn.normY
                val br = btn.effectiveRadiusDp * density
                val isPressed = btn.activePointerId != -1

                drawButton(canvas, btn, bx, by, br, isPressed)

                // Highlight selected button in Edit Mode
                if (isEditMode && selectedElementId == btn.id) {
                    canvas.drawCircle(bx, by, br + 5f * density, editSelectedStrokePaint)
                }
            }
        } else {
            // If touch controls are hidden for physical gamepad, always keep EXIT and SETTINGS accessible
            drawSettingsAndMenuButtons(canvas, w, h)
        }

        // 2. Draw Performance HUD Overlay (if not in edit mode)
        if (!isEditMode) {
            drawFpsOverlay(canvas)
        } else {
            // Draw Edit Mode Toolbar & Controls
            drawEditToolbar(canvas, w, h)
        }
    }

    private fun drawButton(canvas: Canvas, btn: VirtualButton, bx: Float, by: Float, br: Float, isPressed: Boolean) {
        val customTex = textureManager.getTexture(btn.id)
        if (customTex != null) {
            scratchRect.set(bx - br, by - br, bx + br, by + br)
            canvas.drawBitmap(customTex, null, scratchRect, if (isPressed) textureActivePaint else texturePaint)
        } else {
            // God Hand Martial Arts Themed Vector Button:
            // Dark obsidian leather core + dual burnished gold metallic rings
            canvas.drawCircle(bx, by, br, if (isPressed) activeGlowPaint else coreDiskPaint)
            canvas.drawCircle(bx, by, br, outerGoldRingPaint)
            canvas.drawCircle(bx, by, br * 0.82f, innerBevelRingPaint)

            val symPaint = getSymbolPaint(btn.id, isPressed)
            canvas.drawText(btn.label, bx, by + 4.5f * density, symPaint)
        }
    }

    private fun drawLeftStick(canvas: Canvas, w: Float, h: Float) {
        val lx = if (leftStickSticky || leftStickPointerId == -1) (w * leftBaseNormX) else leftCenterX
        val ly = if (leftStickSticky || leftStickPointerId == -1) (h * leftBaseNormY) else leftCenterY
        val stickRadius = 56f * density * leftStickScale

        val baseTex = textureManager.getTexture("STICK_BASE")
        if (baseTex != null) {
            scratchRect.set(lx - stickRadius, ly - stickRadius, lx + stickRadius, ly + stickRadius)
            canvas.drawBitmap(baseTex, null, scratchRect, texturePaint)
        } else {
            // Outer Compass Rim & Core
            canvas.drawCircle(lx, ly, stickRadius, coreDiskPaint)
            canvas.drawCircle(lx, ly, stickRadius, outerGoldRingPaint)
            canvas.drawCircle(lx, ly, stickRadius * 0.85f, innerBevelRingPaint)
            // Compass axis crosshairs
            canvas.drawLine(lx - stickRadius * 0.35f, ly, lx + stickRadius * 0.35f, ly, innerBevelRingPaint)
            canvas.drawLine(lx, ly - stickRadius * 0.35f, lx, ly + stickRadius * 0.35f, innerBevelRingPaint)
        }

        val lKnobX = if (leftStickPointerId != -1) leftCurrX else lx
        val lKnobY = if (leftStickPointerId != -1) leftCurrY else ly
        val knobRadius = 26f * density * leftStickScale

        val knobTex = textureManager.getTexture("STICK_KNOB")
        if (knobTex != null) {
            scratchRect.set(lKnobX - knobRadius, lKnobY - knobRadius, lKnobX + knobRadius, lKnobY + knobRadius)
            canvas.drawBitmap(knobTex, null, scratchRect, if (leftStickPointerId != -1) textureActivePaint else texturePaint)
        } else {
            canvas.drawCircle(lKnobX, lKnobY, knobRadius, if (leftStickPointerId != -1) activeGlowPaint else outerGoldRingPaint)
            canvas.drawCircle(lKnobX, lKnobY, knobRadius * 0.82f, coreDiskPaint)
        }

        if (isEditMode && selectedElementId == "LEFT_STICK") {
            canvas.drawCircle(lx, ly, stickRadius + 6f * density, editSelectedStrokePaint)
        }
    }

    private fun drawRightStick(canvas: Canvas, w: Float, h: Float) {
        val rx = if (rightStickSticky || rightStickPointerId == -1) (w * rightBaseNormX) else rightCenterX
        val ry = if (rightStickSticky || rightStickPointerId == -1) (h * rightBaseNormY) else rightCenterY
        val rRadius = 48f * density * rightStickScale

        val baseTex = textureManager.getTexture("RIGHT_STICK_BASE") ?: textureManager.getTexture("STICK_BASE")
        if (baseTex != null) {
            scratchRect.set(rx - rRadius, ry - rRadius, rx + rRadius, ry + rRadius)
            canvas.drawBitmap(baseTex, null, scratchRect, texturePaint)
        } else {
            // God Hand Dodge Roulette Rim & Core
            canvas.drawCircle(rx, ry, rRadius, coreDiskPaint)
            canvas.drawCircle(rx, ry, rRadius, outerGoldRingPaint)
            canvas.drawCircle(rx, ry, rRadius * 0.85f, innerBevelRingPaint)
        }

        val rKnobX = if (rightStickPointerId != -1) rightCurrX else rx
        val rKnobY = if (rightStickPointerId != -1) rightCurrY else ry
        val knobRadius = 22f * density * rightStickScale

        val knobTex = textureManager.getTexture("RIGHT_STICK_KNOB") ?: textureManager.getTexture("STICK_KNOB")
        if (knobTex != null) {
            scratchRect.set(rKnobX - knobRadius, rKnobY - knobRadius, rKnobX + knobRadius, rKnobY + knobRadius)
            canvas.drawBitmap(knobTex, null, scratchRect, if (rightStickPointerId != -1) textureActivePaint else texturePaint)
        } else {
            canvas.drawCircle(rKnobX, rKnobY, knobRadius, if (rightStickPointerId != -1) activeGlowPaint else outerGoldRingPaint)
            canvas.drawCircle(rKnobX, rKnobY, knobRadius * 0.82f, coreDiskPaint)
        }

        if (isEditMode && selectedElementId == "RIGHT_STICK") {
            canvas.drawCircle(rx, ry, rRadius + 6f * density, editSelectedStrokePaint)
        }
    }

    private fun drawEditToolbar(canvas: Canvas, w: Float, h: Float) {
        // Bottom toolbar card
        val barH = 50f * density
        val barTop = h - barH - 8f * density
        scratchRect.set(16f * density, barTop, w - 16f * density, h - 8f * density)
        canvas.drawRoundRect(scratchRect, 10f * density, 10f * density, editToolbarBgPaint)
        canvas.drawRoundRect(scratchRect, 10f * density, 10f * density, editToolbarBorderPaint)

        val title = "EDIT CONTROLS: " + (selectedElementId ?: "Tap any button to select & drag")
        canvas.drawText(title, w / 2f, barTop + 18f * density, editTitlePaint)

        // Action Buttons: [- Size], [+ Size], [RESET], [DONE]
        drawToolbarButton(canvas, "[-] Size", w * 0.20f, barTop + 34f * density, 40f * density, 12f * density)
        drawToolbarButton(canvas, "[+] Size", w * 0.40f, barTop + 34f * density, 40f * density, 12f * density)
        drawToolbarButton(canvas, "RESET", w * 0.65f, barTop + 34f * density, 45f * density, 12f * density)
        drawToolbarButton(canvas, "SAVE & EXIT", w * 0.85f, barTop + 34f * density, 55f * density, 12f * density)
    }

    private fun drawToolbarButton(canvas: Canvas, label: String, cx: Float, cy: Float, halfW: Float, halfH: Float) {
        scratchRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        canvas.drawRoundRect(scratchRect, 4f * density, 4f * density, editBtnPaint)
        canvas.drawRoundRect(scratchRect, 4f * density, 4f * density, editToolbarBorderPaint)
        canvas.drawText(label, cx, cy + 4f * density, editBtnTextPaint)
    }

    private fun drawFpsOverlay(canvas: Canvas) {
        val left = 20f * density
        val top = 12f * density

        when (fpsMode) {
            FpsOverlayMode.COMPACT -> {
                val textH = 22f * density
                fpsBounds.set(left, top, left + cachedFpsTextW + 12f * density, top + textH)
                canvas.drawText(cachedFpsCompactText, left, top + 15f * density, fpsTextPaint)
            }

            FpsOverlayMode.DETAILED_DEBUG -> {
                fpsBounds.set(left, top, left + cachedFpsDetailedW + 12f * density, top + 50f * density)
                canvas.drawText(cachedFpsLine1, left, top + 13f * density, fpsDebugTextPaint)
                canvas.drawText(cachedFpsLine2, left, top + 27f * density, fpsDebugSubTextPaint)
                canvas.drawText(cachedFpsLine3, left, top + 42f * density, fpsHintPaint)
            }

            FpsOverlayMode.HIDDEN -> {
                fpsBounds.setEmpty()
            }
        }
    }

    private fun drawSettingsAndMenuButtons(canvas: Canvas, w: Float, h: Float) {
        for (btn in buttons) {
            if (btn.id == "SETTINGS" || btn.id == "MENU") {
                val bx = w * btn.normX
                val by = h * btn.normY
                val br = btn.effectiveRadiusDp * density
                val isPressed = btn.activePointerId != -1
                drawButton(canvas, btn, bx, by, br, isPressed)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val action = event.actionMasked
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)

        if (isEditMode) {
            return handleEditModeTouch(event, w, h)
        }

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = event.getX(idx)
                val y = event.getY(idx)

                // Virtual Buttons
                var hitButton = false
                for (btn in buttons) {
                    if (btn.isDodgeButton && dodgeMode != DODGE_MODE_BUTTONS) continue
                    if (!showTouchControls && btn.id != "MENU" && btn.id != "SETTINGS") continue

                    val bx = w * btn.normX
                    val by = h * btn.normY
                    val br = btn.effectiveRadiusDp * density * 1.25f

                    if (hypot(x - bx, y - by) <= br) {
                        btn.activePointerId = pid
                        hitButton = true
                        if (btn.id == "MENU" || btn.id == "SETTINGS") {
                            hapticTick()
                        }

                        if (btn.id == "MENU") {
                            onExitClicked?.invoke()
                        } else if (btn.id == "SETTINGS") {
                            onSettingsClicked?.invoke()
                        } else if (btn.isDodgeButton) {
                            if (btn.dodgeAxisX != 0f) rightStickX = btn.dodgeAxisX
                            if (btn.dodgeAxisY != 0f) rightStickY = btn.dodgeAxisY
                        }
                    }
                }

                // 3. Check Thumbsticks & Swipe Zone
                if (!hitButton && showTouchControls) {
                    val rBaseX = w * rightBaseNormX
                    val rBaseY = h * rightBaseNormY
                    val rRadius = 48f * density * rightStickScale

                    if (dodgeMode == DODGE_MODE_STICK) {
                        val inRightStickZone = if (rightStickSticky) {
                            hypot(x - rBaseX, y - rBaseY) <= rRadius * 2.0f
                        } else {
                            x > w * 0.50f && y > h * 0.40f
                        }
                        if (inRightStickZone && rightStickPointerId == -1) {
                            rightStickPointerId = pid
                            rightCenterX = if (rightStickSticky) rBaseX else x
                            rightCenterY = if (rightStickSticky) rBaseY else y
                            val maxR = 48f * density * rightStickScale
                            val dx = x - rightCenterX
                            val dy = y - rightCenterY
                            val dist = hypot(dx, dy)
                            val clamped = min(dist, maxR)
                            val angle = atan2(dy, dx)
                            rightCurrX = rightCenterX + cos(angle) * clamped
                            rightCurrY = rightCenterY + sin(angle) * clamped
                            rightStickX = (dx / maxR).coerceIn(-1f, 1f)
                            rightStickY = (dy / maxR).coerceIn(-1f, 1f)
                        }
                    } else if (dodgeMode == DODGE_MODE_SWIPE) {
                        // Swipe dodge trigger zone on right side
                        if (x > w * 0.50f && swipePointerId == -1) {
                            swipePointerId = pid
                            swipeStartX = x
                            swipeStartY = y
                        }
                    }

                    // Left Movement Stick
                    val lBaseX = w * leftBaseNormX
                    val lBaseY = h * leftBaseNormY
                    val lRadius = 56f * density * leftStickScale
                    val inLeftStickZone = if (leftStickSticky) {
                        hypot(x - lBaseX, y - lBaseY) <= lRadius * 2.0f
                    } else {
                        x < w * 0.45f && y > h * 0.35f
                    }

                    if (inLeftStickZone && leftStickPointerId == -1) {
                        leftStickPointerId = pid
                        leftCenterX = if (leftStickSticky) lBaseX else x
                        leftCenterY = if (leftStickSticky) lBaseY else y
                        val maxR = 56f * density * leftStickScale
                        val dx = x - leftCenterX
                        val dy = y - leftCenterY
                        val dist = hypot(dx, dy)
                        val clamped = min(dist, maxR)
                        val angle = atan2(dy, dx)
                        leftCurrX = leftCenterX + cos(angle) * clamped
                        leftCurrY = leftCenterY + sin(angle) * clamped
                        val rawY = (dy / maxR).coerceIn(-1f, 1f)
                        leftStickX = (dx / maxR).coerceIn(-1f, 1f)
                        leftStickY = rawY

                        val isForward = (rawY < -0.30f)
                        if (repo.fpsIdx == 1) {
                            if (isForward && !wasMovingForward) {
                                val now = android.os.SystemClock.uptimeMillis()
                                if (now - lastForwardTapTime in 40L..450L) {
                                    leftStickY = -1.0f
                                }
                                lastForwardTapTime = now
                                wasMovingForward = true
                            } else if (!isForward) {
                                wasMovingForward = false
                            }
                        }
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val p = event.getPointerId(i)
                    val x = event.getX(i)
                    val y = event.getY(i)

                    if (p == leftStickPointerId) {
                        val maxR = 56f * density * leftStickScale
                        val dx = x - leftCenterX
                        val dy = y - leftCenterY
                        val dist = hypot(dx, dy)
                        val clamped = min(dist, maxR)
                        val angle = atan2(dy, dx)
                        leftCurrX = leftCenterX + cos(angle) * clamped
                        leftCurrY = leftCenterY + sin(angle) * clamped
                        val rawY = (dy / maxR).coerceIn(-1f, 1f)
                        leftStickX = (dx / maxR).coerceIn(-1f, 1f)
                        leftStickY = rawY

                        val isForward = (rawY < -0.30f)
                        if (repo.fpsIdx == 1) {
                            if (isForward && !wasMovingForward) {
                                val now = android.os.SystemClock.uptimeMillis()
                                if (now - lastForwardTapTime in 40L..450L) {
                                    leftStickY = -1.0f
                                }
                                lastForwardTapTime = now
                                wasMovingForward = true
                            } else if (!isForward) {
                                wasMovingForward = false
                            }
                        }
                    } else if (p == rightStickPointerId) {
                        val maxR = 48f * density * rightStickScale
                        val dx = x - rightCenterX
                        val dy = y - rightCenterY
                        val dist = hypot(dx, dy)
                        val clamped = min(dist, maxR)
                        val angle = atan2(dy, dx)
                        rightCurrX = rightCenterX + cos(angle) * clamped
                        rightCurrY = rightCenterY + sin(angle) * clamped
                        rightStickX = (dx / maxR).coerceIn(-1f, 1f)
                        rightStickY = (dy / maxR).coerceIn(-1f, 1f)
                    } else if (p == swipePointerId && dodgeMode == DODGE_MODE_SWIPE) {
                        val dx = x - swipeStartX
                        val dy = y - swipeStartY
                        val threshold = 32f * density
                        if (hypot(dx, dy) >= threshold) {
                            if (abs(dy) > abs(dx)) {
                                rightStickY = if (dy < 0) -1.0f else 1.0f
                                rightStickX = 0f
                            } else {
                                rightStickX = if (dx < 0) -1.0f else 1.0f
                                rightStickY = 0f
                            }
                            swipePointerId = -1 // Consumed swipe
                            handler.removeCallbacks(swipeResetRunnable)
                            handler.postDelayed(swipeResetRunnable, 160L)
                        }
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                for (btn in buttons) {
                    if (btn.activePointerId == pid || action == MotionEvent.ACTION_CANCEL) {
                        btn.activePointerId = -1
                        if (btn.isDodgeButton) {
                            if (btn.dodgeAxisX != 0f) rightStickX = 0f
                            if (btn.dodgeAxisY != 0f) rightStickY = 0f
                        }
                    }
                }
                if (pid == leftStickPointerId || action == MotionEvent.ACTION_CANCEL) {
                    leftStickPointerId = -1
                    leftStickX = 0f
                    leftStickY = 0f
                    wasMovingForward = false
                }
                if (pid == rightStickPointerId || action == MotionEvent.ACTION_CANCEL) {
                    rightStickPointerId = -1
                    rightStickX = 0f
                    rightStickY = 0f
                }
                if (pid == swipePointerId || action == MotionEvent.ACTION_CANCEL) {
                    swipePointerId = -1
                }
            }
        }

        // Recompute combined button mask & dispatch
        var mask = 0
        for (btn in buttons) {
            if (btn.activePointerId != -1 && !btn.isDodgeButton) {
                mask = mask or btn.mask
            }
        }
        val prevMask = buttonMask
        buttonMask = mask
        NativeBridge.updatePadState(buttonMask, leftStickX, leftStickY, rightStickX, rightStickY)

        val nowMs = android.os.SystemClock.uptimeMillis()
        if (buttonMask != lastRenderedButtonMask ||
            action == MotionEvent.ACTION_DOWN ||
            action == MotionEvent.ACTION_UP ||
            action == MotionEvent.ACTION_POINTER_DOWN ||
            action == MotionEvent.ACTION_POINTER_UP ||
            action == MotionEvent.ACTION_CANCEL ||
            (nowMs - lastTouchInvalidateMs >= 33L)) {
            lastRenderedButtonMask = buttonMask
            lastTouchInvalidateMs = nowMs
            invalidate()
        }
        return true
    }

    private fun handleEditModeTouch(event: MotionEvent, w: Float, h: Float): Boolean {
        val action = event.actionMasked
        val x = event.x
        val y = event.y

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                val barTop = h - 58f * density
                if (y >= barTop) {
                    // Check Toolbar buttons
                    if (x in (w * 0.20f - 40f * density)..(w * 0.20f + 40f * density)) {
                        adjustSelectedScale(-0.10f)
                    } else if (x in (w * 0.40f - 40f * density)..(w * 0.40f + 40f * density)) {
                        adjustSelectedScale(+0.10f)
                    } else if (x in (w * 0.65f - 45f * density)..(w * 0.65f + 45f * density)) {
                        resetToDefaultLayout()
                    } else if (x in (w * 0.85f - 55f * density)..(w * 0.85f + 55f * density)) {
                        hapticTick()
                        exitEditMode(save = true)
                    }
                    return true
                }

                // Check hit on buttons
                var hit = false
                for (btn in buttons) {
                    if (btn.isDodgeButton && dodgeMode != DODGE_MODE_BUTTONS) continue

                    val bx = w * btn.normX
                    val by = h * btn.normY
                    val br = btn.effectiveRadiusDp * density * 1.3f

                    if (hypot(x - bx, y - by) <= br) {
                        selectedElementId = btn.id
                        dragStartNormX = btn.normX
                        dragStartNormY = btn.normY
                        dragTouchStartX = x
                        dragTouchStartY = y
                        hit = true
                        hapticTick()
                        break
                    }
                }

                if (!hit) {
                    // Check hit on sticks
                    val lx = w * leftBaseNormX
                    val ly = h * leftBaseNormY
                    val lRadius = 56f * density * leftStickScale
                    if (hypot(x - lx, y - ly) <= lRadius) {
                        selectedElementId = "LEFT_STICK"
                        dragStartNormX = leftBaseNormX
                        dragStartNormY = leftBaseNormY
                        dragTouchStartX = x
                        dragTouchStartY = y
                        hit = true
                        hapticTick()
                    } else if (dodgeMode == DODGE_MODE_STICK) {
                        val rx = w * rightBaseNormX
                        val ry = h * rightBaseNormY
                        val rRadius = 48f * density * rightStickScale
                        if (hypot(x - rx, y - ry) <= rRadius) {
                            selectedElementId = "RIGHT_STICK"
                            dragStartNormX = rightBaseNormX
                            dragStartNormY = rightBaseNormY
                            dragTouchStartX = x
                            dragTouchStartY = y
                            hit = true
                            hapticTick()
                        }
                    }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dxNorm = (x - dragTouchStartX) / w
                val dyNorm = (y - dragTouchStartY) / h

                if (selectedElementId == "LEFT_STICK") {
                    leftBaseNormX = (dragStartNormX + dxNorm).coerceIn(0.05f, 0.95f)
                    leftBaseNormY = (dragStartNormY + dyNorm).coerceIn(0.05f, 0.90f)
                } else if (selectedElementId == "RIGHT_STICK") {
                    rightBaseNormX = (dragStartNormX + dxNorm).coerceIn(0.05f, 0.95f)
                    rightBaseNormY = (dragStartNormY + dyNorm).coerceIn(0.05f, 0.90f)
                } else if (selectedElementId != null) {
                    for (btn in buttons) {
                        if (btn.id == selectedElementId) {
                            btn.normX = (dragStartNormX + dxNorm).coerceIn(0.05f, 0.95f)
                            btn.normY = (dragStartNormY + dyNorm).coerceIn(0.05f, 0.90f)
                            break
                        }
                    }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                invalidate()
                return true
            }
        }
        return true
    }

    private fun adjustSelectedScale(delta: Float) {
        hapticTick()
        if (selectedElementId == "LEFT_STICK") {
            leftStickScale = (leftStickScale + delta).coerceIn(0.6f, 2.0f)
        } else if (selectedElementId == "RIGHT_STICK") {
            rightStickScale = (rightStickScale + delta).coerceIn(0.6f, 2.0f)
        } else if (selectedElementId != null) {
            for (btn in buttons) {
                if (btn.id == selectedElementId) {
                    btn.scale = (btn.scale + delta).coerceIn(0.6f, 2.2f)
                    break
                }
            }
        }
        invalidate()
    }

    fun resetToDefaultLayout() {
        hapticTick()
        leftBaseNormX = 0.28f
        leftBaseNormY = 0.80f
        leftStickScale = 65f / 56f

        rightBaseNormX = 0.72f
        rightBaseNormY = 0.80f
        rightStickScale = 65f / 48f

        val defaults = mapOf(
            "CROSS" to Pair(0.86f, 0.65f),
            "CIRCLE" to Pair(0.92f, 0.55f),
            "SQUARE" to Pair(0.80f, 0.55f),
            "TRIANGLE" to Pair(0.86f, 0.45f),
            "R1" to Pair(0.92f, 0.23f),
            "R2" to Pair(0.92f, 0.10f),
            "L1" to Pair(0.08f, 0.23f),
            "L2" to Pair(0.08f, 0.10f),
            "L3" to Pair(0.18f, 0.93f),
            "R3" to Pair(0.82f, 0.93f),
            "DPAD_UP" to Pair(0.10f, 0.459f),
            "DPAD_DOWN" to Pair(0.10f, 0.641f),
            "DPAD_LEFT" to Pair(0.058f, 0.55f),
            "DPAD_RIGHT" to Pair(0.142f, 0.55f),
            "START" to Pair(0.55f, 0.92f),
            "SELECT" to Pair(0.45f, 0.92f),
            "MENU" to Pair(0.44f, 0.08f),
            "SETTINGS" to Pair(0.83f, 0.055f),
            "DODGE_UP" to Pair(0.65f, 0.68f),
            "DODGE_DOWN" to Pair(0.65f, 0.88f),
            "DODGE_LEFT" to Pair(0.57f, 0.78f),
            "DODGE_RIGHT" to Pair(0.73f, 0.78f)
        )

        for (btn in buttons) {
            val def = defaults[btn.id]
            if (def != null) {
                btn.normX = def.first
                btn.normY = def.second
                btn.scale = 1.0f
            }
        }
        invalidate()
    }

    private fun hapticTick() {
        hapticController?.triggerTouchTap()
    }

}

/**
 * Handles discovery, decoding, and caching of custom .png textures for on-screen touch controls.
 * Users can drop custom PNGs into Android/data/org.ps2recomp.upandroid/files/touch_textures/
 * to completely skin each button in-game!
 */
class CustomTouchTextureManager(private val context: Context) {
    private val textureCache = mutableMapOf<String, Bitmap?>()
    private val texturesDir: File by lazy {
        File(context.getExternalFilesDir(null), "touch_textures").also {
            if (!it.exists()) it.mkdirs()
        }
    }

    private val idToFileName = mapOf(
        "TRIANGLE" to "btn_triangle.png",
        "CIRCLE" to "btn_circle.png",
        "CROSS" to "btn_cross.png",
        "SQUARE" to "btn_square.png",
        "L1" to "btn_l1.png",
        "L2" to "btn_l2.png",
        "R1" to "btn_r1.png",
        "R2" to "btn_r2.png",
        "DPAD_UP" to "dpad_up.png",
        "DPAD_DOWN" to "dpad_down.png",
        "DPAD_LEFT" to "dpad_left.png",
        "DPAD_RIGHT" to "dpad_right.png",
        "START" to "btn_start.png",
        "MENU" to "btn_exit.png",
        "SETTINGS" to "btn_settings.png",
        "DODGE_UP" to "dodge_up.png",
        "DODGE_DOWN" to "dodge_down.png",
        "DODGE_LEFT" to "dodge_left.png",
        "DODGE_RIGHT" to "dodge_right.png",
        "STICK_BASE" to "stick_base.png",
        "STICK_KNOB" to "stick_knob.png",
        "RIGHT_STICK_BASE" to "dodge_stick_base.png",
        "RIGHT_STICK_KNOB" to "dodge_stick_knob.png"
    )

    fun getTexture(id: String): Bitmap? {
        if (textureCache.containsKey(id)) {
            return textureCache[id]
        }
        val fileName = idToFileName[id] ?: "${id.lowercase(Locale.US)}.png"
        val file = File(texturesDir, fileName)
        var bmp: Bitmap? = null
        if (file.exists() && file.length() > 0) {
            try {
                bmp = BitmapFactory.decodeFile(file.absolutePath)
            } catch (_: Exception) {}
        }
        if (bmp == null) {
            // Check assets (touch_icons, touchicon, touch_textures)
            val assetFolders = arrayOf("touch_icons", "touchicon", "touch_textures")
            for (folder in assetFolders) {
                try {
                    context.assets.open("$folder/$fileName").use { stream ->
                        bmp = BitmapFactory.decodeStream(stream)
                    }
                    if (bmp != null) break
                } catch (_: Exception) {}
            }
        }
        textureCache[id] = bmp
        return bmp
    }

    fun clearCache() {
        textureCache.clear()
    }
}

