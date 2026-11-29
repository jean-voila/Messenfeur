package fr.messenfeur.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import java.util.concurrent.ConcurrentHashMap

/** Names and photos of phone contacts, when the person allowed access to them. */
internal class ContactNames(private val context: Context) {
    private val cache = ConcurrentHashMap<String, Name>()

    data class Name(val displayName: String?, val photoUri: String?)

    fun lookup(address: String): String? = find(address)?.displayName

    fun photo(address: String): String? = find(address)?.photoUri

    private fun find(address: String): Name? {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return cache.getOrPut(address) { query(address) }
    }

    fun clear() = cache.clear()

    private fun query(address: String): Name {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address))
        val columns = arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI)
        return runCatching {
            context.contentResolver.query(uri, columns, null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) Name(cursor.getString(0), cursor.getString(1)) else null }
        }.getOrNull() ?: Name(null, null)
    }
}
