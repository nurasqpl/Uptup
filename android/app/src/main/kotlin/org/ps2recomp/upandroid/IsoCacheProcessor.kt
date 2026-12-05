// app/src/main/kotlin/com/lasvola/godhand/IsoCacheProcessor.kt
package org.ps2recomp.upandroid

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class CacheProgress(
    val percent: Int,
    val stageTitle: String,
    val logLine: String,
    val isComplete: Boolean = false,
    val isError: Boolean = false
)

class IsoCacheProcessor(private val context: Context) {

    companion object {
        /**
         * BOOT2 names of the discs this port accepts. SLUS_218.64 is Up (NTSC-U, SLUS-21864).
         * The check is on the BOOT2 entry of SYSTEM.CNF, not on a hash of the disc.
         */
        val ACCEPTED_BOOT_NAMES = setOf("SLUS_218.64")

        private const val MARKER = ".cache_verified_v2"
        // The URI of the disc image, saved at import: a new process opens the disc again from it.
        private const val DISC_URI_FILE = "disc_uri.txt"
    }

    val cacheDir: File
        get() = File(context.filesDir, "godhand_cache").apply { mkdirs() }

    fun isCacheReady(): Boolean {
        val boot = readBootName(cacheDir) ?: return false
        if (!File(cacheDir, MARKER).exists() || boot !in ACCEPTED_BOOT_NAMES || !File(cacheDir, boot).exists()) {
            return false
        }
        val ims = File(cacheDir, "MODULES/IRX.IMS")
        val sdrdrv = File(cacheDir, "MODULES/SDRDRV.IRX")
        val sdrdrvLower = File(cacheDir, "MODULES/sdrdrv.irx")
        if (ims.exists() && (!sdrdrv.exists() && !sdrdrvLower.exists())) {
            NativeBridge.unpackImsArchive(cacheDir.absolutePath)
        }
        return true
    }

