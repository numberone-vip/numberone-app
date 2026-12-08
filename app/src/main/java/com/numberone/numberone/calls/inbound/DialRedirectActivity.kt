package com.numberone.numberone.calls

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.numberone.numberone.MainActivity

/**
 * Receives ACTION_CALL tel: and forwards it to [MainActivity] as ACTION_DIAL.
 * Any app can send this intent, so the user must still press call: calls cost money.
 */
class DialRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val number = intent?.data?.takeIf { it.scheme == "tel" }
        if (number != null) {
            startActivity(
                Intent(Intent.ACTION_DIAL, number, this, MainActivity::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
            )
        }
        finish()
    }
}
