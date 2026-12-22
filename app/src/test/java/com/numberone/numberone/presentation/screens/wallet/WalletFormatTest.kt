package com.numberone.numberone.presentation.screens.wallet

import org.junit.Assert.assertEquals
import org.junit.Test

class WalletFormatTest {
    @Test
    fun formatMinDeposit_handlesNumbersStringsAndNull() {
        assertEquals("10.00", formatMinDeposit(10))
        assertEquals("10.50", formatMinDeposit(10.5))
        assertEquals("25.75", formatMinDeposit("25.75"))
        assertEquals("0.00", formatMinDeposit("invalid"))
        assertEquals("0.00", formatMinDeposit(null))
    }
}
