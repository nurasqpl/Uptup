package org.ps2recomp.upandroid

import android.view.Surface

// JNI surface of the Up port. The list and the reasons are in android/PORT_SCOPE.md (30 functions).
// The native library is libup_android.so: android/app/src/main/cpp/up_android (scripts/android.sh, CMake target up_android).
object NativeBridge {
    init {
        try {
            System.loadLibrary("pcsx2gs")
        } catch (_: Throwable) {
        }
        System.loadLibrary("up_android")
    }

    interface ProgressListener {
        fun onNativeProgress(percent: Int, stage: String, log: String)
    }

    // Disc loading
    external fun extractAndCacheIsoFromFd(fd: Int, outCacheDir: String, progressCallback: ProgressListener): Boolean
    // Opens the disc for this process (the runtime reads the game's files from it). A disc that is already open is kept.
    external fun openDiscFromFd(fd: Int): Boolean
    external fun buildAfsFastIndex(cacheDir: String)
    external fun unpackImsArchive(cacheDir: String): Boolean
    external fun setGameCacheDirectory(path: String)
    // Where the vector (VU1) programs this build has no compiled version for are recorded, so a run on the phone can
    // hand them to the next build (they are copied into seeds/<game>/vu1, which the recompile workflow compiles in).
    external fun setVectorProgramFolder(path: String)

    // Pad and vibration
    external fun updatePadState(buttonMask: Int, lx: Float, ly: Float, rx: Float, ry: Float)
    external fun getPadVibrationState(): Int

    // Audio
    external fun setAudioMuted(muted: Boolean)
    external fun setAudioVolume(volume: Float)
    external fun setAudioConfig(schedulingIdx: Int, bufferSizeIdx: Int)
    external fun setAudioChannelVolumes(master: Float, bgm: Float, sfx: Float, voice: Float)

    // Save states
    external fun saveState(slot: Int, directoryPath: String): Boolean
    external fun loadState(slot: Int, directoryPath: String): Boolean
    external fun getStateInfo(slot: Int, directoryPath: String): String?

    // FPS, frame skip, aspect ratio, resolution, HUD layout
    external fun setFpsMode(fpsIdx: Int)
    external fun setAspectRatio(aspectIdx: Int)
    external fun setResolutionScale(resScaleIdx: Int)
    // Display refresh rate in Hz: feeds the present throttle so it caps to the real display rate.
    external fun setRefreshRate(rate: Float)
    // PCSX2's Hardware Download Mode: 0 Enabled, 1 EnabledForceFull, 2 NoReadbacks, 3 Unsynchronized, 4 Disabled
    external fun setDownloadMode(mode: Int)
    external fun setHudLayout(mode: Int)

    // HUD statistics
    external fun getPerformanceStats(outStats: FloatArray, outHistory: FloatArray?): Boolean
    external fun getPerformanceThreadIds(): IntArray
    external fun getLastFrameWorkDurationNanos(): Long

    // Frame spike log (diagnostics)
    external fun getLastSpikeReport(): String?
    external fun setSpikeLoggingEnabled(enabled: Boolean)
    external fun isSpikeLoggingEnabled(): Boolean
    external fun getSessionSpikeLog(): String?
    external fun clearSessionSpikeLog()

    // Infrastructure: surface lifecycle, frame state, device defaults
    external fun onSurfaceCreated(surface: Surface, width: Int, height: Int, rendererIdx: Int, resScaleIdx: Int, aspectIdx: Int, fpsIdx: Int)
    external fun onSurfaceDestroyed()
    external fun pollFrameState(canRumble: Boolean): Long
    external fun getDeviceTier(): Int
}
