package com.niko.liberomail.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Archivio cifrato (EncryptedSharedPreferences) degli account email.
 * Gestisce piu account e tiene traccia di quello attivo; le proprieta
 * email/password/host restituiscono i dati dell'account attivo, cosi il
 * resto dell'app continua a funzionare senza modifiche.
 */
class CredentialStore(context: Context) {

    private val prefs: SharedPreferences

    init {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        prefs = EncryptedSharedPreferences.create(
            context,
            "libero_credentials",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
        migrateSingleAccountIfNeeded()
    }

    // ---------- Elenco account ----------

    fun accounts(): List<Account> {
        val raw = prefs.getString(KEY_ACCOUNTS, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Account(
                    id = o.getString("id"),
                    email = o.getString("email"),
                    password = o.getString("password"),
                    imapHost = o.optString("imapHost", DEFAULT_IMAP_HOST),
                    imapPort = o.optInt("imapPort", DEFAULT_IMAP_PORT),
                    smtpHost = o.optString("smtpHost", DEFAULT_SMTP_HOST),
                    smtpPort = o.optInt("smtpPort", DEFAULT_SMTP_PORT),
                    lastUid = o.optLong("lastUid", 0L)
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveAccounts(list: List<Account>) {
        val arr = JSONArray()
        list.forEach { a ->
            arr.put(JSONObject().apply {
                put("id", a.id)
                put("email", a.email)
                put("password", a.password)
                put("imapHost", a.imapHost)
                put("imapPort", a.imapPort)
                put("smtpHost", a.smtpHost)
                put("smtpPort", a.smtpPort)
                put("lastUid", a.lastUid)
            })
        }
        prefs.edit().putString(KEY_ACCOUNTS, arr.toString()).apply()
    }

    var activeId: String
        get() = prefs.getString(KEY_ACTIVE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_ACTIVE, value).apply()

    val active: Account?
        get() {
            val list = accounts()
            if (list.isEmpty()) return null
            return list.firstOrNull { it.id == activeId } ?: list.first()
        }

    /** Aggiunge un account (o aggiorna quello con la stessa email) e lo rende attivo. */
    fun addOrUpdateAccount(
        email: String,
        password: String,
        imapHost: String,
        imapPort: Int,
        smtpHost: String,
        smtpPort: Int
    ): Account {
        val list = accounts().toMutableList()
        val existing = list.indexOfFirst { it.email.equals(email, true) }
        val account = if (existing >= 0) {
            list[existing].copy(
                password = password, imapHost = imapHost, imapPort = imapPort,
                smtpHost = smtpHost, smtpPort = smtpPort
            ).also { list[existing] = it }
        } else {
            Account(
                UUID.randomUUID().toString(), email, password,
                imapHost, imapPort, smtpHost, smtpPort
            ).also { list.add(it) }
        }
        saveAccounts(list)
        activeId = account.id
        return account
    }

    fun setActive(id: String) {
        if (accounts().any { it.id == id }) activeId = id
    }

    fun removeAccount(id: String) {
        val list = accounts().filterNot { it.id == id }
        saveAccounts(list)
        if (activeId == id) activeId = list.firstOrNull()?.id ?: ""
    }

    // ---------- Dati dell'account attivo ----------

    val email: String get() = active?.email ?: ""
    val password: String get() = active?.password ?: ""
    val imapHost: String get() = active?.imapHost ?: DEFAULT_IMAP_HOST
    val imapPort: Int get() = active?.imapPort ?: DEFAULT_IMAP_PORT
    val smtpHost: String get() = active?.smtpHost ?: DEFAULT_SMTP_HOST
    val smtpPort: Int get() = active?.smtpPort ?: DEFAULT_SMTP_PORT

    /** UID piu alto gia notificato per l'account attivo. */
    var lastNotifiedUid: Long
        get() = active?.lastUid ?: 0L
        set(value) {
            val a = active ?: return
            val list = accounts().map { if (it.id == a.id) it.copy(lastUid = value) else it }
            saveAccounts(list)
        }

    val isLoggedIn: Boolean
        get() = active != null

    /** Esce da tutti gli account. */
    fun clear() {
        prefs.edit().clear().apply()
    }

    // ---------- Compatibilita con la versione a singolo account ----------

    private fun migrateSingleAccountIfNeeded() {
        if (prefs.contains(KEY_ACCOUNTS)) return
        val oldEmail = prefs.getString("email", "") ?: ""
        val oldPassword = prefs.getString("password", "") ?: ""
        if (oldEmail.isBlank() || oldPassword.isBlank()) return

        val account = Account(
            id = UUID.randomUUID().toString(),
            email = oldEmail,
            password = oldPassword,
            imapHost = prefs.getString("imap_host", DEFAULT_IMAP_HOST) ?: DEFAULT_IMAP_HOST,
            imapPort = prefs.getInt("imap_port", DEFAULT_IMAP_PORT),
            smtpHost = prefs.getString("smtp_host", DEFAULT_SMTP_HOST) ?: DEFAULT_SMTP_HOST,
            smtpPort = prefs.getInt("smtp_port", DEFAULT_SMTP_PORT),
            lastUid = prefs.getLong("last_uid", 0L)
        )
        saveAccounts(listOf(account))
        activeId = account.id
    }

    companion object {
        const val DEFAULT_IMAP_HOST = "imapmail.libero.it"
        const val DEFAULT_IMAP_PORT = 993
        const val DEFAULT_SMTP_HOST = "smtp.libero.it"
        const val DEFAULT_SMTP_PORT = 465

        private const val KEY_ACCOUNTS = "accounts_json"
        private const val KEY_ACTIVE = "active_account"
    }
}
