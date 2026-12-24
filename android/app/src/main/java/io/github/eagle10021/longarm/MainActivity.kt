@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.eagle10021.longarm

import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val EFFECT_NAMES = mapOf(
    "static" to "Static", "breath" to "Breath", "wave" to "Wave", "hue" to "Hue", "off" to "Off",
    "Police" to "Police", "Scanner" to "Scanner", "Heartbeat" to "Heartbeat", "Fire" to "Fire",
    "Battery" to "Battery", "Soft Wave" to "Soft wave",
)
private const val MESSAGE_MAX = 80
private val PALETTE = listOf(
    "ff0000", "ff7a00", "ffd000", "39c5bb", "00ff00", "00b7ff", "0000ff", "8000ff", "ff00c8", "ffffff",
)
private val CHARGE_MODES = listOf(
    Triple("normal", "Normal Charging", "Normal"),
    Triple("conservation", "Conservation Mode", "Conserve"),
    Triple("rapid", "Rapid Charge", "Rapid"),
)
private val POWER_NAMES = mapOf(
    "low-power" to ("quiet" to "Quiet"),
    "balanced" to ("balanced" to "Balanced"),
    "performance" to ("performance" to "Performance"),
)

/** The pages of one device, in the bar at the bottom. */
private enum class Tab(val label: String, val icon: Int) {
    Controls("Controls", R.drawable.ic_tune),
    Status("Status", R.drawable.ic_monitoring),
    Wallpaper("Wallpaper", R.drawable.ic_wallpaper),
    Ai("AI", R.drawable.ic_smart_toy),
}

private fun hasControls(state: DeviceState) = state.screens.isNotEmpty() || state.volumePercent != null ||
    state.keyboard != null || state.usbKeyboard != null || state.power != null || state.laptop != null ||
    !state.automations.isNullOrEmpty()

private fun tabsFor(state: DeviceState?) = listOfNotNull(
    Tab.Controls.takeIf { state == null || hasControls(state) },
    Tab.Status,
    Tab.Wallpaper.takeIf { state?.wallpapers == true },
    Tab.Ai.takeIf { state?.ai != null },
)

/** The chosen page while the device has it, else its first one. */
private fun currentTab(chosen: Tab?, state: DeviceState?) = tabsFor(state).let { if (chosen in it) chosen!! else it.first() }

@Composable
private fun TabBar(tabs: List<Tab>, selected: Tab, onPick: (Tab) -> Unit) {
    if (tabs.size < 2) return
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        tabs.forEach { tab ->
            NavigationBarItem(
                selected = tab == selected,
                onClick = { onPick(tab) },
                icon = { Icon(painterResource(tab.icon), null) },
                label = { Text(tab.label, maxLines = 1) },
            )
        }
    }
}

/** What fills the screen below the menu button. */
private sealed interface Page {
    data object Main : Page
    data object Settings : Page
    data object AddDevice : Page
    data class EditDevice(val device: Device) : Page
}

class MainActivity : ComponentActivity() {
    private val model: DeviceViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            model.checkForUpdate(packageManager.getPackageInfo(packageName, 0).versionName ?: "0")
        }
        setContent { LongarmApp(model) }
    }
}

@Composable
private fun LongarmApp(model: DeviceViewModel) {
    val context = LocalContext.current
    val settings = model.settings
    val dark = when (settings.themeMode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val theme = settings.activeTheme
    val colors = theme.accent?.let { schemeFromAccent(it, dark) }
        ?: if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    var page by remember { mutableStateOf<Page>(Page.Main) }
    val showPage = { next: Page ->
        model.clearError()
        page = next
    }
    var chosenTab by rememberSaveable(model.current?.id) { mutableStateOf<Tab?>(null) }
    MaterialTheme(colorScheme = colors) {
        ThemedBackground(settings, theme) {
            val drawer = rememberDrawerState(DrawerValue.Closed)
            val scope = rememberCoroutineScope()
            BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
            ModalNavigationDrawer(
                drawerContent = {
                    Menu(model, page) { action ->
                        action(showPage)
                        scope.launch { drawer.close() }
                    }
                },
                drawerState = drawer,
                gesturesEnabled = settings.draft == null,
            ) {
                Scaffold(
                    Modifier.fillMaxSize(),
                    containerColor = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                    bottomBar = {
                        if (page == Page.Main && settings.draft == null && model.devices.isNotEmpty()) {
                            TabBar(tabsFor(model.state), currentTab(chosenTab, model.state)) { chosenTab = it }
                        }
                    },
                ) { padding ->
                    val tab = currentTab(chosenTab, model.state)
                    // each page starts at its top
                    val scroll = key(page, tab, model.current?.id) { rememberScrollState() }
                    Box(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding), contentAlignment = Alignment.TopCenter) {
                        Column(
                            Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(if (page == Page.Main) 22.dp else 12.dp),
                        ) {
                            AppContent(model, page, tab, showPage) { scope.launch { drawer.open() } }
                        }
                    }
                }
            }
        }
    }
}

