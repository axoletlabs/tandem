package com.axolet.tandem.telemetry

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.axolet.tandem.BuildConfig
import com.axolet.tandem.isTvDevice
import com.axolet.tandem.sync.RoomPhase
import com.axolet.tandem.sync.RoomRole
import com.axolet.tandem.telemetryPlatform
import java.io.IOException
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * Usage counts without an account: every install gets a random ID the first time it runs, and the
 * app reports a few facts about itself: when it came to the foreground, how long the player was
 * really playing, when a title started or finished (film or episode, never which one) and when a
 * watch-together room went live or ended (as host or guest). Nothing about what was watched or who
 * is watching. The only thing it knows about the phone is its coarse type (make, model, Android
 * version, chip family, screen size, language, whether it is an emulator): no serial, no Android
 * ID, no advertising ID, no location.
 *
 * The queue lives in preferences so an offline phone keeps its events until the next flush; the
 * server drops a batch it has already seen, so a retry after a lost response counts once.
 */
class Telemetry(context: Context, private val client: OkHttpClient) {
    private val appContext = context.applicationContext
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val lock = Any()
    private val queue = TelemetryQueue(MAX_QUEUE).also { it.restore(preferences.getString(KEY_QUEUE, null)) }
    private val meter = WatchMeter()
    private val rooms = RoomMeter()
    private val version = BuildConfig.VERSION_NAME
    private val tvDevice: Boolean by lazy { isTvDevice(appContext) }
    private val platform: String by lazy { telemetryPlatform(tvDevice) }
    private var lastOpenAt = 0L
    private var retryAt = 0L
    private var failures = 0
    private var sending = false

    /**
     * Created once per install; a reinstall or a data wipe reads as a new user. The write is
     * synchronous: it happens once, and if the phone died before an async write landed, the next
     * open would mint a second ID and the same install would count as two users.
     */
    val installId: String by lazy {
        synchronized(lock) {
            preferences.getString(KEY_INSTALL, null) ?: UUID.randomUUID().toString().also {
                preferences.edit().putString(KEY_INSTALL, it).commit()
            }
        }
    }

    /**
     * The coarse device facts, sent with every batch; the server keeps only the latest set per
     * install, so a phone that updates its OS shows its new version without a new user.
     */
    private val device: String by lazy {
        val configuration = appContext.resources.configuration
        deviceJson(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            release = Build.VERSION.RELEASE,
            sdk = Build.VERSION.SDK_INT,
            abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
            widthDp = configuration.screenWidthDp,
            heightDp = configuration.screenHeightDp,
            densityDpi = appContext.resources.displayMetrics.densityDpi,
            language = configuration.locales[0].language,
            emulator = isEmulator(),
        )
    }

