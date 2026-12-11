package org.ps2recomp.upandroid

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

class SettingsRepository(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("godhand_settings", Context.MODE_PRIVATE)
    private val syncFile = java.io.File(context.filesDir, "godhand_settings_sync.json")

    init {
        reload()
    }

    fun saveAllToJsonFile() {
        try {
            val obj = JSONObject()
            val all = prefs.all
            for ((key, value) in all) {
                obj.put(key, value)
            }
            syncFile.writeText(obj.toString())
        } catch (_: Throwable) {}
    }

    private fun isFloatKey(k: String): Boolean {
        return k.startsWith("audio_volume") || k == "touch_opacity" || k == "touch_controls_opacity" || k.startsWith("touch_pos_")
    }

    private fun isIntKey(k: String): Boolean {
        return k.endsWith("_idx") || k.endsWith("_idx_v2") || k.endsWith("_idx_v3") || k.endsWith("_idx_v4") || k.endsWith("_idx_v5") ||
               k.endsWith("_idx_v6") || k.endsWith("_idx_v7") ||
               k.endsWith("_mode") || k.endsWith("_slot") || k.endsWith("_multiplier") || k.endsWith("_lock") || k.endsWith("_costume") ||
               k == "vibration_strength"
    }

    private fun getSafeFloat(key: String, def: Float): Float {
        return try {
            prefs.getFloat(key, def)
        } catch (_: Exception) {
            try {
                (prefs.all[key] as? Number)?.toFloat() ?: def
            } catch (_: Throwable) {
                def
            }
        }
    }

    private fun getSafeInt(key: String, def: Int): Int {
        return try {
            prefs.getInt(key, def)
        } catch (_: Exception) {
            try {
                (prefs.all[key] as? Number)?.toInt() ?: def
            } catch (_: Throwable) {
                def
            }
        }
    }

    fun reload() {
        try {
            if (syncFile.exists()) {
                val obj = JSONObject(syncFile.readText())
                val editor = prefs.edit()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.get(k)
                    if (isFloatKey(k)) {
                        val num = (v as? Number)?.toFloat() ?: 1.0f
                        editor.putFloat(k, num)
                    } else if (isIntKey(k)) {
                        val num = (v as? Number)?.toInt() ?: 0
                        editor.putInt(k, num)
                    } else {
                        when (v) {
                            is Boolean -> editor.putBoolean(k, v)
                            is Int -> editor.putInt(k, v)
                            is Long -> editor.putLong(k, v)
                            is Double -> editor.putFloat(k, v.toFloat())
                            is Float -> editor.putFloat(k, v)
                            is String -> editor.putString(k, v)
                        }
                    }
                }
                editor.commit()
            }
        } catch (_: Throwable) {}
    }

    private fun putInt(key: String, value: Int) {
        prefs.edit().putInt(key, value).commit()
        saveAllToJsonFile()
    }

    private fun putBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).commit()
        saveAllToJsonFile()
    }

    private fun putFloat(key: String, value: Float) {
        prefs.edit().putFloat(key, value).commit()
        saveAllToJsonFile()
    }

    private fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).commit()
        saveAllToJsonFile()
    }

    companion object {
        val isCortexA53OrPotato: Boolean by lazy {
            try {
                val text = java.io.File("/proc/cpuinfo").readText()
                text.contains("0xd03") || text.contains("0xd04") || text.contains("0xd05") ||
                android.os.Build.HARDWARE.contains("mt6765", ignoreCase = true) ||
                android.os.Build.BOARD.contains("mt6765", ignoreCase = true)
            } catch (_: Throwable) { false }
        }

        val deviceTier: Int by lazy {
            try {
                NativeBridge.getDeviceTier().coerceIn(1, 3)
            } catch (_: Throwable) {
                if (isCortexA53OrPotato) 1 else 2
            }
        }
    }

    var rendererIdx: Int
        get() {
            if (!prefs.contains("renderer_idx_v4")) {
                val def = 0
                putInt("renderer_idx_v4", def)
                return def
            }
            return getSafeInt("renderer_idx_v4", 0).coerceIn(0, 2)
        }
        set(value) = putInt("renderer_idx_v4", value.coerceIn(0, 2))

    // PCSX2's Hardware Download Mode (0 Enabled .. 4 Disabled). Vulkan/OpenGL draw exactly at 0; a phone that cannot
    // afford the GPU read-backs moves down this list and lives with the effects it loses.
    var downloadModeIdx: Int
        get() = getSafeInt("download_mode_idx", 0).coerceIn(0, 4)
        set(value) = putInt("download_mode_idx", value.coerceIn(0, 4))

    var resolutionIdx: Int
        get() {
            if (!prefs.contains("res_idx_v5")) {
                val tier = if (isCortexA53OrPotato) 1 else deviceTier
                val def = when {
                    tier <= 1 -> 1 // 0.75x for Potato / Low-End
                    tier == 2 -> 2 // 1.0x Native for Mid-Range
                    else -> 3      // 2.0x HD for Flagship
                }
                putInt("res_idx_v5", def)
                return def
            }
            return getSafeInt("res_idx_v5", 2).coerceIn(1, 3) // 0 (0.5x) только для Potato, убран; 3..5 (3x/4x) слишком тяжелы для GPU - не предлагаются
        }
        set(value) = putInt("res_idx_v5", value.coerceIn(1, 3))

    var aspectIdx: Int
        get() {
            if (!prefs.contains("aspect_idx_v3")) {
                val def = 2 // 2: Full Screen (Device Aspect - Edge-to-Edge - Default)
                putInt("aspect_idx_v3", def)
                return def
            }
            return getSafeInt("aspect_idx_v3", 2).coerceIn(0, 2)
        }
        set(value) = putInt("aspect_idx_v3", value.coerceIn(0, 2))

    var hudLayoutIdx: Int
        get() = getSafeInt("hud_layout_idx", 0).coerceIn(0, 1) // 0: 16:9 Widescreen (Default), 1: 4:3 Original
        set(value) = putInt("hud_layout_idx", value.coerceIn(0, 1))

    // The rate the app aims at, as a label only: the picture's rate is the game's own (it runs at the PS2's 59.94 Hz, or
    // below it when the phone's GPU cannot keep up), and the app cannot raise it. The setting used to look like a cap
    // ("30 FPS" on weaker phones) while nothing applied it, which made the FPS overlay look broken.
    var fpsIdx: Int
        get() {
            if (!prefs.contains("fps_idx_v7")) {
                val tier = if (isCortexA53OrPotato) 1 else deviceTier
                val def = if (tier <= 1) 0 else 1 // 0: 30 FPS (Potato), 1: 60 FPS (Mid-Range & Flagship)
                putInt("fps_idx_v7", def)
                return def
            }
            return getSafeInt("fps_idx_v7", 0).coerceIn(0, 1)
        }
        set(value) = putInt("fps_idx_v7", value.coerceIn(0, 1))

    // --- Audio Settings ---
    var audioSchedulingIdx: Int
        get() = getSafeInt("audio_scheduling_idx", 1).coerceIn(0, 2) // 0: Real-time, 1: Balanced, 2: Safe Buffer (Helio G35)
        set(value) = putInt("audio_scheduling_idx", value.coerceIn(0, 2))

    var audioBufferSizeIdx: Int
        get() = getSafeInt("audio_buffer_size_idx", 1).coerceIn(0, 2) // 0: 1024 frames, 1: 2048 frames, 2: 4096 frames
        set(value) = putInt("audio_buffer_size_idx", value.coerceIn(0, 2))

    var audioVolume: Float
        get() = getSafeFloat("audio_volume", 1.0f).coerceIn(0.0f, 1.0f)
        set(value) = putFloat("audio_volume", value.coerceIn(0.0f, 1.0f))

    var masterVolume: Float
        get() = getSafeFloat("audio_volume_master", 1.0f).coerceIn(0.0f, 1.0f)
        set(value) = putFloat("audio_volume_master", value.coerceIn(0.0f, 1.0f))

    var bgmVolume: Float
        get() = getSafeFloat("audio_volume_bgm", 1.0f).coerceIn(0.0f, 1.0f)
        set(value) = putFloat("audio_volume_bgm", value.coerceIn(0.0f, 1.0f))

    var sfxVolume: Float
        get() = getSafeFloat("audio_volume_sfx", 1.0f).coerceIn(0.0f, 1.0f)
        set(value) = putFloat("audio_volume_sfx", value.coerceIn(0.0f, 1.0f))

    var voiceVolume: Float
        get() = getSafeFloat("audio_volume_voice", 1.0f).coerceIn(0.0f, 1.0f)
        set(value) = putFloat("audio_volume_voice", value.coerceIn(0.0f, 1.0f))

    // --- Controls Settings ---
    var controllerMode: Int
        get() = getSafeInt("controller_mode", 0).coerceIn(0, 2) // 0: Auto-Detect, 1: Touch Only, 2: Gamepad Only
        set(value) = putInt("controller_mode", value.coerceIn(0, 2))

    var autoHideTouchOnGamepad: Boolean
        get() = prefs.getBoolean("auto_hide_touch_gamepad", true)
        set(value) = putBoolean("auto_hide_touch_gamepad", value)

    var leftStickSticky: Boolean
        get() = prefs.getBoolean("left_stick_sticky", true)
        set(value) = putBoolean("left_stick_sticky", value)

    var rightStickSticky: Boolean
        get() = prefs.getBoolean("right_stick_sticky", true)
        set(value) = putBoolean("right_stick_sticky", value)

    var dodgeMode: Int
        get() = getSafeInt("dodge_mode", 0).coerceIn(0, 2) // 0: Right Stick, 1: Swipe Gestures, 2: Dodge Buttons
        set(value) = putInt("dodge_mode", value.coerceIn(0, 2))

    var touchControlsOpacity: Float
        get() = getSafeFloat("touch_controls_opacity", 0.50f).coerceIn(0.10f, 1.0f)
        set(value) = putFloat("touch_controls_opacity", value.coerceIn(0.10f, 1.0f))

    var fpsOverlayMode: Int
        get() = getSafeInt("fps_overlay_mode", 2).coerceIn(0, 2) // 0: Compact, 1: Detailed Debug, 2: Hidden (Default is OFF)
        set(value) = putInt("fps_overlay_mode", value.coerceIn(0, 2))

    var perfSpikeLoggingEnabled: Boolean
        get() = prefs.getBoolean("perf_spike_logging", false) // Default OFF: avoids spike string formatting overhead
        set(value) = putBoolean("perf_spike_logging", value)

    // --- Saves ---
    var activeSaveStateSlot: Int
        get() = getSafeInt("active_save_state_slot", 1).coerceIn(1, 5)
        set(value) = putInt("active_save_state_slot", value.coerceIn(1, 5))

    // --- Menu Sound ---
    var menuSoundEnabled: Boolean
        get() = prefs.getBoolean("menu_sound_enabled", true)
        set(value) = putBoolean("menu_sound_enabled", value)

    // --- Vibration & Haptics ---
    var vibrationEnabled: Boolean
        get() = prefs.getBoolean("vibration_enabled", true)
        set(value) = putBoolean("vibration_enabled", value)

    var touchVibrationEnabled: Boolean
        get() = prefs.getBoolean("touch_vibration_enabled", true)
        set(value) = putBoolean("touch_vibration_enabled", value)

    var inGameVibrationEnabled: Boolean
        get() = prefs.getBoolean("ingame_vibration_enabled", true)
        set(value) = putBoolean("ingame_vibration_enabled", value)

    var vibrationStrength: Int
        get() = getSafeInt("vibration_strength", 60).coerceIn(10, 100)
        set(value) = putInt("vibration_strength", value.coerceIn(10, 100))

    data class ButtonLayout(val normX: Float, val normY: Float, val scale: Float)

    fun getCustomButtonLayout(): Map<String, ButtonLayout> {
        val jsonStr = prefs.getString("custom_btn_layout", null) ?: return emptyMap()
        val result = mutableMapOf<String, ButtonLayout>()
        try {
            val obj = JSONObject(jsonStr)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val btnObj = obj.getJSONObject(key)
                result[key] = ButtonLayout(
                    btnObj.optDouble("x", 0.0).toFloat(),
                    btnObj.optDouble("y", 0.0).toFloat(),
                    btnObj.optDouble("s", 1.0).toFloat()
                )
            }
        } catch (_: Throwable) {}
        return result
    }

    fun saveCustomButtonLayout(layout: Map<String, ButtonLayout>) {
        val obj = JSONObject()
        for ((key, btn) in layout) {
            val btnObj = JSONObject()
            btnObj.put("x", btn.normX.toDouble())
            btnObj.put("y", btn.normY.toDouble())
            btnObj.put("s", btn.scale.toDouble())
            obj.put(key, btnObj)
        }
        putString("custom_btn_layout", obj.toString())
    }

    fun resetCustomButtonLayout() {
        prefs.edit().remove("custom_btn_layout").commit()
        saveAllToJsonFile()
    }
}
