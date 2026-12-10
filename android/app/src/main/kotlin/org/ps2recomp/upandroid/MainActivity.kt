// app/src/main/kotlin/org/ps2recomp/upandroid/MainActivity.kt
package org.ps2recomp.upandroid

import android.app.Dialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import org.ps2recomp.upandroid.databinding.ActivityMainBinding
import org.ps2recomp.upandroid.ui.SettingsDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var processor: IsoCacheProcessor
    private lateinit var settings: SettingsRepository

    private var isoPromptDialog: Dialog? = null
    private var progressDialog: Dialog? = null
    private var progressDialogBar: ProgressBar? = null
    private var progressDialogLabel: TextView? = null
    private var isProcessingIso = false
    private var activeSettingsDialog: SettingsDialog? = null

    private val pickIsoLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            isProcessingIso = true
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {}
            isoPromptDialog?.dismiss()
            isoPromptDialog = null
            startCachingPipeline(uri, isDirectory = false)
        } else {
            isProcessingIso = false
            // User cancelled picker; re-prompt if cache still not ready
            if (!processor.isCacheReady()) {
                showIsoPromptDialog()
            }
        }
    }

    private val importSaveLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val (ok, message) = SaveManager.importSaveFromZip(this, uri)
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            activeSettingsDialog?.refreshActiveTab()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        hideSystemUI()

        settings = SettingsRepository(this)
        processor = IsoCacheProcessor(this)
        processor.ensureResourcesCopied()
        NativeBridge.setGameCacheDirectory(processor.cacheDir.absolutePath)

        MenuSound.init(this)
        loadCustomArtworkIfAvailable()
        setupMenuButtons()
        updateBottomBadge()

        // As soon as app opens: check if ISO is added yet
        if (!processor.isCacheReady()) {
            showIsoPromptDialog()
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemUI()
        settings.reload()
        loadCustomArtworkIfAvailable()
        val ready = processor.isCacheReady()
        binding.btnMenuPlay.isEnabled = true
        if (!ready && !processor.isCacheReady() && !isProcessingIso) {
            if (isoPromptDialog == null || !isoPromptDialog!!.isShowing) {
                showIsoPromptDialog()
            }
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
        }
    }

    /**
     * Checks if custom background or custom title images exist in assets, app's files, storage,
     * or drawable resources. Allows the user to drop in custom artwork easily!
     */
    private fun loadCustomArtworkIfAvailable() {
        try {
            // 1. Custom Background Picture Check
            // A) Check assets/main_bg.png first!
            var bgLoaded = false
            try {
                assets.open("main_bg.png").use { stream ->
                    val opts = BitmapFactory.Options().apply { inPreferredConfig = android.graphics.Bitmap.Config.RGB_565 }
                    val bmp = BitmapFactory.decodeStream(stream, null, opts)
                    if (bmp != null) {
                        binding.mainBackgroundImage.setImageBitmap(bmp)
                        bgLoaded = true
                    }
                }
            } catch (_: Exception) {}

            if (!bgLoaded) {
                // B) Check resource drawables
                val customBgResId = resources.getIdentifier("custom_main_bg", "drawable", packageName)
                val fallbackBgResId = if (customBgResId != 0) customBgResId else resources.getIdentifier("main_bg", "drawable", packageName)
                if (fallbackBgResId != 0) {
                    binding.mainBackgroundImage.setImageResource(fallbackBgResId)
                } else {
                    // C) Check storage file candidates
                    val customBgCandidates = listOf(
                        File(getExternalFilesDir(null), "main_bg.png"),
                        File(getExternalFilesDir(null), "main_bg.jpg"),
                        File(getExternalFilesDir(null), "god_hand_bg.png"),
                        File(filesDir, "main_bg.png"),
                        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "GodHand/main_bg.png"),
                        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "GodHand/main_bg.jpg")
                    )
                    val customBgFile = customBgCandidates.firstOrNull { it.exists() && it.length() > 0 }
                    if (customBgFile != null) {
                        val bmp = BitmapFactory.decodeFile(customBgFile.absolutePath)
                        if (bmp != null) {
                            binding.mainBackgroundImage.setImageBitmap(bmp)
                        }
                    }
                }
            }

            // 2. Custom Title Picture Check
            // A) Check assets/title_logo.png first!
            var logoLoaded = false
            try {
                assets.open("title_logo.png").use { stream ->
                    val bmp = BitmapFactory.decodeStream(stream)
                    if (bmp != null) {
                        binding.godHandTitleLogo.setImageBitmap(bmp)
                        binding.godHandTitleLogo.visibility = View.VISIBLE
                        binding.godHandTitleText.visibility = View.GONE
                        binding.godHandSubtitleText.visibility = View.VISIBLE
                        binding.godHandSubtitleText.text = "PORT BY BASE64E • PS2 STATIC RECOMPILATION"
                        logoLoaded = true
                    }
                }
            } catch (_: Exception) {}

            if (!logoLoaded) {
                // B) Check resource drawables first (god_hand_logo.png or title_logo.png in res/drawable)
                val customLogoResId = resources.getIdentifier("god_hand_logo", "drawable", packageName)
                val titleLogoResId = if (customLogoResId != 0) customLogoResId else resources.getIdentifier("title_logo", "drawable", packageName)
                if (titleLogoResId != 0) {
                    binding.godHandTitleLogo.setImageResource(titleLogoResId)
                    binding.godHandTitleLogo.visibility = View.VISIBLE
                    binding.godHandTitleText.visibility = View.GONE
                    binding.godHandSubtitleText.visibility = View.VISIBLE
                } else {
                    // C) Check storage file candidates
                    val customTitleCandidates = listOf(
                        File(getExternalFilesDir(null), "title_logo.png"),
                        File(getExternalFilesDir(null), "god_hand_logo.png"),
                        File(getExternalFilesDir(null), "title_logo.webp"),
                        File(filesDir, "title_logo.png"),
                        File(filesDir, "god_hand_logo.png"),
                        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "GodHand/title_logo.png"),
                        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "GodHand/god_hand_logo.png")
                    )
                    val customTitleFile = customTitleCandidates.firstOrNull { it.exists() && it.length() > 0 }
                    if (customTitleFile != null) {
                        val bmp = BitmapFactory.decodeFile(customTitleFile.absolutePath)
                        if (bmp != null) {
                            binding.godHandTitleLogo.setImageBitmap(bmp)
                            binding.godHandTitleLogo.visibility = View.VISIBLE
                            binding.godHandTitleText.visibility = View.GONE
                            binding.godHandSubtitleText.visibility = View.VISIBLE
                        }
                    } else {
                        binding.godHandTitleLogo.visibility = View.GONE
                        binding.godHandTitleText.visibility = View.VISIBLE
                        binding.godHandSubtitleText.visibility = View.VISIBLE
                    }
                }
            }
        } catch (_: Exception) {
            // Fallback to default XML vector & typography gracefully
        }
    }

    private fun setupMenuButtons() {
        // 1. PLAY BUTTON
        binding.btnMenuPlay.setOnClickListener {
            MenuSound.play(this, "confirm")
            if (processor.isCacheReady()) {
                bootGameActivity()
            } else {
                showIsoPromptDialog()
            }
        }

        // 2. TELEGRAM BUTTON (opens the @android_port channel)
        binding.btnMenuTelegram.setOnClickListener {
            MenuSound.play(this, "click")
            activeSettingsDialog?.takeIf { it.isShowing }?.dismiss()
            openTelegramChannel()
        }

        // 3. SETTINGS BUTTON (Opens 5-Tab Dialog: Graphics, Controls, Sound, Saves, Logs)
        binding.btnMenuSettings.setOnClickListener {
            MenuSound.play(this, "click")
            settings.reload()
            activeSettingsDialog = SettingsDialog(
                context = this,
                settings = settings,
                isMidGame = false,
                onImportSaveRequested = {
                    importSaveLauncher.launch(arrayOf("*/*"))
                },
                onSettingsChanged = {
                    MenuSound.setEnabled(settings.menuSoundEnabled)
                }
            ).apply {
                setOnDismissListener { activeSettingsDialog = null }
                show()
            }
        }

        // 4. QUIT BUTTON
        binding.btnMenuQuit.setOnClickListener {
            MenuSound.play(this, "back")
            finishAffinity()
        }
    }

    /** Open the @android_port Telegram channel (app if installed, web fallback otherwise). */
    private fun openTelegramChannel() {
        val url = "https://t.me/android_port"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }
            .onFailure {
                // No Telegram/browser to handle the URL: fall back to copying it to the clipboard.
                runCatching {
                    val clip = android.content.ClipData.newPlainText("telegram", url)
                    getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
                }
            }
    }

    private fun bootGameActivity() {
        // The disc is opened again first: a new process has none, and the game cannot read its files without it.
        lifecycleScope.launch {
            val opened = withContext(Dispatchers.IO) { processor.openDiscForGame() }
            if (!opened) {
                Toast.makeText(this@MainActivity, "The Up disc is not available. Add the disc again.", Toast.LENGTH_LONG).show()
                showIsoPromptDialog()
                return@launch
            }
            val intent = Intent(this@MainActivity, GameActivity::class.java).apply {
                putExtra("rendererIdx", settings.rendererIdx)
                putExtra("resolutionIdx", settings.resolutionIdx)
                putExtra("aspectIdx", settings.aspectIdx)
                putExtra("hudLayoutIdx", settings.hudLayoutIdx)
                putExtra("fpsIdx", settings.fpsIdx)
            }
            startActivity(intent)
        }
    }

    /**
     * Modal pop-up asking the user to select the Up disc if it is not added yet.
     */
    private fun showIsoPromptDialog() {
        if (isFinishing || isDestroyed) return
        if (isProcessingIso || processor.isCacheReady()) {
            isoPromptDialog?.dismiss()
            isoPromptDialog = null
            return
        }
        if (isoPromptDialog?.isShowing == true) return

        isoPromptDialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setCancelable(false)

            val root = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.dialog_up_bg)
                setPadding(32, 28, 32, 28)
                layoutParams = LinearLayout.LayoutParams(
                    (resources.displayMetrics.widthPixels * 0.85f).toInt().coerceAtMost(540),
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            val title = TextView(this@MainActivity).apply {
                text = "⚔ UP DISC REQUIRED"
                textSize = 18f
                setTextColor(0xFFF59E0B.toInt())
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                letterSpacing = 0.05f
            }

            val desc = TextView(this@MainActivity).apply {
                text = "No Up PS2 disc detected.\nPlease select your Up disc (.ISO or .zip with SLUS_218.64) to extract the game data."
                textSize = 13.5f
                setTextColor(0xFFE2E8F0.toInt())
                setPadding(0, 12, 0, 24)
            }

            val btnSelect = Button(this@MainActivity).apply {
                text = "SELECT .ISO FILE"
                textSize = 14f
                setTextColor(0xFFFFFFFF.toInt())
                setBackgroundResource(R.drawable.btn_up_primary)
                setOnClickListener {
                    isProcessingIso = true
                    isoPromptDialog?.dismiss()
                    isoPromptDialog = null
                    pickIsoLauncher.launch(arrayOf("*/*"))
                }
            }

            val btnQuit = Button(this@MainActivity).apply {
                text = "QUIT"
                textSize = 13f
                setTextColor(0xFFCBD5E1.toInt())
                setBackgroundResource(R.drawable.btn_up_secondary)
                setOnClickListener {
                    dismiss()
                    finishAffinity()
                }
            }

            root.addView(title)
            root.addView(desc)
            root.addView(btnSelect, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 52.dpToPx()
            ))
            root.addView(btnQuit, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 48.dpToPx()
            ).apply { setMargins(0, 10, 0, 0) })

            setOnDismissListener {
                isoPromptDialog = null
            }

            setContentView(root)
            show()
        }
    }

    private fun showProgressDialog(titleText: String) {
        if (progressDialog?.isShowing == true) {
            progressDialogLabel?.text = titleText
            return
        }

        progressDialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setCancelable(false)

            val root = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.dialog_up_bg)
                setPadding(32, 28, 32, 28)
                layoutParams = LinearLayout.LayoutParams(
                    (resources.displayMetrics.widthPixels * 0.85f).toInt().coerceAtMost(540),
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            val title = TextView(this@MainActivity).apply {
                text = "⚡ PREPARING UP"
                textSize = 17f
                setTextColor(0xFFF59E0B.toInt())
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }

            progressDialogLabel = TextView(this@MainActivity).apply {
                text = titleText
                textSize = 13f
                setTextColor(0xFFE2E8F0.toInt())
                setPadding(0, 12, 0, 16)
            }

            progressDialogBar = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = false
                max = 100
                progress = 0
            }

            root.addView(title)
            root.addView(progressDialogLabel)
            root.addView(progressDialogBar)

            setContentView(root)
            show()
        }
    }

    private fun startCachingPipeline(uri: Uri, isDirectory: Boolean) {
        isProcessingIso = true
        isoPromptDialog?.dismiss()
        isoPromptDialog = null
        showProgressDialog("Reading the disc...")
        lifecycleScope.launch {
            val success = processor.processAndOptimizeGameSource(uri, isDirectory) { prog ->
                runOnUiThread {
                    progressDialogBar?.progress = prog.percent
                    progressDialogLabel?.text = "${prog.stageTitle} (${prog.percent}%)"
                }
            }
            if (success) {
                isProcessingIso = false
                progressDialog?.dismiss()
                Toast.makeText(this@MainActivity, "Up is ready. Press PLAY.", Toast.LENGTH_SHORT).show()
            } else {
                isProcessingIso = false
                progressDialog?.dismiss()
                Toast.makeText(this@MainActivity, "Failed to read the disc. Select the Up disc (SLUS_218.64).", Toast.LENGTH_LONG).show()
                showIsoPromptDialog()
            }
        }
    }

    private fun updateBottomBadge() {
        val soc = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
        val built = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(Build.TIME))
        binding.tvBottomBadge.text = "v2.3 • built $built • $soc • Vulkan PCSX2-GS • ARM64"
    }

    private fun Int.dpToPx(): Int {
        return (this * resources.displayMetrics.density).toInt()
    }
}
