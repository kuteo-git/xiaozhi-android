package info.dourok.voicebot.domain.voice

/**
 * Where a turn of the household's volume knob lands, in hardware steps (`/api/volume/step`).
 *
 * A turn down stops at [FLOOR], never at silence: the knob is for grandparents, and a speaker turned
 * to nothing reads to them as a broken speaker. A volume already at zero (muted from the panel) is
 * left there by a turn down rather than raised by it.
 */
object VolumeKnob {
    const val FLOOR = 1

    fun target(current: Int, delta: Int, max: Int): Int {
        if (max <= 0) return current
        val from = current.coerceIn(0, max)
        return when {
            delta > 0 -> (from + delta).coerceAtMost(max)
            delta < 0 -> (from + delta).coerceAtLeast(minOf(from, FLOOR))
            else -> from
        }
    }

    /**
     * Knocks for a turn that cannot move the volume because it is already at the end. Up at the top:
     * two, a "that's all" the household asked for (2026-12-04), different from any one step's knock.
     * Down at the floor: one -- the floor is a choice made for them, not the end of the scale.
     */
    fun knocksAgainstEnd(up: Boolean): Int = if (up) 2 else 1
}
