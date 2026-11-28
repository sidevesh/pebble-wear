package org.pebbleos.phone

import android.app.AlertDialog
import android.content.Intent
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
import org.pebbleos.bridge.ui.Ui

class MainActivity : FragmentActivity() {
    private lateinit var body: LinearLayout
    private lateinit var root: LinearLayout
    private var status: TextView? = null
    private var connection: TextView? = null
    private var transfers: TextView? = null
    private var message = "Enable the bridge on your watch, then connect it here."
    private var queueText = "No transfers waiting."
    private var page = "Overview"
    private val prefs by lazy { getSharedPreferences("bridge", 0) }
    private fun report(value: String?) { message = value ?: "Please try again."; status?.text = message }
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
        report(if (result.resultCode == RESULT_OK) "Virtual watch added. Open Devices in Pebble to connect." else "Setup cancelled.")
    }
    private val permissions = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { sync() }
    private val bridgeChanges = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "relayStatus") connection?.text = prefs.getString(key, "Bridge off")
    }
    override fun onResume() {
        super.onResume(); prefs.registerOnSharedPreferenceChangeListener(bridgeChanges)
        connection?.text = prefs.getString("relayStatus", "Bridge off")
    }
    override fun onPause() { prefs.unregisterOnSharedPreferenceChangeListener(bridgeChanges); super.onPause() }
    override fun onSaveInstanceState(out: Bundle) { out.putString("page", page); out.putString("message", message); super.onSaveInstanceState(out) }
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
                if (page == "Overview") finish() else { page = if (page == "About") "Settings" else "Overview"; render() }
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
        Ui.add(body, Ui.title(this, when (page) { "Apps" -> "Your app library"; "Health" -> "Health, connected"; "Settings" -> "Make it yours"; "About" -> "Made for Pebble"; else -> "A little Pebble.\nA lot of possibility." }, 30))
        Ui.add(body, Ui.text(this, when (page) { "Apps" -> "Send your favorite .pbw apps to your watch."; "Health" -> "One health source. No duplicate tracking."; "Settings" -> "Connection, setup and privacy."; "About" -> "Real PebbleOS on your Wear OS watch."; else -> "Your Wear OS watch, with a Pebble soul." }, 15, Ui.MUTED))
        if (page != "About") {
            val card = Ui.card(this)
            card.addView(Ui.label(this, if (page == "Overview") "CONNECTION" else "STATUS")); Ui.gap(card, 10)
            if (page == "Overview") {
                connection = Ui.title(this, prefs.getString("relayStatus", "Bridge off") ?: "Bridge off", 23)
                card.addView(connection); Ui.gap(card, 10)
            }
            status = Ui.text(this, message, 14, Ui.MUTED); card.addView(status); Ui.add(body, card)
        }
        when (page) {
            "Apps" -> apps()
            "Health" -> health()
            "Settings" -> settings()
            "About" -> about()
            else -> overview()
        }
        val nav = LinearLayout(this).apply { setPadding(Ui.dp(context, 12f), Ui.dp(context, 10f), Ui.dp(context, 12f), Ui.dp(context, 10f)); setBackgroundColor(Ui.BG) }
        for (tab in listOf("Overview", "Apps", "Health", "Settings")) {
            val selected = tab == page || (tab == "Settings" && page == "About")
            val b = Ui.button(this, tab, selected) { page = tab; render() }.apply { textSize = 12f; setPadding(0, Ui.dp(context, 14f), 0, Ui.dp(context, 14f)) }
            nav.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(this@MainActivity, 4f) })
        }
        root.addView(nav)
    }
    private fun action(label: String, primary: Boolean = false, fn: () -> Unit) { Ui.add(body, Ui.button(this, label, primary, fn)) }
    private fun row(title: String, detail: String, fn: (() -> Unit)? = null) { Ui.add(body, Ui.row(this, title, detail, fn)) }
    private fun overview() {
        action("Connect your watch", true) { chooseWatch() }
        row("01   Enable the bridge", "Turn it on on your watch, then on this phone.") { toggleBridge(true) }
        row("02   Connect to Pebble", "Add your virtual watch to the official Pebble app.") { setupPebble() }
        row("03   Bring your favorites", "Install Pebble apps and watchfaces from a .pbw file.") { page = "Apps"; render() }
        row("Built for a quieter battery", "Health comes from Android. Firmware sleeps when the watch does. No second health tracker.")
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
        row("Phone bridge", if (prefs.getBoolean("relay", false)) "Enabled · tap to turn off" else "Off · tap to enable") { toggleBridge(!prefs.getBoolean("relay", false)); render() }
        row("Choose watch", "Use an available watch running Pebble Wear.") { chooseWatch() }
        row("Connect to Pebble app", "Guided setup or the stock-app setup command.") { setupPebble() }
        row("Health data use", "What is read, where it goes and how to revoke access.") { startActivity(Intent(this, HealthRationaleActivity::class.java)) }
        row("About & compatibility", "Version, supported behavior and current limits.") { page = "About"; render() }
    }
    private fun about() {
        val icon = ImageView(this).apply { setImageResource(org.pebbleos.phone.R.drawable.ic_pebble) }
        body.addView(icon, LinearLayout.LayoutParams(-1, Ui.dp(this, 116f))); Ui.gap(body, 20)
        row("Pebble Wear 0.8", "ARM PebbleOS and Moddable XS · Wear OS host services")
        row("Designed to sleep", "Android manages health, permissions and wakeups. Background worker delivery is best effort, with a one-minute minimum delay.")
        row("A watch app, not a system face", "Wear OS Watch Face Format cannot run arbitrary Pebble firmware. Open Pebble to use the full watch interface.")
        row("Known compatibility boundaries", "Direct guest XS structure access, unsupported health classifications and some PBW platforms remain limited. Real watch battery endurance still needs measurement.")
    }
    private fun toggleBridge(value: Boolean) {
        if (value && com.google.android.gms.common.GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this) != com.google.android.gms.common.ConnectionResult.SUCCESS) {
            report("Wear OS connection needs working Google Play services and a paired watch."); return
        }
        RelayService.enable(this, value); report(if (value) "Bridge enabled. Choose your watch to continue." else "Phone bridge turned off.")
    }
    private fun chooseWatch() {
        report("Looking for your watch…")
        lifecycleScope.launch {
            try {
                val nodes = Wearable.getCapabilityClient(this@MainActivity).getCapability("pebble_firmware", CapabilityClient.FILTER_REACHABLE).await().nodes.toList()
                if (nodes.isEmpty()) report("No watch reachable. Enable its Pebble bridge and check Wear OS pairing.")
                else AlertDialog.Builder(this@MainActivity).setTitle("Connect your watch").setItems(nodes.map { it.displayName }.toTypedArray()) { _, i ->
                    prefs.edit().putString("watch", nodes[i].id).apply(); report("Selected ${nodes[i].displayName}. Reconnect Pebble if a session is already active.")
                }.show()
            } catch (error: Exception) { report("Watch connection unavailable. Check Google Play services and Wear OS pairing.") }
        }
    }
    private fun setupPebble() {
        try { setup.launch(Intent().setClassName("coredevices.coreapp", "coredevices.coreapp.debug.WearSetupActivity")) }
        catch (error: RuntimeException) {
            if (error !is android.content.ActivityNotFoundException && error !is SecurityException) throw error
            val command = "adb shell am broadcast -a coredevices.coreapp.ADD_QEMU_WATCH -n coredevices.coreapp/coredevices.coreapp.debug.QemuSetupReceiver --es host 127.0.0.1 --ei port 12344"
            AlertDialog.Builder(this).setTitle("Connect to the Pebble app").setMessage("Enable both bridges first. The stock Pebble app needs this one-time command from your computer. Setup without ADB requires the user-confirmed integration in the Pebble app.\n\n$command")
                .setPositiveButton("Copy command") { _, _ -> getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Pebble setup", command)); report("Setup command copied.") }.setNegativeButton("Close", null).show()
        }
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
