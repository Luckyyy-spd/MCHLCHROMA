package com.photobooth.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer

/** Capture countdown length and tick sound (shared by photo and receipt booth). */
object CountdownSettings {
    const val SOUND_BEEP = "beep"
    const val SOUND_TICK = "tick"
    const val SOUND_CHIRP = "chirp"
    const val SOUND_CHIME = "chime"
    const val SOUND_PULSE = "pulse"

    val SOUND_IDS = listOf(SOUND_BEEP, SOUND_TICK, SOUND_CHIRP, SOUND_CHIME, SOUND_PULSE)

    const val DEFAULT_DURATION_SECONDS = 5

    private const val PREFS = "BackgroundPrefs"
    private const val KEY_DURATION = "countdown_duration"
    private const val KEY_SOUND = "countdown_sound_id"

    private var player: MediaPlayer? = null

    fun durationSeconds(context: Context): Int =
        prefs(context).getInt(KEY_DURATION, DEFAULT_DURATION_SECONDS).coerceIn(1, 60)

    fun setDurationSeconds(context: Context, seconds: Int) {
        prefs(context).edit().putInt(KEY_DURATION, seconds.coerceIn(1, 60)).apply()
    }

    fun soundId(context: Context): String {
        val raw = prefs(context).getString(KEY_SOUND, SOUND_BEEP)
        return if (raw in SOUND_IDS) raw!! else SOUND_BEEP
    }

    fun setSoundId(context: Context, id: String) {
        val value = if (id in SOUND_IDS) id else SOUND_BEEP
        prefs(context).edit().putString(KEY_SOUND, value).apply()
    }

    fun soundLabel(context: Context, id: String): String {
        val res = when (id) {
            SOUND_TICK -> R.string.settings_countdown_sound_tick
            SOUND_CHIRP -> R.string.settings_countdown_sound_chirp
            SOUND_CHIME -> R.string.settings_countdown_sound_chime
            SOUND_PULSE -> R.string.settings_countdown_sound_pulse
            else -> R.string.settings_countdown_sound_beep
        }
        return context.getString(res)
    }

    fun play(context: Context, id: String = soundId(context)) {
        val resId = when (id) {
            SOUND_TICK -> R.raw.countdown_tick
            SOUND_CHIRP -> R.raw.countdown_chirp
            SOUND_CHIME -> R.raw.countdown_chime
            SOUND_PULSE -> R.raw.countdown_pulse
            else -> R.raw.countdown_beep
        }
        try {
            player?.release()
            player = null
            val fd = context.resources.openRawResourceFd(resId) ?: return
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setLegacyStreamType(AudioManager.STREAM_MUSIC)
                    .build(),
            )
            mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            fd.close()
            mp.setVolume(1f, 1f)
            mp.setOnCompletionListener {
                it.release()
                if (player === it) player = null
            }
            mp.setOnPreparedListener { it.start() }
            player = mp
            mp.prepareAsync()
        } catch (_: Exception) {
            try {
                player?.release()
            } catch (_: Exception) {
            }
            player = null
        }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
