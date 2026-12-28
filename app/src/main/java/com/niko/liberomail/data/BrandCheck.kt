package com.niko.liberomail.data

/**
 * Riconosce i mittenti che si spacciano per un marchio noto scrivendo da
 * un dominio che con quel marchio non c'entra niente, per esempio
 * `lidl2026@badgerplanet.com`, e i mittenti con la parte prima della
 * chiocciola palesemente generata a macchina, come
 * `LinhQuinalty292@outlook.com`.
 */
object BrandCheck {

    /** Marchio → pezzi di dominio legittimi. */
    private val MARCHI: Map<String, List<String>> = mapOf(
        "lidl" to listOf("lidl."),
        "eurospin" to listOf("eurospin."),
        "esselunga" to listOf("esselunga."),
        "conad" to listOf("conad."),
        "coop" to listOf("coop.", "coopalleanza"),
        "carrefour" to listOf("carrefour."),
        "decathlon" to listOf("decathlon."),
        "ikea" to listOf("ikea."),
        "mediaworld" to listOf("mediaworld.", "mediamarkt"),
        "unieuro" to listOf("unieuro."),
        "amazon" to listOf("amazon.", "amazonses"),
        "ebay" to listOf("ebay."),
        "aliexpress" to listOf("aliexpress.", "alibaba."),
        "temu" to listOf("temu."),
        "shein" to listOf("shein."),
        "zalando" to listOf("zalando."),
        "poste" to listOf("poste.", "posteitaliane"),
        "bancoposta" to listOf("poste.", "posteitaliane"),
        "intesa" to listOf("intesasanpaolo.", "intesa."),
        "unicredit" to listOf("unicredit."),
        "bper" to listOf("bper."),
        "fineco" to listOf("finecobank.", "fineco."),
        "nexi" to listOf("nexi."),
        "paypal" to listOf("paypal."),
        "postepay" to listOf("poste.", "posteitaliane"),
        "satispay" to listOf("satispay."),
        "revolut" to listOf("revolut."),
        "agenziaentrate" to listOf("agenziaentrate.", "agenziariscossione"),
        "inps" to listOf("inps."),
        "enel" to listOf("enel.", "enelenergia"),
        "eni" to listOf("eni.", "eniplenitude", "enilive"),
        "hera" to listOf("gruppohera.", "hera."),
        "tim" to listOf("tim.it", "telecomitalia", "alice.it", "tin.it"),
        "vodafone" to listOf("vodafone."),
        "windtre" to listOf("windtre.", "wind.", "tre.it"),
        "iliad" to listOf("iliad."),
        "fastweb" to listOf("fastweb."),
        "netflix" to listOf("netflix."),
        "disney" to listOf("disney.", "disneyplus"),
        "spotify" to listOf("spotify."),
        "microsoft" to listOf("microsoft.", "office.com", "outlook.com", "live.com"),
        "apple" to listOf("apple.", "icloud."),
        "google" to listOf("google.", "youtube.", "gmail."),
        "whatsapp" to listOf("whatsapp.", "meta."),
        "facebook" to listOf("facebook.", "meta."),
        "instagram" to listOf("instagram.", "meta."),
        "booking" to listOf("booking."),
        "ryanair" to listOf("ryanair."),
        "trenitalia" to listOf("trenitalia.", "fsitaliane"),
        "italo" to listOf("italotreno."),
        "dhl" to listOf("dhl."),
        "brt" to listOf("brt.", "bartolini"),
        "gls" to listOf("gls-italy.", "gls."),
        "ups" to listOf("ups."),
        "fedex" to listOf("fedex."),
        "sda" to listOf("sda.")
    )

    /** Esito del controllo su un indirizzo. */
    data class Esito(
        val marchioImitato: String? = null,
        val nomeGenerato: Boolean = false,
        val dominio: String = ""
    ) {
        val sospetto: Boolean get() = marchioImitato != null || nomeGenerato

        /** Spiegazione da mostrare all'utente. */
        fun spiegazione(address: String): String? = when {
            marchioImitato != null ->
                "L'indirizzo richiama \"$marchioImitato\" ma scrive da $dominio, " +
                    "che non è un dominio di quel marchio: molto probabilmente è " +
                    "una finta."
            nomeGenerato ->
                "La parte prima della chiocciola di $address sembra generata a " +
                    "macchina: è tipica degli invii in massa, dove cambia il nome " +
                    "ma il dominio resta lo stesso."
            else -> null
        }
    }

    fun check(address: String): Esito {
        val a = address.trim().lowercase()
        if (!a.contains("@")) return Esito()
        val locale = a.substringBefore('@')
        val dominio = a.substringAfterLast('@')

        for ((marchio, leciti) in MARCHI) {
            if (!locale.contains(marchio)) continue
            if (leciti.any { dominio.contains(it) }) continue
            // il marchio compare anche nel dominio sotto altra forma: lasciamo stare
            if (dominio.contains(marchio)) continue
            return Esito(marchioImitato = marchio, dominio = dominio)
        }

        if (sembraGenerato(locale)) {
            return Esito(nomeGenerato = true, dominio = dominio)
        }
        return Esito(dominio = dominio)
    }

    /**
     * Vero quando la parte prima della chiocciola non somiglia a un nome:
     * lettere e cifre mescolate, maiuscole in mezzo, nessuna vocale per
     * lunghi tratti.
     */
    private fun sembraGenerato(locale: String): Boolean {
        if (locale.length < 10) return false
        if (locale.contains('.') || locale.contains('-') || locale.contains('_')) return false

        val cifreInFondo = locale.takeLastWhile { it.isDigit() }
        val lettere = locale.dropLast(cifreInFondo.length)

        // nome lungo attaccato con tre o più cifre in coda: tipico degli invii falsi
        if (cifreInFondo.length >= 3 && lettere.length >= 8) return true

        val vocali = locale.count { it in "aeiou" }
        val rapporto = vocali.toDouble() / locale.length
        if (rapporto < 0.18) return true

        return false
    }
}
