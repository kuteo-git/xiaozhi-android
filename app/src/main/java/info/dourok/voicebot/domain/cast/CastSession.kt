package info.dourok.voicebot.domain.cast

// A cast (DLNA / AirPlay) pushed to the R1 is rendered by the ROM through the shared
// /system/bin/mediaserver process -- classic pre-Nougat Android, where MediaPlayer playback lives in
// mediaserver -- so the cast's AudioFlinger output track is owned by mediaserver's pid, NOT by the
// Phicomm DlnaPlayer/AirPlayer app process (which has no AudioTrack of its own). The app's own sound
// is a different track owned by the app's pid, so it is never caught here.
private val MEDIASERVER_PS_LINE = Regex("""^\S+\s+(\d+)\s.*\bmediaserver$""")

// Name Active Client Type Fmt ChnMask Session ... — same row shape AudioFlinger prints for every
// output track (see SinkSession). The Client column is the owning pid, the last captured group is
// the audio session.
private val OUTPUT_TRACK_ROW = Regex("""^(\d+)\s+(yes|no)\s+(\d+)\s+\d+\s+\S+\s+\S+\s+(\d+)\s""")

/**
 * The audio session a cast is currently playing on, read from the combined output of `ps` and
 * `dumpsys media.audio_flinger` (see R1Shell and CastEffects), or null when it cannot be told.
 *
 * There is no public API for another process's session on API 22, so it is read from the mixer's
 * own listing: the pid comes from the `/system/bin/mediaserver` line, then the ACTIVE output track
 * whose Client is that pid. Only an active ("yes") track counts — an idle mediaserver track is a
 * cast that has already stopped, and attaching to it would keep the tuning on after the music ended.
 */
fun castPlaybackSession(shellOutput: String): Int? {
    val lines = shellOutput.lineSequence().map { it.trim() }.toList()
    val pid = lines.firstNotNullOfOrNull { MEDIASERVER_PS_LINE.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        ?: return null
    return lines.mapNotNull { OUTPUT_TRACK_ROW.find(it)?.groupValues }
        .firstOrNull { it[3].toIntOrNull() == pid && it[2] == "yes" }
        ?.get(4)?.toIntOrNull()
}
