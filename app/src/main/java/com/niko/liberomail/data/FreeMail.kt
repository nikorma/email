package com.niko.liberomail.data

/**
 * Domini di posta gratuita: dietro a outlook.com o gmail.com ci sono
 * milioni di caselle, di cui molte legittime. Bloccare uno di questi
 * domini interi vorrebbe dire perdere anche la posta di persone vere,
 * quindi l'app avvisa prima di farlo.
 */
object FreeMail {

    private val DOMINI = setOf(
        "outlook.com", "outlook.it", "hotmail.com", "hotmail.it", "hotmail.fr",
        "live.com", "live.it", "msn.com", "passportsmtp.com",
        "gmail.com", "googlemail.com",
        "yahoo.com", "yahoo.it", "yahoo.co.uk", "ymail.com", "rocketmail.com",
        "libero.it", "virgilio.it", "alice.it", "tin.it", "tiscali.it",
        "email.it", "inwind.it", "iol.it", "blu.it", "fastwebnet.it",
        "aruba.it", "pec.it", "poste.it",
        "icloud.com", "me.com", "mac.com",
        "protonmail.com", "protonmail.ch", "proton.me", "pm.me",
        "gmx.com", "gmx.de", "gmx.net", "web.de", "aol.com", "zoho.com",
        "mail.com", "mail.ru", "yandex.com", "yandex.ru",
        "qq.com", "163.com", "126.com", "naver.com",
        "hey.com", "fastmail.com", "tutanota.com", "tuta.com", "gmx.it"
    )

    fun isFreeMail(domain: String): Boolean {
        val d = domain.trim().lowercase().removePrefix("@")
        return DOMINI.contains(d)
    }

    /** Il nome del servizio, per spiegarlo all'utente. */
    fun serviceName(domain: String): String {
        val d = domain.trim().lowercase().removePrefix("@")
        return when {
            d.startsWith("outlook") || d.startsWith("hotmail") ||
                d.startsWith("live") || d == "msn.com" -> "Outlook/Hotmail"
            d.startsWith("gmail") || d == "googlemail.com" -> "Gmail"
            d.startsWith("yahoo") || d == "ymail.com" -> "Yahoo"
            d.startsWith("icloud") || d == "me.com" || d == "mac.com" -> "iCloud"
            d.startsWith("proton") || d == "pm.me" -> "Proton"
            else -> d
        }
    }
}
