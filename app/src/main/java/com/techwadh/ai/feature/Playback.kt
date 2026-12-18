package com.techwadh.ai

import android.content.Context
import android.media.*
import android.os.*
import android.speech.tts.*
import java.util.UUID

class Playback(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var engine: TextToSpeech? = null
    private var last = ""
    private val main = Handler(Looper.getMainLooper())
    private val attributes =
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    private val focus =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener({ change -> if (change < 0) stop() }, main)
            .build()

    fun stop() {
        last = ""
        engine?.stop()
        engine = null
        audio.abandonAudioFocusRequest(focus)
    }

    fun read(tts: TextToSpeech, text: String) {
        stop()
        if (
            text.isBlank() ||
                audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        )
            return
        engine = tts
        tts.setAudioAttributes(attributes)
        val parts = text.chunked(3000)
        val id = UUID.randomUUID().toString()
        last = id + parts.lastIndex
        tts.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String) {}

                override fun onDone(utteranceId: String) {
                    main.post { if (utteranceId == last) stop() }
                }

                override fun onError(utteranceId: String) {
                    main.post { if (last.startsWith(id)) stop() }
                }
            }
        )
        for ((index, part) in parts.withIndex()) {
            if (
                tts.speak(
                    part,
                    if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
                    null,
                    id + index,
                ) == TextToSpeech.ERROR
            ) {
                stop()
                break
            }
        }
    }
}
