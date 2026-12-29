package com.niko.liberomail.data

import java.io.Serializable

/**
 * Un allegato trovato dentro a un messaggio.
 *
 * [partPath] è la posizione della parte MIME dentro al messaggio, per
 * esempio "2" o "1.3": serve a ritrovarla al momento del salvataggio,
 * anche quando due allegati hanno lo stesso nome.
 */
data class AttachmentRef(
    val partPath: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Int,
    /** true per le immagini incorporate nel testo (firme, loghi, foto nel corpo). */
    val inlineImage: Boolean = false
) : Serializable {

    /** Dimensione leggibile, es. "1,2 MB". */
    val readableSize: String
        get() = when {
            sizeBytes <= 0 -> ""
            sizeBytes < 1024 -> "$sizeBytes B"
            sizeBytes < 1024 * 1024 -> String.format("%.0f kB", sizeBytes / 1024.0)
            else -> String.format("%.1f MB", sizeBytes / 1048576.0)
        }

    /** Estensione in maiuscolo per la pastiglia, es. "PDF". */
    val kind: String
        get() {
            val ext = fileName.substringAfterLast('.', "").uppercase()
            return if (ext.isNotBlank() && ext.length <= 5) ext
            else mimeType.substringAfter('/', "file").uppercase().take(5)
        }
}
