package com.atul.heyatul

import android.content.Context

object Prefs {
    const val KEYS = "keys"
    const val VOICE = "voice"
    const val ENGINE = "engine" // "phone" or "gemini"
    const val SIZE = "size"     // "S", "M", "L"
    const val AVATAR_FILE = "avatar.png"
    const val PHONE_VOICE = "phone_voice"
    const val WAKE = "wake" // "S" strict, "N" normal, "R" relaxed

    private fun sp(c: Context) = c.getSharedPreferences("atul", Context.MODE_PRIVATE)

    fun get(c: Context, key: String, def: String = ""): String =
        sp(c).getString(key, def) ?: def

    fun on(c: Context, key: String, def: String = "on"): Boolean = get(c, key, def) == "on"

    fun put(c: Context, key: String, value: String) {
        sp(c).edit().putString(key, value).apply()
    }
}