/** The hamburger menu: devices to switch between, adding and editing them, and Settings. */
@Composable
private fun Menu(model: DeviceViewModel, page: Page, choose: (((Page) -> Unit) -> Unit) -> Unit) {
    val current = model.current
    ModalDrawerSheet(Modifier.width(300.dp)) {
        Text("Longarm", Modifier.padding(24.dp), style = MaterialTheme.typography.titleLarge)
        Text(
            "Devices",
            Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelLarge,
        )
        model.devices.sortedBy { it.name.lowercase() }.forEach { device ->
            MenuItem(device.name, page == Page.Main && device.id == current?.id, device.role == "server") {
                choose { show ->
                    model.select(device)
                    show(Page.Main)
                }
            }
        }
        MenuItem("Add a device", page == Page.AddDevice) { choose { it(Page.AddDevice) } }
        if (current != null) {
            MenuItem("Edit ${current.name}", page is Page.EditDevice) { choose { it(Page.EditDevice(current)) } }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        MenuItem("Settings", page == Page.Settings) { choose { it(Page.Settings) } }
    }
}

@Composable
private fun MenuItem(label: String, selected: Boolean, server: Boolean = false, onClick: () -> Unit) {
    NavigationDrawerItem(
        label = { Text(label) },
        selected = selected,
        onClick = onClick,
        badge = { if (server) Label("Server") },
        modifier = Modifier.padding(horizontal = 12.dp),
    )
}

@Composable
private fun TopRow(
    title: String,
    onMenu: () -> Unit,
    server: Boolean = false,
    about: String = "",
    end: @Composable () -> Unit = {},
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconButton(onMenu) { Symbol(R.drawable.ic_menu, MaterialTheme.colorScheme.onBackground, description = "Open menu") }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    title,
                    Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (server) Label("Server")
            }
            if (about.isNotEmpty()) {
                Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        end()
    }
}

@Composable
private fun AppContent(model: DeviceViewModel, page: Page, tab: Tab, showPage: (Page) -> Unit, onMenu: () -> Unit) {
    val draft = model.settings.draft
    if (draft != null) {
        ThemeEditor(model.settings, draft)
        return
    }
    val toMain = { showPage(Page.Main) }
    when {
        page == Page.Settings -> {
            BackHandler(onBack = toMain)
            TopRow("Settings", onMenu)
            SettingsTab(model.settings)
        }
        model.devices.isEmpty() -> {
            TopRow("Add a device", onMenu)
            AddDevice(model, onClose = null)
        }
        page == Page.AddDevice -> {
            TopRow("Add a device", onMenu)
            AddDevice(model, onClose = toMain)
        }
        page is Page.EditDevice -> {
            TopRow("Edit ${page.device.name}", onMenu)
            DeviceForm(model, page.device, onClose = toMain)
        }
        else -> {
            val address = model.connectedAddress
            val about = listOfNotNull(
                if (address.isBlank()) "Connecting" else networkLabel(address),
                model.state?.battery?.let { "battery ${it.percent}%" },
            ).joinToString(", ")
            TopRow(model.current?.name ?: "Longarm", onMenu, model.current?.role == "server", about) {
                model.state?.device?.let { PowerMenu(model, it) }
            }
            model.update?.let { UpdateCard(model, it) }
            DevicePage(model, tab)
        }
    }
}

private fun networkNames(addresses: List<String>) = addresses.map(::networkLabel).distinct()

