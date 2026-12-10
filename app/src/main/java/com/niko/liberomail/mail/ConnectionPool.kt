package com.niko.liberomail.mail

import javax.mail.Session
import javax.mail.Store

/**
 * Mantiene aperta una sola connessione IMAP e la riutilizza per tutte le operazioni.
 *
 * Serve perché i server (Libero compreso) limitano il numero di accessi ravvicinati:
 * aprire una connessione nuova per ogni operazione porta a errori di timeout.
 * Gli accessi sono serializzati con @Synchronized, quindi una operazione alla volta.
 */
object ConnectionPool {

    private var store: Store? = null
    private var key: String? = null

    /**
     * Esegue [block] su una connessione valida. Se la connessione cade,
     * la riapre e riprova una volta sola.
     */
    @Synchronized
    fun <T> use(
        host: String,
        port: Int,
        user: String,
        password: String,
        session: Session,
        protocol: String = "imaps",
        block: (Store) -> T
    ): T {
        val newKey = "$user@$host:$port/$protocol"

        // Cambio account: chiudi la connessione precedente
        if (key != null && key != newKey) {
            closeQuietly()
        }
        key = newKey

        val current = store
        if (current != null && current.isConnected) {
            try {
                return block(current)
            } catch (e: Exception) {
                // connessione probabilmente caduta: la chiudiamo e riproviamo sotto
                closeQuietly()
            }
        }

        val fresh = session.getStore(protocol)
        fresh.connect(host, port, user, password)
        store = fresh
        return block(fresh)
    }

    @Synchronized
    fun closeQuietly() {
        try { store?.close() } catch (_: Exception) { }
        store = null
    }

    @Synchronized
    fun reset() {
        closeQuietly()
        key = null
    }
}
