package io.github.eagle10021.longarm

import android.net.Uri
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class Screen(
    val id: String,
    val label: String,
    val internal: Boolean,
    val percent: Int,
    /** Whether the screen follows the light around it; null when the device can't do that. */
    val auto: Boolean?,
)

data class Wallpaper(val id: String, val name: String, val folder: String, val current: Boolean)

data class KeyboardState(
    val effect: String,
    val colors: List<String>,
    val brightness: String,
    val speed: Int,
    val profile: String,
    val profiles: List<String>,
    val effects: List<String>,
)

data class KeyboardEffect(
    val id: Int, val name: String, val speed: Boolean, val brightness: Boolean, val color: Boolean,
    /** Drawn by the device rather than by the keyboard itself. */
    val custom: Boolean,
    /** A pattern whose keys can be tapped. */
    val paint: Boolean,
    /** Spells a text on the keys. */
    val message: Boolean,
)

/** A key to draw, in the units of [KeyboardLayout]. */
data class DrawnKey(val x: Float, val y: Float, val width: Float, val height: Float, val label: String, val index: Int)

data class KeyboardLayout(val width: Float, val height: Float, val keys: List<DrawnKey>)

/** How bright each key is, from 0 to 1. No levels while the keyboard shows its own lighting, which can't be read. */
class KeyboardFrame(val layout: KeyboardLayout, val levels: FloatArray?)

/** Something plugged into the device, or one of its networks, with the bytes moving through it each second. */
data class Port(
    val id: String,
    val name: String,
    val kind: String,
    /** Speed of the connection in Mbit/s, 0 when unknown. */
    val mbps: Double,
    val received: Long,
    val sent: Long,
    /** Worked out from the number of transfers rather than counted. */
    val estimate: Boolean,
)

/** A USB keyboard with its own lighting, such as a Royal Kludge one. */
data class UsbKeyboard(
    val name: String,
    val effects: List<KeyboardEffect>,
    /** null until it has been set from the device or this app: the keyboard can't be asked. */
    val effect: Int?,
    val speed: Int,
    val brightness: Int,
    val color: String,
    val sleep: Int,
    val videos: List<String>,
    val playing: String?,
    val live: Boolean,
)

data class LaptopToggle(val key: String, val label: String, val hint: String, val on: Boolean)

/** A Legion laptop's own controls (Legion Control only). */
data class LaptopState(
    val model: String,
    val toggles: List<LaptopToggle>,
    val refreshRates: List<Int>,
    val refreshRate: Int?,
    val micMuted: Boolean?,
    val dgpu: String?,
)

/** One processor's readings; null where the device can't read it. */
data class ChipReading(val use: Int?, val clock: Int?, val temp: Int?, val fan: Int?, val power: Double?, val state: String?)

data class SensorState(val cpu: ChipReading?, val gpu: ChipReading?, val fanScale: Int)

data class Automation(val id: String, val name: String, val enabled: Boolean, val summary: String)

data class BatteryState(val percent: Int, val status: String, val watts: Int, val estimate: String)

data class PowerState(val chargeMode: String, val profile: String?, val profiles: List<String>, val chargeModes: List<String>?)

data class Disk(val path: String, val percent: Int)

data class SystemState(
    val cpuPercent: Int,
    val temperature: Int?,
    val memoryPercent: Int,
    val uptimeSeconds: Long,
    val disks: List<Disk>,
)

data class Container(val name: String, val running: Boolean, val status: String, val restarting: Boolean)

data class DeviceCan(val lock: Boolean, val sleep: Boolean, val restart: Boolean, val shutdown: Boolean)

data class DeviceInfo(val role: String, val allowRestart: Boolean, val allowShutdown: Boolean, val can: DeviceCan)

data class AiEngine(val id: String, val label: String)

data class AiState(val active: String?, val busy: Boolean, val engines: List<AiEngine>)

data class CardRow(val label: String, val value: String, val warning: Boolean)

data class Card(val title: String, val rows: List<CardRow>)

