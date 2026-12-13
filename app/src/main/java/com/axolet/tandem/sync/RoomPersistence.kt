package com.axolet.tandem.sync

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
    /** The relay's reclaim key for a hosted room; null for LAN rooms or guests. */
    val hostKey: String? = null,
)

/**
 * Persists just enough of a live room to rebuild it after the process is recreated: who was
 * hosting, the code, the relay reclaim key, and the LAN address.
 */
class RoomPersistence(context: Context) {
    private val preferences = context.getSharedPreferences("tandem.room", Context.MODE_PRIVATE)

    fun load(): StoredRoom? {
        val role = runCatching { RoomRole.valueOf(preferences.getString("role", "")!!) }.getOrNull()
            ?: return null
        val code = preferences.getString("code", "").orEmpty().trim().uppercase()
        if (!RoomCode.isValid(code)) return null
        val savedPort = preferences.getInt("port", WatchRoom.DEFAULT_PORT)
        val port = if (savedPort in 1024..65535) savedPort else WatchRoom.DEFAULT_PORT
        return StoredRoom(
            role = role,
            code = code,
            local = preferences.getBoolean("local", false),
            hostAddress = preferences.getString("hostAddress", null)?.takeIf { it.isNotBlank() },
            port = port,
            name = preferences.getString("name", "").orEmpty(),
            at = preferences.getLong("at", 0L),
            hostKey = preferences.getString("hostKey", null)?.takeIf { it.length in 1..256 },
        )
    }

    fun save(session: RoomSession, name: String, hostKey: String? = null) {
        if (session.role == null || session.code.isBlank()) return
        preferences.edit()
            .putString("role", session.role.name)
            .putString("code", session.code)
            .putBoolean("local", session.local)
            .putString("hostAddress", session.hostAddress)
            .putInt("port", session.port)
            .putString("name", name.take(24))
            .putLong("at", System.currentTimeMillis())
            .apply {
                val validKey = hostKey?.takeIf { session.role == RoomRole.HOST && !session.local && it.length in 1..256 }
                if (validKey != null) putString("hostKey", validKey) else remove("hostKey")
            }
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
