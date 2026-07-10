package com.example.core.utils

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper

object AppSoundPlayer {
    private var toneGenerator: ToneGenerator? = null
    private val handler = Handler(Looper.getMainLooper())

    init {
        try {
            // STREAM_MUSIC allows reliable playback through the standard media stream
            toneGenerator = ToneGenerator(AudioManager.STREAM_MUSIC, 45) // Perfect subtle volume (45%)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * Soft, elegant capacitive tap feedback (like a premium smartwatch touch)
     */
    fun playTap() {
        try {
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_PIP, 35) // Elegant 35ms micro-beep
        } catch (e: Exception) {
            // Safe fallback
        }
    }

    /**
     * Stunning professional triple-ascent notification chime for success actions
     */
    fun playSuccess() {
        try {
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_PIP, 40)
            handler.postDelayed({
                try {
                    toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 40)
                    handler.postDelayed({
                        try {
                            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_HIGH_L, 60)
                        } catch (e: Exception) {}
                    }, 80)
                } catch (e: Exception) {}
            }, 80)
        } catch (e: Exception) {
            // Safe fallback
        }
    }

    /**
     * Subtle warning or deletion micro-beep
     */
    fun playDelete() {
        try {
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_SOFT_ERROR_LITE, 100)
        } catch (e: Exception) {
            // Safe fallback
        }
    }
}
