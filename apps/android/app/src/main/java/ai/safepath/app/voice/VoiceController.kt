package ai.safepath.app.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/**
 * Hands-free voice for the driver: **speak** risk warnings (Android [TextToSpeech]) and
 * **listen** for free-form "Ask AI" questions (Android [SpeechRecognizer]).
 *
 * Voice-first is a driver-safety rule: warnings are spoken so the driver never has to look
 * at (or touch) the phone. This class only does I/O — the caller pipes recognised speech to
 * [ai.safepath.app.ai.GemmaExplainer] and speaks Gemma's answer back with [speak].
 *
 * ## Lifecycle & threading
 * Construct on the main thread (TTS/SpeechRecognizer need a main-thread Looper). TTS init is
 * async — [speak] before init completes is queued and flushed on ready. Call [shutdown] from
 * the owner's `onDestroy` to release both engines.
 *
 * ## Permissions
 * [startListening] requires `RECORD_AUDIO` at runtime. The caller must have the permission
 * granted before calling; otherwise recognition fails with an error surfaced via [onError].
 */
class VoiceController(
    private val appContext: Context,
) {

    // --- Text-to-Speech ------------------------------------------------------

    private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    // Buffer text requested before TTS finished initialising; flush on ready.
    private val pendingUtterances = ArrayDeque<String>()

    init {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts
                val langResult = engine?.setLanguage(Locale.getDefault())
                if (langResult == TextToSpeech.LANG_MISSING_DATA ||
                    langResult == TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    // Fall back to US English if the device locale isn't a TTS language.
                    engine?.setLanguage(Locale.US)
                }
                ttsReady = true
                Log.i(TAG, "TextToSpeech ready")
                // Flush anything requested before init completed.
                while (pendingUtterances.isNotEmpty()) {
                    speakInternal(pendingUtterances.removeFirst(), flush = false)
                }
            } else {
                Log.e(TAG, "TextToSpeech init failed (status=$status)")
            }
        }
    }

    /**
     * Speak [text] aloud. If TTS isn't ready yet the text is queued and spoken on init.
     *
     * @param flush when true (default for a fresh warning) interrupts any current speech;
     *   pass false to queue after the current utterance.
     */
    fun speak(text: String, flush: Boolean = true) {
        if (text.isBlank()) return
        if (!ttsReady) {
            pendingUtterances.addLast(text)
            return
        }
        speakInternal(text, flush)
    }

    private fun speakInternal(text: String, flush: Boolean) {
        val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        tts?.speak(text, mode, null, "safepath-utterance-${text.hashCode()}")
    }

    /** Stop any in-progress speech immediately (e.g. when the user starts a new action). */
    fun stopSpeaking() {
        runCatching { tts?.stop() }
    }

    /** Optional: observe when spoken warnings start/finish (for UI state). */
    fun setSpeechListener(onDone: () -> Unit) {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = onDone()
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = onDone()
        })
    }

    // --- Speech-to-Text ("Ask AI") -------------------------------------------

    private var recognizer: SpeechRecognizer? = null
    @Volatile private var isListening = false

    /** Whether on-device/system speech recognition is available on this device. */
    fun isRecognitionAvailable(): Boolean =
        SpeechRecognizer.isRecognitionAvailable(appContext)

    /**
     * Start listening for one utterance. On a final result [onResult] is called with the
     * best transcript; on any failure [onError] is called with a readable message. Requires
     * `RECORD_AUDIO` to be granted. Safe to call repeatedly — a prior session is cancelled.
     *
     * Must be called on the main thread ([SpeechRecognizer] requirement).
     */
    fun startListening(
        onResult: (String) -> Unit,
        onError: (String) -> Unit,
        onReadyForSpeech: () -> Unit = {},
    ) {
        if (!isRecognitionAvailable()) {
            onError("Speech recognition isn't available on this device.")
            return
        }
        // Recreate per session — SpeechRecognizer is single-shot and holds a live callback.
        cancelListening()
        val sr = SpeechRecognizer.createSpeechRecognizer(appContext)
        recognizer = sr

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
                onReadyForSpeech()
            }

            override fun onResults(results: Bundle?) {
                isListening = false
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                if (!text.isNullOrEmpty()) onResult(text)
                else onError("I didn't catch that. Please try again.")
            }

            override fun onError(error: Int) {
                isListening = false
                onError(errorMessage(error))
            }

            override fun onEndOfSpeech() { isListening = false }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            // Prefer on-device recognition when the platform supports it (offline-first).
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        runCatching { sr.startListening(intent) }
            .onFailure {
                isListening = false
                Log.e(TAG, "startListening failed", it)
                onError("Couldn't start listening. Please try again.")
            }
    }

    /** Cancel an in-progress listening session and release its recognizer. */
    fun cancelListening() {
        recognizer?.let { r ->
            runCatching { r.cancel() }
            runCatching { r.destroy() }
        }
        recognizer = null
        isListening = false
    }

    // --- Teardown ------------------------------------------------------------

    /** Release TTS + recognizer. Call from the owner's onDestroy. */
    fun shutdown() {
        cancelListening()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ttsReady = false
        pendingUtterances.clear()
    }

    private fun errorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
        SpeechRecognizer.ERROR_CLIENT -> "Recognition client error."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            "Microphone permission is required for Ask AI."
        SpeechRecognizer.ERROR_NETWORK -> "Network error during recognition."
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Recognition timed out."
        SpeechRecognizer.ERROR_NO_MATCH -> "I didn't catch that. Please try again."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer is busy. Please retry."
        SpeechRecognizer.ERROR_SERVER -> "Recognition server error."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected. Please try again."
        else -> "Speech recognition error ($error)."
    }

    companion object {
        private const val TAG = "VoiceController"
    }
}
