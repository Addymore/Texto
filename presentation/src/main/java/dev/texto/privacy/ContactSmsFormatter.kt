package dev.texto.privacy

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract

/**
 * Extracts a contact's name, phone number(s), and optional email from a ContactsContract URI
 * into clean plain text suitable for sending as a regular SMS instead of an MMS vCard.
 */
object ContactSmsFormatter {

    fun formatAsPlainSms(context: Context, contactUri: Uri): String? {
        val resolver = context.contentResolver
        var contactId: String? = null
        var displayName = ""

        resolver.query(
            contactUri,
            arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { c ->
            if (c.moveToFirst()) {
                contactId = c.getString(0)
                displayName = c.getString(1).orEmpty().trim()
            }
        }
        val id = contactId ?: return null

        val phones = LinkedHashSet<String>()
        resolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
            arrayOf(id),
            null
        )?.use { c ->
            while (c.moveToNext()) {
                val num = c.getString(0).orEmpty().trim()
                if (num.isNotEmpty()) phones.add(num)
            }
        }

        val emails = LinkedHashSet<String>()
        resolver.query(
            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
            "${ContactsContract.CommonDataKinds.Email.CONTACT_ID} = ?",
            arrayOf(id),
            null
        )?.use { c ->
            while (c.moveToNext()) {
                val email = c.getString(0).orEmpty().trim()
                if (email.isNotEmpty()) emails.add(email)
            }
        }

        if (displayName.isEmpty() && phones.isEmpty() && emails.isEmpty()) return null

        return buildString {
            if (displayName.isNotEmpty()) append(displayName)
            if (phones.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append(phones.joinToString("\n"))
            }
            if (emails.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append(emails.first())
            }
        }
    }
}