@Composable
private fun AddDevice(model: DeviceViewModel, onClose: (() -> Unit)?) {
    var manual by rememberSaveable { mutableStateOf("") }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { model.scan() }
    val context = LocalContext.current
    val findDevices = {
        val permission = "android.permission.ACCESS_LOCAL_NETWORK"
        if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) {
            model.scan()
        } else {
            askPermission.launch(permission)
        }
    }
    LaunchedEffect(Unit) { findDevices() }
    if (onClose != null) BackHandler(onBack = onClose)

    Text(
        "Devices running Legion Control or the Longarm agent appear here. Tailscale devices " +
            "are listed once at least one device is added.",
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (model.scanning) "Searching" else "${model.found.size} found", Modifier.weight(1f))
        TextButton(findDevices, enabled = !model.scanning) { Text("Search again") }
    }
    model.found.forEach { item ->
        val paired = model.isPaired(item)
        ElevatedCard(Modifier.fillMaxWidth().clickable(enabled = !paired) { model.pair(item) { onClose?.invoke() } }) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.name, style = MaterialTheme.typography.titleMedium)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    networkNames(item.addresses).forEach { Label(it) }
                    if (paired) Text("Added", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    Text("Or connect by hand", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(
        manual,
        { manual = it },
        Modifier.fillMaxWidth(),
        label = { Text("Address, such as 100.x.x.x, or a pairing code") },
    )
    model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            {
                if (manual.trim().startsWith("longarm:")) {
                    model.save(null, "", manual) { onClose?.invoke() }
                } else {
                    val address = withDefaultPort(manual)
                    model.pair(Found(address, "", listOf(address))) { onClose?.invoke() }
                }
            },
            enabled = manual.isNotBlank() && !model.connecting,
        ) { Text("Connect") }
        if (onClose != null) TextButton(onClose) { Text("Cancel") }
    }
    model.pairing?.let { progress ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Connect to ${progress.name}") },
            text = {
                Text(
                    if (progress.waiting) {
                        "Check that ${progress.name} shows this code, then allow it there.\n\n" +
                            "${progress.code.take(3)} ${progress.code.drop(3)}"
                    } else {
                        "Contacting ${progress.name}"
                    },
                )
            },
            confirmButton = { TextButton({ model.cancelPairing() }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Label(text: String) {
    Text(
        text,
        Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 10.dp, vertical = 3.dp),
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        style = MaterialTheme.typography.labelMedium,
    )
}

@Composable
private fun DeviceForm(model: DeviceViewModel, device: Device, onClose: () -> Unit) {
    var name by rememberSaveable(device.id) { mutableStateOf(device.name) }
    var confirmRemove by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)

    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { networkNames(device.addresses).forEach { Label(it) } }
    model.state?.device?.takeIf { model.current?.id == device.id }?.let { DeviceSettings(model, it) }
    model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ model.save(device, name, "", onClose) }, enabled = name.isNotBlank() && !model.connecting) {
            Text(if (model.connecting) "Connecting" else "Save")
        }
        TextButton(onClose) { Text("Cancel") }
        TextButton({ confirmRemove = true }) { Text("Remove") }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove ${device.name}?") },
            text = { Text("The device itself isn't changed. It would need approving again to add it back.") },
            confirmButton = {
                TextButton({
                    model.remove(device)
                    confirmRemove = false
                    onClose()
                }) { Text("Remove") }
            },
            dismissButton = { TextButton({ confirmRemove = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DeviceSettings(model: DeviceViewModel, info: DeviceInfo) {
    Section("Device settings") {
        Text(
            "Saved on the device, so these apply to every phone paired with it.",
            style = MaterialTheme.typography.bodySmall,
        )
        Choices(listOf("computer" to "Computer", "server" to "Server"), info.role) { model.setRole(it) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Allow restart from the app", Modifier.weight(1f))
            Switch(info.allowRestart, { model.setAllowRestart(it) })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Allow shutdown from the app", Modifier.weight(1f))
            Switch(info.allowShutdown, { model.setAllowShutdown(it) })
        }
    }
}

@Composable
private fun PowerMenu(model: DeviceViewModel, info: DeviceInfo) {
    val name = model.current?.name ?: "this device"
    val ask = rememberConfirmer()
    var typedShutdown by remember { mutableStateOf(false) }
    val server = info.role == "server"
    var open by remember { mutableStateOf(false) }
    val icons = mapOf(
        "Lock" to R.drawable.ic_lock,
        "Sleep" to R.drawable.ic_bedtime,
        "Restart" to R.drawable.ic_restart_alt,
        "Shut down" to R.drawable.ic_power_settings_new,
    )
    val actions = buildList {
        if (!server && info.can.lock) add("Lock" to { model.powerAction("lock") })
        if (!server && info.can.sleep) {
            add("Sleep" to { ask(true, "Put $name to sleep?") { model.powerAction("sleep") } })
        }
        if (info.allowRestart && info.can.restart) {
            add("Restart" to { ask(true, "Restart $name?") { model.powerAction("restart") } })
        }
        if (info.allowShutdown && info.can.shutdown) {
            add(
                "Shut down" to {
                    if (server) {
                        typedShutdown = true
                    } else {
                        ask(true, "Shut down $name?") { model.powerAction("shutdown") }
                    }
                },
            )
        }
    }
    val blocked = (info.allowRestart && !info.can.restart) || (info.allowShutdown && !info.can.shutdown)
    if (actions.isEmpty() && !blocked) return
    Box {
        IconButton({ open = true }) {
            Symbol(R.drawable.ic_power_settings_new, MaterialTheme.colorScheme.onBackground, description = "Lock, sleep or turn off")
        }
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(20.dp)) {
            actions.forEach { (label, action) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        open = false
                        action()
                    },
                    leadingIcon = { Icon(painterResource(icons.getValue(label)), null) },
                )
            }
            if (blocked) {
                Text(
                    "This device needs permission before it can restart or shut down from the app. See the README.",
                    Modifier.widthIn(max = 260.dp).padding(16.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
    if (typedShutdown) ServerShutdownDialog(name, { typedShutdown = false }) { model.powerAction("shutdown") }
}

/** A server may be hard to turn back on remotely, so its name has to be typed first. */
@Composable
private fun ServerShutdownDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    var typed by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Shut down $name?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("This is a server, and it may be hard to turn back on remotely. Type its name to continue.")
                OutlinedTextField(typed, { typed = it }, label = { Text(name) }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(
                {
                    onConfirm()
                    onDismiss()
                },
                enabled = typed.trim() == name,
            ) { Text("Shut down") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun DevicePage(model: DeviceViewModel, tab: Tab) {
    val owner = LocalLifecycleOwner.current
    val device = model.current
    LaunchedEffect(owner, device?.id) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                model.refresh()
                delay(model.settings.refreshSeconds * 1000L)
            }
        }
    }
    model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    val state = model.state
    when {
        state == null -> Text(if (model.error == null) "Connecting" else "Waiting for this device")
        tab == Tab.Status -> StatusPage(model, state)
        tab == Tab.Wallpaper -> Wallpapers(model)
        tab == Tab.Ai && state.ai != null -> AiTab(model, state.ai)
        else -> ControlsPage(model, state)
    }
}

@Composable
private fun Specs(model: DeviceViewModel) {
    val device = model.current
    LaunchedEffect(device?.id) { model.loadSpecs() }
    val rows = model.specs
    if (rows == null) {
        Text("Loading")
    } else {
        Section("About this device") { rows.forEach { Reading(it.label, it.value) } }
    }
}

private const val WALLPAPERS_PER_PAGE = 24

@Composable
private fun Wallpapers(model: DeviceViewModel) {
    val device = model.current
    LaunchedEffect(device?.id) { model.loadWallpapers() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { model.uploadWallpaper(it) }
    }
    var shown by rememberSaveable(device?.id) { mutableStateOf(WALLPAPERS_PER_PAGE) }
    val changing = model.changingWallpaper
    Button(
        { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        Modifier.fillMaxWidth(),
        enabled = changing == null,
    ) { Text(if (changing == "") "Sending the picture" else "Use a picture from this phone") }
    val all = model.wallpapers
    if (all == null) {
        Text("Loading")
        return
    }
    if (all.isEmpty()) Text("There are no pictures in this device's wallpaper folders yet.")
    var search by rememberSaveable(device?.id) { mutableStateOf("") }
    if (all.size > WALLPAPERS_PER_PAGE) {
        OutlinedTextField(
            search,
            { search = it; shown = WALLPAPERS_PER_PAGE },
            Modifier.fillMaxWidth(),
            label = { Text("Search ${all.size} wallpapers") },
            singleLine = true,
        )
    }
    val words = search.lowercase().split(" ").filter { it.isNotBlank() }
    // the current wallpaper comes first, so that it can be found among many
    val matching = all.filter { w -> words.all { it in "${w.folder} ${w.name}".lowercase() } }.sortedByDescending { it.current }
    if (all.isNotEmpty() && matching.isEmpty()) Text("No wallpaper matches that search.")
    matching.take(shown).chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            pair.forEach { WallpaperTile(model, it, changing, Modifier.weight(1f)) }
            if (pair.size == 1) Box(Modifier.weight(1f))
        }
    }
    if (matching.size > shown) {
        OutlinedButton({ shown += WALLPAPERS_PER_PAGE }, Modifier.fillMaxWidth()) { Text("Show more") }
    }
}

@Composable
private fun WallpaperTile(model: DeviceViewModel, wallpaper: Wallpaper, changing: String?, modifier: Modifier) {
    val picture by produceState<ImageBitmap?>(null, wallpaper.id) { value = model.thumbnail(wallpaper.id) }
    val shape = RoundedCornerShape(16.dp)
    val edge = if (wallpaper.current) MaterialTheme.colorScheme.primary else Color.Transparent
    Column(
        modifier.clickable(enabled = changing == null, onClickLabel = "Set as wallpaper") { model.setWallpaper(wallpaper.id) },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant).border(3.dp, edge, shape),
            contentAlignment = Alignment.Center,
        ) {
            picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            if (changing == wallpaper.id) CircularProgressIndicator()
        }
        Text(
            if (wallpaper.current) "${wallpaper.name} (current)" else wallpaper.name,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            wallpaper.folder,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AiTab(model: DeviceViewModel, ai: AiState) {
    Section("Local AI") {
        Text(
            if (ai.busy) "Switching" else "Only one engine runs at a time, since they share the graphics card.",
            style = MaterialTheme.typography.bodySmall,
        )
        val options = listOf("off" to "Off") + ai.engines.map { it.id to it.label }
        val ask = rememberConfirmer()
        Choices(options, ai.active ?: "off") { engine ->
            if (!ai.busy && engine != (ai.active ?: "off")) {
                val label = options.first { it.first == engine }.second
                ask(model.settings.confirmAi, "Switch local AI to $label?") { model.setAiEngine(engine) }
            }
        }
    }
}

@Composable
private fun ControlsPage(model: DeviceViewModel, state: DeviceState) {
    val levels = buildList<@Composable (Shape) -> Unit> {
        state.volumePercent?.let { level ->
            add { shape ->
                BigSlider(
                    if (state.muted) R.drawable.ic_volume_off else R.drawable.ic_volume_up,
                    "Volume",
                    level,
                    shape,
                    value = if (state.muted) "Muted" else "$level%",
                    iconAction = if (state.muted) "Unmute" else "Mute",
                    onIcon = { model.setMuted(!state.muted) },
                ) { model.setVolume(it) }
            }
        }
        state.screens.forEach { screen ->
            val label = if (screen.internal) "Built-in screen" else screen.label
            add { shape -> BigSlider(R.drawable.ic_light_mode, label, screen.percent, shape) { model.setBrightness(screen, it) } }
            screen.auto?.let { auto ->
                add { shape ->
                    Box(Modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 18.dp, vertical = 8.dp)) {
                        SwitchLine("Automatic brightness", "", auto) { model.setAutoBrightness(it) }
                    }
                }
            }
        }
    }
    if (levels.isNotEmpty()) Group(levels)
    state.power?.let { PowerMode(model, it) }
    val rows = buildList<@Composable (Shape) -> Unit> {
        state.power?.let { power -> add { shape -> Charging(model, power, shape) } }
        state.keyboard?.let { keyboard ->
            val name = if (state.keyboardKind == "white") "Keyboard backlight" else "Keyboard lights"
            add { shape ->
                FoldRow(R.drawable.ic_keyboard, name, keyboard.brightness, shape) { Keyboard(model, keyboard, state.keyboardKind) }
            }
        }
        state.usbKeyboard?.let { keyboard ->
            val effect = keyboard.effects.firstOrNull { it.id == keyboard.effect }?.name.orEmpty()
            add { shape -> FoldRow(R.drawable.ic_keyboard, keyboard.name, effect, shape) { UsbKeyboardLights(model, keyboard) } }
        }
        state.laptop?.let { laptop -> add { shape -> FoldRow(R.drawable.ic_laptop_windows, "Laptop switches", "", shape) { Laptop(model, laptop) } } }
        state.automations?.takeIf { it.isNotEmpty() }?.let { rules ->
            add { shape -> FoldRow(R.drawable.ic_bolt, "Automations", "${rules.count { it.enabled }} on", shape) { Automations(model, rules) } }
        }
    }
    if (rows.isNotEmpty()) Group(rows)
}

private fun fanText(speeds: List<Int>) = if (speeds.all { it == 0 }) "Off" else "${speeds.max()} rpm"

@Composable
private fun StatusPage(model: DeviceViewModel, state: DeviceState) {
    var ports by remember(model.current?.id) { mutableStateOf<List<Port>?>(null) }
    val owner = LocalLifecycleOwner.current
    if (state.ports) {
        LaunchedEffect(owner, model.current?.id) {
            owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { model.watchPorts { ports = it } }
        }
    }
    val sensors = state.sensors
    val system = state.system
    val gauges = buildList {
        fun chip(name: String, chip: ChipReading) {
            val use = if (chip.state == "suspended") "Asleep" else reading(chip.use, "%") + " used"
            val watts = chip.power?.takeIf { chip.state != "suspended" }?.let { ", %.0f W".format(it) }.orEmpty()
            add(Gauge(reading(chip.temp, "°"), chip.temp?.let { it / 100f }, name, use + watts))
        }
        sensors?.cpu?.let { chip("Processor", it) }
        sensors?.gpu?.let { chip("Graphics", it) }
        if (isEmpty() && system != null) {
            add(Gauge("${system.cpuPercent}%", system.cpuPercent / 100f, "Processor", system.temperature?.let { "$it °C" } ?: "in use"))
            add(Gauge("${system.memoryPercent}%", system.memoryPercent / 100f, "Memory", "in use"))
        }
    }
    if (gauges.isNotEmpty()) Dials(gauges)
    val rows = buildList<@Composable (Shape) -> Unit> {
        state.battery?.let { battery ->
            add { shape -> FoldRow(R.drawable.ic_battery_full, "Battery", "${battery.percent}%", shape) { Battery(battery) } }
        }
        val fans = listOfNotNull(sensors?.cpu?.fan?.let { "Processor" to it }, sensors?.gpu?.fan?.let { "Graphics" to it })
        if (fans.isNotEmpty()) {
            add { shape ->
                FoldRow(R.drawable.ic_mode_fan, "Fans", fanText(fans.map { it.second }), shape) {
                    fans.forEach { (name, speed) -> Meter(name, "$speed rpm", speed / (sensors?.fanScale ?: 5000).toFloat()) }
                }
            }
        }
        system?.let {
            add { shape -> FoldRow(R.drawable.ic_storage, "System", "Up ${uptimeText(it.uptimeSeconds)}", shape) { System(it) } }
        }
        ports?.let { list -> add { shape -> FoldRow(R.drawable.ic_cable, "Connections", "${list.size}", shape) { Ports(list) } } }
        state.containers?.let { list ->
            val running = list.count { it.running }
            add { shape ->
                FoldRow(R.drawable.ic_deployed_code, "Containers", "$running of ${list.size}", shape, warning = running < list.size) {
                    Containers(model, list)
                }
            }
        }
        state.cards.forEach { card ->
            val warnings = card.rows.count { it.warning }
            val value = if (warnings > 0) "$warnings to check" else card.rows.singleOrNull()?.value.orEmpty()
            add { shape -> FoldRow(R.drawable.ic_dns, card.title, value, shape, warning = warnings > 0) { InfoCard(card) } }
        }
        add { shape -> FoldRow(R.drawable.ic_info, "About this device", "", shape) { Specs(model) } }
    }
    Group(rows)
}

/** Returns a function that runs an action, first asking in a dialog when the first argument is true. */
@Composable
private fun rememberConfirmer(): (Boolean, String, () -> Unit) -> Unit {
    var question by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    question?.let { (title, action) ->
        AlertDialog(
            onDismissRequest = { question = null },
            title = { Text(title) },
            confirmButton = {
                TextButton({
                    action()
                    question = null
                }) { Text("Yes") }
            },
            dismissButton = { TextButton({ question = null }) { Text("Cancel") } },
        )
    }
    return { needed, title, action -> if (needed) question = title to action else action() }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    if (LocalInRow.current) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        return
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun Battery(battery: BatteryState) {
    Section("Battery") {
        Text("${battery.percent}% · ${battery.status}" + if (battery.watts != 0) " · ${battery.watts} W" else "")
        if (battery.estimate.isNotBlank()) Text(battery.estimate, style = MaterialTheme.typography.bodySmall)
    }
}

private fun uptimeText(seconds: Long): String {
    val days = seconds / 86400
    val hours = seconds % 86400 / 3600
    val minutes = seconds % 3600 / 60
    return if (days > 0) "${days}d ${hours}h" else "${hours}h ${minutes}m"
}

@Composable
private fun Reading(label: String, value: String, valueColor: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.padding(end = 16.dp))
        Text(value, Modifier.weight(1f), color = valueColor, textAlign = TextAlign.End)
    }
}

@Composable
private fun System(system: SystemState) {
    Section("System") {
        Reading("CPU", "${system.cpuPercent}%" + (system.temperature?.let { " · $it °C" } ?: ""))
        Reading("Memory", "${system.memoryPercent}%")
        system.disks.forEach { Reading("Disk ${it.path}", "${it.percent}%") }
        Reading("Up for", uptimeText(system.uptimeSeconds))
    }
}

@Composable
private fun InfoCard(card: Card) {
    Section(card.title) {
        card.rows.forEach { row ->
            Reading(row.label, row.value, if (row.warning) MaterialTheme.colorScheme.error else Color.Unspecified)
        }
    }
}

@Composable
private fun Containers(model: DeviceViewModel, containers: List<Container>) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Container?>(null) }
    val running = containers.count { it.running }
    val stopped = containers.filter { !it.running }
    Section("Containers") {
        Reading("Running", "$running of ${containers.size}")
        if (stopped.isNotEmpty()) {
            Text("Stopped: " + stopped.joinToString { it.name }, color = MaterialTheme.colorScheme.error)
        }
        TextButton({ expanded = !expanded }) { Text(if (expanded) "Hide containers" else "Show containers") }
        if (expanded) {
            containers.forEach { container ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(container.name)
                        Text(container.status, style = MaterialTheme.typography.bodySmall)
                    }
                    val restart = {
                        if (model.settings.confirmRestart) confirm = container else model.restartContainer(container)
                    }
                    TextButton(restart, enabled = !container.restarting) {
                        Text(if (container.restarting) "Restarting" else "Restart")
                    }
                }
            }
        }
    }
    confirm?.let { container ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Restart ${container.name}?") },
            text = { Text("Anything using it will be interrupted for a moment.") },
            confirmButton = {
                TextButton({
                    model.restartContainer(container)
                    confirm = null
                }) { Text("Restart") }
            },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ChipRow(options: List<Pair<String, String>>, selected: String?, onPick: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(value == selected, { onPick(value) }, { Text(label) })
        }
    }
}

