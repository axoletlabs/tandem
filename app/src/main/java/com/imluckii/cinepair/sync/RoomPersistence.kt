package com.imluckii.cinepair.sync

import android.content.Context

/** The room that was live when the app last left the foreground. */
data class StoredRoom(
    val role: RoomRole,
    val code: String,
    val local: Boolean,
    val hostAddress: String?,
    val port: Int,
    val name: String,
    /** When the room was last live. A record older than [MAX_AGE_MS] is a dead room. */
    val at: Long = 0,
)

/**
 * Persists just enough of a live room to rebuild it after the process is recreated: who was
 * hosting, the code, and the LAN address. The relay is authoritative for its own state, so a
 * relay host gets a fresh room on rebound; a LAN host can keep the same code on the same port.
 */
class RoomPersistence(context: Context) {
    private val preferences = context.getSharedPreferences("cinepair.room", Context.MODE_PRIVATE)

    fun load(): StoredRoom? {
        val role = runCatching { RoomRole.valueOf(preferences.getString("role", "")!!) }.getOrNull()
            ?: return null
        val code = preferences.getString("code", "").orEmpty()
        if (code.isBlank()) return null
        return StoredRoom(
            role = role,
            code = code,
            local = preferences.getBoolean("local", false),
            hostAddress = preferences.getString("hostAddress", null)?.takeIf { it.isNotBlank() },
            port = preferences.getInt("port", WatchRoom.DEFAULT_PORT),
            name = preferences.getString("name", "").orEmpty(),
            at = preferences.getLong("at", 0L),
        )
    }

    fun save(session: RoomSession, name: String) {
        if (session.role == null || session.code.isBlank()) return
        preferences.edit()
            .putString("role", session.role.name)
            .putString("code", session.code)
            .putBoolean("local", session.local)
            .putString("hostAddress", session.hostAddress)
            .putInt("port", session.port)
            .putString("name", name.take(24))
            .putLong("at", System.currentTimeMillis())
            .apply()
    }

    fun clear() {
        preferences.edit().clear().apply()
    }

    companion object {
        /**
         * A room nobody reconnected to for this long is gone: the relay's grace window expired and
         * the guests left. Rebuilding it hijacked the launch for a reconnect that could not work.
         */
        const val MAX_AGE_MS = 30L * 60 * 1000
    }
}