    /** The app came to the foreground. Opening and closing it every minute is still one open. */
    fun appForeground() {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (now - lastOpenAt >= OPEN_GAP_MS) {
                lastOpenAt = now
                enqueueLocked(TelemetryQueue.Event(KIND_OPEN, 0, now))
            }
        }
        flush()
    }

    /** The app went to the background: the process may not come back, so send what is held. */
    fun appBackground() = flush()

    /**
     * Called about twice a second while the player screen is open. [playing] is whether the player
     * is rendering right now, so buffering and a paused film add nothing.
     */
    fun playerTick(playing: Boolean) {
        val seconds = synchronized(lock) {
            if (playing) meter.tick(SystemClock.elapsedRealtime()) else { meter.pause(); 0 }
        }
        if (seconds > 0) record(TelemetryQueue.Event(KIND_WATCH, seconds, System.currentTimeMillis()))
    }

    /** A title started playing. [type] is movie or series, never which one. */
    fun play(type: String?) =
        record(TelemetryQueue.Event(KIND_PLAY, 0, System.currentTimeMillis(), type = mediaKind(type)))

    /** A title was watched to the end. */
    fun watched(type: String?) =
        record(TelemetryQueue.Event(KIND_WATCHED, 0, System.currentTimeMillis(), type = mediaKind(type)))

    /**
     * The watch-together room changed phase. A session counts from the room going live until it
     * ends or is left; a reconnect inside the room is the same session.
     */
    fun room(phase: RoomPhase, role: RoomRole?) {
        rooms.phase(phase, role, System.currentTimeMillis())?.let(::record)
    }

    private fun record(event: TelemetryQueue.Event) {
        synchronized(lock) { enqueueLocked(event) }
        if (System.currentTimeMillis() >= retryAt) flush()
    }

    private fun enqueueLocked(event: TelemetryQueue.Event) {
        queue.add(event)
        preferences.edit().putString(KEY_QUEUE, queue.encode()).apply()
    }

    /** Sends the oldest batch; a failure keeps the queue and waits a little longer each time. */
    fun flush() {
        val (batch, payload) = synchronized(lock) {
            if (sending) return
            val held = queue.batch(BATCH)
            if (held.isEmpty()) return
            sending = true
            held to queue.payload(installId, version, held, device, platform)
        }
        val request = Request.Builder()
            .url(ENDPOINT)
            .header("User-Agent", if (tvDevice) "Tandem/$version (Android TV)" else "Tandem/$version (Android)")
            .post(payload.toRequestBody(JSON))
            .build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = settled(batch.size, false)
            override fun onResponse(call: Call, response: Response) {
                response.use { settled(batch.size, it.isSuccessful) }
            }
        })
    }

    private fun settled(count: Int, success: Boolean) {
        val again = synchronized(lock) {
            sending = false
            if (success) {
                failures = 0
                retryAt = 0
                queue.remove(count)
                preferences.edit().putString(KEY_QUEUE, queue.encode()).apply()
            } else {
                failures += 1
                retryAt = System.currentTimeMillis() + (RETRY_STEP_MS shl (failures - 1).coerceAtMost(4))
            }
            success && queue.size > 0
        }
        if (again) flush()
    }

    companion object {
        const val ENDPOINT = "https://tandem.axolet.com/telemetry/events"
        private const val PREFERENCES = "tandem.telemetry"
        private const val KEY_INSTALL = "install"
        private const val KEY_QUEUE = "queue"
        private const val KIND_OPEN = "open"
        private const val KIND_WATCH = "watch"
        private const val KIND_PLAY = "play"
        private const val KIND_WATCHED = "watched"
        /** Events held while offline; about three hours of watching. */
        private const val MAX_QUEUE = 200
        private const val BATCH = 100
        private const val OPEN_GAP_MS = 5 * 60_000L
        private const val RETRY_STEP_MS = 15_000L
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}

/** The events waiting to be sent, newest last, capped so an offline phone never grows without bound. */
internal class TelemetryQueue(private val maxEvents: Int = 200) {
    data class Event(
        val kind: String,
        val seconds: Int,
        val at: Long,
        /** host or guest, for the watch-together kinds only. */
        val role: String? = null,
        /** movie or series, for play and watched only. */
        val type: String? = null,
    )

    private val events = ArrayList<Event>(maxEvents)

    val size: Int get() = events.size

    /** False when the queue was full and the oldest event made room for this one. */
    fun add(event: Event): Boolean {
        val kept = events.size < maxEvents
        if (!kept) events.removeAt(0)
        events.add(event)
        return kept
    }

    fun batch(limit: Int): List<Event> = events.take(limit.coerceAtLeast(0))

    fun remove(count: Int) {
        repeat(count.coerceIn(0, events.size)) { events.removeAt(0) }
    }

    fun encode(): String = buildJsonArray {
        for (event in events) add(event.toJson())
    }.toString()

    fun restore(raw: String?) {
        events.clear()
        if (raw.isNullOrBlank()) return
        runCatching {
            for (element in Json.Default.parseToJsonElement(raw).jsonArray) {
                val item = element.jsonObject
                val kind = item["k"]?.jsonPrimitive?.content
                val at = item["at"]?.jsonPrimitive?.long
                if (kind != null && at != null) {
                    add(Event(kind, item["s"]?.jsonPrimitive?.int ?: 0, at, item["r"]?.jsonPrimitive?.content, item["t"]?.jsonPrimitive?.content))
                }
            }
        }
    }

    /** Exactly what the server accepts: the install, the version, the platform, the device type and the events. */
    fun payload(
        install: String,
        version: String,
        batch: List<Event>,
        device: String? = null,
        platform: String? = null,
    ): String = buildJsonObject {
        put("install", install)
        put("v", version)
        platform?.let { put("platform", it) }
        device?.let { put("device", Json.Default.parseToJsonElement(it)) }
        put("events", buildJsonArray { for (event in batch) add(event.toJson()) })
    }.toString()

    private fun Event.toJson() = buildJsonObject {
        put("k", kind)
        if (seconds > 0) put("s", seconds)
        put("at", at)
        role?.let { put("r", it) }
        type?.let { put("t", it) }
    }
}

