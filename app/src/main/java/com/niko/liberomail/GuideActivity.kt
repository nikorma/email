package com.niko.liberomail

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.animation.AnimationUtils
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.niko.liberomail.databinding.ActivityGuideBinding
import com.niko.liberomail.ui.GuideAdapter
import com.niko.liberomail.ui.GuideItem

/** Guida passo passo a tutto quello che l'app sa fare. */
class GuideActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGuideBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGuideBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = "Guida"

        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = GuideAdapter(buildGuide())
        binding.recycler.layoutAnimation =
            AnimationUtils.loadLayoutAnimation(this, R.anim.layout_anim_cascade)

        binding.btnDone.setOnClickListener {
            markSeen(this)
            finish()
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        markSeen(this)
        finish()
        return true
    }

    private fun open(target: Class<*>, extras: (Intent.() -> Unit)? = null) {
        startActivity(Intent(this, target).apply { extras?.invoke(this) })
    }

    private fun buildGuide(): List<GuideItem> {
        var n = 0
        fun step(
            title: String,
            text: String,
            actionLabel: String? = null,
            action: (() -> Unit)? = null
        ) = GuideItem.Step(++n, title, text, actionLabel, action)

        return listOf(
            GuideItem.Section("Per cominciare"),

            step(
                "La schermata iniziale",
                "In alto c'è il saluto con il tuo nome, al centro i riquadri: Posta, Scrivi, " +
                    "Cerca, In attesa, Allegati, Spese, Newsletter, Spazio, Bloccati e Regole. " +
                    "Sul riquadro Posta e sulla campanella compare quante email hai da leggere. " +
                    "In basso la barra porta a Rubrica, Domini, Account e Guida."
            ),
            step(
                "Il tuo nome",
                "Alla prima apertura l'app ti chiede come ti chiami, così il saluto è il tuo. " +
                    "Resta solo sul telefono. Per cambiarlo: menu Account → " +
                    "\"Cambia il nome del saluto\".",
                "Cambia il nome"
            ) { finish() },
            step(
                "La frase del giorno",
                "All'apertura compare una frase diversa ogni giorno. La \"✕\" la nasconde " +
                    "fino a domani, \"Non mostrare più\" la disattiva del tutto. " +
                    "Puoi riattivarla quando vuoi dal menu Account."
            ),
            step(
                "Più caselle insieme",
                "Tocca la barra colorata in alto nella schermata iniziale per aggiungere " +
                    "un altro account (Libero, TIM, Alice, Gmail, Outlook e altri) e per " +
                    "passare dall'uno all'altro. L'app ricorda tutto, non devi rifare l'accesso.\n\n" +
                    "Se l'accesso non riesce, apri \"Parametri server\" e prova la porta 143 " +
                    "per la ricezione e la 587 per l'invio: alcuni gestori accettano solo quelle.\n\n" +
                    "Caselle TIM, Alice e TIN: TIM consente l'accesso dalle app di posta " +
                    "soprattutto quando sei collegato alla rete TIM, fissa o mobile. Da un altro " +
                    "operatore può funzionare solo la webmail, anche con i parametri giusti. " +
                    "Serve la password della casella, non quella di MyTIM."
            ),

            GuideItem.Section("Leggere la posta"),

            step(
                "Cambiare cartella",
                "Dentro Posta, la barra sotto il titolo mostra le cartelle con il numero di " +
                    "messaggi: In arrivo, Inviata, Bozze, Cestino, Spam. \"Altre cartelle\" " +
                    "apre l'elenco completo del server.",
                "Apri la posta"
            ) { open(InboxActivity::class.java) },
            step(
                "Riconoscere i non letti",
                "I messaggi da leggere hanno una barra colorata a sinistra, sfondo bianco e " +
                    "testo in grassetto. Quelli già letti sono su sfondo più chiaro."
            ),
            step(
                "Ordinare e filtrare",
                "L'icona con le righe ordina per data, mittente o \"non lette prima\". " +
                    "Nel menu (tre puntini) trovi \"Solo non lette\" per nascondere le altre, " +
                    "e \"Carica altri messaggi\" per andare oltre i primi 60."
            ),
            step(
                "Selezionare più email",
                "Tieni premuto su un messaggio per entrare in selezione, poi tocca gli altri. " +
                    "Nel menu c'è \"Seleziona tutti\". Il cestino in alto le elimina in blocco."
            ),

            step(
                "Cercare nella casella",
                "L'icona con la lente cerca sul server, quindi trova anche messaggi vecchi " +
                    "mai scaricati sul telefono. Con \"Filtri avanzati\" puoi cercare per " +
                    "mittente, parola nell'oggetto, solo non lette, solo con allegati, " +
                    "più grandi di tot MB o degli ultimi tot giorni.",
                "Apri la ricerca"
            ) { open(SearchActivity::class.java) },

            GuideItem.Section("Il mittente"),

            step(
                "Mittente verificato o sospetto",
                "Aprendo un messaggio, sopra il testo compare una fascia colorata: verde se il " +
                    "dominio del mittente ha superato i controlli di autenticità, rossa se " +
                    "qualcosa non torna, grigia se il server non ha lasciato esiti.\n\n" +
                    "Toccala per sapere il perché. Segnala anche quando il nome mostrato non " +
                    "corrisponde all'indirizzo vero o quando un link porta altrove rispetto a " +
                    "quello che c'è scritto: sono i trucchi più usati nelle truffe."
            ),

            step(
                "Vedere e copiare l'indirizzo",
                "Tocca l'iniziale colorata di un messaggio nella lista: si apre un pannello " +
                    "con l'indirizzo completo e \"Copia indirizzo\". Lo stesso pannello si apre " +
                    "dal messaggio aperto toccando il mittente."
            ),
            step(
                "Decidere al volo",
                "Dallo stesso pannello puoi cestinare quel messaggio, cestinare sempre da quel " +
                    "mittente, tenerlo sempre in arrivo, disiscriverti se è una mailing list, " +
                    "aggiungerlo alla rubrica o scrivergli."
            ),

            GuideItem.Section("Scrivere"),

            step(
                "Nuovo messaggio",
                "Il pulsante Scrivi apre il modulo. I destinatari puoi prenderli dalla Rubrica " +
                    "dell'app o dai contatti del telefono. \"Aggiungi Cc\" mostra il campo copia " +
                    "conoscenza.",
                "Scrivi una email"
            ) { open(ComposeActivity::class.java) },
            step(
                "Rispondere e inoltrare",
                "Apri un messaggio: l'icona a freccia è Rispondi. Nel menu trovi \"Rispondi a " +
                    "tutti\", che mette gli altri destinatari in Cc, e \"Inoltra\". Il testo " +
                    "originale viene citato sotto."
            ),
            step(
                "La rubrica",
                "Salva i contatti che usi spesso, a mano o importandoli dal telefono.",
                "Apri la rubrica"
            ) { open(RubricaActivity::class.java) },

            step(
                "Gli allegati di un messaggio",
                "Nella lista, i messaggi con allegati hanno la graffetta 📎 accanto alla data. " +
                    "Aprendo il messaggio, sotto l'intestazione compaiono le pastiglie con " +
                    "nome e peso di ogni file. Tocca una pastiglia e scegli: \"Apri\" lo " +
                    "mostra con l'app adatta, \"Salva nei Download\" lo mette nella cartella " +
                    "Download del telefono, \"Condividi\" lo manda a un'altra app."
            ),
            step(
                "Allegare documenti a un messaggio",
                "In Scrivi, il pulsante \"Allega un documento\" apre i file del telefono: " +
                    "puoi sceglierne anche più di uno insieme. Le pastiglie sotto mostrano " +
                    "cosa stai per inviare, e toccandone una la togli. " +
                    "Oltre i 25 MB complessivi molti server rifiutano l'invio.",
                "Scrivi una email"
            ) { open(ComposeActivity::class.java) },
            step(
                "Inoltrare con gli allegati",
                "Quando inoltri un messaggio con allegati, l'app chiede se vuoi portarli " +
                    "con te: li scarica e li aggiunge al messaggio nuovo."
            ),

            GuideItem.Section("Fare pulizia"),

            step(
                "Newsletter e disiscrizioni",
                "L'app trova i mittenti che permettono la disiscrizione. Spunta più liste e " +
                    "premi Disiscrivi per farlo in blocco. Toccando una riga scegli se tenerla, " +
                    "cestinarla sempre o disiscriverti.\n\n" +
                    "Attenzione: dallo spam vero conviene non disiscriversi, perché conferma che " +
                    "l'indirizzo è attivo. Per quelli usa \"Cestina sempre\".",
                "Apri Newsletter"
            ) { open(NewslettersActivity::class.java) },
            step(
                "Quando arriva una lista nuova",
                "Se ricevi posta da una mailing list mai vista, arriva una notifica per decidere " +
                    "cosa farne. Il pulsante \"Mostra solo da decidere\" elenca quelle ancora in sospeso."
            ),
            step(
                "Svuotare Cestino e Spam",
                "Nel menu della posta ci sono \"Svuota il Cestino\" e \"Svuota la Posta " +
                    "indesiderata\": cancellano in un colpo solo tutto quello che contengono. " +
                    "Prima di procedere ti viene detto quanti messaggi spariranno.\n\n" +
                    "Attenzione: qui la cancellazione è definitiva, i messaggi non finiscono " +
                    "da nessun'altra parte."
            ),
            step(
                "Riepilogo per dominio",
                "Raggruppa i messaggi per dominio del mittente e ti fa eliminare o spostare in " +
                    "blocco tutto quello che arriva da uno stesso sito.",
                "Apri Domini"
            ) { open(DomainsActivity::class.java) },
            step(
                "Spazio occupato",
                "Mostra quanto è piena la casella e i messaggi più pesanti, con una pastiglia " +
                    "verde, arancione o rossa secondo il peso. \"Analizza tutte le cartelle\" " +
                    "calcola quanto occupa ciascuna.",
                "Apri Spazio"
            ) { open(StorageActivity::class.java) },

            step(
                "Spese ricorrenti",
                "Legge le ricevute arrivate per email e ricostruisce cosa paghi e ogni quanto, " +
                    "con importi e cadenza stimata.\n\n" +
                    "È una stima basata su come i mittenti scrivono l'oggetto: considerala un " +
                    "punto di partenza, non un estratto conto.",
                "Apri Spese"
            ) { open(SubscriptionsActivity::class.java) },
            step(
                "In attesa di risposta",
                "Confronta la posta inviata con le risposte ricevute e ti mostra i messaggi " +
                    "rimasti senza risposta da più di cinque giorni, con un pulsante per " +
                    "sollecitare.",
                "Apri In attesa"
            ) { open(WaitingActivity::class.java) },
            step(
                "Archivio allegati",
                "Tutti gli allegati della cartella, dal più pesante, da salvare sul telefono " +
                    "o aprire. Utile per liberare spazio sapendo cosa stai per perdere.",
                "Apri Allegati"
            ) { open(AttachmentsActivity::class.java) },

            GuideItem.Section("Automatismi"),

            step(
                "Rimanda a dopo",
                "Nel menu di un messaggio ricevuto, \"Rimanda a dopo\" lo toglie dalla posta " +
                    "in arrivo e lo fa tornare, da leggere, al momento che scegli: fra tre ore, " +
                    "stasera, domani mattina, fra tre giorni o la prossima settimana.\n\n" +
                    "Il messaggio viene parcheggiato in una cartella chiamata Rimandati e torna " +
                    "da solo, con una notifica. Il ritorno avviene al controllo successivo, " +
                    "quindi può arrivare con qualche minuto di ritardo."
            ),

            step(
                "Le regole",
                "Una regola si attiva quando arriva un'email che soddisfa le condizioni che " +
                    "scrivi: mittente, oggetto e testo valgono tutte insieme. Per esempio " +
                    "\"da fornitore@x.it\" e \"contiene fattura\".",
                "Apri Regole"
            ) { open(RulesActivity::class.java) },
            step(
                "Cosa può fare una regola",
                "Spostare nel Cestino, segnare come letta, oppure inoltrare a un altro indirizzo. " +
                    "L'inoltro automatico allega il messaggio originale e non viene mai ripetuto " +
                    "due volte sullo stesso messaggio.\n\n" +
                    "Consiglio: prova una regola di inoltro prima su un mittente preciso, per " +
                    "evitare di inoltrare più posta del previsto."
            ),
            step(
                "Notifiche",
                "L'app controlla la posta ogni 15 minuti: è il minimo consentito da Android. " +
                    "Se le notifiche non arrivano, togli l'app dal risparmio energetico nelle " +
                    "impostazioni del telefono."
            ),

            step(
                "La blacklist dei mittenti",
                "Per bloccare chi ti scrive sempre: nella posta tieni premuto sui messaggi " +
                    "da bloccare, poi tocca il divieto in alto. Scegli \"Blocca ed elimina\" " +
                    "per cestinare subito anche quelli già arrivati, oppure \"Solo blocca\". " +
                    "Da lì in avanti la loro posta finisce nel Cestino appena arriva.\n\n" +
                    "Anche toccando il mittente di una email trovi \"Aggiungi alla blacklist\".",
                "Apri i bloccati"
            ) { open(BlacklistActivity::class.java) },
            step(
                "Togliere un mittente dalla blacklist",
                "Il riquadro \"Bloccati\" nella schermata iniziale mostra l'elenco. " +
                    "Tocca un indirizzo e scegli \"Togli dalla blacklist\": torna a consegnare " +
                    "in posta in arrivo. Dal menu puoi anche aggiungere un indirizzo a mano " +
                    "o svuotare tutto l'elenco."
            ),

            step(
                "Gli avvisi delle email nuove",
                "Il riquadro \"Notifiche\" dice riga per riga se gli avvisi possono " +
                    "arrivare: permesso concesso, avvisi attivi nelle impostazioni di " +
                    "Android, risparmio energia, controllo automatico e data dell'ultimo " +
                    "controllo. Le righe con il bollino rosso si sistemano toccandole.\n\n" +
                    "La cosa che conta di più è togliere il risparmio energia all'app: " +
                    "senza, Android blocca i controlli quando il telefono è fermo. " +
                    "Dal menu puoi anche mandarti un avviso di prova.",
                "Apri le notifiche"
            ) { open(NotificationsActivity::class.java) },
            step(
                "Mittenti che cambiano nome ogni volta",
                "Certa posta indesiderata arriva da indirizzi come " +
                    "lidl2026@badgerplanet.com: il dominio resta lo stesso ma la parte " +
                    "prima della chiocciola cambia a ogni invio, così bloccare il " +
                    "singolo indirizzo non serve a niente.\n\n" +
                    "Tocca il mittente e scegli \"Blocca tutto il dominio\", oppure " +
                    "selezionando più messaggi scegli l'opzione sui domini. Nel riquadro " +
                    "Domini trovi gli stessi comandi con il conteggio dei messaggi. " +
                    "Aprendo una email, l'app segnala da sola quando un indirizzo " +
                    "richiama un marchio noto ma scrive da un dominio estraneo.",
                "Apri i bloccati"
            ) { open(BlacklistActivity::class.java) },

            step(
                "Quando il dominio è outlook.com o gmail.com",
                "Da questi domini scrivono anche persone vere, quindi bloccarli " +
                    "tutti ti farebbe perdere posta buona: l'app te lo dice e ti " +
                    "propone il filtro dei mittenti sospetti, che guarda com'è fatto " +
                    "l'indirizzo invece del dominio.\n\n" +
                    "Nel filtro ci sono due interruttori, spenti all'inizio: cestina " +
                    "chi imita un marchio noto, e cestina gli indirizzi generati a " +
                    "macchina come LinhQuinalty292. I contatti della rubrica non " +
                    "vengono mai toccati, e ogni mittente intercettato resta " +
                    "nell'elenco: se era buono lo segni come fidato e lo ritrovi nel " +
                    "Cestino. Dal menu puoi provare un indirizzo prima di accendere " +
                    "qualcosa.",
                "Apri il filtro"
            ) { open(SuspectsActivity::class.java) },

            GuideItem.Section("Se qualcosa non torna"),

            step(
                "Diagnostica cartelle",
                "Nel menu della posta mostra i nomi tecnici delle cartelle sul server e quanti " +
                    "messaggi contengono. Serve quando una cartella sembra vuota: capita che il " +
                    "gestore ne tenga due con lo stesso nome."
            ),
            step(
                "Allegati che non si vedono",
                "Aprendo una email con allegati compare la fascia con le pastiglie " +
                    "sotto l'intestazione. Se sai che il messaggio ha un allegato e la " +
                    "fascia non c'è, apri il menu in alto a destra e scegli " +
                    "\"Allegati: struttura del messaggio\": mostra com'è fatta la email " +
                    "parte per parte e quanti allegati l'app ha riconosciuto. " +
                    "Il pulsante Copia mette tutto negli appunti, così lo puoi " +
                    "mandare a chi segue l'app."
            ),

            GuideItem.Section("Questa app"),
            step(
                "Versione installata",
                "Stai usando la versione ${BuildConfig.VERSION_NAME} " +
                    "(build ${BuildConfig.VERSION_CODE}). Quando scarichi un " +
                    "aggiornamento, controlla qui che il numero sia cambiato: " +
                    "se è rimasto lo stesso, l'installazione non è andata a buon fine."
            )
        )
    }

    companion object {
        private const val PREFS = "guide_prefs"
        private const val KEY_SEEN = "guide_seen"

        fun wasSeen(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_SEEN, false)

        fun markSeen(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_SEEN, true).apply()
        }
    }
}
