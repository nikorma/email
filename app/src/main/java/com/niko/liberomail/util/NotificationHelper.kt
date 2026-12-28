package com.niko.liberomail.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.niko.liberomail.InboxActivity
import com.niko.liberomail.R
import com.niko.liberomail.data.EmailMessage

object NotificationHelper {

    /**
     * Canali nuovi: Android non cambia l'importanza di un canale già creato,
     * quindi per far comparire gli avvisi in primo piano serve un ID diverso
     * da quello usato nelle versioni precedenti.
     */
    const val CHANNEL_EMAIL = "nuove_email_avviso"
    const val CHANNEL_INFO = "avvisi_posta_info"

    private const val GROUP_EMAIL = "gruppo_nuove_email"
    private const val ID_SUMMARY = 10_001

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return

        val email = NotificationChannel(
            CHANNEL_EMAIL,
            "Nuove email",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Avvisa appena arriva un messaggio nuovo"
            enableVibration(true)
            enableLights(true)
            setShowBadge(true)
        }
        nm.createNotificationChannel(email)

        val info = NotificationChannel(
            CHANNEL_INFO,
            "Mailing list e promemoria",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Nuove mailing list e messaggi rimandati che tornano"
            setShowBadge(true)
        }
        nm.createNotificationChannel(info)

        // Toglie il canale vecchio, che era a importanza normale
        try { nm.deleteNotificationChannel("nuove_email") } catch (_: Exception) {}
    }

    /** Vero se il telefono lascia passare gli avvisi dell'app. */
    fun notificationsAllowed(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Vero se il canale delle email è attivo e non silenziato. */
    fun emailChannelOn(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        val ch = nm.getNotificationChannel(CHANNEL_EMAIL) ?: return false
        return ch.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun notifyNewEmail(context: Context, message: EmailMessage) {
        ensureChannel(context)

        val intent = Intent(context, InboxActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pending = PendingIntent.getActivity(
            context,
            message.uid.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_EMAIL)
            .setSmallIcon(R.drawable.ic_mail)
            .setContentTitle(message.contact)
            .setContentText(message.subject)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.subject))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EMAIL)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setGroup(GROUP_EMAIL)
            .setContentIntent(pending)
            .build()

        try {
            val nm = NotificationManagerCompat.from(context)
            nm.notify(message.uid.toInt(), notification)

            // Riepilogo del gruppo, richiesto da Android quando le notifiche
            // dello stesso tipo sono più di una
            val summary = NotificationCompat.Builder(context, CHANNEL_EMAIL)
                .setSmallIcon(R.drawable.ic_mail)
                .setContentTitle("Nuova posta")
                .setGroup(GROUP_EMAIL)
                .setGroupSummary(true)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build()
            nm.notify(ID_SUMMARY, summary)
        } catch (_: SecurityException) {
            // permesso notifiche non concesso: ignora silenziosamente
        }
    }

    /** Avviso di prova, per controllare che gli avvisi arrivino davvero. */
    fun notifyTest(context: Context): Boolean {
        ensureChannel(context)
        val intent = Intent(context, InboxActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pending = PendingIntent.getActivity(
            context, 999, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, CHANNEL_EMAIL)
            .setSmallIcon(R.drawable.ic_mail)
            .setContentTitle("Avviso di prova")
            .setContentText("Se vedi questo, le notifiche funzionano.")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Se vedi questo messaggio, il telefono lascia passare gli avvisi " +
                        "dell'app. Se le email nuove non ti avvisano lo stesso, il " +
                        "problema è il risparmio energia."
                )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(998, n)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    /** Avvisa che un messaggio rimandato e' tornato in posta in arrivo. */
    fun notifySnoozedBack(context: Context, contact: String, subject: String) {
        ensureChannel(context)

        val intent = Intent(context, InboxActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pending = PendingIntent.getActivity(
            context, subject.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_INFO)
            .setSmallIcon(R.drawable.ic_mail)
            .setContentTitle("Tornato come da te richiesto")
            .setContentText(subject)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$contact\n$subject"))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pending)
            .build()

        try {
            NotificationManagerCompat.from(context)
                .notify("snooze".hashCode() + subject.hashCode(), notification)
        } catch (_: SecurityException) {
        }
    }

    /** Avvisa che e' arrivata posta da una mailing list su cui non hai ancora deciso. */
    fun notifyNewMailingList(context: Context, name: String, address: String) {
        ensureChannel(context)

        val intent = Intent(context, com.niko.liberomail.NewslettersActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra(com.niko.liberomail.NewslettersActivity.EXTRA_ONLY_UNDECIDED, true)
        }
        val pending = PendingIntent.getActivity(
            context,
            address.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_INFO)
            .setSmallIcon(R.drawable.ic_mail)
            .setContentTitle("Nuova mailing list: $name")
            .setContentText("Tocca per decidere cosa farne")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    address + "\nPuoi tenerla, cestinarla sempre o disiscriverti."
                )
            )
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pending)
            .build()

        try {
            NotificationManagerCompat.from(context)
                .notify("mailinglist".hashCode() + address.hashCode(), notification)
        } catch (_: SecurityException) {
        }
    }
}
