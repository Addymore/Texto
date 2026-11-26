package dev.texto.privacy

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import androidx.core.graphics.ColorUtils
import com.google.android.material.button.MaterialButton
import dev.octoshrimpy.quik.R
import dev.octoshrimpy.quik.feature.settings.SettingsActivity

/**
 * Modern, theme-aware top-right overflow popup using the app's shared card finish,
 * shape, accent-tinted icons, and readable foreground colors.
 */
object TextoOverflowMenu {
    fun show(activity: Activity, anchor: View) {
        val d = activity.resources.displayMetrics.density
        val dark = activity.resources.configuration.uiMode and 0x30 == 0x20
        val attrs = activity.obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground))
        val windowBg = attrs.getColor(0, if (dark) 0xFF121418.toInt() else Color.WHITE)
        attrs.recycle()
        val accent = TextoAppearance.accent(activity)

        val surface = GradientDrawable().apply {
            cornerRadius = 22f * d
            setColor(ColorUtils.blendARGB(windowBg, accent, if (dark) 0.08f else 0.04f))
            setStroke((1 * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(TextoAppearance.controlColor(activity), 60))
        }

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = surface
            elevation = 12f * d
            setPadding((10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
        }

        lateinit var popup: PopupWindow

        fun addItem(label: String, iconRes: Int, onClick: () -> Unit) {
            val button = MaterialButton(activity).apply {
                text = label
                setIconResource(iconRes)
                isAllCaps = false
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                TextoAppearance.styleSettingsCard(this)
                setOnClickListener {
                    popup.dismiss()
                    onClick()
                }
            }
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, (3 * d).toInt(), 0, (3 * d).toInt())
            }
            container.addView(button, params)
        }

        addItem("Settings", R.drawable.ic_settings_black_24dp) {
            activity.startActivity(Intent(activity, SettingsActivity::class.java))
        }
        addItem("Themes & cards", R.drawable.ic_palette_black_24dp) {
            activity.startActivity(Intent(activity, ThemesActivity::class.java))
        }
        addItem("Swipe actions", R.drawable.ic_archive_white_24dp) {
            activity.startActivity(Intent(activity, SettingsActivity::class.java).putExtra("open_screen", "swipe"))
        }
        addItem("Privacy & protection", R.drawable.ic_texto_privacy) {
            activity.startActivity(Intent(activity, ProtectionActivity::class.java))
        }

        popup = PopupWindow(
            container,
            (248 * d).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            isOutsideTouchable = true
            elevation = 12f * d
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        val xOffset = -(248 * d).toInt() + anchor.width - (8 * d).toInt()
        popup.showAsDropDown(anchor, xOffset, (4 * d).toInt(), Gravity.END)
    }
}
