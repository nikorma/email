package com.niko.liberomail.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Salva le regole in SharedPreferences (formato JSON). */
class RulesStore(context: Context) {

    private val prefs =
        context.getSharedPreferences("mail_rules", Context.MODE_PRIVATE)

    fun getRules(): List<MailRule> {
        val raw = prefs.getString(KEY, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                // Formato vecchio: {field: SENDER|SUBJECT, value: "..."}
                if (o.has("field")) {
                    val field = o.optString("field")
                    val value = o.optString("value")
                    return@mapNotNull MailRule(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        sender = if (field == "SENDER") value else "",
                        subject = if (field == "SUBJECT") value else "",
                        action = MailRule.Action.TRASH
                    )
                }
                MailRule(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    sender = o.optString("sender", ""),
                    subject = o.optString("subject", ""),
                    body = o.optString("body", ""),
                    action = runCatching {
                        MailRule.Action.valueOf(o.optString("action", "TRASH"))
                    }.getOrDefault(MailRule.Action.TRASH),
                    forwardTo = o.optString("forwardTo", "")
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun addRule(rule: MailRule) {
        val list = getRules().toMutableList()
        list.add(rule.copy(id = UUID.randomUUID().toString()))
        save(list)
    }

    /** Scorciatoia usata dalle altre schermate: cestina tutto da un mittente. */
    fun addTrashSender(sender: String) {
        if (sender.isBlank()) return
        addRule(MailRule(id = "", sender = sender.trim(), action = MailRule.Action.TRASH))
    }

    fun removeRule(id: String) {
        save(getRules().filterNot { it.id == id })
    }

    private fun save(list: List<MailRule>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("sender", r.sender)
                put("subject", r.subject)
                put("body", r.body)
                put("action", r.action.name)
                put("forwardTo", r.forwardTo)
            })
        }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    companion object {
        private const val KEY = "rules_json"
    }
}
