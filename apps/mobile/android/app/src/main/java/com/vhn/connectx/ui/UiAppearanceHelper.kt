package com.vhn.connectx.ui

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.widget.TextView
import com.vhn.connectx.R
import com.vhn.connectx.data.AppDataStore
import kotlin.math.abs

object UiAppearanceHelper {

    private val AVATAR_PALETTE = intArrayOf(
        Color.parseColor("#0068FF"), // Ocean Blue
        Color.parseColor("#0D9488"), // Warm Teal
        Color.parseColor("#EA580C"), // Friendly Orange
        Color.parseColor("#7C3AED"), // Soft Violet
        Color.parseColor("#DB2777"), // Rose Pink
        Color.parseColor("#16A34A"), // Emerald Green
        Color.parseColor("#4F46E5"), // Deep Indigo
        Color.parseColor("#D97706")  // Warm Amber
    )

    fun getFontScaleMultiplier(mode: Int): Float = when (mode) {
        AppDataStore.FONT_MODE_LARGE -> 1.15f
        AppDataStore.FONT_MODE_EXTRA_LARGE -> 1.30f
        else -> 1.0f
    }

    fun getFontModeLabel(mode: Int): String = when (mode) {
        AppDataStore.FONT_MODE_LARGE -> "Lớn (Dễ đọc)"
        AppDataStore.FONT_MODE_EXTRA_LARGE -> "Rất lớn (Người cao tuổi)"
        else -> "Bình thường"
    }

    fun wrapContextWithFontScale(base: Context): Context {
        val prefs = base.getSharedPreferences("connectx_app_data", Context.MODE_PRIVATE)
        val mode = prefs.getInt(AppDataStore.KEY_FONT_SCALE_MODE, AppDataStore.FONT_MODE_NORMAL)
        val multiplier = getFontScaleMultiplier(mode)
        if (multiplier == 1.0f) return base

        val currentConfig = base.resources.configuration
        val newConfig = Configuration(currentConfig)
        newConfig.fontScale = (currentConfig.fontScale * multiplier).coerceIn(1.0f, 1.45f)
        return base.createConfigurationContext(newConfig)
    }

    fun applyAvatarStyle(avatarView: TextView, nameOrEmail: String, fallbackInitial: String = "U") {
        val clean = nameOrEmail.trim()
        val initial = clean.ifBlank { fallbackInitial }.take(1).uppercase()
        avatarView.text = initial
        avatarView.setBackgroundResource(R.drawable.bg_avatar_circle_dynamic)
        val colorIndex = abs(clean.lowercase().hashCode()) % AVATAR_PALETTE.size
        avatarView.backgroundTintList = ColorStateList.valueOf(AVATAR_PALETTE[colorIndex])
        avatarView.setTextColor(Color.WHITE)
    }
}
