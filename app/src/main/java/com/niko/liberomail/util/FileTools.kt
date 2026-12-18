package com.niko.liberomail.util

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File

/** Salvataggio, apertura e condivisione dei file allegati. */
object FileTools {

    /** Cartella di lavoro dell'app dove finiscono gli allegati scaricati. */
    fun workDir(context: Context): File =
        File(context.getExternalFilesDir(null), "allegati").apply { mkdirs() }

    /** Nome file senza caratteri che il telefono non accetta. */
    fun safeName(name: String): String {
        val pulito = name.replace(Regex("[^A-Za-z0-9 ._()\\-]"), "_").trim()
        return pulito.ifBlank { "allegato" }
    }

    /** Un file nuovo nella cartella di lavoro, senza sovrascrivere i precedenti. */
    fun freshFile(context: Context, name: String): File {
        val dir = workDir(context)
        val pulito = safeName(name)
        var file = File(dir, pulito)
        if (!file.exists()) return file
        val base = pulito.substringBeforeLast('.', pulito)
        val ext = pulito.substringAfterLast('.', "")
        var n = 2
        while (file.exists() && n < 500) {
            val nuovo = if (ext.isBlank()) "$base ($n)" else "$base ($n).$ext"
            file = File(dir, nuovo)
            n++
        }
        return file
    }

    /** Tipo del file dedotto dall'estensione, quando il messaggio non lo dichiara. */
    fun mimeOf(file: File, declared: String = ""): String {
        if (declared.isNotBlank() && declared != "application/octet-stream") return declared
        val ext = file.extension.lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
    }

    private fun uriOf(context: Context, file: File) =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    /** Apre il file con l'app adatta del telefono. */
    fun open(context: Context, file: File, mime: String = ""): Boolean = try {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uriOf(context, file), mimeOf(file, mime))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    } catch (_: Exception) {
        false
    }

    /** Invia il file ad altre app (WhatsApp, Drive, Telegram…). */
    fun share(context: Context, file: File, mime: String = ""): Boolean = try {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeOf(file, mime)
            putExtra(Intent.EXTRA_STREAM, uriOf(context, file))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Condividi ${file.name}"))
        true
    } catch (_: Exception) {
        false
    }

    /**
     * Copia il file nella cartella Download del telefono, quella che si vede
     * con il gestore file. Restituisce il nome salvato, oppure null.
     */
    fun copyToDownloads(context: Context, file: File, mime: String = ""): String? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, mimeOf(file, mime))
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri == null) null else {
                resolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out, 64 * 1024) }
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                file.name
            }
        } else {
            val dir = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS
            )
            dir.mkdirs()
            var dest = File(dir, file.name)
            var n = 2
            while (dest.exists() && n < 500) {
                val base = file.nameWithoutExtension
                val ext = file.extension
                dest = File(dir, if (ext.isBlank()) "$base ($n)" else "$base ($n).$ext")
                n++
            }
            file.copyTo(dest, overwrite = false)
            dest.name
        }
    } catch (_: Exception) {
        null
    }

    /** Copia un documento scelto dall'utente in un file di lavoro dell'app. */
    fun importFromUri(context: Context, uri: android.net.Uri): File? = try {
        var nome = "documento"
        var dimensione = -1L
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val iName = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                val iSize = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (iName >= 0 && !c.isNull(iName)) nome = c.getString(iName)
                if (iSize >= 0 && !c.isNull(iSize)) dimensione = c.getLong(iSize)
            }
        }
        if (dimensione > MAX_ALLEGATO) {
            null
        } else {
            val dest = freshFile(context, nome)
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            }
            if (dest.length() > 0) dest else null
        }
    } catch (_: Exception) {
        null
    }

    /** Oltre questa dimensione i server di posta rifiutano l'invio. */
    const val MAX_ALLEGATO = 25L * 1024 * 1024

    /** Dimensione leggibile, es. "1,4 MB". */
    fun readable(bytes: Long): String = when {
        bytes <= 0 -> ""
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format("%.0f kB", bytes / 1024.0)
        else -> String.format("%.1f MB", bytes / 1048576.0)
    }
}
