package org.ps2recomp.upandroid

import android.app.AlertDialog
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Bundle
import android.os.PerformanceHintManager
import android.os.Process
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import org.ps2recomp.upandroid.ui.SettingsDialog
import org.ps2recomp.upandroid.ui.TouchControllerOverlay
import kotlin.math.abs

class GameActivity : ComponentActivity(), SurfaceHolder.Callback {

    private lateinit var settings: SettingsRepository
    private lateinit var surfaceView: SurfaceView
    private lateinit var touchOverlay: TouchControllerOverlay
    private lateinit var hapticController: HapticController
    private var lastGameMotorState: Int = 0
    private var inputManager: InputManager? = null
    private var adpfSession: PerformanceHintManager.Session? = null
    private var adpfInitialized = false
    private var inGameSettingsDialog: SettingsDialog? = null
    private var lastBackPressTimeMs = 0L
    private var backPressCount = 0

    // The display's refresh rate feeds the native present throttle, so the GS caps presentation to the real display
    // rate instead of a fixed 60 Hz. Phones switch 60/120 Hz dynamically, so a listener keeps it current.
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = applyRefreshRate()
        override fun onDisplayRemoved(displayId: Int) = applyRefreshRate()
        override fun onDisplayChanged(displayId: Int) = applyRefreshRate()
    }

    // The display's refresh rate, or 60 Hz if it cannot be read.
    private fun displayRefreshRate(): Float = try {
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        wm?.defaultDisplay?.refreshRate ?: 60.0f
    } catch (_: Throwable) {
        60.0f
    }

    // Pushes the real refresh rate to the native present throttle (which caps the GS's FIFO present to the display rate)
    // and tells the Surface the display's refresh rate. FRAME_RATE_COMPATIBILITY_DEFAULT (not FIXED_SOURCE): a fixed rate
    // (e.g. 120 Hz on a 120 Hz panel) is a rate the GS cannot sustain at a high internal resolution — at 2x it renders
    // slower than the display and commits below 120, so a fixed rate starves the Surface's buffer queue and blanks the
    // screen. DEFAULT lets SurfaceFlinger adapt to the GS's actual commit rate at every internal resolution while still
    // allowing a fast enough GS to run at the full display rate. This is the compatibility Android recommends for games.
    private fun applyRefreshRate(surface: Surface? = null) {
        val rate = displayRefreshRate()
        NativeBridge.setRefreshRate(rate)
        surface?.let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    it.setFrameRate(
                        rate,
                        Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                        Surface.CHANGE_FRAME_RATE_ALWAYS
                    )
                } catch (_: Throwable) {}
            }
        }
    }

    private val importSaveLauncher = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri: android.net.Uri? ->
        if (uri != null) {
            val (ok, message) = SaveManager.importSaveFromZip(this, uri)
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
            inGameSettingsDialog?.refreshActiveTab()
        }
    }

    fun getSaveStatesDir(): java.io.File {
        val dir = getExternalFilesDir("savestates") ?: java.io.File(filesDir, "savestates")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun performQuickSave(slot: Int = settings.activeSaveStateSlot) {
        val dir = getSaveStatesDir().absolutePath
        val ok = NativeBridge.saveState(slot, dir)
        if (ok) {
            android.widget.Toast.makeText(this, "⚡ Quick Saved (Slot $slot)", android.widget.Toast.LENGTH_SHORT).show()
            inGameSettingsDialog?.refreshActiveTab()
        } else {
            android.widget.Toast.makeText(this, "❌ Quick Save Failed (Slot $slot)", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun performQuickLoad(slot: Int = settings.activeSaveStateSlot) {
        val dir = getSaveStatesDir().absolutePath
        val ok = NativeBridge.loadState(slot, dir)
        if (ok) {
            android.widget.Toast.makeText(this, "⚡ Quick Loaded (Slot $slot)", android.widget.Toast.LENGTH_SHORT).show()
            inGameSettingsDialog?.dismiss()
        } else {
            android.widget.Toast.makeText(this, "❌ Load Failed: Slot $slot is empty", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private var lastReportedAdpfNanos = -1L
    private var lastAdpfReportTimeNanos = 0L

    private fun ensureAdpfSession() {
        if (adpfInitialized || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val tids = NativeBridge.getPerformanceThreadIds()
        if (tids.isNotEmpty()) {
            try {
                val phm = getSystemService(PerformanceHintManager::class.java)
                adpfSession = phm?.createHintSession(tids, 33_333_333L)
                adpfInitialized = true
            } catch (_: Throwable) {}
        }
    }

    private val adpfFrameCallback = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isFinishing && !isDestroyed) {
                try {
                    val allowRumble = settings.vibrationEnabled &&
                        settings.inGameVibrationEnabled &&
                        inGameSettingsDialog == null
                    val packedState = NativeBridge.pollFrameState(allowRumble)

                    // Sync PS2 DualShock 2 rumble state -> background HapticController (1 atomic read/frame; zero stall)
                    val canRumble = allowRumble
                    if (canRumble) {
                        val motorState = ((packedState ushr 21) and 0xFFFFL).toInt()
                        if (motorState != lastGameMotorState) {
                            lastGameMotorState = motorState
                            hapticController.updateGameRumble(motorState)
                        }
                    } else if (lastGameMotorState != 0) {
                        lastGameMotorState = 0
                        hapticController.cancelGameRumble()
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        ensureAdpfSession()
                        val duration = ((packedState ushr 37) and 0x3FFFFFFL) * 1000L
                        if (duration > 0L) {
                            val reported = maxOf(duration, 30_000_000L)
                            if (reported != lastReportedAdpfNanos || (frameTimeNanos - lastAdpfReportTimeNanos) >= 250_000_000L) {
                                lastReportedAdpfNanos = reported
                                lastAdpfReportTimeNanos = frameTimeNanos
                                try {
                                    adpfSession?.reportActualWorkDuration(reported)
                                } catch (_: Throwable) {}
                            }
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    if (!isFinishing && !isDestroyed) {
                        android.view.Choreographer.getInstance().postFrameCallback(this)
                    }
                }
            }
        }
    }

    private fun enforceSixtyHzDisplayMode() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val params = window.attributes
                params.preferredRefreshRate = 60.0f
                try {
                    val currentDisplay = display
                    val modes = currentDisplay?.supportedModes ?: emptyArray()
                    val mode60 = modes.firstOrNull { kotlin.math.abs(it.refreshRate - 60.0f) < 0.5f }
                    if (mode60 != null) {
                        params.preferredDisplayModeId = mode60.modeId
                    }
                } catch (_: Throwable) {}
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    params.setFrameRateBoostOnTouchEnabled(false)
                }
                window.attributes = params
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    @Suppress("DEPRECATION")
                    val modes = windowManager.defaultDisplay.supportedModes
                    val mode60 = modes.firstOrNull { kotlin.math.abs(it.refreshRate - 60.0f) < 0.5f }
                    if (mode60 != null) {
                        val params = window.attributes
                        params.preferredDisplayModeId = mode60.modeId
                        window.attributes = params
                    }
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}
    }

    private var physicalPadMask = 0
    private var physicalLx = 0f
    private var physicalLy = 0f
    private var physicalRx = 0f
    private var physicalRy = 0f

    private val inputDeviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) { checkConnectedControllers() }
        override fun onInputDeviceRemoved(deviceId: Int) { checkConnectedControllers() }
        override fun onInputDeviceChanged(deviceId: Int) { checkConnectedControllers() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enforceSixtyHzDisplayMode()
        IsoCacheProcessor(this).ensureResourcesCopied()
        settings = SettingsRepository(this)
        hapticController = HapticController(this).apply {
            updateConfig(
                settings.vibrationEnabled,
                settings.touchVibrationEnabled,
                settings.inGameVibrationEnabled,
                settings.vibrationStrength
            )
        }

        val root = FrameLayout(this)
        surfaceView = SurfaceView(this).apply {
            holder.addCallback(this@GameActivity)
        }
        touchOverlay = TouchControllerOverlay(this).apply {
            hapticController = this@GameActivity.hapticController
            applySettings(settings)
            onExitClicked = {
                showQuitConfirmationDialog()
            }
            onSettingsClicked = {
                showInGameSettingsDialog()
            }
            onQuickSaveClicked = {
                performQuickSave()
            }
            onQuickLoadClicked = {
                performQuickLoad()
            }
            onSaveEditLayout = { map ->
                settings.saveCustomButtonLayout(map)
            }
        }

        root.addView(surfaceView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(touchOverlay, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        setContentView(root)
        hideSystemUI()

        inputManager = getSystemService(Context.INPUT_SERVICE) as? InputManager
        inputManager?.registerInputDeviceListener(inputDeviceListener, null)
        getSystemService(Context.DISPLAY_SERVICE)?.let {
            (it as? DisplayManager)?.registerDisplayListener(displayListener, null)
        }
        applyRefreshRate()
        checkConnectedControllers()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleGlobalBackPressed()
            }
        })
    }

    private fun handleGlobalBackPressed() {
        if (touchOverlay.isEditMode) {
            touchOverlay.exitEditMode(save = true)
            return
        }

        val now = System.currentTimeMillis()
        if (now - lastBackPressTimeMs < 2500L) {
            backPressCount++
        } else {
            backPressCount = 1
        }
        lastBackPressTimeMs = now

        if (backPressCount >= 2) {
            // User pressed back 2-3 times in quick succession -> immediately show quit menu!
            backPressCount = 0
            showQuitConfirmationDialog()
            return
        }

        showQuitConfirmationDialog()
    }

    private fun checkConnectedControllers() {
        if (settings.controllerMode == 1) { // Force Touch Only
            touchOverlay.showTouchControls = true
            return
        }
        if (settings.controllerMode == 2) { // Force Gamepad Only
            touchOverlay.showTouchControls = false
            return
        }

        // Auto-Detect Mode
        val ids = InputDevice.getDeviceIds()
        var hasGamepad = false
        for (id in ids) {
            val dev = InputDevice.getDevice(id) ?: continue
            val sources = dev.sources
            if (!dev.isVirtual && (
                (sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD) ||
                (sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK)
            )) {
                hasGamepad = true
                break
            }
        }
        touchOverlay.showTouchControls = !(hasGamepad && settings.autoHideTouchOnGamepad)
    }

    private fun showInGameSettingsDialog() {
        if (isFinishing || isDestroyed) return
        lastGameMotorState = 0
        hapticController.cancelGameRumble()
        runOnUiThread {
            inGameSettingsDialog = SettingsDialog(
                context = this,
                settings = settings,
                isMidGame = true,
                onEditControlsRequested = {
                    touchOverlay.startEditMode()
                    hideSystemUI()
                },
                onImportSaveRequested = {
                    importSaveLauncher.launch(arrayOf("*/*"))
                },
                onSaveStateRequested = { slot ->
                    performQuickSave(slot)
                },
                onLoadStateRequested = { slot ->
                    performQuickLoad(slot)
                },
                onSettingsChanged = {
                    touchOverlay.applySettings(settings)
                    checkConnectedControllers()
                    NativeBridge.setAudioChannelVolumes(
                        settings.masterVolume,
                        settings.bgmVolume,
                        settings.sfxVolume,
                        settings.voiceVolume
                    )
                    hideSystemUI()
                }
            ).apply {
                setOnDismissListener {
                    inGameSettingsDialog = null
                    touchOverlay.applySettings(settings)
                    hideSystemUI()
                }
                show()
            }
        }
    }

    private fun showQuitConfirmationDialog() {
        if (isFinishing || isDestroyed) return
        runOnUiThread {
            android.app.Dialog(this).apply {
                requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
                window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                window?.setLayout(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
                window?.setGravity(android.view.Gravity.CENTER)

                val density = resources.displayMetrics.density
                val dialogW = (resources.displayMetrics.widthPixels * 0.55f).toInt()
                    .coerceIn((320 * density).toInt(), (520 * density).toInt())

                val root = android.widget.LinearLayout(this@GameActivity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    setBackgroundResource(R.drawable.dialog_up_bg)
                    setPadding((24 * density).toInt(), (20 * density).toInt(), (24 * density).toInt(), (20 * density).toInt())
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        dialogW,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
                val title = android.widget.TextView(this@GameActivity).apply {
                    text = "⚔ QUIT TO MAIN MENU?"
                    textSize = 17f
                    setTextColor(0xFFF59E0B.toInt())
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }
                val msg = android.widget.TextView(this@GameActivity).apply {
                    text = "Are you sure you want to end your current fight and return to the main menu?"
                    textSize = 13.5f
                    setTextColor(0xFFE2E8F0.toInt())
                    setPadding(0, (10 * density).toInt(), 0, (20 * density).toInt())
                }
                val row = android.widget.LinearLayout(this@GameActivity).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                }
                val btnCancel = android.widget.Button(this@GameActivity).apply {
                    text = "CANCEL"
                    textSize = 13f
                    setTextColor(0xFFCBD5E1.toInt())
                    setBackgroundResource(R.drawable.btn_up_secondary)
                    setOnClickListener {
                        dismiss()
                        hideSystemUI()
                    }
                }
                val btnQuit = android.widget.Button(this@GameActivity).apply {
                    text = "QUIT TO MENU"
                    textSize = 13f
                    setTextColor(0xFFFFFFFF.toInt())
                    setBackgroundResource(R.drawable.btn_up_primary)
                    setOnClickListener {
                        dismiss()
                        handleExitToMenu()
                    }
                }
                val btnH = (48 * density).toInt()
                row.addView(btnCancel, android.widget.LinearLayout.LayoutParams(0, btnH, 1f).apply { setMargins(0, 0, (8 * density).toInt(), 0) })
                row.addView(btnQuit, android.widget.LinearLayout.LayoutParams(0, btnH, 1.2f).apply { setMargins((8 * density).toInt(), 0, 0, 0) })

                root.addView(title)
                root.addView(msg)
                root.addView(row)
                setContentView(root)
                setOnDismissListener { hideSystemUI() }
                show()
            }
        }
    }

    private fun handleExitToMenu() {
        lastGameMotorState = 0
        hapticController.release()
        NativeBridge.setAudioMuted(true)
        finish()
        Process.killProcess(Process.myPid())
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (isGamepadEvent(event.source)) {
            physicalLx = event.getAxisValue(MotionEvent.AXIS_X).coerceIn(-1f, 1f)
            physicalLy = event.getAxisValue(MotionEvent.AXIS_Y).coerceIn(-1f, 1f)
            if (abs(physicalLx) < 0.12f) physicalLx = 0f
            if (abs(physicalLy) < 0.12f) physicalLy = 0f

            var rx = event.getAxisValue(MotionEvent.AXIS_Z)
            var ry = event.getAxisValue(MotionEvent.AXIS_RZ)
            if (rx == 0f && ry == 0f) {
                rx = event.getAxisValue(MotionEvent.AXIS_RX)
                ry = event.getAxisValue(MotionEvent.AXIS_RY)
            }
            if (abs(rx) < 0.12f) rx = 0f
            if (abs(ry) < 0.12f) ry = 0f
            physicalRx = rx.coerceIn(-1f, 1f)
            physicalRy = ry.coerceIn(-1f, 1f)

            // D-Pad HAT
            val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            var dpad = 0
            if (hatX < -0.5f) dpad = dpad or TouchControllerOverlay.BTN_LEFT
            if (hatX > 0.5f) dpad = dpad or TouchControllerOverlay.BTN_RIGHT
            if (hatY < -0.5f) dpad = dpad or TouchControllerOverlay.BTN_UP
            if (hatY > 0.5f) dpad = dpad or TouchControllerOverlay.BTN_DOWN

            // Triggers
            val lt = event.getAxisValue(MotionEvent.AXIS_LTRIGGER)
            val rt = event.getAxisValue(MotionEvent.AXIS_RTRIGGER)
            var trig = 0
            if (lt > 0.5f) trig = trig or TouchControllerOverlay.BTN_L2
            if (rt > 0.5f) trig = trig or TouchControllerOverlay.BTN_R2

            val dynamicBits = TouchControllerOverlay.BTN_LEFT or TouchControllerOverlay.BTN_RIGHT or
                    TouchControllerOverlay.BTN_UP or TouchControllerOverlay.BTN_DOWN or
                    TouchControllerOverlay.BTN_L2 or TouchControllerOverlay.BTN_R2
            physicalPadMask = (physicalPadMask and dynamicBits.inv()) or dpad or trig

            NativeBridge.updatePadState(physicalPadMask, physicalLx, physicalLy, physicalRx, physicalRy)
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            handleGlobalBackPressed()
            return true
        }
        if (event != null && isGamepadEvent(event.source)) {
            if (keyCode == KeyEvent.KEYCODE_BUTTON_L1 && (physicalPadMask and TouchControllerOverlay.BTN_SELECT != 0)) {
                performQuickSave()
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_BUTTON_R1 && (physicalPadMask and TouchControllerOverlay.BTN_SELECT != 0)) {
                performQuickLoad()
                return true
            }
            val mask = mapKeyCodeToMask(keyCode)
            if (mask != 0) {
                physicalPadMask = physicalPadMask or mask
                NativeBridge.updatePadState(physicalPadMask, physicalLx, physicalLy, physicalRx, physicalRy)
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (event != null && isGamepadEvent(event.source)) {
            if (keyCode == KeyEvent.KEYCODE_BUTTON_L1 && (physicalPadMask and TouchControllerOverlay.BTN_SELECT != 0)) {
                performQuickSave()
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_BUTTON_R1 && (physicalPadMask and TouchControllerOverlay.BTN_SELECT != 0)) {
                performQuickLoad()
                return true
            }
            val mask = mapKeyCodeToMask(keyCode)
            if (mask != 0) {
                physicalPadMask = physicalPadMask and mask.inv()
                NativeBridge.updatePadState(physicalPadMask, physicalLx, physicalLy, physicalRx, physicalRy)
                return true
            }
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun mapKeyCodeToMask(keyCode: Int): Int {
        return when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> TouchControllerOverlay.BTN_CROSS
            KeyEvent.KEYCODE_BUTTON_B -> TouchControllerOverlay.BTN_CIRCLE
            KeyEvent.KEYCODE_BUTTON_X -> TouchControllerOverlay.BTN_SQUARE
            KeyEvent.KEYCODE_BUTTON_Y -> TouchControllerOverlay.BTN_TRIANGLE
            KeyEvent.KEYCODE_BUTTON_L1 -> TouchControllerOverlay.BTN_L1
            KeyEvent.KEYCODE_BUTTON_R1 -> TouchControllerOverlay.BTN_R1
            KeyEvent.KEYCODE_BUTTON_L2 -> TouchControllerOverlay.BTN_L2
            KeyEvent.KEYCODE_BUTTON_R2 -> TouchControllerOverlay.BTN_R2
            KeyEvent.KEYCODE_BUTTON_START -> TouchControllerOverlay.BTN_START
            KeyEvent.KEYCODE_BUTTON_SELECT -> TouchControllerOverlay.BTN_SELECT
            KeyEvent.KEYCODE_BUTTON_THUMBL -> TouchControllerOverlay.BTN_L3
            KeyEvent.KEYCODE_BUTTON_THUMBR -> TouchControllerOverlay.BTN_R3
            KeyEvent.KEYCODE_DPAD_UP -> TouchControllerOverlay.BTN_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> TouchControllerOverlay.BTN_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> TouchControllerOverlay.BTN_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> TouchControllerOverlay.BTN_RIGHT
            else -> 0
        }
    }

    private fun isGamepadEvent(source: Int): Boolean {
        return (source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD) ||
               (source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK)
    }

    override fun onResume() {
        super.onResume()
        enforceSixtyHzDisplayMode()
        hideSystemUI()
        settings.reload()
        touchOverlay.applySettings(settings)
        checkConnectedControllers()
        NativeBridge.setAudioMuted(false)
        NativeBridge.setAudioChannelVolumes(
            settings.masterVolume,
            settings.bgmVolume,
            settings.sfxVolume,
            settings.voiceVolume
        )
        android.view.Choreographer.getInstance().postFrameCallback(adpfFrameCallback)
    }

    override fun onPause() {
        super.onPause()
        android.view.Choreographer.getInstance().removeFrameCallback(adpfFrameCallback)
        lastGameMotorState = 0
        hapticController.cancelAll()
        NativeBridge.setAudioMuted(true)
    }

    override fun onStop() {
        super.onStop()
        lastGameMotorState = 0
        hapticController.cancelAll()
        NativeBridge.setAudioMuted(true)
    }

    override fun onDestroy() {
        super.onDestroy()
        inputManager?.unregisterInputDeviceListener(inputDeviceListener)
        (getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.unregisterDisplayListener(displayListener)
        lastGameMotorState = 0
        hapticController.release()
        NativeBridge.setAudioMuted(true)
        if (isFinishing) {
            Process.killProcess(Process.myPid())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemUI()
        }
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUI() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (
                android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
            )
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        applyRefreshRate(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        applyRefreshRate(holder.surface)
        val rendererIdx = intent.getIntExtra("rendererIdx", settings.rendererIdx)
        val resolutionIdx = intent.getIntExtra("resolutionIdx", settings.resolutionIdx)
        val aspectIdx = intent.getIntExtra("aspectIdx", settings.aspectIdx)
        val fpsIdx = intent.getIntExtra("fpsIdx", settings.fpsIdx)
        val hudLayoutIdx = intent.getIntExtra("hudLayoutIdx", settings.hudLayoutIdx)
        NativeBridge.setHudLayout(hudLayoutIdx)
        // The GS is opened with these: the resolution and the read-back mode must be known before it opens, not after.
        NativeBridge.setResolutionScale(resolutionIdx)
        NativeBridge.setDownloadMode(settings.downloadModeIdx)

        // The folder the disc was read into (IsoCacheProcessor): the boot ELF, the GS shaders and the GS cache are there.
        val cachePath = IsoCacheProcessor(this).cacheDir.absolutePath
        NativeBridge.setGameCacheDirectory(cachePath)
        // The vector programs this build lacks are recorded outside the app's storage, where a person can copy them
        // into seeds/<game>/vu1 of the port (Android/data/<package>/files/vu-record). The desktop build compiles such a
        // program while the game runs; a phone has no C++ compiler, so the only way to a complete build is this: the
        // phone records what it met, the next build has it.
        val vuRecordDir = getExternalFilesDir("vu-record") ?: java.io.File(filesDir, "vu-record")
        // If the folder cannot be made, the recording silently does nothing and the log says nothing either - write the
        // path into logcat here, from the app's side, so a run that does not record can be told from one that had
        // nothing to record.
        android.util.Log.i("up_android", "[vu] recording folder (app side): ${vuRecordDir.absolutePath} canWrite=${vuRecordDir.let { it.mkdirs(); it.canWrite() }}")
        NativeBridge.setVectorProgramFolder(vuRecordDir.absolutePath)

        NativeBridge.setAudioChannelVolumes(
            settings.masterVolume,
            settings.bgmVolume,
            settings.sfxVolume,
            settings.voiceVolume
        )
        NativeBridge.setAudioConfig(settings.audioSchedulingIdx, settings.audioBufferSizeIdx)
        NativeBridge.setSpikeLoggingEnabled(settings.perfSpikeLoggingEnabled)
        NativeBridge.onSurfaceCreated(
            holder.surface, width, height,
            rendererIdx, resolutionIdx, aspectIdx, fpsIdx
        )
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        NativeBridge.onSurfaceDestroyed()
    }
}
