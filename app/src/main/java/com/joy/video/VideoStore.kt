package com.joy.video

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest

object VideoStore {
    private const val PREF_NAME = "video_app_prefs"
    private const val KEY_DARK_THEME = "dark_theme"
    private const val KEY_SORT_BY = "sort_by"
    private const val KEY_FAVS = "fav_ids"
    private const val KEY_HIDDEN_FOLDERS = "hidden_folders"
    private const val KEY_RESUME_PREFIX = "resume_"
    private const val KEY_PIN_HASH = "security_pin_hash"
    private const val KEY_LOCK_ENABLED = "security_lock_enabled"
    private const val KEY_BIOMETRIC_ENABLED = "security_biometric_enabled"
    private const val KEY_WATCHED = "watched_uris"
    private const val KEY_AUTO_NEXT = "auto_next_enabled"
    private const val KEY_SUB_COLOR = "subtitle_color_hex"

    const val SORT_DATE_DESC = 0
    const val SORT_NAME_ASC = 1
    const val SORT_SIZE_DESC = 2
    const val SORT_DURATION_DESC = 3

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun isDarkTheme(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_DARK_THEME, true)

    fun setDarkTheme(ctx: Context, dark: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_DARK_THEME, dark).apply()
    }

    fun getSortBy(ctx: Context): Int = prefs(ctx).getInt(KEY_SORT_BY, SORT_DATE_DESC)

    fun setSortBy(ctx: Context, sort: Int) {
        prefs(ctx).edit().putInt(KEY_SORT_BY, sort).apply()
    }

    fun isFav(ctx: Context, videoId: Long): Boolean {
        val set = prefs(ctx).getStringSet(KEY_FAVS, emptySet()) ?: emptySet()
        return set.contains(videoId.toString())
    }

    fun toggleFav(ctx: Context, videoId: Long): Boolean {
        val p = prefs(ctx)
        val set = (p.getStringSet(KEY_FAVS, emptySet()) ?: emptySet()).toMutableSet()
        val key = videoId.toString()
        val added = if (set.contains(key)) {
            set.remove(key)
            false
        } else {
            set.add(key)
            true
        }
        p.edit().putStringSet(KEY_FAVS, set).apply()
        return added
    }

    fun getHiddenFolders(ctx: Context): Set<String> =
        prefs(ctx).getStringSet(KEY_HIDDEN_FOLDERS, emptySet()) ?: emptySet()

    fun hideFolder(ctx: Context, folderPath: String) {
        val p = prefs(ctx)
        val set = (p.getStringSet(KEY_HIDDEN_FOLDERS, emptySet()) ?: emptySet()).toMutableSet()
        set.add(folderPath)
        p.edit().putStringSet(KEY_HIDDEN_FOLDERS, set).apply()
    }

    fun unhideFolder(ctx: Context, folderPath: String) {
        val p = prefs(ctx)
        val set = (p.getStringSet(KEY_HIDDEN_FOLDERS, emptySet()) ?: emptySet()).toMutableSet()
        set.remove(folderPath)
        p.edit().putStringSet(KEY_HIDDEN_FOLDERS, set).apply()
    }

    fun getResumePos(ctx: Context, key: String): Long =
        prefs(ctx).getLong(KEY_RESUME_PREFIX + key, 0L)

    fun saveResumePos(ctx: Context, key: String, posMs: Long, durationMs: Long) {
        val p = prefs(ctx)
        if (durationMs > 0 && posMs >= (durationMs * 0.95).toLong()) {
            p.edit().remove(KEY_RESUME_PREFIX + key).apply()
        } else if (posMs > 2000L) {
            p.edit().putLong(KEY_RESUME_PREFIX + key, posMs).apply()
        }
    }

    fun hasPin(ctx: Context): Boolean = !prefs(ctx).getString(KEY_PIN_HASH, null).isNullOrEmpty()

    fun isLockEnabled(ctx: Context): Boolean =
        hasPin(ctx) && prefs(ctx).getBoolean(KEY_LOCK_ENABLED, false)

    fun setPin(ctx: Context, pin: String) {
        prefs(ctx).edit()
            .putString(KEY_PIN_HASH, sha256(pin))
            .putBoolean(KEY_LOCK_ENABLED, true)
            .apply()
    }

    fun verifyPin(ctx: Context, pin: String): Boolean {
        val saved = prefs(ctx).getString(KEY_PIN_HASH, null) ?: return false
        return saved == sha256(pin)
    }

    fun isBiometricEnabled(ctx: Context): Boolean =
        isLockEnabled(ctx) && prefs(ctx).getBoolean(KEY_BIOMETRIC_ENABLED, false)

    fun setBiometricEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_BIOMETRIC_ENABLED, enabled).apply()
    }

    fun clearSecurity(ctx: Context) {
        prefs(ctx).edit()
            .remove(KEY_PIN_HASH)
            .putBoolean(KEY_LOCK_ENABLED, false)
            .putBoolean(KEY_BIOMETRIC_ENABLED, false)
            .apply()
    }

    fun isWatched(ctx: Context, uriKey: String): Boolean =
        (prefs(ctx).getStringSet(KEY_WATCHED, emptySet()) ?: emptySet()).contains(uriKey)

    fun markWatched(ctx: Context, uriKey: String) {
        val p = prefs(ctx)
        val set = (p.getStringSet(KEY_WATCHED, emptySet()) ?: emptySet()).toMutableSet()
        if (set.add(uriKey)) {
            p.edit().putStringSet(KEY_WATCHED, set).apply()
        }
    }

    fun isAutoNext(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_AUTO_NEXT, true)

    fun setAutoNext(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_NEXT, enabled).apply()
    }

    fun getSubColor(ctx: Context): Int = prefs(ctx).getInt(KEY_SUB_COLOR, android.graphics.Color.WHITE)

    fun setSubColor(ctx: Context, colorInt: Int) {
        prefs(ctx).edit().putInt(KEY_SUB_COLOR, colorInt).apply()
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
