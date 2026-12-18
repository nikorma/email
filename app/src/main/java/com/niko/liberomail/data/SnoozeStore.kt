package com.niko.liberomail.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Tiene l'elenco dei messaggi rimandati e di quando devono tornare. */
class SnoozeStore(context: Context) {

    private val prefs =
        context.getSharedPreferences("snoozed_messages", Context.MODE_PRIVATE)

    fun all(): List<SnoozedMessage> {
        val raw = prefs.getString(KEY, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                SnoozedMessage(
                    messageId = o.getString("messageId"),
                    subject = o.optString("subject", ""),
                    contact = o.optString("contact", ""),
                    wakeAtMillis = o.optLong("wakeAt", 0L)
                )
            }.sortedBy { it.wakeAtMillis }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun add(message: SnoozedMessage) {
        val list = all().filterNot { it.messageId == message.messageId }.toMutableList()
        list.add(message)
        save(list)
    }

    fun remove(messageId: String) {
        save(all().filterNot { it.messageId == messageId })
    }

    /** Quelli che devono tornare adesso. */
    fun due(): List<SnoozedMessage> =
        all().filter { it.wakeAtMillis <= System.currentTimeMillis() }

    private fun save(list: List<SnoozedMessage>) {
        val arr = JSONArray()
        list.forEach { m ->
            arr.put(JSONObject().apply {
                put("messageId", m.messageId)
                put("subject", m.subject)
                put("contact", m.contact)
                put("wakeAt", m.wakeAtMillis)
            })
        }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    companion object {
        private const val KEY = "snoozed_json"
        /** Cartella sul server dove parcheggiamo i messaggi rimandati. */
        const val FOLDER = "Rimandati"
    }
}
