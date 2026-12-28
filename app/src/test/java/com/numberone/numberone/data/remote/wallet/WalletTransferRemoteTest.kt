package com.numberone.numberone.data.remote.wallet

import org.junit.Assert.assertTrue
import org.junit.Test

class WalletTransferRemoteTest {
    @Test
    fun friendly_mapsArabicServerErrors() {
        assertTrue(WalletTransferRemote.friendly(RuntimeException("الحد الأدنى للتحويل هو 1.00 USDT")).isNotBlank())
        assertTrue(WalletTransferRemote.friendly(RuntimeException("رصيدك غير كافٍ للتحويل")).isNotBlank())
        assertTrue(WalletTransferRemote.friendly(RuntimeException("بيانات المستلم غير صحيحة")).isNotBlank())
        assertTrue(WalletTransferRemote.friendly(RuntimeException("لا يمكنك التحويل لنفسك")).isNotBlank())
        assertTrue(WalletTransferRemote.friendly(RuntimeException("يرجى تأكيد بريدك الإلكتروني")).isNotBlank())
    }
}
