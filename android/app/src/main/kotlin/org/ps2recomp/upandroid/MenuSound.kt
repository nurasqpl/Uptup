package org.ps2recomp.upandroid

import android.content.Context
import android.media.MediaPlayer
import android.os.Build

/**
 * Lightweight menu sound helper. Plays short UI blips from [res/raw] through a
 * shared MediaPlayer. Safe to call from the main thread; a failed or unavailable
 * sound never throws — the menu keeps working without audio.
 */
object MenuSound {
    private var player: MediaPlayer? = null
    private var enabled = true

    fun setEnabled(on: Boolean) {
        enabled = on
        if (!on) stop()
    }

    fun isEnabled(): Boolean = enabled

    /** Play a named sound; 'click' navigate, 'confirm' select, 'back' dismiss. */
    fun play(context: Context, name: String) {
        if (!enabled) return
        val resId = when (name) {
            "confirm" -> R.raw.ui_confirm
            "back" -> R.raw.ui_back
            else -> R.raw.ui_click
        }
        try {
            stop()
            val mp = MediaPlayer.create(context, resId) ?: return
            player = mp
            mp.setOnCompletionListener {
                it.release()
                if (player === it) player = null
            }
            mp.setOnErrorListener { m, _, _ ->
                m.release()
                if (player === m) player = null
                // Claim the error so the app's default error handling does not fire.
                true
            }
            mp.start()
        } catch (_: Exception) {
            // Audio is a nicety; never break the menu on a sound failure.
        }
    }

    fun stop() {
        player?.let {
            try {
                if (it.isPlaying) it.stop()
            } catch (_: Exception) {}
            try { it.release() } catch (_: Exception) {}
        }
        player = null
    }

    /** Config flag so Settings can mute menu sounds without touching the menu code. */
    private const val PREF_MENU_SOUND = "menu_sound_enabled"

    fun init(context: Context) {
        val prefs = context.getSharedPreferences("godhand_settings", Context.MODE_PRIVATE)
        setEnabled(prefs.getBoolean(PREF_MENU_SOUND, true))
    }

    fun persistEnabled(context: Context, on: Boolean) {
        setEnabled(on)
        context.getSharedPreferences("godhand_settings", Context.MODE_PRIVATE)
            .edit().putBoolean(PREF_MENU_SOUND, on).apply()
    }
}