/** One reading from a device. A section is null or empty when that device doesn't have it. */
data class DeviceState(
    val device: DeviceInfo?,
    val keyboard: KeyboardState?,
    /** rgb4, spectrum or white; empty when the keyboard isn't lit, null when the device doesn't say. */
    val keyboardKind: String?,
    val usbKeyboard: UsbKeyboard?,
    /** The device can show what is plugged into it, live. */
    val ports: Boolean,
    val laptop: LaptopState?,
    val sensors: SensorState?,
    val automations: List<Automation>?,
    val battery: BatteryState?,
    val power: PowerState?,
    val system: SystemState?,
    val containers: List<Container>?,
    val ai: AiState?,
    val cards: List<Card>,
    val screens: List<Screen>,
    val wallpapers: Boolean,
    val volumePercent: Int?,
    val muted: Boolean,
)

class ApiException(message: String) : Exception(message)

/** Accepts only the certificate whose fingerprint came from the pairing code. */
private class PinnedTrustManager(private val fingerprint: String) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val digest = MessageDigest.getInstance("SHA-256").digest(chain[0].encoded)
        if (digest.joinToString("") { "%02x".format(it) } != fingerprint) {
            throw CertificateException("Certificate fingerprint doesn't match")
        }
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
        throw CertificateException("Client certificates aren't used")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/** Talks to Legion Control or the Longarm agent, trying the device's other addresses when one can't be reached. */
