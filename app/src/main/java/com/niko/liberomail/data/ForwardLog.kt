package com.niko.liberomail.data

import android.content.Context

/** Tiene traccia dei messaggi già inoltrati, per non inoltrarli due volte. */
class ForwardLog(context: Context) {

    private val prefs =
        context.getSharedPreferences("forward_log", Context.MODE_PRIVATE)

    fun wasForwarded(account: String, uid: Long): Boolean =
        prefs.getBoolean(key(account, uid), false)

    fun markForwarded(account: String, uid: Long) {
        prefs.edit().putBoolean(key(account, uid), true).apply()
    }

    private fun key(account: String, uid: Long) = "${account.lowercase()}#$uid"
}
