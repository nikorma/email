package com.niko.liberomail.data

import android.content.Context

/** Il nome con cui l'app saluta all'apertura. */
object UserProfile {

    private const val PREFS = "user_profile"
    private const val KEY_NAME = "name"
    private const val KEY_ASKED = "asked"

    fun name(context: Context): String =
        prefs(context).getString(KEY_NAME, "") ?: ""

    fun setName(context: Context, value: String) {
        prefs(context).edit()
            .putString(KEY_NAME, value.trim())
            .putBoolean(KEY_ASKED, true)
            .apply()
    }

    /** Vero se non abbiamo ancora chiesto il nome. */
    fun shouldAsk(context: Context): Boolean =
        !prefs(context).getBoolean(KEY_ASKED, false)

    fun markAsked(context: Context) {
        prefs(context).edit().putBoolean(KEY_ASKED, true).apply()
    }

    /** Saluto da mostrare in alto. */
    fun greeting(context: Context): String {
        val n = name(context)
        return if (n.isBlank()) "Ciao" else "Ciao $n"
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
