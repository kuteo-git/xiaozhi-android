package info.dourok.voicebot.domain.voice

/** Plays short UI feedback sounds (wake / stop chimes). */
interface SoundEffects {
    /** Chime played when the wake word is detected ("listening" cue). Returns playback duration (ms). */
    fun playWake(): Long

    /** Chime played when a session is stopped. Returns playback duration (ms). */
    fun playStop(): Long

    /**
     * One woodblock knock per volume step turned on the knob: high going up, low going down. Played
     * at the level just set, so the ear hears where the volume went. Returns playback duration (ms).
     */
    fun playTick(up: Boolean): Long
}
