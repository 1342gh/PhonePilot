package com.phonepilot.android.input

import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * A keyboard-less InputMethodService used only by the ADB/Root UI fallback for Unicode text.
 * The fallback switches the current input method to this service, commits the text through the
 * real InputConnection, then restores the previous input method. Normal use never selects it.
 */
class PhonePilotImeService : InputMethodService() {

    companion object {
        @Volatile
        private var instance: PhonePilotImeService? = null

        /** Waits for an InputConnection and commits [text]. Surrounding-selection handling is done
         *  by the caller (tap field + clear existing text) before calling this. */
        suspend fun commitText(text: String, timeoutMs: Long = 3000): Boolean {
            val deadline = SystemClock.uptimeMillis() + timeoutMs
            while (SystemClock.uptimeMillis() < deadline) {
                val service = instance
                if (service != null) {
                    val ok = withContext(Dispatchers.Main.immediate) {
                        val connection = service.currentInputConnection ?: return@withContext false
                        connection.beginBatchEdit()
                        // Select-all first so a missed key-event clear cannot make the new text
                        // append to old content. Most editors honour this editor action.
                        connection.performContextMenuAction(android.R.id.selectAll)
                        connection.commitText(text, 1)
                        connection.endBatchEdit()
                        true
                    }
                    if (ok) return true
                }
                delay(100)
            }
            return false
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        // A one-pixel transparent view: we never want to cover the screen with a keyboard.
        return View(this).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
        }
    }
}
