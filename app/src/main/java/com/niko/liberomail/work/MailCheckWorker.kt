package com.niko.liberomail.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.niko.liberomail.data.CheckLog
import com.niko.liberomail.data.CredentialStore
import com.niko.liberomail.data.ForwardLog
import com.niko.liberomail.data.NewsletterPolicyStore
import com.niko.liberomail.data.Rules
import com.niko.liberomail.data.SnoozeStore
import com.niko.liberomail.mail.MailClient
import com.niko.liberomail.util.NotificationHelper
import java.util.concurrent.TimeUnit

/**
 * Controlla periodicamente la posta: applica le regole (cestino, inoltro),
 * notifica i nuovi messaggi e segnala le mailing list mai viste prima.
 */
class MailCheckWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val store = CredentialStore(applicationContext)
        if (!store.isLoggedIn) {
            CheckLog.record(applicationContext, "nessun account collegato", 0, 0)
            return Result.success()
        }

        // I canali vanno creati anche quando l'app non è mai stata aperta
        NotificationHelper.ensureChannel(applicationContext)

        return try {
            val client = MailClient(
                host = store.imapHost,
                port = store.imapPort,
                user = store.email,
                password = store.password,
                smtpHost = store.smtpHost,
                smtpPort = store.smtpPort
            )

            val log = ForwardLog(applicationContext)
            val account = store.email
            client.alreadyForwarded = { uid -> log.wasForwarded(account, uid) }
            client.onForwarded = { uid -> log.markForwarded(account, uid) }

            val filtro = com.niko.liberomail.data.SuspectFilter(applicationContext)
            if (filtro.anyEnabled) {
                client.suspectCheck = { display, address ->
                    filtro.shouldTrash(display, address)
                }
            }

            val lastUid = store.lastNotifiedUid
            val rules = Rules.effective(applicationContext)
            val newer = client.fetchNewerThan(lastUid, limit = 30, rules = rules)

            var notificati = 0
            if (newer.isNotEmpty()) {
                // Alla prima esecuzione impostiamo solo il riferimento, senza
                // notificare la posta già presente.
                if (lastUid != 0L) {
                    newer.filter { !it.seen }.forEach { msg ->
                        NotificationHelper.notifyNewEmail(applicationContext, msg)
                        notificati++
                    }
                }
                store.lastNotifiedUid = newer.maxOf { it.uid }
            }

            CheckLog.record(
                applicationContext,
                outcome = when {
                    lastUid == 0L -> "primo controllo: presa nota della posta già presente"
                    notificati > 0 -> "trovati messaggi nuovi, avvisi inviati"
                    else -> "nessun messaggio nuovo"
                },
                nuovi = newer.size,
                notificati = notificati
            )

            notifyNewMailingLists(client)
            wakeSnoozed(client)

            Result.success()
        } catch (e: Exception) {
            CheckLog.record(
                applicationContext,
                outcome = "controllo non riuscito",
                nuovi = 0,
                notificati = 0,
                error = e.message ?: e.javaClass.simpleName
            )
            Result.retry()
        }
    }

    /** Avvisa quando arriva posta da una mailing list su cui non hai ancora deciso. */
    private fun notifyNewMailingLists(client: MailClient) {
        try {
            val policies = NewsletterPolicyStore(applicationContext)
            val found = client.scanNewsletters("INBOX", limit = 40)
            for (n in found) {
                if (policies.isDecided(n.address)) continue
                if (policies.isAnnounced(n.address)) continue
                NotificationHelper.notifyNewMailingList(
                    applicationContext, n.displayName, n.address
                )
                policies.markAnnounced(n.address)
            }
        } catch (_: Exception) {
            // la segnalazione è un extra: un errore qui non deve far fallire il controllo
        }
    }

    /** Riporta in arrivo i messaggi rimandati che sono scaduti. */
    private fun wakeSnoozed(client: MailClient) {
        try {
            val snoozeStore = SnoozeStore(applicationContext)
            val scaduti = snoozeStore.due()
            if (scaduti.isEmpty()) return

            for (m in scaduti) {
                val tornato = try {
                    client.moveByMessageId(SnoozeStore.FOLDER, "INBOX", m.messageId)
                } catch (_: Exception) {
                    false
                }
                if (tornato) {
                    try { client.restoreAsUnread("INBOX", m.messageId) } catch (_: Exception) {}
                    NotificationHelper.notifySnoozedBack(
                        applicationContext, m.contact, m.subject
                    )
                    snoozeStore.remove(m.messageId)
                }
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val WORK_NAME = "controllo_email_periodico"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<MailCheckWorker>(
                15, TimeUnit.MINUTES
            ).setConstraints(constraints).build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        /** Nome del controllo periodico, per leggerne lo stato. */
        const val UNIQUE_NAME = WORK_NAME

        /** Controllo immediato, lanciato dalla schermata delle notifiche. */
        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<MailCheckWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                "controllo_email_adesso",
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
