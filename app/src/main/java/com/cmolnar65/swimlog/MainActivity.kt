package com.cmolnar65.swimlog

import android.content.Intent
import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.text.InputType
import android.widget.EditText
import android.widget.Button
import android.widget.CompoundButton
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.contracts.ExerciseRouteRequestContract
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.permission.HealthPermission
import androidx.lifecycle.lifecycleScope
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.cmolnar65.swimlog.account.AppApiAuthorizationProtocol
import com.cmolnar65.swimlog.account.AppApiClient
import com.cmolnar65.swimlog.account.AppApiNetworkException
import com.cmolnar65.swimlog.account.AppApiRequestException
import com.cmolnar65.swimlog.account.AppAuthorizationCallback
import com.cmolnar65.swimlog.account.DashboardData
import com.cmolnar65.swimlog.account.DashboardResponseParser
import com.cmolnar65.swimlog.account.DashboardWorkout
import com.cmolnar65.swimlog.account.DisplayUnits
import com.cmolnar65.swimlog.account.PlannedWorkoutSummary
import com.cmolnar65.swimlog.account.UnitFormatter
import com.cmolnar65.swimlog.security.SecretStore
import com.cmolnar65.swimlog.sync.HealthConnectPermissions
import com.cmolnar65.swimlog.sync.HealthReader
import com.cmolnar65.swimlog.sync.SyncEngine
import com.cmolnar65.swimlog.sync.SyncFailureMessage
import com.cmolnar65.swimlog.sync.SyncWorker
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class MainActivity : ComponentActivity() {
    private val secretStore by lazy { SecretStore(this) }
    private val appApi by lazy { AppApiClient() }
    private lateinit var page: LinearLayout
    private lateinit var status: TextView
    private var currentTab = Tab.HOME
    private var dashboard: DashboardData? = null
    private var dashboardLoading = false
    private var configuredWeekStart = DayOfWeek.SUNDAY
    private var showingMonth = false
    private var updatingSettings = false
    private var syncAfterPermission = false
    private var routeConsentQueue: List<String> = emptyList()
    private var routeConsentIndex = 0
    private var routeOverrides: MutableMap<String, ExerciseRoute> = mutableMapOf()
    private var routeSyncClient: HealthConnectClient? = null

    private val healthPermissions = HealthConnectPermissions.reads
    private val readPermissionLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { granted ->
        statusText = if (granted.containsAll(healthPermissions)) "Health Connect access is ready." else "Some Health Connect permissions were denied; those data types will be skipped."
        if (syncAfterPermission && granted.any { it in healthPermissions }) runForegroundSync()
        else if (syncAfterPermission) statusText = "No Health Connect read permissions were granted. Sync was not started."
        syncAfterPermission = false
        refreshCurrentScreen()
    }
    private val backgroundPermissionLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { granted ->
        if (HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted) {
            enableBackgroundSync()
            statusText = "Background sync is on. Android may defer scheduled work."
        } else {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(HC_BACKGROUND, false).apply()
            statusText = "Background access was not granted. Sync now remains available while the app is open."
        }
        refreshCurrentScreen()
    }
    private val exerciseRouteLauncher = registerForActivityResult(ExerciseRouteRequestContract()) { route ->
        val sessionId = routeConsentQueue.getOrNull(routeConsentIndex)
        if (sessionId != null && route != null) routeOverrides[sessionId] = route
        routeConsentIndex++
        requestNextRouteOrSync()
    }

    private var statusText: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = NAVY
        window.navigationBarColor = WHITE
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        showScreen(Tab.HOME)
        handleAuthorizationRedirect(intent?.dataString)
        intent?.let { setIntent(Intent(it).apply { data = null }) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthorizationRedirect(intent.dataString)
        setIntent(Intent(intent).apply { data = null })
    }

    private fun showScreen(tab: Tab) {
        currentTab = tab
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(PALE)
        }
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(page) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val nav = bottomNavigation()
        root.addView(nav, matchWidth())
        val baseBottomPadding = dp(8)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val systemBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            nav.setPadding(dp(8), dp(8), dp(8), bottomBarBottomPadding(baseBottomPadding, systemBottom))
            insets
        }
        setContentView(root)
        if (tab == Tab.HOME) renderDashboard() else renderSettings()
    }

    private fun renderDashboard() {
        page.removeAllViews()
        page.addView(header(dashboard?.let { "Hi, ${it.displayName}" } ?: "Swim Log", "Your training at a glance"))
        val token = secretStore.token()
        if (!secretStore.isAppToken()) {
            val card = card()
            card.addView(title("Connect your Swim Log account"))
            card.addView(body("Enter your main WordPress site, then sign in once to view your private workouts and preferences. Health Connect upload stays off until you enable it in Settings."))
            card.addView(actionButton("Connect Swim Log") { startAuthorization(incremental = false) })
            page.addView(card, cardParams())
        } else {
            val info = dashboard
            if (info == null) {
                val loading = card()
                loading.addView(title("Loading your dashboard…"))
                page.addView(loading, cardParams())
                if (statusText.isBlank()) loadDashboard() else page.addView(actionButton("Retry dashboard") { statusText = ""; renderDashboard() }, cardParams())
            } else {
                page.addView(summaryCard(info), cardParams())
                page.addView(plannedCard(info.planned), cardParams())
                page.addView(recentCard(info.recentWorkouts(showSwimOnlyRecentWorkouts()), info.units), cardParams())
            }
            page.addView(healthConnectCard(), cardParams())
        }
        addStatus()
        page.addView(TextView(this).apply {
            text = "Health data is read only when you choose to sync. Workout and measurement uploads are private to your Swim Log account."
            setTextColor(MUTED)
            textSize = 12f
            setPadding(dp(20), dp(4), dp(20), dp(20))
        })
    }

    private fun renderSettings() {
        page.removeAllViews()
        if (secretStore.isAppToken() && dashboard == null && statusText.isBlank()) loadDashboard()
        page.addView(header("Settings", "Account, sync, and display preferences"))

        val account = card()
        account.addView(sectionLabel("ACCOUNT"))
        account.addView(title(if (secretStore.isAppToken()) "Swim Log connected" else "Swim Log account"))
        account.addView(body(if (secretStore.isAppToken()) "One secure connection for your Swim Log workouts and preferences at ${secretStore.endpoint().orEmpty()}." else "Connect your account once to load your private Swim Log data."))
        account.addView(actionButton(if (secretStore.isAppToken()) "Disconnect this device" else "Connect Swim Log") {
            if (secretStore.isAppToken()) disconnectAccount() else startAuthorization(incremental = false)
        })
        page.addView(account, cardParams())

        val units = card()
        units.addView(sectionLabel("DISPLAY UNITS"))
        units.addView(body("Changes are saved to your Swim Log account."))
        if (secretStore.isAppToken() && dashboard == null && statusText.isNotBlank()) {
            units.addView(actionButton("Retry loading account settings") { statusText = ""; renderSettings() })
        }
        val current = dashboard?.units ?: DisplayUnits()
        addUnitSelector(units, "Swimming course", "swim_course", current.swimCourse, listOf("m", "yd"))
        addUnitSelector(units, "Running", "running", current.running, listOf("mi", "km"))
        addUnitSelector(units, "Walking", "walking", current.walking, listOf("mi", "km"))
        addUnitSelector(units, "Cycling", "cycling", current.cycling, listOf("mi", "km"))
        addUnitSelector(units, "Hiking", "hiking", current.hiking, listOf("mi", "km"))
        addUnitSelector(units, "Indoor rowing", "indoor_rowing", current.indoorRowing, listOf("m", "km", "mi"))
        addUnitSelector(units, "Weight", "weight", current.weight, listOf("lb", "kg"))
        units.addView(toggleRow("Show secondary units", current.showSecondary, enabled = secretStore.isAppToken() && dashboard != null) { checked ->
            saveUnits(mapOf("show_secondary" to checked))
        })
        page.addView(units, cardParams())

        val dashboardSettings = card()
        dashboardSettings.addView(sectionLabel("DASHBOARD"))
        dashboardSettings.addView(body("Choose which workouts appear in the dashboard's recent-workouts list."))
        dashboardSettings.addView(checkBoxRow("Show Swim Only Recent Workouts", showSwimOnlyRecentWorkouts()) { checked ->
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(SHOW_SWIM_ONLY_RECENT, checked).apply()
        })
        page.addView(dashboardSettings, cardParams())

        val hc = card()
        hc.addView(sectionLabel("HEALTH CONNECT"))
        hc.addView(title("Optional workout and measurement sync"))
        hc.addView(body("Health Connect upload permission is requested only when you turn this on. Android will then let you choose which data types Swim Log can read."))
        hc.addView(toggleRow("Enable Health Connect sync", healthConnectEnabled(), enabled = true) { checked ->
            setHealthConnectEnabled(checked)
        })
        hc.addView(toggleRow("Allow background sync", backgroundSyncEnabled(), enabled = secretStore.hasHealthConnectScope()) { checked ->
            if (checked) requestBackgroundPermission() else {
                SyncWorker.cancel(this)
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(HC_BACKGROUND, false).apply()
                statusText = "Background sync is off."
            }
        })
        if (healthConnectEnabled()) hc.addView(actionButton("Sync now") { syncNow() })
        page.addView(hc, cardParams())

        val privacy = card()
        privacy.addView(sectionLabel("PRIVACY"))
        privacy.addView(body("Health Connect access is read only. You choose which workout and measurement types Android permits. Records are sent over HTTPS to your connected Swim Log account and are stored privately. You can turn off Health Connect sync here; Health Connect permissions can also be changed in Android Settings."))
        page.addView(privacy, cardParams())
        addStatus()
    }

    private fun summaryCard(data: DashboardData): View {
        val start = if (showingMonth) LocalDate.now(data.zone).withDayOfMonth(1) else weekStart(LocalDate.now(data.zone), data.zone)
        val end = LocalDate.now(data.zone).plusDays(1)
        val summary = data.summary(start, end)
        val endLabel = if (showingMonth) "This month" else "This week"
        return card().apply {
            isClickable = true
            contentDescription = "$endLabel swim total; tap to switch period"
            setOnClickListener { showingMonth = !showingMonth; renderDashboard() }
            addView(horizontal {
                addView(sectionLabel(endLabel.uppercase()), LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(this@MainActivity).apply { text = "TAP TO SWITCH  ↻"; setTextColor(BLUE); textSize = 11f })
            })
            addView(TextView(this@MainActivity).apply {
                text = UnitFormatter.swim(summary.swimDistanceMeters, data.units.swimCourse, data.units.showSecondary)
                setTextColor(NAVY); textSize = 32f; setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(6), 0, dp(2))
            })
            addView(body("Swim distance"))
            addView(body("${summary.workoutCount} workouts in this period"))
        }
    }

    private fun plannedCard(planned: PlannedWorkoutSummary?): View = card().apply {
        addView(sectionLabel("UP NEXT"))
        if (planned == null) {
            addView(title("No planned workout coming up"))
            addView(body("Your next scheduled session will appear here."))
        } else {
            addView(title(planned.title))
            val date = planned.date.format(DateTimeFormatter.ofPattern("EEE, MMM d"))
            addView(body("$date  ·  ${activityLabel(planned.type)}"))
            planned.distanceMeters?.let { addView(body(UnitFormatter.planned(it, planned.type, dashboard?.units ?: DisplayUnits()))) }
        }
    }

    private fun recentCard(workouts: List<DashboardWorkout>, units: DisplayUnits): View = card().apply {
        addView(sectionLabel("RECENT WORKOUTS"))
        if (workouts.isEmpty()) addView(body("No workouts in this period."))
        workouts.forEachIndexed { index, workout ->
            if (index > 0) addView(separator())
            val label = workout.start.format(DateTimeFormatter.ofPattern("EEE, MMM d"))
            val distance = UnitFormatter.workoutDistance(workout, units).orEmpty()
            addView(horizontal {
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(workoutIcon(workout.type))
                    contentDescription = activityLabel(workout.type)
                }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(12) })
                val details = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(title(activityLabel(workout.type)))
                    addView(body(label))
                }
                addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(this@MainActivity).apply { text = distance; textSize = 14f; setTextColor(NAVY); gravity = Gravity.CENTER_VERTICAL })
            })
        }
    }

    private fun healthConnectCard(): View = card().apply {
        addView(sectionLabel("HEALTH CONNECT"))
        addView(title(if (healthConnectEnabled()) "Sync is enabled" else "Sync is off"))
        addView(body(if (healthConnectEnabled()) "Selected Health Connect records can be sent to your private Swim Log account." else "Enable Health Connect sync in Settings whenever you are ready."))
        getSharedPreferences("sync_summary", MODE_PRIVATE).getString("last", null)?.let { addView(body(it)) }
        if (healthConnectEnabled()) addView(actionButton("Sync now") { syncNow() })
    }

    private fun bottomNavigation(): View {
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(WHITE)
            elevation = dp(8).toFloat()
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        listOf(Tab.HOME to ("Home" to R.drawable.ic_nav_home), Tab.SETTINGS to ("Settings" to R.drawable.ic_nav_settings)).forEach { (tab, item) ->
            val (label, icon) = item
            val active = tab == currentTab
            val color = if (active) BLUE else MUTED
            val button = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, dp(4))
                isClickable = true
                isFocusable = true
                contentDescription = label
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(icon)
                    imageTintList = android.content.res.ColorStateList.valueOf(color)
                    contentDescription = null
                }, LinearLayout.LayoutParams(dp(24), dp(24)))
                addView(TextView(this@MainActivity).apply {
                    text = label
                    gravity = Gravity.CENTER
                    textSize = 13f
                    setTextColor(color)
                    if (active) setTypeface(null, Typeface.BOLD)
                    setPadding(0, dp(2), 0, 0)
                })
                setOnClickListener { if (!active) showScreen(tab) }
            }
            nav.addView(button, LinearLayout.LayoutParams(0, -2, 1f))
        }
        return nav
    }

    private fun workoutIcon(type: String): Int = when (type) {
        "pool" -> R.drawable.ic_workout_pool
        "open_water" -> R.drawable.ic_workout_open_water
        "running", "running_treadmill" -> R.drawable.ic_workout_run
        "walking" -> R.drawable.ic_workout_walk
        "cycling" -> R.drawable.ic_workout_cycle
        "hiking" -> R.drawable.ic_workout_hike
        "indoor_rowing" -> R.drawable.ic_workout_row
        else -> R.drawable.ic_workout_generic
    }

    private fun header(title: String, subtitle: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(NAVY)
        setPadding(dp(20), dp(22), dp(20), dp(22))
        addView(TextView(this@MainActivity).apply { text = title; textSize = 24f; setTypeface(null, Typeface.BOLD); setTextColor(WHITE) })
        addView(TextView(this@MainActivity).apply { text = subtitle; textSize = 13f; setTextColor(0xFFD5E8F8.toInt()); setPadding(0, dp(4), 0, 0) })
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(18))
        background = GradientDrawable().apply { setColor(WHITE); cornerRadius = dp(18).toFloat(); setStroke(dp(1), BORDER) }
    }

    private fun cardParams() = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(10), dp(16), dp(4)) }
    private fun matchWidth() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun title(value: String) = TextView(this).apply { text = value; textSize = 17f; setTypeface(null, Typeface.BOLD); setTextColor(NAVY); setPadding(0, dp(4), 0, dp(5)) }
    private fun body(value: String) = TextView(this).apply { text = value; textSize = 14f; setTextColor(TEXT); setPadding(0, dp(3), 0, dp(5)) }
    private fun sectionLabel(value: String) = TextView(this).apply { text = value; textSize = 11f; setTypeface(null, Typeface.BOLD); setTextColor(BLUE); setPadding(0, 0, 0, dp(5)) }
    private fun separator() = View(this).apply { setBackgroundColor(BORDER); layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(10); bottomMargin = dp(10) } }

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(WHITE)
        backgroundTintList = android.content.res.ColorStateList.valueOf(BLUE)
        setOnClickListener { action() }
    }

    private fun horizontal(build: LinearLayout.() -> Unit) = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; build() }

    private fun toggleRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(8), 0, dp(8))
        addView(TextView(this@MainActivity).apply { text = label; textSize = 14f; setTextColor(TEXT) }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(Switch(this@MainActivity).apply {
            isChecked = checked; isEnabled = enabled
            setOnCheckedChangeListener { _: CompoundButton, value: Boolean -> if (!updatingSettings) onChange(value) }
        })
    }

    private fun checkBoxRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(4), 0, dp(4))
        addView(CheckBox(this@MainActivity).apply {
            text = label
            textSize = 14f
            setTextColor(TEXT)
            buttonTintList = android.content.res.ColorStateList.valueOf(BLUE)
            isChecked = checked
            setOnCheckedChangeListener { _: CompoundButton, value: Boolean -> onChange(value) }
        })
    }

    private fun addUnitSelector(container: LinearLayout, label: String, key: String, current: String, options: List<String>) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(5)) }
        row.addView(TextView(this).apply { text = label; textSize = 14f; setTextColor(TEXT) }, LinearLayout.LayoutParams(0, -2, 1f))
        val labels = options.map(::unitLabel)
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, labels)
            isEnabled = secretStore.isAppToken() && dashboard != null
            setSelection(options.indexOf(current).coerceAtLeast(0))
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (!updatingSettings && options[position] != current) saveUnits(mapOf(key to options[position]))
                }
            }
        }
        row.addView(spinner, LinearLayout.LayoutParams(dp(130), -2))
        container.addView(row)
    }

    private fun addStatus() {
        if (statusText.isBlank()) return
        status = TextView(this).apply { text = statusText; setTextColor(TEXT); textSize = 13f; setPadding(dp(20), dp(12), dp(20), dp(12)) }
        page.addView(status, cardParams())
    }

    private fun refreshCurrentScreen() {
        if (::page.isInitialized) showScreen(currentTab)
    }

    private fun loadDashboard() {
        if (dashboardLoading) return
        dashboardLoading = true
        lifecycleScope.launch {
            try {
                val site = secretStore.endpoint() ?: throw AppApiRequestException()
                val token = secretStore.token() ?: run { dashboardLoading = false; return@launch }
                val meRaw = appApi.get(site, token, "me")
                val (name, zoneAndUnits) = DashboardResponseParser.parseMe(meRaw)
                val (zone, units) = zoneAndUnits
                val today = LocalDate.now(zone)
                val start = today.minusDays(30)
                val me = Json.parseToJsonElement(meRaw).jsonObject
                configuredWeekStart = when (me["preferences"]?.jsonObject?.get("calendar_first_day")?.toString()?.trim('"')) {
                    "monday" -> DayOfWeek.MONDAY
                    "saturday" -> DayOfWeek.SATURDAY
                    else -> DayOfWeek.SUNDAY
                }
                val land = me["capabilities"]?.jsonObject?.get("land_activities")?.toString() == "true"
                val workoutRows = mutableListOf<DashboardWorkout>()
                var pageNumber = 1
                while (pageNumber <= 10) {
                    val path = "workouts?date_from=$start&date_to=$today&per_page=100&page=$pageNumber" + if (land) "&include_land=1" else ""
                    val raw = appApi.get(site, token, path)
                    val rows = DashboardResponseParser.parseWorkouts(raw, zone)
                    workoutRows += rows
                    val pagination = Json.parseToJsonElement(raw).jsonObject
                    val pages = pagination["pages"]?.toString()?.toIntOrNull() ?: pageNumber
                    if (pageNumber >= pages || rows.isEmpty()) break
                    pageNumber++
                }
                val upcomingRaw = appApi.get(site, token, "planned-workouts?start=$today&end=${today.plusDays(15)}")
                val planned = DashboardResponseParser.parsePlanned(upcomingRaw)
                dashboard = DashboardData(name, zone, units, workoutRows, planned)
                statusText = ""
                if (currentTab == Tab.HOME) renderDashboard() else if (currentTab == Tab.SETTINGS) renderSettings()
            } catch (_: AppApiNetworkException) {
                dashboardLoading = false
                statusText = "Could not reach Swim Log. Check your connection and try again."
                if (currentTab == Tab.HOME) renderDashboard() else if (currentTab == Tab.SETTINGS) renderSettings()
            } catch (failure: AppApiRequestException) {
                dashboardLoading = false
                statusText = if (failure.status == 403) "Swim Log access is unavailable. Check REST API Access in your Swim Log account settings." else "Could not load your dashboard. Try again later."
                if (currentTab == Tab.HOME) renderDashboard() else if (currentTab == Tab.SETTINGS) renderSettings()
            } catch (_: Exception) {
                dashboardLoading = false
                statusText = "Could not load your dashboard. Try again later."
                if (currentTab == Tab.HOME) renderDashboard() else if (currentTab == Tab.SETTINGS) renderSettings()
            }
            dashboardLoading = false
        }
    }

    private fun startAuthorization(incremental: Boolean) {
        val savedSite = secretStore.endpoint()
        if (savedSite == null) {
            if (incremental) {
                statusText = "Connect your Swim Log account first."
                refreshCurrentScreen()
            } else promptForSite()
            return
        }
        try {
            val site = savedSite
            if (incremental && !secretStore.isAppToken()) {
                statusText = "Connect your Swim Log account first."
                refreshCurrentScreen()
                return
            }
            val request = AppApiAuthorizationProtocol.createRequest(site, incremental)
            secretStore.saveAuthorizationAttempt(request.pending.state, request.pending.verifier, incremental)
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(request.url)))
            statusText = if (incremental) "Approve Health Connect upload in your browser to keep this account connection." else "Sign in to Swim Log in your browser and authorize the app."
            refreshCurrentScreen()
        } catch (_: Exception) {
            secretStore.clearAuthorizationAttempt()
            statusText = "Could not open secure Swim Log sign-in. Try again."
            refreshCurrentScreen()
        }
    }

    private fun promptForSite() {
        val input = EditText(this).apply {
            hint = "https://your-wordpress-site.com"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            setText(secretStore.endpoint().orEmpty())
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Main WordPress site")
            .setMessage("Enter the HTTPS address where the Swim Log plugin is installed.")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    val site = com.cmolnar65.swimlog.account.SwimLogSite.normalize(input.text.toString())
                    secretStore.saveEndpoint(site)
                    dialog.dismiss()
                    startAuthorization(incremental = false)
                } catch (failure: IllegalArgumentException) {
                    input.error = failure.message ?: "Enter a valid HTTPS site address"
                }
            }
        }
        dialog.show()
    }

    private fun handleAuthorizationRedirect(rawUri: String?) {
        if (rawUri.isNullOrBlank()) return
        val pending = secretStore.authorizationAttempt()
        if (pending == null) { statusText = "No active Swim Log authorization was found. Start again."; return }
        when (val callback = AppApiAuthorizationProtocol.parseCallback(rawUri, pending.first)) {
            AppAuthorizationCallback.Invalid -> { secretStore.clearAuthorizationAttempt(); statusText = "The sign-in response could not be verified. Start again." }
            AppAuthorizationCallback.Cancelled -> { secretStore.clearAuthorizationAttempt(); statusText = "Swim Log authorization was cancelled." }
            is AppAuthorizationCallback.Code -> {
                val incremental = secretStore.authorizationIsIncrementalHealthConnect()
                val verifier = pending.second
                val currentToken = if (incremental) secretStore.token() else null
                secretStore.clearAuthorizationAttempt()
                lifecycleScope.launch {
                    statusText = "Completing secure Swim Log connection…"
                    refreshCurrentScreen()
                    try {
                        val site = secretStore.endpoint() ?: throw AppApiRequestException()
                        val grant = appApi.exchange(site, callback.value, verifier, currentToken)
                        if (incremental && (grant.token != currentToken || "health_connect:write" !in grant.scopes)) throw AppApiRequestException()
                        secretStore.saveAppToken(grant.token, grant.scopes)
                        dashboard = null
                        if (incremental) {
                            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(HC_ENABLED, true).apply()
                            statusText = "Health Connect upload is authorized. Choose Android read permissions next."
                            requestReadPermissions()
                        } else {
                            statusText = "Swim Log account connected. Health Connect sync remains off until you enable it."
                        }
                        refreshCurrentScreen()
                        if (currentTab == Tab.HOME || currentTab == Tab.SETTINGS) loadDashboard()
                    } catch (_: AppApiNetworkException) {
                        statusText = "Could not reach Swim Log securely. Your saved connection was kept. Try again."
                        refreshCurrentScreen()
                    } catch (failure: AppApiRequestException) {
                        statusText = if (failure.status == 401 || failure.status == 403) "Swim Log could not verify this authorization. Your current connection remains available." else "Swim Log authorization could not be completed. Your current connection remains available."
                        refreshCurrentScreen()
                    } catch (_: Exception) {
                        statusText = "Swim Log authorization could not be completed. Your current connection remains available."
                        refreshCurrentScreen()
                    }
                }
            }
        }
    }

    private fun setHealthConnectEnabled(enabled: Boolean) {
        if (!enabled) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(HC_ENABLED, false).putBoolean(HC_BACKGROUND, false).apply()
            SyncWorker.cancel(this)
            val token = secretStore.token()
            val site = secretStore.endpoint()
            if (token != null && site != null && secretStore.hasHealthConnectScope()) lifecycleScope.launch {
                try {
                    appApi.revokeHealthConnect(site, token)
                    secretStore.saveAppToken(token, secretStore.appScopes() - "health_connect:write")
                    statusText = "Health Connect sync is off; your Swim Log account remains connected."
                } catch (_: Exception) {
                    statusText = "Health Connect sync is paused on this device, but the server permission could not be removed. Try again while online."
                }
                refreshCurrentScreen()
            } else { statusText = "Health Connect sync is off."; refreshCurrentScreen() }
            return
        }
        if (!secretStore.isAppToken()) { startAuthorization(incremental = false); return }
        if (!secretStore.hasHealthConnectScope()) { startAuthorization(incremental = true); return }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(HC_ENABLED, true).apply()
        requestReadPermissions()
    }

    private fun disconnectAccount() {
        secretStore.clearToken()
        secretStore.clearEndpoint()
        dashboard = null
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(HC_ENABLED, false).putBoolean(HC_BACKGROUND, false).apply()
        SyncWorker.cancel(this)
        statusText = "This device was disconnected. Revoke the app token in Swim Log settings to invalidate server access."
        showScreen(currentTab)
    }

    private fun requestReadPermissions() {
        lifecycleScope.launch {
            val sdk = HealthConnectClient.getSdkStatus(this@MainActivity, PROVIDER_PACKAGE)
            if (sdk != HealthConnectClient.SDK_AVAILABLE) { statusText = "Health Connect is unavailable. Install or update it, then try again."; refreshCurrentScreen(); return@launch }
            val client = HealthConnectClient.getOrCreate(this@MainActivity)
            if (client.permissionController.getGrantedPermissions().containsAll(healthPermissions)) {
                statusText = "Health Connect read access is ready."
            } else {
                readPermissionLauncher.launch(healthPermissions)
            }
            refreshCurrentScreen()
        }
    }

    private fun requestBackgroundPermission() {
        lifecycleScope.launch {
            val client = runCatching { HealthConnectClient.getOrCreate(this@MainActivity) }.getOrNull()
            if (client == null) { statusText = "Health Connect is unavailable."; refreshCurrentScreen(); return@launch }
            if (client.permissionController.getGrantedPermissions().none { it in healthPermissions }) { statusText = "Grant at least one Health Connect read permission first."; refreshCurrentScreen(); return@launch }
            if (client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) != HealthConnectFeatures.FEATURE_STATUS_AVAILABLE) {
                statusText = "Background reads are unavailable on this Health Connect version. Sync while the app is open."; refreshCurrentScreen(); return@launch
            }
            backgroundPermissionLauncher.launch(setOf(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND))
        }
    }

    private fun syncNow() {
        if (!secretStore.isAppToken() || !healthConnectEnabled()) {
            statusText = "Enable Health Connect sync in Settings before syncing."
            refreshCurrentScreen()
            return
        }
        lifecycleScope.launch {
            val sdk = HealthConnectClient.getSdkStatus(this@MainActivity, PROVIDER_PACKAGE)
            if (sdk != HealthConnectClient.SDK_AVAILABLE) { statusText = "Health Connect is unavailable."; refreshCurrentScreen(); return@launch }
            val client = HealthConnectClient.getOrCreate(this@MainActivity)
            if (client.permissionController.getGrantedPermissions().none { it in healthPermissions }) {
                syncAfterPermission = true
                readPermissionLauncher.launch(healthPermissions)
            } else runForegroundSync()
        }
    }

    private fun runForegroundSync() {
        lifecycleScope.launch {
            statusText = "Sync running. Health values are not shown here."
            refreshCurrentScreen()
            try {
                val client = HealthConnectClient.getOrCreate(this@MainActivity)
                routeSyncClient = client
                routeOverrides = mutableMapOf()
                val granted = client.permissionController.getGrantedPermissions()
                val records = HealthReader(client).readLast30Days(granted)
                routeConsentQueue = runCatching { HealthReader(client).routesRequiringConsent(records.sessions) }.getOrDefault(emptyList())
                routeConsentIndex = 0
                if (routeConsentQueue.isNotEmpty()) {
                    statusText = "Health Connect may ask for route access per workout. Denying route access will not block other workout data."
                    requestNextRouteOrSync()
                    return@launch
                }
                finishForegroundSync(client)
            } catch (_: com.cmolnar65.swimlog.sync.TransientImportException) {
                statusText = "Temporary connection problem. Tap Sync now again when connected."
                SyncEngine.persistSummary(this@MainActivity, statusText)
                refreshCurrentScreen()
            } catch (failure: Exception) {
                statusText = SyncFailureMessage.from(failure)
                SyncEngine.persistSummary(this@MainActivity, statusText)
                refreshCurrentScreen()
            }
        }
    }

    private fun requestNextRouteOrSync() {
        val client = routeSyncClient ?: return
        if (routeConsentIndex < routeConsentQueue.size) exerciseRouteLauncher.launch(routeConsentQueue[routeConsentIndex])
        else {
            routeConsentQueue = emptyList(); routeConsentIndex = 0; routeSyncClient = null
            lifecycleScope.launch { finishForegroundSync(client) }
        }
    }

    private suspend fun finishForegroundSync(client: HealthConnectClient) {
        try {
            val summary = SyncEngine(secretStore).sync(client, routeOverrides.toMap())
            val retryText = if (!summary.retryable) "" else "; tap Sync now again to retry transient items"
            val mirrorText = if (summary.mirroredWorkoutsSuppressed == 0) "" else "; ${summary.mirroredWorkoutsSuppressed} mirrored copies skipped"
            statusText = "Sync complete: ${summary.added} added, ${summary.duplicates} already present, ${summary.conflicts} conflicts, ${summary.rejected} rejected$retryText$mirrorText."
            SyncEngine.persistSummary(this@MainActivity, statusText)
        } catch (_: com.cmolnar65.swimlog.sync.TransientImportException) {
            val canRetry = runCatching { HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in client.permissionController.getGrantedPermissions() }.getOrDefault(false)
            if (canRetry) SyncWorker.enqueueRetry(this@MainActivity)
            statusText = if (canRetry) "Temporary connection problem; Android will retry." else "Temporary connection problem. Tap Sync now again to retry."
            SyncEngine.persistSummary(this@MainActivity, statusText)
        } catch (failure: Exception) {
            statusText = SyncFailureMessage.from(failure)
            SyncEngine.persistSummary(this@MainActivity, statusText)
        } finally {
            routeOverrides = mutableMapOf()
            refreshCurrentScreen()
        }
    }

    private fun enableBackgroundSync() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(SyncWorker.UNIQUE_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(HC_BACKGROUND, true).apply()
    }

    private fun backgroundSyncEnabled(): Boolean = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(HC_BACKGROUND, false)

    private fun showSwimOnlyRecentWorkouts(): Boolean =
        getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(SHOW_SWIM_ONLY_RECENT, false)

    private fun healthConnectEnabled(): Boolean {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        return secretStore.hasHealthConnectScope() &&
            (if (prefs.contains(HC_ENABLED)) prefs.getBoolean(HC_ENABLED, false) else true)
    }

    private fun saveUnits(changes: Map<String, Any>) {
        val token = secretStore.token() ?: return
        val payload = Json.encodeToString(kotlinx.serialization.json.buildJsonObject {
            put("units", kotlinx.serialization.json.buildJsonObject {
                changes.forEach { (key, value) -> when (value) {
                    is String -> put(key, kotlinx.serialization.json.JsonPrimitive(value))
                    is Boolean -> put(key, kotlinx.serialization.json.JsonPrimitive(value))
                } }
            })
        })
        lifecycleScope.launch {
            updatingSettings = true
            try {
                val site = secretStore.endpoint() ?: throw AppApiRequestException()
                val response = appApi.patchPreferences(site, token, payload)
                val (name, zoneAndUnits) = DashboardResponseParser.parseMe(response)
                val existing = dashboard
                dashboard = DashboardData(name, zoneAndUnits.first, zoneAndUnits.second, existing?.workouts.orEmpty(), existing?.planned)
                statusText = "Display preferences saved."
            } catch (_: Exception) { statusText = "Could not save display units. Check your connection and try again." }
            updatingSettings = false
            showScreen(Tab.SETTINGS)
        }
    }

    private fun weekStart(today: LocalDate, @Suppress("UNUSED_PARAMETER") zone: ZoneId): LocalDate {
        val configured = configuredWeekStart
        return today.minusDays(((today.dayOfWeek.value - configured.value + 7) % 7).toLong())
    }

    private fun activityLabel(type: String): String = when (type) {
        "pool" -> "Pool swim"
        "open_water" -> "Open-water swim"
        "running", "running_treadmill" -> "Run"
        "walking" -> "Walk"
        "cycling" -> "Bike"
        "hiking" -> "Hike"
        "indoor_rowing" -> "Indoor rowing"
        else -> "Workout"
    }

    private fun unitLabel(value: String): String = when (value) {
        "m" -> "meters"
        "yd" -> "yards"
        "mi" -> "miles"
        "km" -> "kilometers"
        "lb" -> "pounds"
        "kg" -> "kilograms"
        else -> value
    }

    private enum class Tab { HOME, SETTINGS }
    companion object {
        private const val PROVIDER_PACKAGE = "com.google.android.apps.healthdata"
        private const val PREFS = "client_settings"
        private const val HC_ENABLED = "health_connect_sync_enabled"
        private const val HC_BACKGROUND = "health_connect_background_enabled"
        private const val SHOW_SWIM_ONLY_RECENT = "show_swim_only_recent_workouts"
        private const val NAVY = 0xFF06326E.toInt()
        private const val BLUE = 0xFF0072CF.toInt()
        private const val CYAN = 0xFF26D3F0.toInt()
        private const val PALE = 0xFFEEF6FC.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val BORDER = 0xFFD8E6F1.toInt()
        private const val TEXT = 0xFF143450.toInt()
        private const val MUTED = 0xFF627C92.toInt()
    }
}
