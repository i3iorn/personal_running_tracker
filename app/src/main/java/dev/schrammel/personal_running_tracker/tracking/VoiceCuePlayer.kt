package dev.schrammel.personal_running_tracker.tracking

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Local-only spoken cues and beeps for active runs. Uses the device's TTS
 * engine (no network permission is required; an offline voice can be chosen
 * in the system TTS settings) and a short ToneGenerator beep for lap markers.
 */
class VoiceCuePlayer(context: Context) {

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingText: String? = null
    private var tone: ToneGenerator? = null
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var focusRequest: AudioFocusRequest? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.US
                ttsReady = true
                pendingText?.let { speakNow(it) }
                pendingText = null
            }
        }
    }

    fun speak(text: String) {
        if (tts == null) return
        if (!ttsReady) {
            pendingText = text
            return
        }
        speakNow(text)
    }

    private fun speakNow(text: String) {
        requestAudioFocus()
        runCatching {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "prt-cue-${System.currentTimeMillis()}")
        }
    }

    fun beep() {
        runCatching {
            if (tone == null) tone = ToneGenerator(AudioManager.STREAM_MUSIC, 70)
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 180)
        }
    }

    fun shutdown() {
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ttsReady = false
        pendingText = null
        runCatching { tone?.release() }
        tone = null
        runCatching {
            focusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        }
        focusRequest = null
    }

    private fun requestAudioFocus() {
        val manager = audioManager ?: return
        if (focusRequest == null) {
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener { }
                .build()
        }
        runCatching { manager.requestAudioFocus(focusRequest!!) }
    }
}