class DeviceApi(private val addresses: List<String>, private val token: String, fingerprint: String) {
    private val sockets: SSLSocketFactory = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(PinnedTrustManager(fingerprint)), SecureRandom())
    }.socketFactory

    @Volatile
    private var preferred = addresses.firstOrNull().orEmpty()

    suspend fun state(): DeviceState = withContext(Dispatchers.IO) { parse(JSONObject(request("GET", "/state", null))) }

    /** The address the last connection used. */
    val currentAddress: String get() = preferred

    suspend fun specs(): List<CardRow> = withContext(Dispatchers.IO) {
        val rows = JSONObject(request("GET", "/specs", null)).getJSONArray("specs")
        List(rows.length()) { i ->
            rows.getJSONObject(i).let { CardRow(it.getString("label"), it.getString("value"), false) }
        }
    }

    suspend fun peers(): List<Found> = withContext(Dispatchers.IO) {
        val peers = JSONObject(request("GET", "/peers", null)).getJSONArray("peers")
        List(peers.length()) { i ->
            val peer = peers.getJSONObject(i)
            Found(peer.getString("name"), peer.getString("fingerprint"), listOf(peer.getString("address")))
        }
    }

    suspend fun wallpapers(): List<Wallpaper> = withContext(Dispatchers.IO) {
        val found = JSONObject(request("GET", "/wallpapers", null)).getJSONArray("wallpapers")
        List(found.length()) { i ->
            found.getJSONObject(i).let {
                Wallpaper(it.getString("id"), it.getString("name"), it.optString("folder"), it.getBoolean("current"))
            }
        }
    }

    suspend fun wallpaperThumbnail(id: String): ByteArray = withContext(Dispatchers.IO) {
        exchange("GET", "/wallpapers/thumb/$id", null) { it.inputStream.use { stream -> stream.readBytes() } }
    }

    /** Stores a picture on the device and returns its id there. */
    suspend fun uploadWallpaper(name: String, picture: ByteArray): String = withContext(Dispatchers.IO) {
        val headers = mapOf("Content-Type" to "application/octet-stream", "X-File-Name" to Uri.encode(name))
        val reply = exchange("POST", "/wallpapers/upload", picture, headers) { it.inputStream.bufferedReader().readText() }
        JSONObject(reply).getString("id")
    }

    /** The keys of the USB keyboard as they light up, until the collector stops. */
    fun keyboardFrames(): Flow<KeyboardFrame> = flow {
        val connection = connect("GET", "/usb-keyboard/live", null, emptyMap())
        try {
            if (connection.responseCode != 200) throw ApiException("No live view")
            connection.inputStream.bufferedReader().use { reader ->
                val layout = parseLayout(JSONObject(reader.readLine() ?: return@use))
                while (true) {
                    val line = reader.readLine() ?: break
                    emit(KeyboardFrame(layout, parseLevels(line, layout.keys.size)))
                }
            }
        } finally {
            connection.disconnect()
        }
    }.flowOn(Dispatchers.IO).conflate()

    /** What is plugged in and how much data moves, until the collector stops. */
    fun portReadings(): Flow<List<Port>> = flow {
        val connection = connect("GET", "/ports/live", null, emptyMap())
        try {
            if (connection.responseCode != 200) throw ApiException("No live view")
            connection.inputStream.bufferedReader().use { reader ->
                while (true) emit(parsePorts(JSONArray(reader.readLine() ?: break)))
            }
        } finally {
            connection.disconnect()
        }
    }.flowOn(Dispatchers.IO).conflate()

    private fun parsePorts(ports: JSONArray) = List(ports.length()) { i ->
        val p = ports.getJSONObject(i)
        Port(p.getString("id"), p.getString("name"), p.getString("kind"), p.getDouble("mbps"), p.getLong("in"),
            p.getLong("out"), p.optBoolean("estimate"))
    }

    private fun parseLayout(json: JSONObject): KeyboardLayout {
        val keys = json.getJSONArray("keys")
        return KeyboardLayout(json.getDouble("width").toFloat(), json.getDouble("height").toFloat(), List(keys.length()) { i ->
            val k = keys.getJSONArray(i)
            fun size(at: Int) = k.getDouble(at).toFloat()
            DrawnKey(size(0), size(1), size(2), size(3), k.getString(4), k.getInt(5))
        })
    }

    private fun parseLevels(line: String, count: Int): FloatArray? =
        if (line.length != count * 2) null
        else FloatArray(count) { (line.substring(it * 2, it * 2 + 2).toIntOrNull(16) ?: 0) / 255f }

    suspend fun post(path: String, body: JSONObject) {
        withContext(Dispatchers.IO) { request("POST", path, body.toString()) }
    }

    /** Connects before anything is sent, so a request is never repeated on a second address. */
    private fun connect(method: String, path: String, bodySize: Int?, headers: Map<String, String>): HttpsURLConnection {
        var lastError: IOException? = null
        for (address in listOf(preferred) + addresses.filter { it != preferred }) {
            val connection = URL("https://$address$path").openConnection() as HttpsURLConnection
            connection.sslSocketFactory = sockets
            // The address can't appear in a self-signed certificate; the fingerprint check identifies the device
            connection.setHostnameVerifier { _, _ -> true }
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.requestMethod = method
            connection.setRequestProperty("Authorization", "Bearer $token")
            if (bodySize != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bodySize)
                connection.setRequestProperty("Content-Type", "application/json")
            }
            headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
            try {
                connection.connect()
                preferred = address
                return connection
            } catch (e: IOException) {
                lastError = e
                connection.disconnect()
            }
        }
        if (lastError is SSLHandshakeException) throw ApiException("This device's identity has changed. Pair it again.")
        throw lastError ?: IOException("No address for this device")
    }

    private fun request(method: String, path: String, body: String?): String =
        exchange(method, path, body?.toByteArray()) { it.inputStream.bufferedReader().use { reader -> reader.readText() } }

    private fun <T> exchange(
        method: String,
        path: String,
        body: ByteArray?,
        headers: Map<String, String> = emptyMap(),
        read: (HttpsURLConnection) -> T,
    ): T {
        val connection = connect(method, path, body?.size, headers)
        try {
            if (body != null) connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            if (code == 401) throw ApiException("This device rejected the token. Pair it again.")
            if (code >= 400) {
                val reply = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val reason = runCatching { JSONObject(reply).optString("error") }.getOrDefault("")
                throw ApiException(reason.ifBlank { "The device answered with error $code" })
            }
            return read(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(json: JSONObject): DeviceState {
        val volume = json.optJSONObject("volume")
        val screens = json.optJSONArray("screens") ?: JSONArray()
        return DeviceState(
            device = json.optJSONObject("device")?.let(::parseDevice),
            keyboard = json.optJSONObject("keyboard")?.let(::parseKeyboard),
            keyboardKind = if (json.has("keyboard_kind")) json.getString("keyboard_kind") else null,
            usbKeyboard = json.optJSONObject("usb_keyboard")?.let(::parseUsbKeyboard),
            ports = json.optBoolean("ports"),
            laptop = json.optJSONObject("laptop")?.let(::parseLaptop),
            sensors = json.optJSONObject("sensors")?.let(::parseSensors),
            automations = json.optJSONArray("automations")?.let(::parseAutomations),
            battery = json.optJSONObject("battery")?.let(::parseBattery),
            power = if (json.has("charge_mode")) parsePower(json) else null,
            system = json.optJSONObject("system")?.let(::parseSystem),
            containers = json.optJSONArray("containers")?.let(::parseContainers),
            ai = json.optJSONObject("ai")?.let(::parseAi),
            cards = parseCards(json.optJSONArray("cards") ?: JSONArray()),
            screens = List(screens.length()) { i ->
                val screen = screens.getJSONObject(i)
                Screen(
                    screen.getString("id"),
                    screen.getString("label"),
                    screen.getBoolean("internal"),
                    screen.getInt("percent"),
                    if (screen.has("auto")) screen.getBoolean("auto") else null,
                )
            },
            wallpapers = json.optBoolean("wallpapers"),
            volumePercent = volume?.getInt("percent"),
            muted = volume?.getBoolean("muted") ?: false,
        )
    }

    private fun parseDevice(device: JSONObject): DeviceInfo {
        val can = device.optJSONObject("can") ?: JSONObject()
        return DeviceInfo(
            role = device.optString("role", "computer"),
            allowRestart = device.optBoolean("allow_restart"),
            allowShutdown = device.optBoolean("allow_shutdown"),
            can = DeviceCan(
                can.optBoolean("lock"),
                can.optBoolean("sleep"),
                can.optBoolean("restart"),
                can.optBoolean("shutdown"),
            ),
        )
    }

    private fun parseKeyboard(keyboard: JSONObject) = KeyboardState(
        effect = keyboard.getString("effect"),
        colors = keyboard.getJSONArray("colors").strings(),
        brightness = keyboard.getString("brightness"),
        speed = keyboard.getInt("speed"),
        profile = keyboard.getString("profile"),
        profiles = keyboard.getJSONArray("profiles").strings(),
        effects = keyboard.getJSONArray("effects").strings(),
    )

    private fun parseUsbKeyboard(keyboard: JSONObject): UsbKeyboard {
        val effects = keyboard.getJSONArray("effects")
        return UsbKeyboard(
            name = keyboard.getString("name"),
            effects = List(effects.length()) { i ->
                val e = effects.getJSONObject(i)
                KeyboardEffect(e.getInt("id"), e.getString("name"), e.optBoolean("speed"), e.optBoolean("brightness"),
                    e.optBoolean("color"), e.optBoolean("custom"), e.optBoolean("paint"),
                    e.optBoolean("message"))
            },
            effect = keyboard.optIntOrNull("effect"),
            speed = keyboard.getInt("speed"),
            brightness = keyboard.getInt("brightness"),
            color = keyboard.optString("color", "ffffff"),
            sleep = keyboard.getInt("sleep"),
            videos = (keyboard.optJSONArray("videos") ?: JSONArray()).strings(),
            playing = if (keyboard.isNull("playing")) null else keyboard.getString("playing"),
            live = keyboard.optBoolean("live"),
        )
    }

    private fun parseBattery(battery: JSONObject) = BatteryState(
        percent = battery.getInt("capacity"),
        status = battery.getString("status_text"),
        watts = battery.optInt("wattage"),
        estimate = battery.optString("time_str"),
    )

    private fun parsePower(json: JSONObject) = PowerState(
        chargeMode = json.getString("charge_mode"),
        profile = if (json.isNull("power_profile")) null else json.getString("power_profile"),
        profiles = (json.optJSONArray("power_profiles") ?: JSONArray()).strings(),
        chargeModes = json.optJSONArray("charge_modes")?.strings(),
    )

    private fun parseLaptop(laptop: JSONObject): LaptopState {
        val toggles = laptop.optJSONArray("toggles") ?: JSONArray()
        val rates = laptop.optJSONArray("refresh_rates") ?: JSONArray()
        return LaptopState(
            model = laptop.optString("model"),
            toggles = List(toggles.length()) { i ->
                val t = toggles.getJSONObject(i)
                LaptopToggle(t.getString("key"), t.getString("label"), t.optString("hint"), t.optBoolean("on"))
            },
            refreshRates = List(rates.length()) { rates.getInt(it) },
            refreshRate = laptop.optIntOrNull("refresh_rate"),
            micMuted = if (laptop.isNull("mic_muted")) null else laptop.optBoolean("mic_muted"),
            dgpu = if (laptop.isNull("dgpu")) null else laptop.optString("dgpu"),
        )
    }

    private fun parseChip(chip: JSONObject) = ChipReading(
        use = chip.optIntOrNull("use"),
        clock = chip.optIntOrNull("clock"),
        temp = chip.optIntOrNull("temp"),
        fan = chip.optIntOrNull("fan"),
        power = if (chip.isNull("power")) null else chip.optDouble("power").takeUnless { it.isNaN() },
        state = if (chip.isNull("state")) null else chip.optString("state").ifBlank { null },
    )

    private fun parseSensors(sensors: JSONObject) = SensorState(
        cpu = sensors.optJSONObject("cpu")?.let(::parseChip),
        gpu = sensors.optJSONObject("gpu")?.let(::parseChip),
        fanScale = sensors.optInt("fan_scale", 5500),
    )

    private fun parseAutomations(rules: JSONArray) = List(rules.length()) { i ->
        val rule = rules.getJSONObject(i)
        Automation(rule.getString("id"), rule.optString("name"), rule.optBoolean("enabled", true), rule.optString("summary"))
    }

    private fun JSONObject.optIntOrNull(name: String): Int? =
        if (!has(name) || isNull(name)) null else optDouble(name).takeUnless { it.isNaN() }?.toInt()

    private fun parseSystem(system: JSONObject): SystemState {
        val disks = system.optJSONArray("disks") ?: JSONArray()
        return SystemState(
            cpuPercent = system.getInt("cpu_percent"),
            temperature = if (system.isNull("temperature")) null else system.getInt("temperature"),
            memoryPercent = system.getInt("memory_percent"),
            uptimeSeconds = system.getLong("uptime_s"),
            disks = List(disks.length()) { i ->
                disks.getJSONObject(i).let { Disk(it.getString("path"), it.getInt("percent")) }
            },
        )
    }

    private fun parseAi(ai: JSONObject): AiState {
        val engines = ai.getJSONArray("engines")
        return AiState(
            active = if (ai.isNull("active")) null else ai.getString("active"),
            busy = ai.optBoolean("busy"),
            engines = List(engines.length()) { i ->
                engines.getJSONObject(i).let { AiEngine(it.getString("id"), it.getString("label")) }
            },
        )
    }

    private fun parseContainers(containers: JSONArray) = List(containers.length()) { i ->
        val item = containers.getJSONObject(i)
        Container(
            item.getString("name"),
            item.getBoolean("running"),
            item.getString("status"),
            item.optBoolean("restarting"),
        )
    }

    private fun parseCards(cards: JSONArray) = List(cards.length()) { i ->
        val card = cards.getJSONObject(i)
        val rows = card.optJSONArray("rows") ?: JSONArray()
        Card(
            card.getString("title"),
            List(rows.length()) { r ->
                val row = rows.getJSONObject(r)
                CardRow(row.getString("label"), row.getString("value"), row.optBoolean("warning"))
            },
        )
    }

    private fun JSONArray.strings() = List(length()) { getString(it) }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 2500
        const val READ_TIMEOUT_MS = 8000
    }
}
