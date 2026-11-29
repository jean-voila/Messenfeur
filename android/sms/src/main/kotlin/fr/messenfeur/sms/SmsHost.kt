package fr.messenfeur.sms

import fr.messenfeur.core.Messenfeur
import fr.messenfeur.core.ffi.ConversationRef

/**
 * What the SMS module needs from the app. The Application implements it, so receivers and
 * services started by Android can reach the shared instances.
 */
interface SmsHost {
    val messenfeur: Messenfeur
    val sms: SmsService

    /** A new incoming SMS or MMS was stored in this conversation. */
    fun onIncomingMessage(reference: ConversationRef)
}
