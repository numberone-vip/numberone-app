package com.numberone.numberone.core.system

import android.content.Context

/**
 * Remembers that the user pressed "لاحقاً" on the setup prompt. Stored on disk, so it survives
 * restarts. Settings still offers every permission explicitly.
 */
object SetupPromptStore {
    private const val PREFS = "setup_prompt"
    private const val KEY_LATER = "later_pressed_v1"

    fun laterPressed(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LATER, false)

    fun markLater(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_LATER, true)
            .apply()
    }
}
