package com.axolet.cinepair.data

import android.content.Context
import com.axolet.cinepair.engine.EngineMode
import com.axolet.cinepair.ui.AppSettings
import com.axolet.cinepair.ui.EnginePreset
import com.axolet.cinepair.ui.SubtitleStyle
import com.axolet.cinepair.ui.SubtitleStyleCodec
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class SettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("cinepair.settings", Context.MODE_PRIVATE)

    fun load(): AppSettings = AppSettings(
        name = preferences.getString("name", "").orEmpty(),
        engineMode = runCatching { EngineMode.valueOf(preferences.getString("engine", "STREMIO")!!) }.getOrDefault(EngineMode.STREMIO),
        stremioUrl = preferences.getString("stremioUrl", "http://127.0.0.1:11470").orEmpty(),
        customStremioUrl = preferences.getString("customStremioUrl", "").orEmpty(),
        localRooms = preferences.getBoolean("localRooms", false),
        relayUrl = preferences.getString("relayUrl", "wss://stremio.imlucky.me/sync").orEmpty(),
        namePrompted = preferences.getBoolean("namePrompted", false),
        // Older builds stored only the address; an address that is not the loopback default was
        // a custom server, so keep it under the Custom preset.
        engineCustom = preferences.getBoolean(
            "engineCustom",
            preferences.getString("stremioUrl", "http://127.0.0.1:11470")
                ?.trim()?.trimEnd('/') != "http://127.0.0.1:11470",
        ),
        subtitles = SubtitleStyleCodec.decode(preferences.getString("subtitles", null)),
    )

    fun save(settings: AppSettings): AppSettings {
        val name = settings.name.filter { it >= ' ' }.trim().take(24)
        val engine = settings.stremioUrl.trim().trimEnd('/')
        require(engine.toHttpUrlOrNull() != null) { "Use a full http:// or https:// engine address." }
        val relay = settings.relayUrl.trim().replaceFirst(Regex("^https://"), "wss://").replaceFirst(Regex("^http://"), "ws://")
        require(relay.matches(Regex("wss?://[^\\s/]+(?:/[^\\s]*)?"))) { "Use a full ws:// or wss:// room address." }
        val subtitles = settings.subtitles.normalized()
        val settled = settings.copy(name = name, stremioUrl = engine, relayUrl = relay, subtitles = subtitles)
        val custom = if (settled.enginePreset == EnginePreset.CUSTOM) engine else settled.customStremioUrl
        preferences.edit().putString("name", name).putString("engine", settled.engineMode.name)
            .putString("stremioUrl", engine).putBoolean("localRooms", settled.localRooms).putString("relayUrl", relay)
            .putString("customStremioUrl", custom)
            .putBoolean("engineCustom", settled.enginePreset == EnginePreset.CUSTOM)
            .putBoolean("namePrompted", settled.namePrompted)
            .putString("subtitles", SubtitleStyleCodec.encode(subtitles)).apply()
        return settled.copy(customStremioUrl = custom)
    }

    fun saveSubtitles(style: SubtitleStyle): SubtitleStyle {
        val normalized = style.normalized()
        preferences.edit().putString("subtitles", SubtitleStyleCodec.encode(normalized)).apply()
        return normalized
    }

    /**
     * The last time a mode/address pair answered, so a resume does not pay a fresh round trip and
     * a phone without Stremio falls back immediately instead of after a timeout.
     */
    fun cachedVerdict(mode: EngineMode, url: String, now: Long = System.currentTimeMillis()): Boolean? {
        val key = verdictKey(mode, url)
        val at = preferences.getLong("$key.at", 0L)
        if (at == 0L || now - at > VERDICT_TTL_MS) return null
        return preferences.getBoolean("$key.ok", false)
    }

    fun saveVerdict(mode: EngineMode, url: String, available: Boolean, now: Long = System.currentTimeMillis()) {
        val key = verdictKey(mode, url)
        preferences.edit().putLong("$key.at", now).putBoolean("$key.ok", available).apply()
    }

    private fun verdictKey(mode: EngineMode, url: String) = "verdict.${mode.name}.${url.trim().trimEnd('/')}"

    private companion object {
        const val VERDICT_TTL_MS = 10 * 60 * 1000L
    }
}
