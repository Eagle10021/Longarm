package io.github.eagle10021.longarm

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class Device(
    val id: String,
    val name: String,
    val addresses: List<String>,
    val token: String,
    val fingerprint: String,
    val role: String = "",
)

/** The parts of a pairing code: longarm://pair?n=name&a=host:port,host:port&t=token&f=fingerprint */
data class Pairing(val name: String, val addresses: List<String>, val token: String, val fingerprint: String)

fun parsePairingCode(text: String): Pairing? {
    val uri = runCatching { Uri.parse(text.trim()) }.getOrNull() ?: return null
    if (uri.scheme != "longarm" || !uri.isHierarchical) return null
    val addresses = uri.getQueryParameter("a").orEmpty().split(",").filter { it.isNotBlank() }
    val token = uri.getQueryParameter("t").orEmpty()
    val fingerprint = uri.getQueryParameter("f").orEmpty().lowercase()
    if (addresses.isEmpty() || token.isBlank() || !fingerprint.matches(Regex("[0-9a-f]{64}"))) return null
    return Pairing(uri.getQueryParameter("n").orEmpty(), addresses, token, fingerprint)
}

class DeviceViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("connection", Context.MODE_PRIVATE)
    private var api: DeviceApi? = null
    private val senders = HashMap<String, Channel<suspend () -> Unit>>()
    val settings = SettingsStore(app)

    // After a change, polls are ignored briefly so an older reading can't move a slider back
    private var holdPollsUntil = 0L

    var devices by mutableStateOf(loadDevices())
        private set
    var current by mutableStateOf<Device?>(null)
        private set
    var state by mutableStateOf<DeviceState?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var connecting by mutableStateOf(false)
        private set
    var specs by mutableStateOf<List<CardRow>?>(null)
        private set
    var wallpapers by mutableStateOf<List<Wallpaper>?>(null)
        private set
    /** The wallpaper being set, or an empty string while one is sent to the device. */
    var changingWallpaper by mutableStateOf<String?>(null)
        private set
    private val thumbnails = HashMap<String, ImageBitmap>()
    var found by mutableStateOf<List<Found>>(emptyList())
        private set
    var scanning by mutableStateOf(false)
        private set
    var pairing by mutableStateOf<PairingProgress?>(null)
        private set
    var connectedAddress by mutableStateOf("")
        private set
    private var pairingJob: Job? = null

    init {
        val saved = prefs.getString("current", null)
        (devices.firstOrNull { it.id == saved } ?: devices.firstOrNull())?.let(::select)
    }

    private fun loadDevices(): List<Device> {
        val array = JSONArray(prefs.getString("devices", "[]"))
        return List(array.length()) { i ->
            val item = array.getJSONObject(i)
            val addresses = item.getJSONArray("addresses")
            Device(
                item.getString("id"),
                item.getString("name"),
                List(addresses.length()) { addresses.getString(it) },
                item.getString("token"),
                item.getString("fingerprint"),
                item.optString("role"),
            )
        }
    }

    private fun saveDevices() {
        val array = JSONArray()
        devices.forEach {
            array.put(
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("addresses", JSONArray(it.addresses))
                    .put("token", it.token)
                    .put("fingerprint", it.fingerprint)
                    .put("role", it.role),
            )
        }
        prefs.edit {
            putString("devices", array.toString())
            putString("current", current?.id)
        }
    }

    private fun apiFor(device: Device) = DeviceApi(device.addresses, device.token, device.fingerprint)

    fun select(device: Device) {
        current = device
        api = apiFor(device)
        state = null
        specs = null
        wallpapers = null
        thumbnails.clear()
        connectedAddress = ""
        error = null
        holdPollsUntil = 0L
        saveDevices()
    }

    fun loadSpecs() {
        val asked = api ?: return
        viewModelScope.launch {
            try {
                val rows = asked.specs()
                if (asked === api) specs = rows
            } catch (e: IOException) {
                error = describe(e)
            } catch (e: ApiException) {
                error = describe(e)
            } catch (e: JSONException) {
                error = describe(e)
            }
        }
    }

    /** Runs work against the current device, and shows what went wrong if it fails. */
    private fun withDevice(work: suspend (DeviceApi) -> Unit): Job? {
        val asked = api ?: return null
        return viewModelScope.launch {
            try {
                work(asked)
            } catch (e: IOException) {
                error = describe(e)
            } catch (e: ApiException) {
                error = describe(e)
            } catch (e: JSONException) {
                error = describe(e)
            }
        }
    }

    fun loadWallpapers() = withDevice { asked ->
        val listed = asked.wallpapers()
        if (asked === api) wallpapers = listed
    }

    suspend fun thumbnail(id: String): ImageBitmap? {
        thumbnails[id]?.let { return it }
        val asked = api ?: return null
        return try {
            val bytes = asked.wallpaperThumbnail(id)
            val picture = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
            picture?.asImageBitmap()?.also { if (asked === api) thumbnails[id] = it }
        } catch (_: IOException) {
            null
        } catch (_: ApiException) {
            null
        }
    }

    fun setWallpaper(id: String) = changeWallpaper(id) { asked -> apply(asked, id) }

    /** Sends a picture from the phone and sets it. Formats the devices can't read are converted to JPEG. */
    fun uploadWallpaper(uri: Uri) = changeWallpaper("") { asked ->
        val resolver = getApplication<Application>().contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Wallpaper"
        val picture = withContext(Dispatchers.IO) {
            if (resolver.getType(uri) in setOf("image/jpeg", "image/png", "image/webp")) {
                resolver.openInputStream(uri)?.use { it.readBytes() }
            } else {
                val decoded = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                ByteArrayOutputStream().also { decoded.compress(Bitmap.CompressFormat.JPEG, 94, it) }.toByteArray()
            }
        } ?: throw IOException("The picture could not be opened")
        apply(asked, asked.uploadWallpaper(name, picture))
    }

    private suspend fun apply(asked: DeviceApi, id: String) {
        asked.post("/wallpapers/set", JSONObject().put("id", id))
        val listed = asked.wallpapers()
        if (asked === api) wallpapers = listed
    }

    private fun changeWallpaper(id: String, work: suspend (DeviceApi) -> Unit) {
        if (changingWallpaper != null) return
        changingWallpaper = id
        val job = withDevice {
            work(it)
            error = null
        }
        if (job == null) changingWallpaper = null else job.invokeOnCompletion { changingWallpaper = null }
    }

    /** Looks on the local network and asks every paired device for its Tailscale peers. */
    fun scan() {
        if (scanning) return
        scanning = true
        viewModelScope.launch {
            try {
                val lookups = devices.map { device ->
                    async { runCatching { apiFor(device).peers() }.getOrDefault(emptyList()) }
                } + async { runCatching { findOnLocalNetwork() }.getOrDefault(emptyList()) }
                val known = devices.map { Found(it.name, it.fingerprint, it.addresses) }
                found = mergeFound(known + lookups.awaitAll().flatten())
            } finally {
                scanning = false
            }
        }
    }

    fun isPaired(item: Found) = devices.any { it.fingerprint == item.fingerprint }

    /** Starts the approval steps with a device that was found, or typed in as [Found.addresses]. */
    fun pair(item: Found, done: () -> Unit) {
        pairingJob?.cancel()
        pairingJob = viewModelScope.launch {
            error = null
            pairing = PairingProgress(item.name, "", false)
            try {
                val device = runPairing(item) { code -> pairing = PairingProgress(item.name, code, true) }
                devices = devices.filter { it.fingerprint != device.fingerprint } + device
                select(device)
                done()
            } catch (e: IOException) {
                error = "Couldn't reach ${item.name}"
            } catch (e: ApiException) {
                error = e.message
            } catch (e: JSONException) {
                error = "${item.name} sent something unexpected"
            } finally {
                pairing = null
            }
        }
    }

    fun cancelPairing() {
        pairingJob?.cancel()
        pairing = null
    }

    fun setAiEngine(engine: String) {
        state = state?.let { s ->
            s.copy(ai = s.ai?.copy(busy = true, active = engine.takeIf { it != "off" }))
        }
        send("ai", "/ai", JSONObject().put("engine", engine))
    }

    /** Adds a device, or updates [existing], once it accepts the connection. A blank code keeps the old pairing. */
    fun save(existing: Device?, name: String, code: String, done: () -> Unit) {
        val pairing = if (code.isBlank()) null else parsePairingCode(code)
        if (code.isNotBlank() && pairing == null) {
            error = "That doesn't look like a Longarm pairing code"
            return
        }
        val device = Device(
            id = existing?.id ?: UUID.randomUUID().toString(),
            name = name.trim().ifBlank { pairing?.name.orEmpty() }.ifBlank { "Device" },
            addresses = pairing?.addresses ?: existing?.addresses.orEmpty(),
            token = pairing?.token ?: existing?.token.orEmpty(),
            fingerprint = pairing?.fingerprint ?: existing?.fingerprint.orEmpty(),
            role = existing?.role.orEmpty(),
        )
        connecting = true
        error = null
        viewModelScope.launch {
            try {
                apiFor(device).state()
                devices = devices.filter { it.id != device.id } + device
                select(device)
                done()
            } catch (e: IOException) {
                error = describe(e)
            } catch (e: ApiException) {
                error = describe(e)
            } catch (e: JSONException) {
                error = describe(e)
            } finally {
                connecting = false
            }
        }
    }

    fun remove(device: Device) {
        devices = devices.filter { it.id != device.id }
        if (current?.id == device.id) {
            current = null
            api = null
            state = null
            error = null
            devices.firstOrNull()?.let(::select)
        }
        saveDevices()
    }

    fun clearError() {
        error = null
    }

    suspend fun refresh() {
        val asked = api ?: return
        try {
            val latest = asked.state()
            if (asked === api && SystemClock.elapsedRealtime() >= holdPollsUntil) state = latest
            if (asked === api) {
                error = null
                connectedAddress = asked.currentAddress
                latest.device?.let { rememberRole(it.role) }
            }
        } catch (e: IOException) {
            if (asked === api) error = describe(e)
        } catch (e: ApiException) {
            if (asked === api) error = describe(e)
        } catch (e: JSONException) {
            if (asked === api) error = describe(e)
        }
    }

    private fun describe(e: Exception) = when (e) {
        is ApiException -> e.message ?: "Error"
        is IOException -> "Can't reach this device. Check that it's on and on your network or Tailscale."
        else -> "The device sent something unexpected"
    }

    /** Sends the newest change for a control, at most about eight times a second, so a slider can't queue up. */
    private fun send(key: String, path: String, body: JSONObject) {
        holdPollsUntil = SystemClock.elapsedRealtime() + HOLD_MS
        val target = api
        val channel = senders.getOrPut(key) {
            Channel<suspend () -> Unit>(Channel.CONFLATED).also { queue ->
                viewModelScope.launch {
                    for (work in queue) {
                        try {
                            work()
                            error = null
                        } catch (e: IOException) {
                            error = describe(e)
                        } catch (e: ApiException) {
                            error = describe(e)
                        }
                        delay(120)
                    }
                }
            }
        }
        channel.trySend { target?.post(path, body) }
    }

    private fun updateKeyboard(change: (KeyboardState) -> KeyboardState) {
        state = state?.let { s -> s.copy(keyboard = s.keyboard?.let(change)) }
    }

    private fun rememberRole(role: String) {
        val device = current?.takeIf { it.role != role } ?: return
        val updated = device.copy(role = role)
        current = updated
        devices = devices.map { if (it.id == updated.id) updated else it }
        saveDevices()
    }

    private fun updateDevice(change: (DeviceInfo) -> DeviceInfo) {
        state = state?.let { s -> s.copy(device = s.device?.let(change)) }
    }

    /** Stored on the device, so these apply to every phone paired with it. */
    fun setRole(role: String) {
        updateDevice { it.copy(role = role, allowShutdown = if (role == "server") false else it.allowShutdown) }
        rememberRole(role)
        send("role", "/device/settings", JSONObject().put("role", role))
    }

    fun setAllowRestart(allowed: Boolean) {
        updateDevice { it.copy(allowRestart = allowed) }
        send("allow-restart", "/device/settings", JSONObject().put("allow_restart", allowed))
    }

    fun setAllowShutdown(allowed: Boolean) {
        updateDevice { it.copy(allowShutdown = allowed) }
        send("allow-shutdown", "/device/settings", JSONObject().put("allow_shutdown", allowed))
    }

    fun powerAction(action: String) {
        send("action-$action", "/device/action", JSONObject().put("action", action))
    }

    fun setBrightness(screen: Screen, percent: Int) {
        state = state?.let { s ->
            s.copy(screens = s.screens.map { if (it.id == screen.id) it.copy(percent = percent) else it })
        }
        send("brightness-${screen.id}", "/brightness", JSONObject().put("screen", screen.id).put("percent", percent))
    }

    fun setAutoBrightness(on: Boolean) {
        state = state?.let { s ->
            s.copy(screens = s.screens.map { if (it.auto != null) it.copy(auto = on) else it })
        }
        send("brightness-auto", "/brightness", JSONObject().put("auto", on))
    }

    fun setVolume(percent: Int) {
        state = state?.copy(volumePercent = percent)
        send("volume", "/volume", JSONObject().put("percent", percent))
    }

    fun setMuted(muted: Boolean) {
        state = state?.copy(muted = muted)
        send("mute", "/volume", JSONObject().put("muted", muted))
    }

    fun restartContainer(container: Container) {
        state = state?.let { s ->
            s.copy(containers = s.containers?.map { if (it.name == container.name) it.copy(restarting = true) else it })
        }
        send("restart-${container.name}", "/containers/restart", JSONObject().put("name", container.name))
    }

    fun setEffect(effect: String) {
        updateKeyboard { it.copy(effect = effect, brightness = keepLit(it)) }
        send("effect", "/keyboard", JSONObject().put("effect", effect))
    }

    /** Colours one zone, or every zone when zone is null. Coloured light also ends the "off" effect. */
    fun setColor(zone: Int?, hex: String) {
        val keyboard = state?.keyboard ?: return
        val colors = if (zone == null) {
            List(keyboard.colors.size.coerceAtLeast(1)) { hex }
        } else {
            keyboard.colors.mapIndexed { i, color -> if (i == zone) hex else color }
        }
        val effect = if (keyboard.effect == "off") "static" else keyboard.effect
        updateKeyboard { it.copy(colors = colors, effect = effect, brightness = keepLit(it)) }
        send("color", "/keyboard", JSONObject().put("colors", JSONArray(colors)).put("effect", effect))
    }

    fun setKeyboardBrightness(level: String) {
        updateKeyboard {
            val effect = if (level == "Off") "off" else if (it.effect == "off") "static" else it.effect
            it.copy(brightness = level, effect = effect)
        }
        send("level", "/keyboard", JSONObject().put("brightness", level))
    }

    fun setSpeed(speed: Int) {
        updateKeyboard { it.copy(speed = speed) }
        send("speed", "/keyboard", JSONObject().put("speed", speed))
    }

    fun setProfile(profile: String) {
        updateKeyboard { it.copy(profile = profile) }
        send("profile", "/keyboard", JSONObject().put("profile", profile))
        holdPollsUntil = 0L  // the profile's own colours arrive with the next reading
    }

    private fun changeUsbKeyboard(key: String, value: Any, change: (UsbKeyboard) -> UsbKeyboard) {
        state = state?.let { s -> s.copy(usbKeyboard = s.usbKeyboard?.let(change)) }
        send("usb-keyboard-$key", "/usb-keyboard", JSONObject().put(key, value))
    }

    fun setUsbEffect(id: Int) = changeUsbKeyboard("effect", id) { it.copy(effect = id, playing = null) }

    fun setUsbBrightness(level: Int) = changeUsbKeyboard("brightness", level) { it.copy(brightness = level, playing = null) }

    fun setUsbSpeed(speed: Int) = changeUsbKeyboard("speed", speed) { it.copy(speed = speed, playing = null) }

    fun setUsbSleep(step: Int) = changeUsbKeyboard("sleep", step) { it.copy(sleep = step, playing = null) }

    fun setUsbColor(hex: String) = changeUsbKeyboard("color", hex) { it.copy(color = hex, playing = null) }

    fun playOnKeyboard(video: String) = changeUsbKeyboard("play", video) { it.copy(playing = video) }

    /** The next of four levels for a key of the painted pattern. */
    fun paintUsbKey(index: Int) = changeUsbKeyboard("paint", index) { it }

    fun spellOnKeyboard(text: String) = changeUsbKeyboard("message", text) { k ->
        k.copy(effect = k.effects.firstOrNull { it.message }?.id, playing = null)
    }

    suspend fun watchKeyboard(show: (KeyboardFrame) -> Unit) = watch({ it.keyboardFrames() }, show)

    suspend fun watchPorts(show: (List<Port>) -> Unit) = watch({ it.portReadings() }, show)

    /** Runs until cancelled, connecting again when the live view breaks off. */
    private suspend fun <T> watch(live: (DeviceApi) -> Flow<T>, show: (T) -> Unit) {
        while (true) {
            val asked = api ?: return
            try {
                live(asked).collect(show)
            } catch (_: IOException) {
            } catch (_: ApiException) {
            } catch (_: JSONException) {
            }
            delay(2000)
        }
    }

    fun stopOnKeyboard() = changeUsbKeyboard("stop", true) { it.copy(playing = null) }

    fun setPowerProfile(word: String, value: String) {
        state = state?.let { s -> s.copy(power = s.power?.copy(profile = value)) }
        send("power-profile", "/power", JSONObject().put("power_profile", word))
    }

    fun setChargeMode(word: String, label: String) {
        state = state?.let { s -> s.copy(power = s.power?.copy(chargeMode = label)) }
        send("charge-mode", "/power", JSONObject().put("charge_mode", word))
    }

    /** A newer Longarm on GitHub, shown until it's installed or skipped. */
    var update by mutableStateOf<Release?>(null)
        private set

    fun checkForUpdate(installed: String) {
        if (!settings.checkUpdates) return
        viewModelScope.launch {
            val latest = latestRelease() ?: return@launch
            if (isNewer(latest.version, installed) && latest.version != settings.skippedVersion) update = latest
        }
    }

    fun skipUpdate() {
        update?.let { settings.skipVersion(it.version) }
        update = null
    }

    private fun updateLaptop(change: (LaptopState) -> LaptopState) {
        state = state?.let { s -> s.copy(laptop = s.laptop?.let(change)) }
    }

    fun setLaptopToggle(key: String, on: Boolean) {
        updateLaptop { l -> l.copy(toggles = l.toggles.map { if (it.key == key) it.copy(on = on) else it }) }
        send("toggle-$key", "/laptop", JSONObject().put("toggle", key).put("on", on))
    }

    fun setRefreshRate(hz: Int) {
        updateLaptop { it.copy(refreshRate = hz) }
        send("refresh-rate", "/laptop", JSONObject().put("refresh_rate", hz))
    }

    fun setMicMuted(muted: Boolean) {
        updateLaptop { it.copy(micMuted = muted) }
        send("mic", "/laptop", JSONObject().put("mic_muted", muted))
    }

    fun screensOff() {
        send("screens-off", "/laptop", JSONObject().put("screens_off", true))
    }

    fun runAutomation(automation: Automation) {
        send("run-${automation.id}", "/automations", JSONObject().put("run", automation.id))
        holdPollsUntil = 0L  // what the steps changed arrives with the next reading
    }

    fun setAutomationEnabled(automation: Automation, enabled: Boolean) {
        state = state?.let { s ->
            s.copy(automations = s.automations?.map { if (it.id == automation.id) it.copy(enabled = enabled) else it })
        }
        send("automation-${automation.id}", "/automations", JSONObject().put("id", automation.id).put("enabled", enabled))
    }

    private fun keepLit(keyboard: KeyboardState) = keyboard.brightness.takeIf { it != "Off" } ?: "High"

    private companion object {
        const val HOLD_MS = 2000L
    }
}
