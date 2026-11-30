package com.example.audio

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.model.SupportedLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

private const val TAG = "SpeechEngine"

class SpeechEngine(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var initRequested = false
    private var isShutDown = false
    private var isReady = false
    private var pendingText: String? = null
    private var pendingLanguage: SupportedLanguage = SupportedLanguage.KANNADA
    private var pendingSlow: Boolean = false

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val deferredInitRunnable = Runnable {
        ensureTtsInitialized()
    }

    init {
        // Defer TTS Binder service connection until after initial frames render to avoid stalling SurfaceSyncGroup.
        mainHandler.postDelayed(deferredInitRunnable, 250L)
    }

    private fun ensureTtsInitialized() {
        if (isShutDown || initRequested) return
        initRequested = true
        try {
            tts = TextToSpeech(appContext) { status ->
                if (isShutDown) {
                    tts?.shutdown()
                    tts = null
                    return@TextToSpeech
                }
                if (status == TextToSpeech.SUCCESS) {
                    isReady = true
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            _isSpeaking.value = true
                        }

                        override fun onDone(utteranceId: String?) {
                            _isSpeaking.value = false
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            _isSpeaking.value = false
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            _isSpeaking.value = false
                        }
                    })
                    pendingText?.let { text ->
                        pendingText = null
                        speak(text, pendingLanguage, pendingSlow)
                    }
                } else {
                    Log.w(TAG, "TextToSpeech initialization failed with status=$status")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to bind TextToSpeech engine", e)
        }
    }

    fun speak(
        text: String,
        language: SupportedLanguage,
        slowSpeech: Boolean = false
    ) {
        if (text.isBlank() || isShutDown) return
        if (!initRequested) {
            mainHandler.removeCallbacks(deferredInitRunnable)
            ensureTtsInitialized()
        }
        if (!isReady) {
            pendingText = text
            pendingLanguage = language
            pendingSlow = slowSpeech
            return
        }
        val engine = tts ?: return
        val localeResult = engine.setLanguage(language.locale)
        if (localeResult == TextToSpeech.LANG_MISSING_DATA || localeResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.w(TAG, "Locale ${language.locale} missing/unsupported on device, falling back to default")
            engine.language = Locale.forLanguageTag("en-IN")
        }
        engine.setSpeechRate(if (slowSpeech) 0.72f else 0.96f)
        val utteranceId = UUID.randomUUID().toString()
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
    }

    fun stop() {
        tts?.stop()
        _isSpeaking.value = false
    }

    fun shutdown() {
        isShutDown = true
        mainHandler.removeCallbacks(deferredInitRunnable)
        tts?.stop()
        tts?.shutdown()
        tts = null
        isReady = false
        _isSpeaking.value = false
    }
}
