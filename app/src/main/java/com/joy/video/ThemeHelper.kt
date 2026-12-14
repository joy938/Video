package com.joy.video

import android.graphics.Color
import android.graphics.drawable.GradientDrawable

data class AppPalette(
    val isDark: Boolean,
    val bg: Int,
    val surface: Int,
    val surfaceElevated: Int,
    val chipBg: Int,
    val chipActiveBg: Int,
    val border: Int,
    val accent: Int,
    val accentSoft: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val danger: Int,
    val success: Int
)

object ThemeHelper {
    fun palette(isDark: Boolean): AppPalette {
        return if (isDark) {
            AppPalette(
                isDark = true,
                bg = Color.parseColor("#0B0F17"),
                surface = Color.parseColor("#131A26"),
                surfaceElevated = Color.parseColor("#1B2434"),
                chipBg = Color.parseColor("#1A2232"),
                chipActiveBg = Color.parseColor("#4F46E5"),
                border = Color.parseColor("#253045"),
                accent = Color.parseColor("#818CF8"),
                accentSoft = Color.parseColor("#264F46E5"),
                textPrimary = Color.parseColor("#F8FAFC"),
                textSecondary = Color.parseColor("#94A3B8"),
                danger = Color.parseColor("#F87171"),
                success = Color.parseColor("#34D399")
            )
        } else {
            AppPalette(
                isDark = false,
                bg = Color.parseColor("#F4F6FB"),
                surface = Color.parseColor("#FFFFFF"),
                surfaceElevated = Color.parseColor("#F1F5F9"),
                chipBg = Color.parseColor("#E8EDF6"),
                chipActiveBg = Color.parseColor("#4F46E5"),
                border = Color.parseColor("#DCE3EE"),
                accent = Color.parseColor("#4F46E5"),
                accentSoft = Color.parseColor("#1A4F46E5"),
                textPrimary = Color.parseColor("#0F172A"),
                textSecondary = Color.parseColor("#64748B"),
                danger = Color.parseColor("#DC2626"),
                success = Color.parseColor("#059669")
            )
        }
    }

    fun roundRect(fillColor: Int, radiusPx: Float, strokeColor: Int = 0, strokeWidth: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
            if (strokeWidth > 0) {
                setStroke(strokeWidth, strokeColor)
            }
        }
    }
}
