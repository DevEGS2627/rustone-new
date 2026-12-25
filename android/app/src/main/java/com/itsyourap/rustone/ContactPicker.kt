package com.itsyourap.rustone

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract

/** Reads the phone number from the system Contacts picker result (including Samsung Contacts). */
fun readPickedPhoneNumber(context: Context, uri: Uri): String? {
    return context.contentResolver.query(
        uri,
        arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
        null,
        null,
        null
    )?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
}
