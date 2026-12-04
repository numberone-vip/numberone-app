package com.numberone.numberone.core.contacts

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat

/**
 * Looks up the saved contact name for a phone number on this device.
 * Runs only when the user has granted READ_CONTACTS. Names never leave the device.
 */
object ContactNameResolver {

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Returns the saved name, or null when there is no permission, no match, or a lookup error. */
    fun lookup(context: Context, phoneNumber: String): String? {
        if (!hasPermission(context)) return null
        val digits = phoneNumber.filter { it.isDigit() || it == '+' }
        if (digits.isBlank()) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(digits))
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null, null, null
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null }
        } catch (e: SecurityException) {
            null
        }
    }
}