private fun parse(hex: String) = Color(android.graphics.Color.parseColor("#$hex"))

private fun hueHex(hue: Float) =
    "%06x".format(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f)) and 0xFFFFFF)

@Composable
private fun Swatch(hex: String, selected: Boolean, onClick: () -> Unit) {
    val ring = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(parse(hex))
            .border(if (selected) 3.dp else 1.dp, ring, CircleShape).clickable(onClick = onClick),
    )
}

@Composable
private fun Keyboard(model: DeviceViewModel, keyboard: KeyboardState, kind: String?) {
    var zone by remember { mutableStateOf<Int?>(null) }
    var hue by remember { mutableStateOf(180f) }
    Section(if (kind == "white") "Keyboard backlight" else "Keyboard") {
        Choices(listOf("Off" to "Off", "Low" to "Low", "High" to "High"), keyboard.brightness) {
            model.setKeyboardBrightness(it)
        }
        if (kind == "white") return@Section
        if (kind == "spectrum") {
            Text(
                "Per-key keyboard: the four zones are four bands of columns.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text("Effect", style = MaterialTheme.typography.labelLarge)
        val effects = keyboard.effects.filter { it != "off" }.map { it to (EFFECT_NAMES[it] ?: it) }
        ChipRow(effects, keyboard.effect) { model.setEffect(it) }
        Text("Speed", style = MaterialTheme.typography.labelLarge)
        Choices((1..4).map { "$it" to "$it" }, "${keyboard.speed}") { model.setSpeed(it.toInt()) }
        Text("Zones", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            FilterChip(zone == null, { zone = null }, { Text("All") })
            keyboard.colors.forEachIndexed { i, hex -> Swatch(hex, zone == i) { zone = i } }
        }
        Text("Colour", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PALETTE.forEach { hex -> Swatch(hex, false) { model.setColor(zone, hex) } }
        }
        Slider(
            hue,
            {
                hue = it
                model.setColor(zone, hueHex(it))
            },
            valueRange = 0f..359f,
        )
        if (keyboard.profiles.size > 1) {
            Text("Profile", style = MaterialTheme.typography.labelLarge)
            ChipRow(keyboard.profiles.map { it to it }, keyboard.profile) { model.setProfile(it) }
        }
    }
}

@Composable
private fun UsbKeyboardLights(model: DeviceViewModel, keyboard: UsbKeyboard) {
    val effect = keyboard.effects.firstOrNull { it.id == keyboard.effect }
    Section(keyboard.name) {
        if (keyboard.live) KeyboardPicture(model, effect?.paint == true)
        val (custom, own) = keyboard.effects.partition { it.custom }
        if (custom.isNotEmpty()) {
            Text("Custom effects", style = MaterialTheme.typography.labelLarge)
            ChipRow(custom.map { "${it.id}" to it.name }, keyboard.effect?.toString()) { model.setUsbEffect(it.toInt()) }
        }
        if (custom.any { it.message }) {
            var message by rememberSaveable { mutableStateOf("") }
            OutlinedTextField(
                message,
                { message = it.take(MESSAGE_MAX) },
                Modifier.fillMaxWidth(),
                label = { Text("Secret message") },
                supportingText = { Text("The keys spell it out, letter by letter, until you stop it.") },
                singleLine = true,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ model.spellOnKeyboard(message) }, enabled = message.isNotBlank()) { Text("Spell it") }
                if (effect?.message == true) OutlinedButton({ model.stopOnKeyboard() }) { Text("Stop") }
            }
        }
        Text(if (custom.isEmpty()) "Effect" else "The keyboard's own effects", style = MaterialTheme.typography.labelLarge)
        ChipRow(own.map { "${it.id}" to it.name }, keyboard.effect?.toString()) { model.setUsbEffect(it.toInt()) }
        Text("Brightness", style = MaterialTheme.typography.labelLarge)
        Choices((0..5).map { "$it" to if (it == 0) "Off" else "$it" }, "${keyboard.brightness}") {
            model.setUsbBrightness(it.toInt())
        }
        if (effect?.speed == true) {
            Text("Speed", style = MaterialTheme.typography.labelLarge)
            Choices((1..5).map { "$it" to "$it" }, "${keyboard.speed}") { model.setUsbSpeed(it.toInt()) }
        }
        if (effect?.color == true) {
            Text("Colour", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PALETTE.forEach { hex -> Swatch(hex, hex == keyboard.color) { model.setUsbColor(hex) } }
            }
        }
        Text("Turn the lights off after", style = MaterialTheme.typography.labelLarge)
        ChipRow(listOf("1" to "5 min", "2" to "10 min", "3" to "20 min", "4" to "30 min", "5" to "Never"), "${keyboard.sleep}") {
            model.setUsbSleep(it.toInt())
        }
        if (keyboard.videos.isNotEmpty()) {
            Text("Play a video on the keys", style = MaterialTheme.typography.labelLarge)
            ChipRow(keyboard.videos.map { it to it.substringBeforeLast('.') }, keyboard.playing) { model.playOnKeyboard(it) }
        }
        if (keyboard.playing != null) {
            OutlinedButton({ model.stopOnKeyboard() }, Modifier.fillMaxWidth()) { Text("Stop the video") }
        }
    }
}

