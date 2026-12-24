package com.geminiscreentranslator.instant

/** Voci tipiche dei pulsanti: senza una frase attorno il traduttore sceglie spesso il senso sbagliato. */
object InterfaceGlossary {
    private val entries = """
        share=Condividi|reply=Rispondi|replies=Risposte|like=Mi piace|likes=Mi piace|dislike=Non mi piace
        post=Pubblica|posts=Post|comment=Commenta|comments=Commenti|add a comment=Aggiungi un commento
        add a comment...=Aggiungi un commento...|follow=Segui|following=Seguiti|followers=Follower|unfollow=Non seguire più
        subscribe=Iscriviti|subscribed=Iscritto|subscriptions=Iscrizioni|join=Unisciti|joined=Iscritto|leave=Esci
        save=Salva|saved=Salvati|report=Segnala|block=Blocca|mute=Silenzia|unmute=Riattiva audio|hide=Nascondi
        award=Premia|upvote=Voto positivo|downvote=Voto negativo|home=Home|inbox=Posta in arrivo|chat=Chat
        create=Crea|popular=Popolari|trending=Di tendenza|explore=Esplora|search=Cerca|settings=Impostazioni
        edit=Modifica|delete=Elimina|copy=Copia|copy link=Copia link|paste=Incolla|cancel=Annulla|close=Chiudi
        done=Fatto|next=Avanti|back=Indietro|skip=Salta|continue=Continua|submit=Invia|send=Invia|open=Apri
        log in=Accedi|login=Accedi|sign in=Accedi|log out=Esci|logout=Esci|sign out=Esci|sign up=Registrati
        show more=Mostra altro|read more=Leggi altro|see more=Mostra altro|...more=...altro|more=Altro|see all=Mostra tutto
        view all=Mostra tutto|show less=Mostra meno|load more=Carica altro|view replies=Mostra risposte
        sort by=Ordina per|best=Migliori|top=Top|new=Nuovi|hot=In evidenza|controversial=Controversi|old=Meno recenti
        views=Visualizzazioni|watch=Guarda|watch later=Guarda più tardi|download=Scarica|downloads=Download
        library=Raccolta|history=Cronologia|notifications=Notifiche|messages=Messaggi|friends=Amici|online=Online
        offline=Offline|members=Membri|channels=Canali|threads=Thread|pinned=Fissati|about=Informazioni|help=Aiuto
        privacy=Privacy|terms=Termini|accept=Accetta|accept all=Accetta tutto|decline=Rifiuta|reject all=Rifiuta tutto
        allow=Consenti|deny=Nega|turn on=Attiva|turn off=Disattiva|on=Attivo|off=Disattivato|update=Aggiorna|install=Installa
        play=Riproduci|pause=Pausa|live=In diretta|sponsored=Sponsorizzato|promoted=Sponsorizzato|today=Oggi|yesterday=Ieri
    """.trim().split('|', '\n').associate { entry ->
        val (english, italian) = entry.trim().split('=')
        english to italian
    }

    fun find(text: String): String? {
        val key = text.trim().lowercase().replace("…", "...")
        val found = entries[key] ?: return null
        val isShouted = text.length > 2 && text.any { it.isLetter() } && text == text.uppercase()
        return if (isShouted) found.uppercase() else found
    }
}
