package org.ps2recomp.upandroid.ui

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.ps2recomp.upandroid.MenuSound
import org.ps2recomp.upandroid.R

/**
 * УПРАВЛЕНИЕ — the controls screen. Lists the on-screen touch controls and the
 * physical-gamepad mapping for the Up port, in the Up theme. Read-only reference
 * (config lives in the Settings → Controls tab).
 */
class ControlsDialog(
    context: android.content.Context,
    private val onBack: () -> Unit
) : Dialog(context) {

    private val density = context.resources.displayMetrics.density
    private fun Int.dp() = (this * density).toInt()
    private fun Float.dp() = (this * density)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setCancelable(true)
        setOnCancelListener { playBack(); onBack() }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            window?.setDecorFitsSystemWindows(false)
        }
        // Hide the system bars once the window is attached and focused. The insets controller is
        // derived from the decor view, which does not exist yet during onCreate - calling it here
        // NPEs (PhoneWindow.getInsetsController -> null DecorView), which crashed the dialog on open.
        // onWindowFocusChanged(true) fires after the decor view is attached, so it is safe.

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.dialog_up_bg)
            setPadding(26.dp(), 24.dp(), 26.dp(), 20.dp())
            layoutParams = LinearLayout.LayoutParams(
                (context.resources.displayMetrics.widthPixels * 0.9f).toInt().coerceAtMost(480),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // Header
        val title = TextView(context).apply {
            text = "У П Р А В Л Е Н И Е"
            textSize = 17f
            setTextColor(0xFFFFC83D.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            letterSpacing = 0.12f
        }
        val subtitle = TextView(context).apply {
            text = "Управление касанием и физическим геймпадом"
            textSize = 11.5f
            setTextColor(0xFFC7DBF0.toInt())
            setPadding(0, 4, 0, 18)
        }
        root.addView(title)
        root.addView(subtitle)

        // Section helper
        fun section(name: String) {
            val h = TextView(context).apply {
                text = name
                textSize = 12.5f
                setTextColor(0xFF9FD4FF.toInt())
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                letterSpacing = 0.08f
                setPadding(0, 14, 0, 6)
            }
            root.addView(h)
        }

        fun row(ps2: String, touch: String, note: String? = null) {
            val r = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(4.dp(), 6, 4.dp(), 6)
                setBackgroundResource(R.drawable.btn_up_secondary)
            }
            val top = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val ps2Lbl = TextView(context).apply {
                text = ps2
                textSize = 12.5f
                setTextColor(0xFFFFFFFF.toInt())
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setPadding(8.dp(), 0, 8.dp(), 0)
            }
            val arrow = TextView(context).apply {
                text = "→"
                textSize = 13f
                setTextColor(0xFFFFC83D.toInt())
                setPadding(0, 0, 8.dp(), 0)
            }
            val touchLbl = TextView(context).apply {
                text = touch
                textSize = 12f
                setTextColor(0xFFF4FBFF.toInt())
                setPadding(0, 0, 0, 0)
            }
            top.addView(ps2Lbl)
            top.addView(arrow)
            top.addView(touchLbl)
            r.addView(top)
            if (note != null) {
                val n = TextView(context).apply {
                    text = note
                    textSize = 10f
                    setTextColor(0xFF94A3B8.toInt())
                    setPadding(8.dp(), 0, 0, 0)
                }
                r.addView(n)
            }
            root.addView(r)
        }

        // Analog sticks
        section("СТИКИ (АНАЛОГ)")
        row("Левый стик", "Левый стик — движение, бег")
        row("Правый стик", "Правый стик — камера / уклон")
        row("Sticky L / R", "Задержание направления у края стиков", "Вкл. в Настройки → Управление")

        // Face buttons
        section("КНОПКИ")
        row("✕ Крест (Cross)", "Нижняя часть экрана")
        row("○ Круг (Circle)", "Нижняя часть экрана")
        row("△ Треугольник (Triangle)", "Нижняя часть экрана")
        row("□ Квадрат (Square)", "Нижняй часть экрана")

        // Shoulder / middle
        section("ПЛЕЧОВЫЕ И СРЕДНИЕ КНОПКИ")
        row("L1 / R1", "Левое/правое плечо на экране")
        row("L2 / R2", "Внутри плеч (L2/R2)")
        row("L3 / R3", "Нажатие стиков")
        row("SELECT / START", "Меню / старт", "START — пауза в игре")

        // D-pad
        section("КРИСТАЛ-ПАД (方向)")
        row("Вверх / Вниз / Влево / Вправо", "Кнопки креста на экране")

        // Dodge
        section("УКЛОН")
        row("Уклонение", "Правый стик / свайп / кнопки", "Стиль уклонения — в Настройки → Управление")

        // Quick actions
        section("БЫСТРЕЕ ДЕЙСТВИЯ В ИГРЕ")
        row("Выход в меню", "Кнопка вызова игрового меню")
        row("Быстрое сохранение/загрузка", "В игровом меню (если включено)")

        // Footer
        val footer = TextView(context).apply {
            text = "Физический геймпад подключается автоматически.\nНастроить левые/правые стики и уклон можно в Настройки → Управление."
            textSize = 10f
            setTextColor(0xFF7E93B0.toInt())
            setPadding(0, 14, 0, 0)
        }
        root.addView(footer)

        // Back button
        val back = Button(context).apply {
            text = "НАЗАД"
            textSize = 13f
            setTextColor(0xFFFFC83D.toInt())
            setBackgroundResource(R.drawable.btn_up_secondary)
            setPadding(0, 6, 0, 6)
            setOnClickListener { playBack(); onBack() }
        }
        root.addView(back)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
        }
        container.addView(root)
        setContentView(container)
    }

    private fun playBack() { MenuSound.play(context, "back") }

    // The decor view is attached and the window has focus here, so the insets controller is valid.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applySystemBars()
    }

    private fun applySystemBars() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R)
            return
        window?.insetsController?.let { c ->
            c.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}
