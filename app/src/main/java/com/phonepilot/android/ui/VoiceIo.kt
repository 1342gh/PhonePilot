package com.phonepilot.android.ui

import android.content.Context
import android.speech.tts.TextToSpeech
import android.widget.Toast
import java.util.Locale

/** Small TextToSpeech facade for message "朗读" actions. */
object TtsManager {
    @Volatile private var engine: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile private var pending: String? = null
    @Volatile private var failed = false

    fun speak(context: Context, text: String) {
        val clean = text.trim().take(6000)
        if (clean.isEmpty()) return
        val app = context.applicationContext
        val current = engine
        if (current != null && ready) {
            current.stop()
            current.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "phonepilot-read")
            return
        }
        pending = clean
        if (current == null) {
            failed = false
            val created = TextToSpeech(app) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ready = true
                    engine?.language = Locale.getDefault()
                    pending?.let { t ->
                        pending = null
                        engine?.stop()
                        engine?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "phonepilot-read")
                    }
                } else {
                    ready = false
                    failed = true
                    pending = null
                    engine = null
                    Toast.makeText(app, "朗读不可用：没有可用的 TTS 引擎", Toast.LENGTH_SHORT).show()
                }
            }
            engine = created
        } else if (failed) {
            Toast.makeText(app, "朗读不可用", Toast.LENGTH_SHORT).show()
        }
    }

    fun stop() {
        engine?.stop()
        pending = null
    }
}
