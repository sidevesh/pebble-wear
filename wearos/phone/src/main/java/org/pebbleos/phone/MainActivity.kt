package org.pebbleos.phone

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.fragment.app.FragmentActivity
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.wearable.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.pebbleos.bridge.WatchOptions
import org.pebbleos.bridge.ui.Ui
import org.pebbleos.phone.PhoneUi.*
import rikka.shizuku.Shizuku

class MainActivity : FragmentActivity() {
    private lateinit var body: LinearLayout
    private lateinit var root: LinearLayout
    private var status: TextView? = null
    private var connection: TextView? = null
    private var message = ""
    private var page = "Overview"
    private var findingWatch = false
    private var updatingWatch = false
    private var watchOptions: DataMap? = null
    private var waitingForShizuku = false
    private var registeringWatch = false
    private val shizukuPermissionRequest = 43
    private val pebblePackage = PebbleRegistrationService.PEBBLE_PACKAGE
    private val pebbleSetupGuide = "https://developer.repebble.com/guides/tools-and-resources/testing-with-the-mobile-app/"
    private val shizukuSetupGuide = "https://shizuku.rikka.app/guide/setup/#start-via-wireless-debugging"
    private val prefs by lazy { getSharedPreferences("bridge", 0) }
    private fun report(value: String?) {
        message = value ?: "Please try again."
        status?.apply { text = message; visibility = View.VISIBLE }
    }
    private val setup = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) finishRegistration()
        else if (page == "Setup") report("You can try connecting again when you’re ready.")
    }
    private val permissions = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        when {
            granted.isEmpty() -> report("Health access is off. You can grant it whenever you’re ready.")
            HealthSync.selectedSource(this) != null -> sync()
            else -> chooseSource(automatic = true)
        }
    }
    private val bridgeChanges = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "relayStatus") connection?.text = connectionStatus()
        if (key == "linked") {
            if (isLinked() && page in listOf("Setup", "Shizuku", "Computer")) {
                navigate("Overview")
            } else if (page == "Overview") {
                render()
            }
        }
    }
    private val shizukuReady = Shizuku.OnBinderReceivedListener {
        if (page == "Shizuku") render()
    }
    private val shizukuDisconnected = Shizuku.OnBinderDeadListener {
        waitingForShizuku = false
        if (page == "Shizuku") render()
    }
    private val shizukuPermission = Shizuku.OnRequestPermissionResultListener { request, grant ->
        if (request == shizukuPermissionRequest && waitingForShizuku) {
            waitingForShizuku = false
            if (page == "Shizuku") {
                if (grant == PackageManager.PERMISSION_GRANTED) registerThroughShizuku()
                else report("Access was declined. You can allow Pebble Wear in Shizuku’s authorized apps.")
            }
        }
    }
    override fun onResume() {
        super.onResume(); prefs.registerOnSharedPreferenceChangeListener(bridgeChanges)
        RelayService.restoreIfEnabled(this)
        connection?.text = connectionStatus()
        if (page in listOf("Overview", "Setup", "Shizuku", "Computer")) render()
        if (page == "Shizuku" && waitingForShizuku && Shizuku.pingBinder() &&
            runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        ) {
            waitingForShizuku = false
            registerThroughShizuku()
        }
    }
    override fun onPause() { prefs.unregisterOnSharedPreferenceChangeListener(bridgeChanges); super.onPause() }
    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(shizukuReady)
        Shizuku.removeBinderDeadListener(shizukuDisconnected)
        Shizuku.removeRequestPermissionResultListener(shizukuPermission)
        super.onDestroy()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page", page)
        outState.putString("message", message)
        super.onSaveInstanceState(outState)
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        page = (state?.getString("page") ?: intent.getStringExtra("page"))
            ?.takeUnless { it == "Apps" } ?: "Overview"
        message = state?.getString("message") ?: message
        root = Ui.column(this).apply { setBackgroundColor(getColor(PAPER)) }
        setContentView(root)
        Ui.insets(this, root)
        render()
        Shizuku.addBinderReceivedListener(shizukuReady)
        Shizuku.addBinderDeadListener(shizukuDisconnected)
        Shizuku.addRequestPermissionResultListener(shizukuPermission)
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when (page) {
                    "Overview" -> finish()
                    "Computer" -> navigate("Shizuku")
                    "Shizuku" -> navigate("Setup")
                    "About", "Watch" -> navigate("Settings")
                    else -> navigate("Overview")
                }
            }
        })
        if (page == "Watch") updateWatch()
    }
    private fun render() {
        root.removeAllViews()
        status = null
        connection = null
        val back = when (page) {
            "Computer" -> "Shizuku"
            "Shizuku" -> "Setup"
            "Setup" -> "Overview"
            "Watch", "About" -> "Settings"
            else -> null
        }
        root.addView(topBar(back))
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
        }
        body = Ui.column(this).apply { setPadding(dp(context, 20), dp(context, 12), dp(context, 20), dp(context, 24)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val heading = when (page) {
            "Health" -> "Health history"
            "Settings" -> "Settings"
            "About" -> "About Pebble Wear"
            "Setup" -> "Set up your watch"
            "Shizuku" -> "Connect to Pebble"
            "Computer" -> "Set up with a computer"
            "Watch" -> "Watch behavior"
            else -> null
        }
        if (heading != null) add(body, title(this, heading, 33, INK), 10)
        status = text(this, message, 14, INK).apply {
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
            background = surface(context, MINT, 14, 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
        }
        add(body, status, 10)
        when (page) {
            "Setup" -> setupSteps()
            "Shizuku" -> shizukuSetup()
            "Computer" -> computerSetup()
            "Health" -> health()
            "Settings" -> settings()
            "Watch" -> watchSettings()
            "About" -> about()
            else -> overview()
        }
        if (back != null) return
        root.addView(View(this).apply { setBackgroundColor(getColor(LINE)) }, LinearLayout.LayoutParams(-1, dp(this, 1)))
        val nav = LinearLayout(this).apply { setPadding(dp(context, 12), dp(context, 4), dp(context, 12), dp(context, 2)) }
        val tabs = listOf(
            Triple("Overview", "Watch", R.drawable.nav_watch),
            Triple("Health", "Health", R.drawable.nav_health),
            Triple("Settings", "Settings", R.drawable.nav_settings),
        )
        for ((destination, label, glyph) in tabs) {
            nav.addView(tab(this, label, glyph, destination == page) { navigate(destination) }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(nav)
    }

    private fun topBar(back: String?) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPaddingRelative(dp(context, 20), dp(context, 5), dp(context, 20), dp(context, 5))
        minimumHeight = dp(context, 54)
        if (back == null) {
            addView(ImageView(context).apply { setImageResource(R.mipmap.ic_launcher) }, LinearLayout.LayoutParams(dp(context, 36), dp(context, 36)))
        } else {
            addView(icon(context, R.drawable.arrow_back, FOREST).apply {
                val inset = dp(context, 10)
                setPadding(inset, inset, inset, inset)
                background = tap(context, PAPER, 14, 0)
                contentDescription = "Back"
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                setOnClickListener { navigate(back) }
            }, LinearLayout.LayoutParams(dp(context, 44), dp(context, 44)))
        }
        addView(title(context, "Pebble Wear", 18, INK), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(context, 10) })
    }

    private fun action(label: String, primary: Boolean = false, fn: () -> Unit) {
        add(body, button(this, label, if (primary) FOREST else SURFACE, if (primary) ON_PRIMARY else FOREST, if (primary) 0 else LINE, fn), 10)
    }
    private fun row(name: String, detail: String = "", fn: (() -> Unit)? = null) {
        add(body, PhoneUi.row(this, name, detail, fn?.let { Runnable { it() } }), 8)
    }
    private fun section(label: String) {
        Ui.gap(body, 12)
        add(body, title(this, label, 17, INK), 8)
    }
    private fun copy(value: String) { add(body, text(this, value, 16, MUTED), 16) }
    private fun navigate(next: String) {
        page = next
        message = ""
        if (next == "Watch") watchOptions = null
        render()
        if (next == "Watch") updateWatch()
    }
    private fun isLinked() = prefs.getBoolean("relay", false) && prefs.getBoolean("linked", false)
    private fun connectionStatus() = if (prefs.getBoolean("relay", false))
        prefs.getString("relayStatus", "Getting your phone ready…") ?: "Getting your phone ready…"
        else "Phone connection is off"
    private fun overview() {
        val linked = isLinked()
        val hasWatch = prefs.contains("watch")
        val watchName = prefs.getString("watchName", null).orEmpty()
        val hero = panel(this, HERO, 28, 19)
        val pairing = if (linked) "Connected" else if (hasWatch && prefs.getBoolean("pebbleAdded", false)) "Ready to finish" else "Phone setup"
        hero.addView(title(this, pairing, 13, LIME))

        val banner = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val bannerText = Ui.column(this)
        add(bannerText, title(this, if (linked) watchName.ifBlank { "Your watch" } else "Your watch", 34, HERO_INK), 4)
        connection = text(this, when {
            linked -> "Manage your Pebble from this phone."
            hasWatch -> connectionStatus()
            else -> "Connect for apps, notifications and health history."
        }, 15, HERO_DETAIL)
        bannerText.addView(connection)
        banner.addView(bannerText, LinearLayout.LayoutParams(0, -2, 1f))
        banner.addView(ImageView(this).apply {
            setImageResource(R.drawable.watch_hero)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(this, 96), dp(this, 110)).apply { marginStart = dp(this@MainActivity, 8) })
        add(hero, banner, 12)
        val label = if (linked) "Open Pebble app" else if (hasWatch) "Continue setup" else "Set up my watch"
        hero.addView(button(this, label, LIME, ON_LIME, 0) { if (linked) openPebble() else navigate("Setup") })
        add(body, hero, 12)

        row("Health history", "Bring in activity and sleep from Health Connect.") { navigate("Health") }
        if (!linked) {
            row("Use without a phone", "Open Pebble Wear on your watch to use PebbleOS on its own.")
        }
    }

    private fun setupSteps() {
        val watchName = prefs.getString("watchName", null) ?: "Your Wear OS watch"
        val step = when {
            !prefs.contains("watch") -> 0
            !prefs.getBoolean("relay", false) -> 1
            !pebbleInstalled() -> 2
            !prefs.getBoolean("pebbleAdded", false) -> 3
            else -> 4
        }
        val steps = listOf("Find your watch", "Turn on the connection", "Get the Pebble app", "Add the watch to Pebble", "Finish in Pebble")
        val detail = when (step) {
            0 -> "Pair your watch as usual. Open Pebble Wear on it and keep it nearby."
            1 -> "$watchName is selected. Turn on the connection to link it to this phone."
            2 -> "Install the official Pebble app on this phone, then return here."
            3 -> "Add your watch to the official Pebble app to use your account and app library."
            else -> "In Pebble, open Devices and select Pebble Wear or QEMU 1, depending on your Pebble app version."
        }
        val feature = panel(this, MINT, 23, 18)
        add(feature, title(this, "Step ${step + 1} of ${steps.size}", 13, FOREST), 7)
        add(feature, title(this, steps[step], 23, INK), 5)
        feature.addView(text(this, detail, 15, MUTED))
        add(body, feature, 16)
        when (step) {
            0 -> action(if (findingWatch) "Looking for your watch…" else "Find my watch", true, ::chooseWatch)
            1 -> action("Turn on connection", true) { setPhoneConnection(true) }
            2 -> action("Get Pebble", true, ::openPebble)
            3 -> action("Add watch to Pebble", true, ::setupPebble)
            else -> action("Open Pebble app", true, ::openPebble)
        }
        if (step > 0) {
            section("Your setup")
            row(watchName, "Selected watch", ::chooseWatch)
        } else {
            section("Need help?")
            row("Pair a Wear OS watch", "Open the Wear OS pairing guide.") { openLink("https://support.google.com/wearos/answer/6056630") }
        }
        if (step >= 2) {
            val panel = panel(this, SURFACE, 19, 16)
            panel.addView(title(this, "Connection", 16, INK))
            connection = text(this, connectionStatus(), 14, MUTED)
            panel.addView(connection)
            add(body, panel, 8)
        }
        if (step == 4) row("Add the watch again", "Use this if you removed it from Pebble.", ::setupPebble)
    }

    private fun shizukuSetup() {
        if (!hasPebbleReceiver()) {
            copy("Update the official Pebble app to a version that can add an emulated watch.")
            action("Get the Pebble app", true) { openLink("https://repebble.com/app") }
            return
        }
        val manager = packageManager.getLaunchIntentForPackage(ShizukuRegistration.MANAGER_PACKAGE)
        val version = shizukuVersion()
        when {
            version >= ShizukuRegistration.MIN_VERSION -> {
                copy("Keep Pebble open on your watch. Shizuku will add it to the official Pebble app once.")
                action(if (registeringWatch) "Adding your watch…" else "Connect with Shizuku", true, ::connectWithShizuku)
            }
            version > 0 -> {
                copy("Update Shizuku to version 13 or later, then return here.")
                action("Get Shizuku", true) { openLink("https://shizuku.rikka.app/download/") }
            }
            manager == null -> {
                copy(if (Build.VERSION.SDK_INT >= 30) {
                    "Install Shizuku to finish setup on this phone. Open it and choose Start via wireless debugging."
                } else {
                    "Starting Shizuku on this phone requires a computer or root access."
                })
                action("Get Shizuku", true) { openLink("https://shizuku.rikka.app/download/") }
            }
            else -> {
                copy(if (Build.VERSION.SDK_INT >= 30) {
                    "Open Shizuku, start it via Wireless debugging, then return here."
                } else {
                    "Start Shizuku and return here. This Android version requires a computer or root access to start it."
                })
                action("Open Shizuku", true) { startActivity(manager) }
            }
        }
        if (version < ShizukuRegistration.MIN_VERSION && Build.VERSION.SDK_INT >= 30) {
            row("How to start Shizuku", "Pair and start it using Wireless debugging on this phone.") { openLink(shizukuSetupGuide) }
        }
        section("Other setup methods")
        row("Use a computer", "Register the watch with Android debugging.") { navigate("Computer") }
    }

    private fun computerSetup() {
        copy("Connect this phone to your computer and follow the setup guide. Keep Pebble open on your watch.")
        action("Open setup guide", true) { openLink(pebbleSetupGuide) }
        action("I’ve added the watch", false, ::finishRegistration)
        section("Advanced")
        row("Copy setup command", "For a computer already set up with Android debugging.") {
            getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("Pebble setup", PebbleRegistrationService.computerCommand()))
            report("Setup command copied.")
        }
    }
    private fun health() {
        val available = HealthConnectClient.getSdkStatus(this) == HealthConnectClient.SDK_AVAILABLE
        val source = HealthSync.selectedSource(this)
        copy("Show the steps, sleep, and workouts your health app has already recorded.")
        if (!available) {
            row("Health Connect is needed", "Install or update Health Connect to import history.")
            action("Get Health Connect", true) { openLink("https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata") }
        } else if (source == null) {
            copy("Choose one source when several apps have recorded the same activity.")
            action("Set up health history", true, ::grantHealth)
        } else {
            row("Health data source", providerName(source)) { chooseSource() }
            action("Sync history now", true, ::sync)
            row("Manage health access", "Choose which measurements Pebble can read.", ::grantHealth)
        }
        if (available && source != null) {
            section("Sync settings")
            row("Allow background sync", "Import history without opening the phone app.", ::backgroundHealth)
        }
        section("Permissions & privacy")
        if (prefs.contains("watch")) {
            row("On-watch measurements", "Review activity and heart-rate permissions on the watch.", ::reviewWatchPermissions)
        }
        row("How health data is used", "See what the app reads and where it goes.") {
            startActivity(Intent(this, HealthRationaleActivity::class.java))
        }
        row("Pebble’s Health Connect export", "If you use this virtual watch only, keep export off in the official Pebble app.", ::openPebble)
        if (prefs.contains("watch")) {
            row("Clear watch health cache", "Remove measurements stored by Pebble Wear on this watch.") {
                confirmWatchAction("Clear watch health cache?", "This clears measurements stored by Pebble Wear on the watch. Your health provider keeps its original records.", "clearHealth", "Watch health cache cleared.")
            }
        }
        if (source != null) {
            row("Clear imported history", "Remove the history shared from this phone.") {
                AlertDialog.Builder(this).setTitle("Clear imported history?")
                    .setMessage("Your health provider keeps its original records.")
                    .setNegativeButton("Keep", null)
                    .setPositiveButton("Clear") { _, _ ->
                        lifecycleScope.launch {
                            try { HealthSync.clear(this@MainActivity); report("Imported history cleared.") }
                            catch (error: Exception) { report(error.message) }
                        }
                    }.show()
            }
        }
    }
    private fun settings() {
        val watchName = prefs.getString("watchName", null)
        row(if (watchName == null) "Set up a watch" else "Selected watch", watchName ?: "Connect your Wear OS watch to this phone.") {
            if (watchName == null) navigate("Setup") else chooseWatch()
        }
        if (prefs.contains("watch")) {
            val relay = prefs.getBoolean("relay", false)
            add(body, toggle(this, "Phone connection", if (relay) "On" else "Off", relay) { setPhoneConnection(!relay) }, 8)
        }
        row("Watch behavior", "Display smoothness and what runs with the screen off.") { navigate("Watch") }
        section("Help")
        if (watchName != null) row("Pebble connection setup", "Review the steps for linking the official Pebble app.") { navigate("Setup") }
        if (prefs.getBoolean("pebbleAdded", false)) {
            row("Name in Pebble", "In Devices, use Rename in the watch’s menu.", ::openPebble)
        }
        row("About Pebble Wear", "Version and compatibility.") { navigate("About") }
    }
    private fun watchSettings() {
        val options = watchOptions
        if (!prefs.contains("watch")) {
            copy("Connect a watch first to change its display or battery settings.")
            action("Find my watch", true) { navigate("Setup") }
            return
        }
        if (options == null) {
            action("Refresh watch settings", true) { updateWatch() }
            return
        }
        val labels = arrayOf("Battery saver · up to 10 fps", "Balanced · up to 30 fps", "Smooth · up to 60 fps")
        val modes = arrayOf("saver", "balanced", "smooth")
        val index = modes.indexOf(options.getString(WatchOptions.DISPLAY, WatchOptions.DEFAULT_DISPLAY)).coerceAtLeast(0)
        row("Display smoothness", labels[index]) {
            AlertDialog.Builder(this).setTitle("Display smoothness")
                .setSingleChoiceItems(labels, index) { dialog, checked ->
                    dialog.dismiss()
                    updateWatch(WatchOptions.DISPLAY, "Display setting saved.") {
                        putString(WatchOptions.DISPLAY, modes[checked])
                    }
                }.setNegativeButton("Cancel", null).show()
        }
        val keepRunning = options.getBoolean(WatchOptions.KEEP_RUNNING)
        add(body, toggle(this, "Keep apps running with screen off", if (keepRunning) "Timers stay active and use more battery." else "Pebble returns to its watch face and sleeps when idle.", keepRunning) {
            updateWatch(WatchOptions.KEEP_RUNNING, if (keepRunning) "Pebble can now sleep." else "This takes effect when you next open Pebble on the watch.") {
                putBoolean(WatchOptions.KEEP_RUNNING, !keepRunning)
            }
        }, 8)
        section("Session & recovery")
        row("Pause Pebble session", "Resume by opening Pebble on the watch.") { updateWatch("pause", "Session paused. Open Pebble on the watch to resume.") }
        row("Stop background app", "End the current Pebble background worker.") { updateWatch("stopWorker", "Background app stop requested.") }
        row("Restart Pebble safely", "Return to Pebble’s home screen.") {
            confirmWatchAction("Restart Pebble safely?", "Pebble opens at its home screen. The last app and background worker won’t reopen.", "restart", "Restart requested.")
        }
        row("Watch permissions", "Review sensor, notification, and alarm access on the watch.", ::reviewWatchPermissions)
    }

    private fun reviewWatchPermissions() {
        updateWatch(WatchOptions.REVIEW_PERMISSIONS, "Open Pebble on the watch to review access.")
    }

    private fun confirmWatchAction(title: String, detail: String, command: String, success: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(detail).setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ -> updateWatch(command, success) }.show()
    }

    private suspend fun watchRequest(node: String, command: String, configure: DataMap.() -> Unit = {}): DataMap {
        val request = DataMap().apply {
            putString(WatchOptions.COMMAND, command)
            configure()
        }
        val reply = Wearable.getMessageClient(this).sendRequest(node, WatchOptions.PATH, request.toByteArray()).await()
        return DataMap.fromByteArray(reply)
    }

    private fun updateWatch(command: String = "read", success: String? = null, configure: DataMap.() -> Unit = {}) {
        val node = prefs.getString("watch", null) ?: run { report("Choose a watch first."); return }
        runWatchTask {
            val result = watchRequest(node, command, configure)
            if (node != prefs.getString("watch", null)) return@runWatchTask
            watchOptions = result
            message = success.orEmpty()
            render()
        }
    }

    private fun runWatchTask(task: suspend () -> Unit) {
        if (updatingWatch) return
        updatingWatch = true
        report("Contacting your watch…")
        lifecycleScope.launch {
            try {
                withTimeout(15000) { task() }
            } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
                report("The watch didn’t respond. Open Pebble on the watch and try again.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                report("Couldn’t update the watch. Check the connection and install matching Pebble Wear versions.")
            } finally {
                updatingWatch = false
            }
        }
    }

    private fun setPhoneConnection(enabled: Boolean) {
        val node = prefs.getString("watch", null) ?: return
        if (updatingWatch) return
        if (!enabled) {
            if (!toggleBridge(false)) return
            render()
        }
        runWatchTask {
            val capabilities = Wearable.getCapabilityClient(this).getAllCapabilities(CapabilityClient.FILTER_REACHABLE).await()
            val configurable = capabilities[WatchOptions.CAPABILITY]?.nodes?.any { it.id == node } == true
            val legacy = capabilities["pebble_firmware"]?.nodes?.any { it.id == node } == true
            if (configurable) {
                watchRequest(node, WatchOptions.CONNECTION) { putBoolean(WatchOptions.CONNECTION, enabled) }
            } else if (!legacy) {
                report(if (enabled) "Open Pebble on your watch and try again." else "Phone connection is off. The watch is out of reach.")
                return@runWatchTask
            }
            if (enabled) toggleBridge(true) else report("Phone connection turned off.")
            render()
        }
    }
    private fun about() {
        row("Version", BuildConfig.VERSION_NAME)
        row("Using your watchface", "Open Pebble on your watch to see your Pebble face. When you leave the app, Wear OS returns to your system watchface.")
        row("App compatibility", "Choose apps that support your Pebble watch model. Apps with settings or a phone component need the official Pebble app.")
    }
    private fun toggleBridge(value: Boolean): Boolean {
        if (value && com.google.android.gms.common.GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this) != com.google.android.gms.common.ConnectionResult.SUCCESS) {
            report("Check that your watch is paired and Google Play services is up to date."); return false
        }
        return try {
            RelayService.enable(this, value)
            report(if (value) "Phone connection turned on." else "Phone connection turned off.")
            true
        } catch (error: IllegalStateException) {
            report("The phone connection could not start. Keep Pebble Wear open and try again.")
            false
        } catch (error: SecurityException) {
            report("The phone connection could not start. Check app permissions and try again.")
            false
        }
    }
    private fun chooseWatch() {
        if (findingWatch || updatingWatch) return
        findingWatch = true
        val origin = page
        report("Looking for your watch…")
        lifecycleScope.launch {
            try {
                val nodes = withTimeout(8000) {
                    val capabilities = Wearable.getCapabilityClient(this@MainActivity)
                        .getAllCapabilities(CapabilityClient.FILTER_REACHABLE).await()
                    (capabilities[WatchOptions.CAPABILITY]?.nodes.orEmpty() + capabilities["pebble_firmware"]?.nodes.orEmpty())
                        .distinctBy { it.id }.sortedBy { it.displayName }
                }
                if (page != origin) return@launch
                when (nodes.size) {
                    0 -> report("We couldn’t find your watch. Open Pebble Wear on the watch and keep it nearby.")
                    1 -> selectWatch(nodes.first())
                    else -> {
                        report("Choose the watch you want to use.")
                        AlertDialog.Builder(this@MainActivity).setTitle("Choose your watch")
                            .setItems(nodes.map { it.displayName }.toTypedArray()) { _, i -> selectWatch(nodes[i]) }
                            .setNegativeButton("Cancel", null).show()
                    }
                }
            } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
                if (page == origin) report("The watch didn’t respond. Keep it nearby and try again.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (page == origin) report("Couldn’t search for your watch. Check Wear OS pairing and Google Play services.")
            } finally { findingWatch = false }
        }
    }
    private fun selectWatch(node: Node) {
        val previous = prefs.getString("watch", null)
        if (previous != null && previous != node.id && prefs.getBoolean("relay", false)) toggleBridge(false)
        prefs.edit().putString("watch", node.id).putString("watchName", node.displayName).apply()
        navigate("Setup")
    }
    private fun finishRegistration() {
        prefs.edit().putBoolean("pebbleAdded", true).apply()
        navigate(if (isLinked()) "Overview" else "Setup")
    }
    private fun pebbleInstalled() = packageManager.getLaunchIntentForPackage(pebblePackage) != null
    private fun openPebble() {
        val launch = packageManager.getLaunchIntentForPackage(pebblePackage)
        if (launch == null) openLink("https://repebble.com/app") else startActivity(launch)
    }
    private fun openLink(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (_: android.content.ActivityNotFoundException) { report("Open this address in a browser: $url") }
    }
    private fun setupPebble() {
        val patchedSetup = Intent().setClassName(pebblePackage, "$pebblePackage.debug.WearSetupActivity")
        if (packageManager.resolveActivity(patchedSetup, 0) == null) {
            navigate("Shizuku")
            return
        }
        try { setup.launch(patchedSetup) }
        catch (_: android.content.ActivityNotFoundException) { navigate("Shizuku") }
        catch (_: SecurityException) { navigate("Shizuku") }
    }
    private fun hasPebbleReceiver(): Boolean = try {
        val receiver = packageManager.getReceiverInfo(PebbleRegistrationService.RECEIVER, 0)
        receiver.enabled && receiver.exported
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }
    private fun shizukuVersion(): Int = if (Shizuku.pingBinder()) {
        runCatching { Shizuku.getVersion() }.getOrDefault(0)
    } else 0

    private fun connectWithShizuku() {
        if (registeringWatch) return
        if (shizukuVersion() < ShizukuRegistration.MIN_VERSION) {
            render()
            return
        }
        try {
            when {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> {
                    waitingForShizuku = false
                    registerThroughShizuku()
                }
                Shizuku.shouldShowRequestPermissionRationale() ->
                    report("Allow Pebble Wear in Shizuku’s authorized apps, then try again.")
                else -> {
                    waitingForShizuku = true
                    Shizuku.requestPermission(shizukuPermissionRequest)
                }
            }
        } catch (_: RuntimeException) {
            waitingForShizuku = false
            report("Open Shizuku, check that it’s running, and try again.")
        }
    }

    private fun registerThroughShizuku() {
        if (registeringWatch || !hasPebbleReceiver()) return
        if (!prefs.contains("watch") || !prefs.getBoolean("relay", false)) {
            navigate("Setup")
            report("Choose your watch and turn on the phone connection first.")
            return
        }
        registeringWatch = true
        report("Adding your watch to Pebble…")
        lifecycleScope.launch {
            try {
                val bridgeReady = RelayService.restoreIfEnabled(this@MainActivity) && withTimeoutOrNull(5000) {
                    while (!RelayService.isListening()) delay(50)
                    true
                } == true
                if (!bridgeReady) {
                    if (page == "Shizuku") report("The phone connection couldn’t start. Turn it off and on in Settings, then try again.")
                    return@launch
                }
                val sent = ShizukuRegistration.addWatch()
                if (sent) {
                    if (page == "Shizuku") finishRegistration()
                    else prefs.edit().putBoolean("pebbleAdded", true).apply()
                } else if (page == "Shizuku") {
                    report("Pebble couldn’t receive the setup request. Check Shizuku and try again.")
                }
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                if (page == "Shizuku") report("Shizuku took too long to respond. Check that it’s running and try again.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("PebbleRegistration", "Shizuku registration failed", error)
                if (page == "Shizuku") report("Couldn’t add the watch. Check Pebble Wear’s access in Shizuku and try again.")
            } finally {
                registeringWatch = false
            }
        }
    }
    private fun grantHealth() {
        if (HealthConnectClient.getSdkStatus(this) != HealthConnectClient.SDK_AVAILABLE) { report("Install or update Health Connect, then grant access here."); return }
        try { permissions.launch(HealthSync.permissions) }
        catch (error: android.content.ActivityNotFoundException) { report("Health Connect permission screen unavailable. Install or update Health Connect.") }
        catch (error: SecurityException) { report("Health access is unavailable. Check Health Connect permissions.") }
    }
    private fun chooseSource(automatic: Boolean = false) {
        lifecycleScope.launch {
            try {
                val sources = HealthSync.sources(this@MainActivity).toTypedArray()
                when {
                    sources.isEmpty() -> report("No supported records found. Allow a health app such as Samsung Health to share data with Health Connect.")
                    automatic && sources.size == 1 -> selectHealthSource(sources.single())
                    else -> AlertDialog.Builder(this@MainActivity)
                        .setTitle(if (sources.size == 1) "Health data source" else "Choose one app to avoid duplicates")
                        .setItems(sources.map(::providerName).toTypedArray()) { _, index ->
                            lifecycleScope.launch {
                                try { selectHealthSource(sources[index]) }
                                catch (cancelled: CancellationException) { throw cancelled }
                                catch (_: Exception) { report("Couldn’t change the health data source. Try again.") }
                            }
                        }.setNegativeButton("Cancel", null).show()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) { report("Health Connect unavailable. Install or update it, then grant access.") }
        }
    }
    private suspend fun selectHealthSource(source: String) {
        if (source != HealthSync.selectedSource(this)) {
            HealthSync.clear(this)
            prefs.edit().putString("source", source).apply()
        }
        render()
        sync()
    }
    private fun providerName(packageName: String): String = when (packageName) {
        "com.sec.android.app.shealth" -> "Samsung Health"
        "com.google.android.apps.fitness" -> "Google Fit"
        "com.fitbit.FitbitMobile" -> "Fitbit"
        else -> try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            packageName
        }
    }
    private fun backgroundHealth() {
        try {
            val features = HealthConnectClient.getOrCreate(this).features
            if (features.getFeatureStatus(androidx.health.connect.client.HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) == androidx.health.connect.client.HealthConnectFeatures.FEATURE_STATUS_AVAILABLE)
                permissions.launch(setOf("android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"))
            else report("Background health reads unavailable. You can still sync manually.")
        } catch (error: Exception) { report("Health Connect unavailable. Install or update it to enable background sync.") }
    }
    private fun sync() {
        report("Syncing measured health history…")
        lifecycleScope.launch {
            try { report(HealthSync.sync(this@MainActivity, true)); HealthSync.schedule(this@MainActivity) }
            catch (error: Exception) { report("Sync unavailable. ${error.message}") }
        }
    }
}
