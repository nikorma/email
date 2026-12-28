package com.niko.liberomail.data

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Diario dei controlli automatici della posta: serve a capire se le
 * notifiche non arrivano perché il controllo non parte o perché non
 * trova niente di nuovo.
 */
object CheckLog {

    private const val PREFS = "check_log"
    private const val KEY_WHEN = "last_when"
    private const val KEY_OUTCOME = "last_outcome"
    private const val KEY_NEW = "last_new"
    private const val KEY_NOTIFIED = "total_notified"
    private const val KEY_RUNS = "total_runs"
    private const val KEY_ERROR = "last_error"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun record(context: Context, outcome: String, nuovi: Int, notificati: Int, error: String = "") {
        val p = prefs(context)
        p.edit()
            .putLong(KEY_WHEN, System.currentTimeMillis())
            .putString(KEY_OUTCOME, outcome)
            .putInt(KEY_NEW, nuovi)
            .putString(KEY_ERROR, error)
            .putInt(KEY_RUNS, p.getInt(KEY_RUNS, 0) + 1)
            .putInt(KEY_NOTIFIED, p.getInt(KEY_NOTIFIED, 0) + notificati)
            .apply()
    }

    fun lastWhenMillis(context: Context): Long = prefs(context).getLong(KEY_WHEN, 0L)

    fun lastWhen(context: Context): String {
        val t = lastWhenMillis(context)
        if (t <= 0L) return "mai"
        return SimpleDateFormat("d MMM 'alle' HH:mm", Locale.ITALIAN).format(Date(t))
    }

    fun lastOutcome(context: Context): String =
        prefs(context).getString(KEY_OUTCOME, "") ?: ""

    fun lastNew(context: Context): Int = prefs(context).getInt(KEY_NEW, 0)

    fun lastError(context: Context): String =
        prefs(context).getString(KEY_ERROR, "") ?: ""

    fun totalRuns(context: Context): Int = prefs(context).getInt(KEY_RUNS, 0)

    fun totalNotified(context: Context): Int = prefs(context).getInt(KEY_NOTIFIED, 0)
}
