package org.pebbleos.phone

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import androidx.fragment.app.FragmentActivity
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.wearable.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import org.pebbleos.bridge.ui.Ui

class MainActivity : FragmentActivity() {
    private lateinit var body: LinearLayout
    private lateinit var root: LinearLayout
    private var status: TextView? = null
    private var connection: TextView? = null
    private var transfers: TextView? = null
    private var message = ""
    private var queueText = "No transfers waiting."
    private var page = "Overview"
    private var findingWatch = false
    private val pebblePackage = "coredevices.coreapp"
    private val pebbleSetupGuide = "https://developer.repebble.com/guides/tools-and-resources/testing-with-the-mobile-app/"
    private val prefs by lazy { getSharedPreferences("bridge", 0) }
    private fun report(value: String?) {
        message = value ?: "Please try again."
        status?.apply { text = message; visibility = android.view.View.VISIBLE }
    }
    private val pbw = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch {
            try { Transfers.queue(this@MainActivity, uri); report("App queued. Delivery resumes when your selected watch is reachable.") }
            catch (error: Exception) { report(error.message) }
        }
    }
    private val officialPbw = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/octet-stream")
                    .setPackage("coredevices.coreapp").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                report("Continue installation in the Pebble app. Its phone-side JavaScript and configuration stay there.")
            } catch (error: android.content.ActivityNotFoundException) { report("Install the official Pebble app, connect your watch, then try again.") }
            catch (error: SecurityException) { report("The Pebble app could not read that file. Choose it again from a document provider.") }
        }
    }
    private val setup = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) finishRegistration()
        else report("You can try connecting again when you’re ready.")
    }
    private val permissions = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { sync() }
    private val bridgeChanges = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "relayStatus") connection?.text = connectionStatus()
        if (key == "linked" && isLinked() && page in listOf("Overview", "Setup", "Computer")) {
            page = "Overview"
            message = ""
            render()
        }
    }
    override fun onResume() {
        super.onResume(); prefs.registerOnSharedPreferenceChangeListener(bridgeChanges)
        connection?.text = connectionStatus()
        if (page == "Setup" || page == "Computer") render()
    }
    override fun onPause() { prefs.unregisterOnSharedPreferenceChangeListener(bridgeChanges); super.onPause() }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page", page)
        outState.putString("message", message)
        super.onSaveInstanceState(outState)
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        page = state?.getString("page") ?: intent.getStringExtra("page") ?: "Overview"
        message = state?.getString("message") ?: message
        root = Ui.column(this).apply { setBackgroundColor(Ui.BG) }
        setContentView(root); Ui.insets(this, root)
        androidx.work.WorkManager.getInstance(this).getWorkInfosByTagLiveData("pbw-transfer").observe(this) { jobs ->
            Transfers.clean(this, jobs)
            queueText = jobs.filter { !it.state.isFinished }.joinToString("\n") { "${it.state}: ${it.progress.getString("status") ?: "Waiting for watch"}" }.ifEmpty { "No transfers waiting." }
            transfers?.text = queueText
        }
        render()
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when (page) {
                    "Overview" -> finish()
                    "Computer" -> navigate("Setup")
                    "About" -> navigate("Settings")
                    else -> navigate("Overview")
                }
            }
        })
    }
    private fun render() {
        root.removeAllViews(); status = null; connection = null; transfers = null
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        body = Ui.column(this).apply { setPadding(Ui.dp(context, 24f), Ui.dp(context, 20f), Ui.dp(context, 24f), Ui.dp(context, 24f)) }
        scroll.addView(body); root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val brand = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        brand.addView(ImageView(this).apply { setImageResource(org.pebbleos.phone.R.drawable.ic_pebble) }, LinearLayout.LayoutParams(Ui.dp(this, 44f), Ui.dp(this, 44f)))
        brand.addView(Ui.label(this, "PEBBLE WEAR")); Ui.add(body, brand)
        Ui.add(body, Ui.title(this, when (page) {
            "Apps" -> "Apps & watchfaces"; "Health" -> "Health"; "Settings" -> "Settings"; "About" -> "About Pebble Wear"
            "Setup" -> "Set up your watch"; "Computer" -> "Finish on a computer"; else -> "Your Pebble"
        }, 30))
        status = Ui.text(this, message, 14, Ui.MUTED).apply {
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = if (message.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
        }
        Ui.add(body, status)
        when (page) {
            "Setup" -> setupSteps()
            "Computer" -> computerSetup()
            "Apps" -> apps()
            "Health" -> health()
            "Settings" -> settings()
            "About" -> about()
            else -> overview()
        }
        if (page == "Setup" || page == "Computer") return
        val nav = LinearLayout(this).apply { setPadding(Ui.dp(context, 12f), Ui.dp(context, 10f), Ui.dp(context, 12f), Ui.dp(context, 10f)); setBackgroundColor(Ui.BG) }
        for (tab in listOf("Overview", "Apps", "Health", "Settings")) {
            val selected = tab == page || (tab == "Settings" && page == "About")
            val b = Ui.button(this, tab, selected) { navigate(tab) }.apply { textSize = 12f; setPadding(0, Ui.dp(context, 14f), 0, Ui.dp(context, 14f)) }
            nav.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(this@MainActivity, 4f) })
        }
        root.addView(nav)
    }
    private fun action(label: String, primary: Boolean = false, fn: () -> Unit) { Ui.add(body, Ui.button(this, label, primary, fn)) }
    private fun row(title: String, detail: String, fn: (() -> Unit)? = null) { Ui.add(body, Ui.row(this, title, detail, fn)) }
    private fun copy(value: String) { Ui.add(body, Ui.text(this, value, 16, Ui.MUTED)) }
    private fun navigate(next: String) { page = next; message = ""; render() }
    private fun isLinked() = prefs.getBoolean("relay", false) && prefs.getBoolean("linked", false)
    private fun connectionStatus() = if (prefs.getBoolean("relay", false))
        prefs.getString("relayStatus", "Getting your phone ready…") ?: "Getting your phone ready…"
        else "Phone connection is off"
    private fun connectionCard() {
        val card = Ui.card(this)
        connection = Ui.title(this, connectionStatus(), 20)
        card.addView(connection)
        Ui.add(body, card)
    }
    private fun overview() {
        if (prefs.contains("watch")) connectionCard()
        if (isLinked()) {
            action("Open Pebble", true, ::openPebble)
            row("Apps & watchfaces", "Find new favorites or install a file.") { navigate("Apps") }
            row("Health", "Bring in the measurements your watch already collects.") { navigate("Health") }
        } else {
            copy("Connect the Pebble app to get notifications, download apps and manage watchfaces.")
            action(if (prefs.contains("watch")) "Continue setup" else "Set up my watch", true) { navigate("Setup") }
            action("Use Pebble on the watch only") {
                AlertDialog.Builder(this).setTitle("You can start on your watch")
                    .setMessage("Open Pebble Wear on your watch and tap Open Pebble. Come back here whenever you want to connect your phone.")
                    .setPositiveButton("Got it", null).show()
            }
        }
    }

    private fun setupSteps() {
        if (!prefs.contains("watch")) {
            copy("First pair your Wear OS watch using the app it came with, such as Galaxy Wearable or Google Pixel Watch.")
            row("On your watch", "Open Pebble Wear, tap Connect phone, then turn on the phone connection.")
            action(if (findingWatch) "Looking for your watch…" else "Find my watch", true, ::chooseWatch)
            action("Help with Wear OS pairing") { openLink("https://support.google.com/wearos/answer/6056630") }
        } else {
            row("Watch selected", prefs.getString("watchName", "Your Wear OS watch") ?: "Your Wear OS watch") { chooseWatch() }
            connectionCard()
            when {
                !prefs.getBoolean("relay", false) -> action("Turn on phone connection", true) { if (toggleBridge(true)) render() }
                !pebbleInstalled() -> {
                    copy("Install the Pebble app on this phone. Return here after installing it.")
                    action("Get Pebble", true, ::openPebble)
                }
                prefs.getBoolean("pebbleAdded", false) -> {
                    copy("In Pebble, open Devices and tap the watch you added. The first connection may take about a minute.")
                    action("Open Pebble", true, ::openPebble)
                    action("Add the watch again", false, ::setupPebble)
                }
                else -> {
                    copy("Add this watch to Pebble. Depending on your version of Pebble, you may need a computer for this step.")
                    action("Add watch to Pebble", true, ::setupPebble)
                }
            }
        }
        action("Back to overview") { navigate("Overview") }
    }

    private fun computerSetup() {
        copy("The Pebble app needs a one-time setup from a computer. Connect this phone by USB and leave the phone connection on.")
        row("Use the setup helper", "Open the guide in your Pebble Wear download and follow Add the watch to the official Pebble app.")
        action("I’ve added the watch", true, ::finishRegistration)
        action("Copy setup command") {
            val command = "adb shell am broadcast -a coredevices.coreapp.ADD_QEMU_WATCH -n coredevices.coreapp/coredevices.coreapp.debug.QemuSetupReceiver --es host 127.0.0.1 --ei port 12344"
            getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("Pebble setup", command))
            report("Setup command copied.")
        }
        action("About this step") { openLink(pebbleSetupGuide) }
        action("Back to setup") { navigate("Setup") }
    }
    private fun apps() {
        action("Install with Pebble app", true) {
            try {
                packageManager.getApplicationInfo("coredevices.coreapp", 0)
                officialPbw.launch(arrayOf("*/*"))
            } catch (error: android.content.pm.PackageManager.NameNotFoundException) { report("Install the official Pebble app and connect your watch to use phone-side JavaScript and app configuration.") }
        }
        action("Send watch-only .pbw") { pbw.launch(arrayOf("*/*")) }
        val card = Ui.card(this); card.addView(Ui.label(this, "TRANSFER QUEUE")); Ui.gap(card, 12)
        transfers = Ui.text(this, queueText, 15, Ui.TEXT); card.addView(transfers); Ui.add(body, card)
        row("Resumes when connected", "Transfers are private, checksum-verified and resume from the last saved offset.")
        row("App compatibility", "Use the Pebble app for phone-side JavaScript and configuration. Direct transfers install watch payloads only, and reject phone-JS apps or incompatible platforms. The watch app runs ARM PebbleOS and Alloy together in a full system emulator.")
        action("Cancel pending transfers") { Transfers.cancel(this); report("Pending transfers cancelled.") }
    }
    private fun health() {
        val available = HealthConnectClient.getSdkStatus(this) == HealthConnectClient.SDK_AVAILABLE
        row(if (available) "Health Connect available" else "Health Connect needed", if (available) "Choose the provider you already use." else "Install or update Health Connect to import health history.")
        row("Selected provider", prefs.getString("source", null) ?: "Choose one provider to avoid counting data twice.") { chooseSource() }
        action("Grant health access", true) { grantHealth() }
        action("Sync health history now") { sync() }
        action("Allow background health sync") { backgroundHealth() }
        row("Your data stays with you", "Measured sleep, workouts, heart rate and daily totals are sent privately to your paired watch. Missing data stays unavailable.") { startActivity(Intent(this, HealthRationaleActivity::class.java)) }
        action("Clear imported history") {
            AlertDialog.Builder(this).setTitle("Clear imported history?").setMessage("Remove imported health data from the bridge and paired watch. Your original provider records are kept.")
                .setNegativeButton("Keep", null).setPositiveButton("Clear") { _, _ -> lifecycleScope.launch { try { HealthSync.clear(this@MainActivity); report("Imported history cleared.") } catch (error: Exception) { report(error.message) } } }.show()
        }
    }
    private fun settings() {
        row("Phone connection", if (prefs.getBoolean("relay", false)) "On · tap to turn off" else "Off · tap to turn on") { toggleBridge(!prefs.getBoolean("relay", false)); render() }
        row("Choose watch", "Use an available watch running Pebble Wear.") { chooseWatch() }
        row("Pebble setup", "Review the steps to connect your watch.") { navigate("Setup") }
        row("Health data use", "What is read, where it goes and how to revoke access.") { startActivity(Intent(this, HealthRationaleActivity::class.java)) }
        row("About & compatibility", "Version, supported behavior and current limits.") { page = "About"; render() }
    }
    private fun about() {
        val icon = ImageView(this).apply { setImageResource(org.pebbleos.phone.R.drawable.ic_pebble) }
        body.addView(icon, LinearLayout.LayoutParams(-1, Ui.dp(this, 116f))); Ui.gap(body, 20)
        row("Pebble Wear ${BuildConfig.VERSION_NAME}", "PebbleOS runs inside the Wear OS app.")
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
        if (findingWatch) return
        findingWatch = true
        val origin = page
        report("Looking for your watch…")
        lifecycleScope.launch {
            try {
                val nodes = withTimeout(8000) {
                    Wearable.getCapabilityClient(this@MainActivity)
                        .getCapability("pebble_firmware", CapabilityClient.FILTER_REACHABLE).await()
                        .nodes.sortedBy { it.displayName }
                }
                if (page != origin) return@launch
                when (nodes.size) {
                    0 -> report("We couldn’t find your watch. Keep it nearby and check that Connect phone is on.")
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
        navigate("Setup")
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
        try { setup.launch(Intent().setClassName(pebblePackage, "$pebblePackage.debug.WearSetupActivity")) }
        catch (_: android.content.ActivityNotFoundException) { navigate("Computer") }
        catch (_: SecurityException) { navigate("Computer") }
    }
    private fun grantHealth() {
        if (HealthConnectClient.getSdkStatus(this) != HealthConnectClient.SDK_AVAILABLE) { report("Install or update Health Connect, then grant access here."); return }
        try { permissions.launch(HealthSync.permissions) }
        catch (error: android.content.ActivityNotFoundException) { report("Health Connect permission screen unavailable. Install or update Health Connect.") }
        catch (error: SecurityException) { report("Health access is unavailable. Check Health Connect permissions.") }
    }
    private fun chooseSource() {
        lifecycleScope.launch {
            try {
                val sources = HealthSync.sources(this@MainActivity).toTypedArray()
                if (sources.isEmpty()) report("No permitted health records found. Grant access and record data with your provider first.")
                else AlertDialog.Builder(this@MainActivity).setTitle("Choose health provider").setItems(sources) { _, i ->
                    prefs.edit().putString("source", sources[i]).apply(); render()
                    lifecycleScope.launch { try { HealthSync.clear(this@MainActivity); sync() } catch (error: Exception) { report("Source change pending. ${error.message}") } }
                }.show()
            } catch (error: Exception) { report("Health Connect unavailable. Install or update it, then grant access.") }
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
