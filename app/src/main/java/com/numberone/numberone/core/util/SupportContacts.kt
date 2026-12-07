package com.numberone.numberone.core.util

import android.net.Uri

object SupportContacts {
    const val TELEGRAM_USERNAME: String = "NumbersStore_Sy"

    fun telegramUri(): Uri? = Uri.parse("https://t.me/$TELEGRAM_USERNAME")
}
