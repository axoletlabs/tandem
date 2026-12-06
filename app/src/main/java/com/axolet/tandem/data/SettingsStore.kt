package com.axolet.tandem.data

import android.content.Context
import com.axolet.tandem.engine.EngineMode
import com.axolet.tandem.engine.normalizeEngineAddress
import com.axolet.tandem.sync.WatchRoom
import com.axolet.tandem.ui.AppSettings
import com.axolet.tandem.ui.EnginePreset
import com.axolet.tandem.ui.LayoutMode
import com.axolet.tandem.ui.LibrarySource
import com.axolet.tandem.ui.SubtitleStyle
import com.axolet.tandem.ui.SubtitleStyleCodec

class SettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("tandem.settings", Context.MODE_PRIVATE)

    fun load(): AppSettings = AppSettings(
        name = preferences.getString("name", "").orEmpty(),
        engineMode = runCatching { EngineMode.valueOf(preferences.getString("engine", "STANDALONE")!!) }.getOrDefault(EngineMode.STANDALONE),
        stremioUrl = preferences.getString("stremioUrl", "http://127.0.0.1:11470").orEmpty(),
        customStremioUrl = preferences.getString("customStremioUrl", "").orEmpty(),
        localRooms = preferences.getBoolean("localRooms", false),
        // A setting saved before the relay moved still names the old host: point it at the same
        // service at its new address so nobody has to retype it.
        relayUrl = preferences.getString("relayUrl", WatchRoom.DEFAULT_RELAY_URL).orEmpty()
            .let { if (it.trim() == WatchRoom.LEGACY_RELAY_URL) WatchRoom.DEFAULT_RELAY_URL else it },
        namePrompted = preferences.getBoolean("namePrompted", false),
        // Older builds stored only the address; an address that is not the loopback default was
        // a custom server, so keep it under the Custom preset.
        engineCustom = preferences.getBoolean(
            "engineCustom",
            preferences.getString("stremioUrl", "http://127.0.0.1:11470")
                ?.trim()?.trimEnd('/') != "http://127.0.0.1:11470",
        ),
        subtitles = SubtitleStyleCodec.decode(preferences.getString("subtitles", null)),
        librarySource = runCatching {
            LibrarySource.valueOf(preferences.getString("librarySource", "LOCAL")!!)
        }.getOrDefault(LibrarySource.LOCAL),
        layoutMode = LayoutMode.fromStoredValue(preferences.getString("layoutMode", null)),
    )

    fun save(settings: AppSettings): AppSettings {
        val name = settings.name.filter { it >= ' ' }.trim().take(24)
        val engine = when (settings.enginePreset) {
            EnginePreset.STREMIO_APP, EnginePreset.BUILT_IN -> AppSettings.DEFAULT_STREMIO_URL
            EnginePreset.CUSTOM -> if (settings.stremioUrl.isBlank()) "" else {
                requireNotNull(normalizeEngineAddress(settings.stremioUrl)) {
                    "Enter a server address like http://192.168.1.10:11470."
                }
            }
        }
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
            .putString("subtitles", SubtitleStyleCodec.encode(subtitles))
            .putString("librarySource", settled.librarySource.name).apply()
        return settled.copy(customStremioUrl = custom)
    }

    fun saveLayoutMode(mode: LayoutMode) {
        preferences.edit().putString("layoutMode", mode.name).apply()
    }

    fun saveSubtitles(style: SubtitleStyle): SubtitleStyle {
        val normalized = style.normalized()
        preferences.edit().putString("subtitles", SubtitleStyleCodec.encode(normalized)).apply()
        return normalized
    }

    /** The shelf switch writes one key, so flipping it never disturbs the engine settings. */
    fun saveLibrarySource(source: LibrarySource) {
        preferences.edit().putString("librarySource", source.name).apply()
    }

}