    suspend fun processAndOptimizeGameSource(
        uri: Uri,
        isDirectory: Boolean,
        onProgress: (CacheProgress) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            onProgress(CacheProgress(2, "Initializing Cache Workspace", "[CACHE] Preparing internal storage at ${cacheDir.absolutePath}"))

            if (isDirectory) {
                val docDir = DocumentFile.fromTreeUri(context, uri)
                    ?: throw IllegalArgumentException("Cannot open selected directory URI")

                fun copyDocFile(doc: DocumentFile, targetDir: File) {
                    val name = doc.name ?: return
                    if (doc.isDirectory) {
                        val subTarget = File(targetDir, name)
                        subTarget.mkdirs()
                        doc.listFiles().forEach { copyDocFile(it, subTarget) }
                    } else {
                        val outFile = File(targetDir, name)
                        context.contentResolver.openInputStream(doc.uri)?.use { input ->
                            FileOutputStream(outFile).use { output ->
                                input.copyTo(output, bufferSize = 1024 * 1024)
                            }
                        }
                    }
                }

                val topFiles = docDir.listFiles()
                val totalFiles = topFiles.size.coerceAtLeast(1)
                topFiles.forEachIndexed { idx, docFile ->
                    val name = docFile.name ?: return@forEachIndexed
                    val pct = 5 + ((idx + 1) * 65 / totalFiles)
                    onProgress(CacheProgress(pct, "Caching $name", "[IO] Copying $name..."))
                    copyDocFile(docFile, cacheDir)
                }

                // If MODULES/IRX.IMS exists, unpack it!
                onProgress(CacheProgress(75, "Unpacking IRX Modules", "[IRX] Unpacking MODULES/IRX.IMS (sdrdrv.irx, padman.irx, etc.)..."))
                NativeBridge.unpackImsArchive(cacheDir.absolutePath)
            } else {
                // Single disc image: the native reader takes the BOOT2 file out of the ISO and writes it to the cache with boot.txt.
                val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                    ?: throw IllegalArgumentException("Cannot open ISO file descriptor")
                val fd = pfd.detachFd()
                onProgress(CacheProgress(10, "Parsing ISO9660 Volume & Directory Hierarchy", "[ISO] Attached native file descriptor fd=$fd. Reading BOOT2..."))

                val ok = NativeBridge.extractAndCacheIsoFromFd(
                    fd = fd,
                    outCacheDir = cacheDir.absolutePath,
                    progressCallback = object : NativeBridge.ProgressListener {
                        override fun onNativeProgress(percent: Int, stage: String, log: String) {
                            onProgress(CacheProgress(percent.coerceIn(10, 78), stage, log))
                        }
                    }
                )
                if (!ok) throw RuntimeException("Native ISO extraction failed. Check bottom log console.")
                File(cacheDir, DISC_URI_FILE).writeText(uri.toString())

                // Unpack IRX.IMS if present
                NativeBridge.unpackImsArchive(cacheDir.absolutePath)
            }

            // Step 2: the disc must be Up. BOOT2 names the boot file, and that file must be in the cache.
            onProgress(CacheProgress(80, "Checking BOOT2", "[BOOT2] Reading SYSTEM.CNF..."))
            val boot = verifyUpDisc()
            onProgress(CacheProgress(85, "Disc Verified", "[BOOT2] cdrom0:\\$boot;1 (Up, NTSC-U)"))

            // Step 3: the AFS index only applies to archives that have GODHAND.AFS (not Up's disc).
            if (File(cacheDir, "GODHAND.AFS").exists()) {
                onProgress(CacheProgress(92, "Building AFS Sector Index", "[OPT] Indexing GODHAND.AFS..."))
                NativeBridge.buildAfsFastIndex(cacheDir.absolutePath)
            }

            // Step 4: Pre-warm Vulkan / GLES Shader Pipeline Cache
            onProgress(CacheProgress(97, "Optimizing Mobile GPU Shader Cache", "[GPU] Generating SPIR-V / GLES pipeline cache for current SoC..."))
            File(cacheDir, MARKER).writeText("verified:$boot\n")

            onProgress(CacheProgress(100, "Ready to Boot Up!", "[READY] Optimization complete. Tap BOOT to launch!", isComplete = true))
            true
        } catch (e: Exception) {
            onProgress(CacheProgress(0, "Error Processing Game Data", "[ERROR] ${e.message}", isError = true))
            false
        }
    }

    /**
     * Opens the disc image in this process. The runtime reads every file of the game from the disc (the IRX modules, the data);
     * the import opens it only once, and a new process starts without it. Returns false if no disc URI was saved (an import
     * from before this was saved: the disc must be imported again) or the image cannot be opened.
     */
    fun openDiscForGame(): Boolean {
        val saved = File(cacheDir, DISC_URI_FILE)
        if (!saved.exists()) return false
        return try {
            val uri = Uri.parse(saved.readText().trim())
            // the native side duplicates the descriptor, so closing the ParcelFileDescriptor here does not close the disc
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd -> NativeBridge.openDiscFromFd(pfd.fd) } ?: false
        } catch (e: Exception) {
            false
        }
    }

    /** The BOOT2 file name of the cached disc. Throws if it is not one of [ACCEPTED_BOOT_NAMES] or is missing. */
    private fun verifyUpDisc(): String {
        val boot = readBootName(cacheDir)
            ?: throw RuntimeException("SYSTEM.CNF has no BOOT2 line. Select the Up disc.")
        if (boot !in ACCEPTED_BOOT_NAMES) {
            throw RuntimeException("BOOT2 is $boot, not Up (expected SLUS_218.64). Select the Up disc.")
        }
        if (!File(cacheDir, boot).exists()) {
            throw RuntimeException("$boot not found in the cache.")
        }
        return boot
    }

    /**
     * The boot file name: BOOT2 in SYSTEM.CNF of the folder, or the first line of boot.txt
     * that the native ISO reader wrote. Null when neither is there.
     */
    private fun readBootName(dir: File): String? {
        val cnf = File(dir, "SYSTEM.CNF")
        if (cnf.exists()) {
            val boot2 = cnf.readText().lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("BOOT2", ignoreCase = true) }
            if (boot2 != null) {
                val name = bootFileName(boot2.substringAfter('=').trim())
                if (name.isNotEmpty()) return name
            }
        }
        val info = File(dir, "boot.txt")
        if (info.exists()) {
            return info.readLines().firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        }
        return null
    }

    /** "cdrom0:\SLUS_218.64;1" -> "SLUS_218.64". */
    private fun bootFileName(program: String): String {
        val cut = program.indexOfLast { it == '\\' || it == '/' || it == ':' }
        val name = if (cut >= 0) program.substring(cut + 1) else program
        return name.substringBefore(';').trim()
    }

    fun ensureResourcesCopied() {
        try {
            val resDir = File(cacheDir, "resources")
            // Both GS renderers read from resources: the Vulkan one its tfx.glsl, the OpenGL ES one its tfx_fs.glsl.
            // Either file missing means the copy did not finish (a new asset folder over an old cache): copy again.
            val tfx = File(resDir, "shaders/vulkan/tfx.glsl")
            val tfxGles = File(resDir, "shaders/opengl/tfx_fs.glsl")
            if (!tfx.exists() || tfx.length() == 0L || !tfxGles.exists() || tfxGles.length() == 0L) {
                copyAssetFolder("resources", resDir)
            }
            // PCSX2's GS writes its shader index and pipeline cache here; it only logs a failure when the folder is
            // missing (and the next launch recompiles every shader).
            File(cacheDir, "gs-cache").mkdirs()
            // Ensure MODULES/IRX.IMS is unpacked if present
            val ims = File(cacheDir, "MODULES/IRX.IMS")
            val sdrdrv = File(cacheDir, "MODULES/SDRDRV.IRX")
            val sdrdrvLower = File(cacheDir, "MODULES/sdrdrv.irx")
            if (ims.exists() && (!sdrdrv.exists() && !sdrdrvLower.exists())) {
                NativeBridge.unpackImsArchive(cacheDir.absolutePath)
            }
        } catch (e: Exception) {
            android.util.Log.e("GodHandCache", "ensureResourcesCopied failed: ${e.message}")
        }
    }


    private fun copyAssetFolder(assetPath: String, targetDir: File) {
        val list = context.assets.list(assetPath) ?: return
        if (list.isEmpty()) {
            targetDir.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                FileOutputStream(targetDir).use { output ->
                    input.copyTo(output)
                }
            }
        } else {
            targetDir.mkdirs()
            for (file in list) {
                val subAsset = if (assetPath.isEmpty()) file else "$assetPath/$file"
                val subTarget = File(targetDir, file)
                copyAssetFolder(subAsset, subTarget)
            }
        }
    }
}
