package app.podcatcher.playback

import android.content.Context

/** Remembers where each episode was left off. */
class PlaybackPositions(context: Context) {
    private val prefs = context.getSharedPreferences("playback_positions", Context.MODE_PRIVATE)
    fun get(episodeId: String): Long = prefs.getLong(episodeId, 0L)
    fun save(episodeId: String, positionMs: Long) = prefs.edit().putLong(episodeId, positionMs).apply()
    fun clear(episodeId: String) = prefs.edit().remove(episodeId).apply()
}