private fun bytesText(bytes: Long) = when {
    bytes >= 1_000_000_000 -> "%.2f GB".format(bytes / 1e9)
    bytes >= 10_000_000 -> "${bytes / 1_000_000} MB"
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    bytes >= 1_000 -> "${bytes / 1_000} KB"
    else -> "$bytes B"
}

/** Colour and name of a connection's speed. */
private fun linkTone(mbps: Double) = when {
    mbps >= 10_000 -> Color(0xFFFF7396)
    mbps >= 5_000 -> Color(0xFFFFC94D)
    mbps >= 1_000 -> Color(0xFF5FE0A8)
    mbps >= 100 -> Color(0xFF6CC4FF)
    else -> Color(0xFFC9B6C4)
}

private fun linkText(mbps: Double) = when {
    mbps <= 0 -> null
    mbps >= 1000 -> "${(mbps / 1000).toString().removeSuffix(".0")} Gbps"
    else -> "${mbps.toString().removeSuffix(".0")} Mbps"
}

/** What is plugged into the device. Each connection is a cable whose dashes run the way the data goes. */
@Composable
private fun Ports(shown: List<Port>) {
    Section("Connections") {
        if (shown.isEmpty()) Text("Nothing is plugged in.")
        shown.forEach { port -> key(port.id) { PortRow(port) } }
        if (shown.any { it.estimate && it.received + it.sent > 0 }) {
            Text("~ is an estimate: the device only counts transfers there.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PortRow(port: Port) {
    val about = if (port.estimate) "~" else ""
    val rate = listOfNotNull(
        port.received.takeIf { it > 0 }?.let { "↓ $about${bytesText(it)}/s" },
        port.sent.takeIf { it > 0 }?.let { "↑ $about${bytesText(it)}/s" },
    ).joinToString("  ").ifEmpty { "Idle" }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(port.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(rate, color = if (rate == "Idle") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
        }
        Cable(port)
        linkText(port.mbps)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Two lanes: received data runs to the left, sent data to the right, faster and denser the more there is. */
@Composable
private fun Cable(port: Port) {
    val received = remember { mutableFloatStateOf(0f) }
    val sent = remember { mutableFloatStateOf(0f) }
    val now by rememberUpdatedState(port)
    fun level(bytes: Long) = if (bytes <= 0) 0f else (log10(bytes / 100f).coerceIn(0f, 6f) / 6f * 8).roundToInt() / 8f
    if (port.received + port.sent > 0) {
        LaunchedEffect(Unit) {
            var before = withFrameNanos { it }
            while (true) withFrameNanos { frame ->
                val seconds = (frame - before) / 1e9f
                before = frame
                received.floatValue += seconds * (28 + level(now.received) * 200)
                sent.floatValue += seconds * (28 + level(now.sent) * 200)
            }
        }
    }
    val sleeve = MaterialTheme.colorScheme.surfaceContainerHighest
    val tone = linkTone(port.mbps)
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        drawRoundRect(sleeve, cornerRadius = CornerRadius(size.height / 2))
        fun lane(y: Float, amount: Float, travelled: Float) {
            val dash = (4 + amount * 16).dp.toPx()
            val gap = (8 + 70 * (1 - amount)).dp.toPx()
            drawLine(tone, Offset(size.height / 2, y), Offset(size.width - size.height / 2, y), 3.dp.toPx(), StrokeCap.Round,
                PathEffect.dashPathEffect(floatArrayOf(dash, gap), travelled.dp.toPx() % (dash + gap)))
        }
        if (port.received > 0) lane(size.height * 0.32f, level(port.received), received.floatValue)
        if (port.sent > 0) lane(size.height * 0.68f, level(port.sent), -sent.floatValue)
    }
}

/** Mirrors the keys as the device lights them. */
@Composable
private fun KeyboardPicture(model: DeviceViewModel, painting: Boolean) {
    var frame by remember(model.current?.id) { mutableStateOf<KeyboardFrame?>(null) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, model.current?.id) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { model.watchKeyboard { frame = it } }
    }
    val layout = frame?.layout ?: return
    val text = rememberTextMeasurer()
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.labelSmall
    val tap = if (!painting) Modifier else Modifier.pointerInput(layout) {
        detectTapGestures { at ->
            val x = at.x / size.width * layout.width
            val y = at.y / size.height * layout.height
            layout.keys.firstOrNull { x in it.x - 3..it.x + it.width + 3 && y in it.y - 4..it.y + it.height + 4 }
                ?.let { model.paintUsbKey(it.index) }
        }
    }
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(layout.width / layout.height)
            .semantics { contentDescription = "The keyboard's lights" }.then(tap),
    ) {
        val unit = size.width / layout.width
        val levels = frame?.levels
        layout.keys.forEachIndexed { i, key ->
            val level = levels?.getOrNull(i) ?: 0f
            val corner = Offset(key.x * unit, key.y * unit)
            val area = Size(key.width * unit, key.height * unit)
            if (level > 0.04f) {
                val halo = 4.dp.toPx() * level
                drawRoundRect(colors.primary.copy(alpha = 0.35f * level), corner - Offset(halo, halo),
                    Size(area.width + 2 * halo, area.height + 2 * halo), CornerRadius(7.dp.toPx()))
            }
            drawRoundRect(lerp(colors.surfaceContainerHighest, colors.primary, level), corner, area, CornerRadius(5.dp.toPx()))
            val label = text.measure(key.label, style.copy(fontSize = (area.height * 0.3f).toSp(), letterSpacing = 0.sp),
                maxLines = 1, softWrap = false)
            if (label.size.width <= area.width) {
                drawText(label, if (level > 0.55f) colors.onPrimary else colors.onSurfaceVariant,
                    corner + Offset((area.width - label.size.width) / 2, (area.height - label.size.height) / 2))
            }
        }
    }
    val hint = when {
        frame?.levels == null -> "The keyboard is running its own effect, which can't be mirrored."
        painting -> "Tap a key: dim, half, full, off."
        else -> null
    }
    if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
}

@Composable
private fun PowerMode(model: DeviceViewModel, power: PowerState) {
    val ask = rememberConfirmer()
    val profiles = power.profiles.mapNotNull { value -> POWER_NAMES[value]?.let { value to it } }
    if (profiles.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Power mode",
            Modifier.padding(start = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge,
        )
        Choices(profiles.map { (value, names) -> value to names.second }, power.profile) { value ->
            val (word, label) = POWER_NAMES.getValue(value)
            ask(model.settings.confirmPower, "Change performance to $label?") { model.setPowerProfile(word, value) }
        }
    }
}

@Composable
private fun Charging(model: DeviceViewModel, power: PowerState, shape: Shape) {
    val ask = rememberConfirmer()
    val offered = CHARGE_MODES.filter { power.chargeModes == null || it.second in power.chargeModes }
    val now = offered.firstOrNull { it.second == power.chargeMode }?.third.orEmpty()
    FoldRow(R.drawable.ic_battery_full, "Charging", now, shape) {
        Choices(offered.map { it.second to it.third }, power.chargeMode) { label ->
            val mode = CHARGE_MODES.first { it.second == label }
            ask(model.settings.confirmPower, "Change charging to ${mode.third}?") { model.setChargeMode(mode.first, label) }
        }
    }
}

private fun reading(value: Int?, unit: String) = value?.let { "$it$unit" } ?: "—"

@Composable
private fun Meter(label: String, value: String, fraction: Float?) {
    Reading(label, value)
    if (fraction != null) {
        val danger = fraction > 0.85f
        LinearProgressIndicator(
            progress = { fraction.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun SwitchLine(title: String, hint: String, on: Boolean, onFlip: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title)
            if (hint.isNotBlank()) {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(on, onFlip)
    }
}

@Composable
private fun Laptop(model: DeviceViewModel, laptop: LaptopState) {
    Section(laptop.model.ifBlank { "Laptop" }) {
        laptop.toggles.forEach { toggle ->
            SwitchLine(toggle.label, toggle.hint, toggle.on) { model.setLaptopToggle(toggle.key, it) }
        }
        laptop.micMuted?.let { muted ->
            SwitchLine("Microphone", "Mutes or unmutes the default microphone.", !muted) { model.setMicMuted(!it) }
        }
        if (laptop.refreshRates.size > 1) {
            Text("Refresh rate", style = MaterialTheme.typography.labelLarge)
            Choices(laptop.refreshRates.map { "$it" to "$it Hz" }, laptop.refreshRate?.toString()) {
                model.setRefreshRate(it.toInt())
            }
        }
        laptop.dgpu?.let { Reading("NVIDIA GPU", if (it == "active") "Awake" else if (it == "suspended") "Asleep" else it) }
        OutlinedButton({ model.screensOff() }, Modifier.fillMaxWidth()) { Text("Turn off the screens") }
    }
}

@Composable
private fun Automations(model: DeviceViewModel, automations: List<Automation>) {
    Section("Automations") {
        automations.forEach { rule ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(rule.name)
                    Text(
                        rule.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton({ model.runAutomation(rule) }) { Text("Run") }
                Switch(rule.enabled, { model.setAutomationEnabled(rule, it) })
            }
        }
    }
}

@Composable
private fun UpdateCard(model: DeviceViewModel, release: Release) {
    val links = LocalUriHandler.current
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Longarm ${release.version} is out", style = MaterialTheme.typography.titleMedium)
            Text(
                "Download it and open the file to update. Your devices and settings stay.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ model.skipUpdate() }) { Text("Skip this version") }
                TextButton({ links.openUri(release.page) }) { Text("What's new") }
                Box(Modifier.weight(1f))
                Button({ links.openUri(release.apk ?: release.page) }) { Text("Download") }
            }
        }
    }
}