/**
 * The kind of a title for the usage report: "movie", "series", or nothing. The value arrives from
 * addon catalogs, so anything other than the two kinds the usage page counts is left out rather
 * than passed on. An addon must not be able to put its own text, of any length, into the report.
 */
internal fun mediaKind(type: String?): String? = when (type) {
    "movie" -> "movie"
    "series" -> "series"
    else -> null
}

/**
 * Turns room phases into one session per live room: an event when the room goes live, and one
 * with its length when it ends or is left. Reconnecting keeps the same session; a join that never
 * reaches live is not a session.
 */
internal class RoomMeter {
    private var live = false
    private var startedAt = 0L
    private var role: String? = null

    fun phase(phase: RoomPhase, role: RoomRole?, nowMs: Long): TelemetryQueue.Event? {
        if (phase == RoomPhase.LIVE && !live) {
            live = true
            startedAt = nowMs
            this.role = role?.name?.lowercase()
            return TelemetryQueue.Event(KIND_ROOM, 0, nowMs, this.role)
        }
        if (live && (phase == RoomPhase.IDLE || phase == RoomPhase.ENDED || phase == RoomPhase.ERROR)) {
            live = false
            val seconds = ((nowMs - startedAt) / 1000).toInt().coerceAtLeast(0)
            return TelemetryQueue.Event(KIND_ROOM_END, seconds, nowMs, this.role)
        }
        return null
    }

    companion object {
        const val KIND_ROOM = "room"
        const val KIND_ROOM_END = "room-end"
    }
}

/**
 * Turns "the player was playing at this tick" into whole seconds. Real time between two
 * consecutive playing ticks is watch time; a gap longer than a few ticks means the ticker was not
 * running (the player closed, the app frozen), and the film was not playing in it either.
 */
internal class WatchMeter(private val reportEveryMs: Long = REPORT_EVERY_MS) {
    private var accumulatedMs = 0L
    private var lastTickAt = 0L

    /** Whole seconds to report, or 0 while the minute is still filling up. */
    fun tick(nowMs: Long): Int {
        if (lastTickAt != 0L) {
            val gap = nowMs - lastTickAt
            if (gap in 1..MAX_TICK_GAP_MS) accumulatedMs += gap
        }
        lastTickAt = nowMs
        if (accumulatedMs < reportEveryMs) return 0
        val seconds = (accumulatedMs / 1000).toInt()
        accumulatedMs -= seconds * 1000L
        return seconds
    }

    /** The player stopped: the next playing tick starts a fresh stretch. */
    fun pause() {
        lastTickAt = 0L
    }

    companion object {
        private const val REPORT_EVERY_MS = 60_000L
        private const val MAX_TICK_GAP_MS = 1_500L
    }
}

/**
 * The device facts the dashboard shows, as the compact JSON the server stores per install: make,
 * model, Android release and API level, chip family, screen in dp, density, language and whether
 * it is an emulator. Nothing here identifies the phone or its owner; every string is stripped to
 * plain characters and capped, so an odd vendor value can never smuggle anything else in.
 */
internal fun deviceJson(
    manufacturer: String,
    model: String,
    release: String,
    sdk: Int,
    abi: String,
    widthDp: Int,
    heightDp: Int,
    densityDpi: Int,
    language: String,
    emulator: Boolean,
): String = buildJsonObject {
    put("m", deviceText(manufacturer, 24))
    put("mo", deviceText(model, 40))
    put("os", deviceText(release, 12))
    put("sdk", sdk)
    put("abi", deviceText(abi, 16))
    put("w", widthDp)
    put("h", heightDp)
    put("dpi", densityDpi)
    put("l", deviceText(language, 8).lowercase())
    put("em", emulator)
}.toString()

private fun deviceText(value: String, max: Int): String =
    value.filter { it.isLetterOrDigit() || it in " ._+-()" }.trim().replace(Regex("\\s+"), " ").take(max)

/** The usual emulator tells: a generic build fingerprint or hardware name, or a VM brand. */
internal fun isEmulator(
    fingerprint: String = Build.FINGERPRINT,
    model: String = Build.MODEL,
    product: String = Build.PRODUCT,
    hardware: String = Build.HARDWARE,
    brand: String = Build.BRAND,
): Boolean {
    val marks = listOf(fingerprint, model, product, hardware, brand).joinToString(" ").lowercase()
    return EMULATOR_MARKS.any { it in marks }
}

private val EMULATOR_MARKS = listOf("goldfish", "ranchu", "emulator", "sdk", "vbox", "genymotion", "android x86")
