package com.imluckii.cinepair.data

import android.content.Context
import com.imluckii.cinepair.engine.EngineMode
import com.imluckii.cinepair.ui.AppSettings
import com.imluckii.cinepair.ui.EnginePreset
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
    )

    fun save(settings: AppSettings): AppSettings {
        val name = settings.name.filter { it >= ' ' }.trim().take(24)
        val engine = settings.stremioUrl.trim().trimEnd('/')
        require(engine.toHttpUrlOrNull() != null) { "Use a full http:// or https:// engine address." }
        val relay = settings.relayUrl.trim().replaceFirst(Regex("^https://"), "wss://").replaceFirst(Regex("^http://"), "ws://")
        require(relay.matches(Regex("wss?://[^\\s/]+(?:/[^\\s]*)?"))) { "Use a full ws:// or wss:// room address." }
        val settled = settings.copy(name = name, stremioUrl = engine, relayUrl = relay)
        val custom = if (settled.enginePreset == EnginePreset.CUSTOM) engine else settled.customStremioUrl
        preferences.edit().putString("name", name).putString("engine", settled.engineMode.name)
            .putString("stremioUrl", engine).putBoolean("localRooms", settled.localRooms).putString("relayUrl", relay)
            .putString("customStremioUrl", custom)
            .putBoolean("engineCustom", settled.enginePreset == EnginePreset.CUSTOM)
            .putBoolean("namePrompted", settled.namePrompted).apply()
        return settled.copy(customStremioUrl = custom)
    }
}
