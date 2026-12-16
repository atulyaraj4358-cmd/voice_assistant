package com.atul.heyatul

import android.content.Context

object Prefs {
    const val GROQ_KEY = "groq_key"
    const val GEMINI_KEY = "gemini_key"
    const val GROQ_MODEL = "groq_model"
    const val GEMINI_MODEL = "gemini_model"

    const val DEF_GROQ_MODEL = "llama-3.3-70b-versatile"
    const val DEF_GEMINI_MODEL = "gemini-2.5-flash"

    private fun sp(c: Context) = c.getSharedPreferences("atul", Context.MODE_PRIVATE)

    fun get(c: Context, key: String, def: String = ""): String =
        sp(c).getString(key, def) ?: def

    fun put(c: Context, key: String, value: String) {
        sp(c).edit().putString(key, value).apply()
    }
}
