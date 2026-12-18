package com.niko.liberomail.data

import android.content.Context

/** Mette insieme le regole scritte a mano e le decisioni sulle mailing list. */
object Rules {

    fun effective(context: Context): List<MailRule> {
        val manual = RulesStore(context).getRules()
        val trashed = NewsletterPolicyStore(context).trashedAddresses().map { addr ->
            MailRule(
                id = "policy:$addr",
                sender = addr,
                action = MailRule.Action.TRASH
            )
        }
        val bloccati = BlacklistStore(context).addresses().map { addr ->
            MailRule(
                id = "blacklist:$addr",
                sender = addr,
                action = MailRule.Action.TRASH
            )
        }
        return manual + trashed + bloccati
    }
}
