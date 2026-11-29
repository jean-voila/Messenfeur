package fr.messenfeur.sms

import android.telephony.PhoneNumberUtils

/**
 * One form per phone number, so that "06 12 34 56 78", "+33612345678" and "0033612345678"
 * name the same participant. Short codes and alphanumeric senders ("BANK") stay as written.
 */
object PhoneNumbers {
    fun normalize(address: String, countryIso: String): String {
        val trimmed = address.trim()
        if (trimmed.any(Char::isLetter) || trimmed.contains('@')) return trimmed
        val digits = trimmed.filter { it.isDigit() || it == '+' }
        if (digits.length < 7) return digits.ifEmpty { trimmed }
        return PhoneNumberUtils.formatNumberToE164(digits, countryIso.uppercase()) ?: digits
    }

    /** Readable form for the interface, in the phone's country format. */
    fun display(address: String, countryIso: String): String =
        PhoneNumberUtils.formatNumber(address, countryIso.uppercase()) ?: address
}
