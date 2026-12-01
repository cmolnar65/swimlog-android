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
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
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
import com.cmolnar65.swimlog.account.CalendarData
import com.cmolnar65.swimlog.account.CalendarDateRange
import com.cmolnar65.swimlog.account.CalendarDateRanges
import com.cmolnar65.swimlog.account.CalendarResponseParser
import com.cmolnar65.swimlog.account.DashboardData
import com.cmolnar65.swimlog.account.DashboardResponseParser
import com.cmolnar65.swimlog.account.DashboardWorkout
import com.cmolnar65.swimlog.account.DisplayUnits
import com.cmolnar65.swimlog.account.PlannedWorkoutSummary
import com.cmolnar65.swimlog.account.UnitFormatter
import com.cmolnar65.swimlog.cache.CachePolicy
import com.cmolnar65.swimlog.cache.LocalServerCache
import com.cmolnar65.swimlog.cache.ScreenCacheCodec
import com.cmolnar65.swimlog.cache.DashboardSnapshot
import com.cmolnar65.swimlog.security.SecretStore
import com.cmolnar65.swimlog.sync.HealthConnectPermissions
import com.cmolnar65.swimlog.sync.HealthReader
import com.cmolnar65.swimlog.sync.SyncEngine
import com.cmolnar65.swimlog.sync.SyncFailureMessage
import com.cmolnar65.swimlog.sync.SyncWorker
import com.cmolnar65.swimlog.upload.QueuedWorkoutFile
import com.cmolnar65.swimlog.upload.WorkoutUploadQueue
import com.cmolnar65.swimlog.upload.WorkoutUploadState
import com.cmolnar65.swimlog.upload.WorkoutUploadWorker
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class MainActivity : ComponentActivity() {
    private val secretStore by lazy { SecretStore(this) }
    private val appApi by lazy { AppApiClient() }
    private val serverCache by lazy { LocalServerCache(applicationContext) }
    private val workoutUploadQueue by lazy { WorkoutUploadQueue(applicationContext) }
    private lateinit var page: LinearLayout
    private lateinit var status: TextView
    private var currentTab = Tab.HOME
    private var dashboard: DashboardData? = null
    private var dashboardLoading = false
    private var dashboardRequestId = 0
    private var dashboardFetchedAt = 0L
    private var cachePrimed = false
    private var cachePrimeStarted = false
    private var cachePartition: String? = null
    private var refreshFailed = false
    private var swipeRefreshLayout: SwipeRefreshLayout? = null
    private var landActivitiesAvailable = false
    private var configuredWeekStart = DayOfWeek.SUNDAY
    private var showingMonth = false
    private var calendarMonthMode = true
    private var selectedCalendarDate: LocalDate? = null
    private var calendarData: CalendarData? = null
    private var calendarDataRange: CalendarDateRange? = null
    private var calendarFetchedAt = 0L
    private var calendarLoadingRange: CalendarDateRange? = null
    private var calendarError: String? = null
    private var calendarRequestId = 0
    private var updatingSettings = false
    private var syncAfterPermission = false
    private var routeConsentQueue: List<String> = emptyList()
    private var routeConsentIndex = 0
    private var routeOverrides: MutableMap<String, ExerciseRoute> = mutableMapOf()
    private var routeSyncClient: HealthConnectClient? = null
    private var queuedWorkoutFiles: List<QueuedWorkoutFile> = emptyList()
    private var uploadQueueLoadInProgress = false
    private var uploadQueueLoaded = false
    private var uploadQueueRequestId = 0

    private val workoutFilePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) queueWorkoutFile(uri)
    }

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
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = NAVY
        window.navigationBarColor = WHITE
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = true
        }
        showScreen(Tab.HOME)
        primeLocalCache()
        handleAuthorizationRedirect(intent?.dataString)
        intent?.let { setIntent(Intent(it).apply { data = null }) }
    }

    override fun onResume() {
        super.onResume()
        refreshStaleScreenData()
        if (currentTab == Tab.UPLOAD) {
            uploadQueueLoaded = false
            loadWorkoutUploadQueue()
        }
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
            setBackgroundColor(NAVY)
        }
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(page) }
        val swipe = SwipeRefreshLayout(this).apply {
            setBackgroundColor(PALE)
            setColorSchemeColors(BLUE, CYAN)
            setOnRefreshListener { refreshVisibleData() }
            addView(scroll, ViewGroup.LayoutParams(-1, -1))
        }
        swipeRefreshLayout = swipe
        root.addView(swipe, LinearLayout.LayoutParams(-1, 0, 1f))
        val nav = bottomNavigation()
        root.addView(nav, matchWidth())
        val baseBottomPadding = dp(8)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val systemTop = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout(),
            ).top
            val systemBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            root.setPadding(0, statusBarTopPadding(systemTop), 0, 0)
            nav.setPadding(dp(8), dp(8), dp(8), bottomBarBottomPadding(baseBottomPadding, systemBottom))
            insets
        }
        setContentView(root)
        when (tab) {
            Tab.HOME -> renderDashboard()
            Tab.CALENDAR -> renderCalendar()
            Tab.WORKOUTS -> renderWorkouts()
            Tab.SETTINGS -> renderSettings()
            Tab.UPLOAD -> renderUploadWorkout()
        }
        updateRefreshIndicator()
        if (cachePrimed) refreshStaleScreenData()
    }

    private fun renderDashboard() {
        page.removeAllViews()
        page.addView(header("Dashboard"))
        addFreshnessRow()
        dashboard?.let { page.addView(TextView(this).apply {
            text = "Good ${if (java.time.LocalTime.now().hour < 12) "morning" else if (java.time.LocalTime.now().hour < 17) "afternoon" else "evening"}, ${it.displayName}"
            textSize = 23f
            setTypeface(null, Typeface.BOLD)
            setTextColor(NAVY)
            setPadding(dp(20), dp(18), dp(20), dp(4))
        }) }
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
                loading.addView(title(if (dashboardLoading) "Loading your dashboard…" else "Dashboard unavailable"))
                if (!dashboardLoading && statusText.isNotBlank()) loading.addView(actionButton("Retry dashboard") { statusText = ""; loadDashboard(force = true) })
                page.addView(loading, cardParams())
                if (!dashboardLoading && statusText.isBlank()) loadDashboard()
            } else {
                page.addView(summaryCard(info), cardParams())
                page.addView(plannedCard(info.planned), cardParams())
                page.addView(recentCard(info.recentWorkouts(showSwimOnlyRecentWorkouts()), info.units), cardParams())
            }
        }
        addStatus()
    }

    private fun renderSettings() {
        page.removeAllViews()
        if (secretStore.isAppToken() && dashboard == null && statusText.isBlank()) loadDashboard()
        page.addView(header("Settings"))
        addFreshnessRow()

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
        if (secretStore.isAppToken() && dashboard == null && !dashboardLoading && statusText.isNotBlank()) {
            units.addView(actionButton("Retry loading account settings") { statusText = ""; loadDashboard(force = true) })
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
        val healthStatus = HealthConnectStatusPresentation.from(
            enabled = healthConnectEnabled(),
            lastSyncSummary = if (secretStore.isAppToken()) {
                getSharedPreferences("sync_summary", MODE_PRIVATE).getString("last", null)
            } else null,
        )
        hc.addView(title(healthStatus.title))
        hc.addView(body(healthStatus.description))
        healthStatus.lastSyncSummary?.let { summary ->
            hc.addView(sectionLabel("LAST SYNC"))
            hc.addView(body(summary))
        }
        hc.addView(body("Health Connect upload permission is requested only when you enable sync. Android then lets you choose which data types Swim Log can read."))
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

    private fun renderUploadWorkout() {
        page.removeAllViews()
        page.addView(header("Upload Workout"))
        if (!secretStore.isAppToken()) {
            val connect = card()
            connect.addView(title("Connect your Swim Log account"))
            connect.addView(body("Connect your account before uploading a workout file."))
            connect.addView(actionButton("Connect Swim Log") { startAuthorization(incremental = false) })
            page.addView(connect, cardParams())
            addStatus()
            return
        }

        val upload = card()
        upload.addView(sectionLabel("WORKOUT FILE"))
        upload.addView(title("Upload a workout to Swim Log"))
        upload.addView(body("Choose a FIT, CSV, GPX, TCX, ZIP, or GZ file up to 10 MB. Files are encrypted on this device while queued and upload when a network connection is available."))
        if ("workouts:write" !in secretStore.appScopes()) {
            upload.addView(body("This account connection does not currently allow workout uploads. Reconnect the Swim Log account after enabling workout write access."))
        }
        upload.addView(actionButton("Choose workout file") { openWorkoutFilePicker() }.apply {
            isEnabled = "workouts:write" in secretStore.appScopes()
        })
        page.addView(upload, cardParams())

        val queueCard = card()
        queueCard.addView(sectionLabel("UPLOAD QUEUE"))
        if (uploadQueueLoadInProgress && queuedWorkoutFiles.isEmpty()) {
            queueCard.addView(body("Loading queued files…"))
        } else {
            val currentAccount = secretStore.workoutUploadAccountKey()
            val visible = queuedWorkoutFiles.filter { it.accountKey == currentAccount }
            if (visible.isEmpty()) queueCard.addView(body("No workout files are waiting to upload."))
            visible.forEachIndexed { index, item ->
                if (index > 0) queueCard.addView(separator())
                renderUploadQueueEntry(item, queueCard)
            }
        }
        page.addView(queueCard, cardParams())
        loadWorkoutUploadQueue()
        addStatus()
    }

    private fun renderUploadQueueEntry(item: QueuedWorkoutFile, container: LinearLayout) {
        container.addView(title(item.fileName))
        container.addView(body("${formatFileSize(item.sizeBytes)} · ${uploadStateLabel(item)}"))
        item.message?.let { container.addView(body(it)) }
        container.addView(horizontal {
            if (item.state == WorkoutUploadState.FAILED) {
                addView(actionButton("Retry") { retryWorkoutUpload(item.id) }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            addView(actionButton("Remove") { removeWorkoutUpload(item.id) }, LinearLayout.LayoutParams(0, -2, 1f))
        })
    }

    private fun openWorkoutFilePicker() {
        if (!secretStore.isAppToken()) {
            statusText = "Connect a Swim Log account before choosing a workout file."
            refreshCurrentScreen()
            return
        }
        if ("workouts:write" !in secretStore.appScopes()) {
            statusText = "Workout upload access is not enabled for this account connection."
            refreshCurrentScreen()
            return
        }
        workoutFilePicker.launch(arrayOf("*/*"))
    }

    private fun queueWorkoutFile(uri: Uri) {
        val accountKey = secretStore.workoutUploadAccountKey()
        if (accountKey == null || !secretStore.isAppToken() || "workouts:write" !in secretStore.appScopes()) {
            statusText = "Connect a Swim Log account with workout upload access before selecting a file."
            refreshCurrentScreen()
            return
        }
        lifecycleScope.launch {
            try {
                val item = workoutUploadQueue.add(uri, accountKey)
                statusText = if (isNetworkConnected()) "${item.fileName} is queued for upload." else "${item.fileName} is saved securely and will upload when a network is available."
                WorkoutUploadWorker.enqueue(applicationContext)
                refreshWorkoutUploadQueue()
                refreshCurrentScreen()
            } catch (failure: IllegalArgumentException) {
                statusText = failure.message ?: "Choose a supported workout file under 10 MB."
                refreshCurrentScreen()
            } catch (_: Exception) {
                statusText = "The selected file could not be added to the secure upload queue."
                refreshCurrentScreen()
            }
        }
    }

    private fun loadWorkoutUploadQueue() {
        if (uploadQueueLoadInProgress || uploadQueueLoaded) return
        uploadQueueLoadInProgress = true
        val requestId = ++uploadQueueRequestId
        lifecycleScope.launch {
            val entries = runCatching { workoutUploadQueue.entries() }.getOrDefault(emptyList())
            if (requestId == uploadQueueRequestId) {
                queuedWorkoutFiles = entries
                uploadQueueLoaded = true
            }
            uploadQueueLoadInProgress = false
            if (currentTab == Tab.UPLOAD) showScreen(Tab.UPLOAD)
        }
    }

    private suspend fun refreshWorkoutUploadQueue() {
        val requestId = ++uploadQueueRequestId
        queuedWorkoutFiles = runCatching { workoutUploadQueue.entries() }.getOrDefault(emptyList())
        if (requestId == uploadQueueRequestId) uploadQueueLoaded = true
    }

    private fun retryWorkoutUpload(id: String) {
        lifecycleScope.launch {
            workoutUploadQueue.retry(id)
            WorkoutUploadWorker.enqueue(applicationContext)
            statusText = "Workout upload queued for retry."
            refreshWorkoutUploadQueue()
            showScreen(Tab.UPLOAD)
        }
    }

    private fun removeWorkoutUpload(id: String) {
        lifecycleScope.launch {
            workoutUploadQueue.remove(id)
            statusText = "Workout file removed from the upload queue."
            refreshWorkoutUploadQueue()
            showScreen(Tab.UPLOAD)
        }
    }

    private fun uploadStateLabel(item: QueuedWorkoutFile): String = when (item.state) {
        WorkoutUploadState.QUEUED -> "Waiting for network"
        WorkoutUploadState.UPLOADING -> "Uploading"
        WorkoutUploadState.FAILED -> "Needs attention"
        WorkoutUploadState.IMPORTED -> "Imported"
        WorkoutUploadState.DUPLICATE -> "Already imported"
        WorkoutUploadState.REVIEW_REQUIRED -> "Waiting for review"
    }

    private fun formatFileSize(size: Long): String = if (size < 1024L * 1024L) {
        "${(size / 1024.0).coerceAtLeast(1.0).toInt()} KB"
    } else "${"%.1f".format(Locale.getDefault(), size / (1024.0 * 1024.0))} MB"

    private fun isNetworkConnected(): Boolean {
        val manager = getSystemService(android.net.ConnectivityManager::class.java)
        return manager.activeNetwork?.let { network ->
            manager.getNetworkCapabilities(network)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        } == true
    }

    private fun renderCalendar() {
        page.removeAllViews()
        page.addView(header("Calendar"))
        addFreshnessRow()
        if (!secretStore.isAppToken()) {
            val connect = card()
            connect.addView(title("Connect your Swim Log account"))
            connect.addView(body("Connect to see your private workouts, events, and planned sessions."))
            connect.addView(actionButton("Connect Swim Log") { startAuthorization(incremental = false) })
            page.addView(connect, cardParams())
            addStatus()
            return
        }

        val info = dashboard
        if (info == null) {
            val loading = card()
            loading.addView(title(if (dashboardLoading || statusText.isBlank()) "Loading your account…" else "Calendar is waiting for account data"))
            if (!dashboardLoading && statusText.isNotBlank()) loading.addView(actionButton("Retry loading account") { statusText = ""; loadDashboard(force = true) })
            page.addView(loading, cardParams())
            if (!dashboardLoading && statusText.isBlank()) loadDashboard()
            addStatus()
            return
        }

        val date = calendarCursor()
        val range = CalendarDateRanges.visible(date, calendarMonthMode, configuredWeekStart)
        page.addView(calendarControls(range), cardParams())
        val visibleData = calendarData?.takeIf { calendarDataRange == range }
        if (visibleData == null) {
            val loading = card()
            when {
                calendarLoadingRange == range -> loading.addView(title("Loading calendar…"))
                calendarError != null -> {
                    loading.addView(title("Could not load calendar"))
                    loading.addView(body(calendarError.orEmpty()))
                    loading.addView(actionButton("Retry calendar") { calendarError = null; loadCalendar(range) })
                }
                else -> {
                    loading.addView(title("Loading calendar…"))
                    loadCalendar(range)
                }
            }
            page.addView(loading, cardParams())
        } else {
            page.addView(calendarGrid(visibleData, range, date), cardParams())
            page.addView(selectedDateDetails(visibleData, date))
        }
        addStatus()
    }

    private fun renderWorkouts() {
        page.removeAllViews()
        page.addView(header("Workouts"))
        addFreshnessRow()
        if (!secretStore.isAppToken()) {
            val connect = card()
            connect.addView(title("Connect your Swim Log account"))
            connect.addView(body("Connect to see your private workout history."))
            connect.addView(actionButton("Connect Swim Log") { startAuthorization(incremental = false) })
            page.addView(connect, cardParams())
        } else {
            val info = dashboard
            if (info == null) {
                val loading = card()
                loading.addView(title(if (dashboardLoading || statusText.isBlank()) "Loading workouts…" else "Workouts are unavailable"))
                if (!dashboardLoading && statusText.isNotBlank()) loading.addView(actionButton("Retry loading workouts") { statusText = ""; loadDashboard(force = true) })
                page.addView(loading, cardParams())
                if (!dashboardLoading && statusText.isBlank()) loadDashboard()
            } else {
                val summary = card()
                summary.addView(sectionLabel("LAST 30 DAYS"))
                summary.addView(body("Your latest recorded workout summaries."))
                page.addView(summary, cardParams())
                page.addView(recentCard(info.workouts, info.units), cardParams())
            }
        }
        addStatus()
    }

    private fun calendarCursor(): LocalDate = selectedCalendarDate ?: LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())

    private fun calendarControls(range: CalendarDateRange): View = card().apply {
        addView(horizontal {
            addView(calendarArrow("‹", "Previous period") { shiftCalendar(-1) }, LinearLayout.LayoutParams(dp(36), dp(40)))
            val heading = if (calendarMonthMode) {
                calendarCursor().format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))
            } else {
                val start = range.start
                val end = range.endInclusive
                val first = start.format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()))
                val last = if (start.year == end.year && start.month == end.month) end.format(DateTimeFormatter.ofPattern("d", Locale.getDefault()))
                    else end.format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()))
                "$first – $last"
            }
            addView(TextView(this@MainActivity).apply {
                text = heading
                gravity = Gravity.CENTER
                textSize = 19f
                setTypeface(null, Typeface.BOLD)
                setTextColor(NAVY)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(calendarArrow("›", "Next period") { shiftCalendar(1) }, LinearLayout.LayoutParams(dp(36), dp(40)))
            addView(outlinedButton("Today") {
                selectedCalendarDate = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())
                calendarError = null
                renderCalendar()
            }, LinearLayout.LayoutParams(dp(68), dp(36)).apply { leftMargin = dp(6) })
        })
        addView(periodSelector(), LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(8) })
    }

    private fun calendarArrow(label: String, description: String, action: () -> Unit): View = TextView(this).apply {
        text = label
        contentDescription = description
        gravity = Gravity.CENTER
        textSize = 27f
        setTextColor(BLUE)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun outlinedButton(label: String, action: () -> Unit): View = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = 13f
        setTypeface(null, Typeface.BOLD)
        setTextColor(BLUE)
        isClickable = true
        isFocusable = true
        background = GradientDrawable().apply { setColor(WHITE); cornerRadius = dp(12).toFloat(); setStroke(dp(1), BLUE) }
        setOnClickListener { action() }
    }

    private fun periodSelector(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        background = GradientDrawable().apply { setColor(WHITE); cornerRadius = dp(12).toFloat(); setStroke(dp(1), BLUE) }
        listOf(true to "Month", false to "Week").forEach { (month, label) ->
            val selected = calendarMonthMode == month
            addView(TextView(this@MainActivity).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (selected) WHITE else BLUE)
                background = if (selected) GradientDrawable().apply { setColor(BLUE); cornerRadius = dp(10).toFloat() } else null
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (calendarMonthMode != month) {
                        calendarMonthMode = month
                        calendarError = null
                        renderCalendar()
                    }
                }
            }, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
        }
    }

    private fun shiftCalendar(direction: Int) {
        val date = calendarCursor()
        selectedCalendarDate = if (calendarMonthMode) {
            val target = date.withDayOfMonth(1).plusMonths(direction.toLong())
            target.withDayOfMonth(minOf(date.dayOfMonth, target.lengthOfMonth()))
        } else date.plusWeeks(direction.toLong())
        calendarError = null
        renderCalendar()
    }

    private fun calendarGrid(data: CalendarData, range: CalendarDateRange, selectedDate: LocalDate): View = card().apply {
        val weekdays = (0..6).map { configuredWeekStart.plus(it.toLong()) }
        val weekdayRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            weekdays.forEach { day ->
                addView(TextView(this@MainActivity).apply {
                    text = day.getDisplayName(TextStyle.SHORT, Locale.getDefault())
                    gravity = Gravity.CENTER
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(MUTED)
                }, LinearLayout.LayoutParams(0, dp(28), 1f))
            }
        }
        addView(weekdayRow)
        addView(separator())
        val cellCount = if (calendarMonthMode) 42 else 7
        val totalRows = cellCount / 7
        repeat(totalRows) { rowIndex ->
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                for (column in 0..6) {
                    val date = range.start.plusDays((rowIndex * 7 + column).toLong())
                    addView(calendarDayCell(date, data, selectedDate, calendarMonthMode && date.month != calendarCursor().month),
                        LinearLayout.LayoutParams(0, if (calendarMonthMode) dp(54) else dp(68), 1f))
                }
            }
            addView(row)
            if (rowIndex < totalRows - 1) addView(separator())
        }
        addView(separator())
        addView(calendarLegend())
    }

    private fun calendarDayCell(date: LocalDate, data: CalendarData, selectedDate: LocalDate, outsideMonth: Boolean): View {
        val dayWorkouts = data.workouts.filter { it.start.toLocalDate() == date }
        val dayPlans = data.plans.filter { it.date == date }
        val dayEvents = data.events.filter { it.date == date }
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, dp(1), 0, dp(1))
            isClickable = true
            isFocusable = true
            contentDescription = buildString {
                append(date.format(DateTimeFormatter.ofPattern("MMMM d", Locale.getDefault())))
                if (dayWorkouts.isNotEmpty()) append(", ${dayWorkouts.size} workout${if (dayWorkouts.size == 1) "" else "s"}")
                if (dayPlans.isNotEmpty()) append(", ${dayPlans.size} planned")
                if (dayEvents.isNotEmpty()) append(", ${dayEvents.size} event${if (dayEvents.size == 1) "" else "s"}")
            }
            setOnClickListener {
                selectedCalendarDate = date
                renderCalendar()
            }
        }
        val selected = date == selectedDate
        cell.addView(TextView(this).apply {
            text = date.dayOfMonth.toString()
            gravity = Gravity.CENTER
            textSize = 14f
            setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(if (outsideMonth) MUTED else NAVY)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (selected) 0xFFD8F0FF.toInt() else android.graphics.Color.TRANSPARENT)
                if (selected) setStroke(dp(1), BLUE)
            }
        }, LinearLayout.LayoutParams(dp(30), dp(30)))
        val markers = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        dayWorkouts.map { workoutIcon(it.type) }.distinct().take(2).forEach { icon ->
            markers.addView(ImageView(this).apply { setImageResource(icon); contentDescription = null }, LinearLayout.LayoutParams(dp(13), dp(13)))
        }
        if (dayWorkouts.map { workoutIcon(it.type) }.distinct().size > 2) {
            markers.addView(TextView(this).apply { text = "+"; textSize = 9f; setTextColor(BLUE) })
        }
        if (dayPlans.isNotEmpty()) markers.addView(calendarDot(0xFF32B85A.toInt()))
        if (dayEvents.isNotEmpty()) markers.addView(calendarDot(NAVY))
        cell.addView(markers, LinearLayout.LayoutParams(-1, dp(16)))
        return cell
    }

    private fun calendarDot(color: Int): View = View(this).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply { leftMargin = dp(2); rightMargin = dp(2) }
    }

    private fun calendarLegend(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(calendarLegendItem(R.drawable.ic_workout_pool, null, "Swim"), LinearLayout.LayoutParams(0, dp(28), 1f))
        addView(calendarLegendItem(R.drawable.ic_workout_run, null, "Workout"), LinearLayout.LayoutParams(0, dp(28), 1f))
        addView(calendarLegendItem(null, 0xFF32B85A.toInt(), "Planned"), LinearLayout.LayoutParams(0, dp(28), 1f))
        addView(calendarLegendItem(null, NAVY, "Event"), LinearLayout.LayoutParams(0, dp(28), 1f))
    }

    private fun calendarLegendItem(icon: Int?, dotColor: Int?, label: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        if (icon != null) addView(ImageView(this@MainActivity).apply { setImageResource(icon) }, LinearLayout.LayoutParams(dp(15), dp(15)))
        else addView(calendarDot(dotColor ?: NAVY))
        addView(TextView(this@MainActivity).apply { text = label; textSize = 10f; setTextColor(TEXT); setPadding(dp(3), 0, 0, 0) })
    }

    private fun selectedDateDetails(data: CalendarData, date: LocalDate): View {
        val section = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        section.addView(TextView(this).apply {
            val today = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())
            text = if (date == today) "Today, ${date.format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()))}"
                else date.format(DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.getDefault()))
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(NAVY)
            setPadding(dp(18), dp(10), dp(18), dp(2))
        })
        val workouts = data.workouts.filter { it.start.toLocalDate() == date }.sortedBy { it.start }
        val plans = data.plans.filter { it.date == date }
        val events = data.events.filter { it.date == date }
        if (workouts.isEmpty() && plans.isEmpty() && events.isEmpty()) {
            section.addView(card().apply { addView(body("No workouts, plans, or events for this day.")) }, cardParams())
        }
        workouts.forEach { workout ->
            val detail = buildList {
                UnitFormatter.workoutDistance(workout, dashboard?.units ?: DisplayUnits())?.let(::add)
                workout.start.format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())).let(::add)
            }.joinToString(" · ")
            section.addView(calendarEntry(workoutIcon(workout.type), activityLabel(workout.type), detail), cardParams())
        }
        plans.forEach { plan ->
            val prefix = if (plan.status == "completed") "Completed plan" else "Planned"
            val details = buildList {
                plan.distanceMeters?.let { add(UnitFormatter.planned(it, plan.type, dashboard?.units ?: DisplayUnits())) }
                plan.startTime?.let { formatCalendarTime(it)?.let(::add) }
            }.joinToString(" · ")
            section.addView(calendarEntry(R.drawable.ic_calendar_marker, "$prefix: ${plan.title}", details), cardParams())
        }
        events.forEach { event ->
            val details = listOfNotNull(event.startTime?.let(::formatCalendarTime), event.location).joinToString(" · ").ifBlank { "Event" }
            section.addView(calendarEntry(R.drawable.ic_calendar_marker, event.title, details), cardParams())
        }
        return section
    }

    private fun calendarEntry(icon: Int, heading: String, detail: String): View = card().apply {
        addView(horizontal {
            addView(ImageView(this@MainActivity).apply { setImageResource(icon); contentDescription = null },
                LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(12) })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(title(heading))
                if (detail.isNotBlank()) addView(body(detail))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })
    }

    private fun formatCalendarTime(value: String): String? {
        val normalized = value.trim().take(5)
        return runCatching { java.time.LocalTime.parse(normalized).format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())) }.getOrNull()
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

    private fun bottomNavigation(): View {
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(WHITE)
            elevation = dp(8).toFloat()
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        listOf(
            Tab.HOME to ("Home" to R.drawable.ic_nav_home),
            Tab.CALENDAR to ("Calendar" to R.drawable.ic_nav_calendar),
            Tab.WORKOUTS to ("Workouts" to R.drawable.ic_nav_workouts),
            Tab.SETTINGS to ("Settings" to R.drawable.ic_nav_settings),
        ).forEach { (tab, item) ->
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

    private fun header(title: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xFF073A75.toInt(), 0xFF062F62.toInt()),
        )
        setPadding(dp(16), dp(3), dp(16), 0)
        addView(horizontal {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_swimmer_mark)
                contentDescription = null
            }, LinearLayout.LayoutParams(dp(42), dp(32)).apply { rightMargin = dp(8) })
            addView(TextView(this@MainActivity).apply {
                text = "Swim Log"
                textSize = 20f
                setTypeface(null, Typeface.BOLD)
                setTextColor(WHITE)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_header_more)
                contentDescription = "More options"
                isClickable = true
                isFocusable = true
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setOnClickListener { view ->
                    android.widget.PopupMenu(this@MainActivity, view).apply {
                        HeaderMenuItems.entries.forEach { entry ->
                            menu.add(entry.label).apply {
                                when (entry.action) {
                                    HeaderMenuAction.LOGOUT -> {
                                        isEnabled = secretStore.isAppToken()
                                        setOnMenuItemClickListener { disconnectAccount(); true }
                                    }
                                    HeaderMenuAction.SETTINGS -> setOnMenuItemClickListener { showScreen(Tab.SETTINGS); true }
                                    HeaderMenuAction.UPLOAD_WORKOUT -> setOnMenuItemClickListener { showScreen(Tab.UPLOAD); true }
                                }
                            }
                        }
                        show()
                    }
                }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        })
        addView(TextView(this@MainActivity).apply {
            text = title
            textSize = 24f
            setTypeface(null, Typeface.BOLD)
            setTextColor(WHITE)
            setPadding(0, 0, 0, dp(7))
        })
        addView(View(this@MainActivity).apply { setBackgroundColor(CYAN) }, LinearLayout.LayoutParams(-1, dp(3)))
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
        if (statusText.isNotBlank()) {
            status = TextView(this).apply { text = statusText; setTextColor(TEXT); textSize = 13f; setPadding(dp(20), dp(12), dp(20), dp(8)) }
            page.addView(status, cardParams())
        }
        if (refreshFailed && secretStore.isAppToken() && (dashboard != null || calendarData != null)) {
            page.addView(actionButton("Retry refresh") { statusText = ""; refreshVisibleData() }, cardParams())
        }
    }

    private fun addFreshnessRow() {
        if (!secretStore.isAppToken()) return
        val savedAt = if (currentTab == Tab.CALENDAR) calendarFetchedAt else dashboardFetchedAt
        val isUpdating = dashboardLoading || (currentTab == Tab.CALENDAR && calendarLoadingRange != null)
        val message = when {
            isUpdating && savedAt > 0 -> "Updating · last updated ${formatSavedTime(savedAt)}"
            isUpdating -> "Loading your Swim Log data…"
            savedAt > 0 -> "Last updated ${formatSavedTime(savedAt)} · Swipe down to refresh"
            cachePrimed -> "Loading your Swim Log data…"
            else -> ""
        }
        if (message.isBlank()) return
        page.addView(TextView(this).apply {
            text = message
            textSize = 12f
            setTextColor(MUTED)
            setPadding(dp(20), dp(5), dp(20), dp(5))
        })
    }

    private fun formatSavedTime(savedAt: Long): String =
        java.time.Instant.ofEpochMilli(savedAt).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.getDefault()))

    private fun updateRefreshIndicator() {
        swipeRefreshLayout?.isRefreshing = dashboardLoading ||
            (currentTab == Tab.CALENDAR && calendarLoadingRange != null)
    }

    private fun refreshCurrentScreen() {
        if (::page.isInitialized) showScreen(currentTab)
    }

    private fun renderCurrentTab() {
        when (currentTab) {
            Tab.HOME -> renderDashboard()
            Tab.CALENDAR -> renderCalendar()
            Tab.WORKOUTS -> renderWorkouts()
            Tab.SETTINGS -> renderSettings()
            Tab.UPLOAD -> renderUploadWorkout()
        }
    }

    private fun primeLocalCache() {
        if (cachePrimeStarted) return
        cachePrimeStarted = true
        lifecycleScope.launch {
            val site = secretStore.endpoint()
            val token = secretStore.token()
            try {
                if (site != null && token != null && secretStore.isAppToken()) {
                    val partition = secretStore.ensureCachePartition()
                    cachePartition = partition
                    val dashboardKey = CachePolicy.dashboardKey(partition)
                    val entry = serverCache.read(dashboardKey)
                    if (entry != null && isCurrentConnection(site, token) && cachePartition == partition) {
                        runCatching {
                            val snapshot = ScreenCacheCodec.decodeDashboard(entry.value)
                            snapshot to ScreenCacheCodec.dashboardData(snapshot)
                        }.onSuccess { (snapshot, data) ->
                                dashboard = data
                                configuredWeekStart = parseWeekStart(snapshot.firstDayOfWeek)
                                landActivitiesAvailable = snapshot.landActivitiesAvailable
                                dashboardFetchedAt = entry.savedAtMillis
                            }
                            .onFailure { serverCache.delete(dashboardKey) }
                    }
                } else {
                    cachePartition = null
                    serverCache.clearAll()
                }
            } catch (_: Exception) {
                // A missing/unavailable cache must never prevent the normal server load.
            }
            cachePrimed = true
            renderCurrentTab()
            refreshStaleScreenData()
        }
    }

    private fun refreshStaleScreenData() {
        if (!cachePrimed || !secretStore.isAppToken()) return
        loadDashboard()
        if (currentTab == Tab.CALENDAR && dashboard != null) {
            val date = calendarCursor()
            loadCalendar(CalendarDateRanges.visible(date, calendarMonthMode, configuredWeekStart))
        }
    }

    private fun refreshVisibleData() {
        if (!secretStore.isAppToken()) {
            updateRefreshIndicator()
            return
        }
        refreshFailed = false
        statusText = ""
        if (currentTab == Tab.CALENDAR && dashboard != null) {
            val date = calendarCursor()
            loadCalendar(CalendarDateRanges.visible(date, calendarMonthMode, configuredWeekStart), force = true)
        }
        loadDashboard(force = true)
        renderCurrentTab()
        updateRefreshIndicator()
    }

    private fun isCurrentConnection(site: String, token: String): Boolean =
        secretStore.endpoint() == site && secretStore.token() == token && secretStore.isAppToken()

    private fun parseWeekStart(value: String): DayOfWeek = when (value) {
        "monday" -> DayOfWeek.MONDAY
        "saturday" -> DayOfWeek.SATURDAY
        else -> DayOfWeek.SUNDAY
    }

    private fun loadCalendar(range: CalendarDateRange, force: Boolean = false) {
        if (!cachePrimed || calendarLoadingRange == range) return
        if (!force && calendarDataRange == range && CachePolicy.isFresh(calendarFetchedAt, System.currentTimeMillis())) return
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val partition = cachePartition ?: secretStore.ensureCachePartition().also { cachePartition = it }
        val requestId = ++calendarRequestId
        val cacheKey = CachePolicy.calendarKey(partition, range)
        calendarLoadingRange = range
        calendarError = null
        refreshFailed = false
        updateRefreshIndicator()
        lifecycleScope.launch {
            try {
                if (!force) {
                    val cached = runCatching { serverCache.read(cacheKey) }.getOrNull()
                    if (requestId != calendarRequestId || !isCurrentConnection(site, token)) return@launch
                    if (cached != null) {
                        val cachedData = runCatching {
                            ScreenCacheCodec.calendarData(ScreenCacheCodec.decodeCalendar(cached.value))
                        }.getOrNull()
                        if (cachedData == null) runCatching { serverCache.delete(cacheKey) } else {
                            calendarData = cachedData
                            calendarDataRange = range
                            calendarFetchedAt = cached.savedAtMillis
                            if (currentTab == Tab.CALENDAR) renderCalendar()
                            if (CachePolicy.isFresh(cached.savedAtMillis, System.currentTimeMillis())) return@launch
                        }
                    }
                }

                val zone = dashboard?.zone ?: ZoneId.systemDefault()
                val raw = appApi.get(site, token, "calendar?start=${range.start}&end=${range.endInclusive}")
                var result = CalendarResponseParser.parse(raw, zone)
                if (landActivitiesAvailable) {
                    val workouts = mutableListOf<DashboardWorkout>()
                    var pageNumber = 1
                    while (pageNumber <= 10) {
                        val path = "workouts?date_from=${range.start}&date_to=${range.endInclusive}&per_page=100&page=$pageNumber&include_land=1"
                        val workoutResponse = appApi.get(site, token, path)
                        val rows = DashboardResponseParser.parseWorkouts(workoutResponse, zone)
                        workouts += rows
                        val pages = Json.parseToJsonElement(workoutResponse).jsonObject["pages"]?.toString()?.toIntOrNull() ?: pageNumber
                        if (pageNumber >= pages || rows.isEmpty()) break
                        pageNumber++
                    }
                    result = result.copy(workouts = workouts.distinctBy { it.id }.sortedByDescending { it.start })
                }
                if (requestId != calendarRequestId || !isCurrentConnection(site, token)) return@launch
                calendarData = result
                calendarDataRange = range
                calendarFetchedAt = System.currentTimeMillis()
                calendarError = null
                refreshFailed = false
                statusText = ""
                runCatching { serverCache.write(cacheKey, ScreenCacheCodec.encodeCalendar(ScreenCacheCodec.calendarSnapshot(result)), calendarFetchedAt) }
            } catch (_: AppApiNetworkException) {
                if (requestId == calendarRequestId && isCurrentConnection(site, token)) {
                    calendarError = "Check your connection, then retry."
                    if (calendarDataRange == range) statusText = "Calendar refresh failed. Showing saved results."
                    refreshFailed = true
                }
            } catch (failure: AppApiRequestException) {
                if (requestId == calendarRequestId && isCurrentConnection(site, token)) {
                    calendarError = if (failure.status == 403) "Swim Log denied calendar access. Check the account's REST API Access setting." else "Try again in a moment."
                    if (calendarDataRange == range) statusText = "Calendar refresh failed. Showing saved results."
                    refreshFailed = true
                }
            } catch (_: Exception) {
                if (requestId == calendarRequestId && isCurrentConnection(site, token)) {
                    calendarError = "Try again in a moment."
                    if (calendarDataRange == range) statusText = "Calendar refresh failed. Showing saved results."
                    refreshFailed = true
                }
            } finally {
                if (requestId == calendarRequestId) {
                    calendarLoadingRange = null
                    updateRefreshIndicator()
                    if (currentTab == Tab.CALENDAR) renderCalendar()
                }
            }
        }
    }

    private fun loadDashboard(force: Boolean = false) {
        if (!cachePrimed || dashboardLoading) return
        if (!force && dashboard != null && CachePolicy.isFresh(dashboardFetchedAt, System.currentTimeMillis())) return
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val partition = cachePartition ?: secretStore.ensureCachePartition().also { cachePartition = it }
        val requestId = ++dashboardRequestId
        dashboardLoading = true
        refreshFailed = false
        if (dashboard == null) statusText = "Loading your Swim Log data…"
        updateRefreshIndicator()
        renderCurrentTab()
        lifecycleScope.launch {
            try {
                val meRaw = appApi.get(site, token, "me")
                val (name, zoneAndUnits) = DashboardResponseParser.parseMe(meRaw)
                val (zone, units) = zoneAndUnits
                val today = LocalDate.now(zone)
                val start = today.minusDays(30)
                val me = Json.parseToJsonElement(meRaw).jsonObject
                val firstDay = me["preferences"]?.jsonObject?.get("calendar_first_day")?.toString()?.trim('"')
                    ?.takeIf { it in setOf("monday", "saturday") } ?: "sunday"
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
                if (requestId != dashboardRequestId || !isCurrentConnection(site, token)) return@launch
                configuredWeekStart = parseWeekStart(firstDay)
                landActivitiesAvailable = land
                dashboard = DashboardData(name, zone, units, workoutRows, planned)
                dashboardFetchedAt = System.currentTimeMillis()
                statusText = ""
                refreshFailed = false
                val snapshot: DashboardSnapshot = ScreenCacheCodec.dashboardSnapshot(dashboard!!, firstDay, land)
                runCatching { serverCache.write(CachePolicy.dashboardKey(partition), ScreenCacheCodec.encodeDashboard(snapshot), dashboardFetchedAt) }
            } catch (_: AppApiNetworkException) {
                if (requestId == dashboardRequestId && isCurrentConnection(site, token)) {
                    statusText = if (dashboard != null) "Could not refresh. Showing the last loaded data." else "Could not reach Swim Log. Check your connection and try again."
                    refreshFailed = true
                }
            } catch (failure: AppApiRequestException) {
                if (requestId == dashboardRequestId && isCurrentConnection(site, token)) {
                    statusText = if (failure.status == 403) "Swim Log access is unavailable. Check REST API Access in your Swim Log account settings." else "Could not load your dashboard. Try again later."
                    refreshFailed = true
                }
            } catch (_: Exception) {
                if (requestId == dashboardRequestId && isCurrentConnection(site, token)) {
                    statusText = if (dashboard != null) "Could not refresh. Showing the last loaded data." else "Could not load your dashboard. Try again later."
                    refreshFailed = true
                }
            } finally {
                if (requestId == dashboardRequestId) {
                    dashboardLoading = false
                    updateRefreshIndicator()
                    renderCurrentTab()
                }
            }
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
                        if (!incremental) {
                            dashboardRequestId++
                            dashboardLoading = false
                            calendarRequestId++
                            calendarLoadingRange = null
                            runCatching { serverCache.clearAll() }
                            cachePartition = secretStore.rotateCachePartition()
                            dashboard = null
                            dashboardFetchedAt = 0L
                            calendarData = null
                            calendarDataRange = null
                            calendarFetchedAt = 0L
                            landActivitiesAvailable = false
                        }
                        secretStore.saveAppToken(grant.token, grant.scopes)
                        if (incremental) {
                            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(HC_ENABLED, true).apply()
                            statusText = "Health Connect upload is authorized. Choose Android read permissions next."
                            requestReadPermissions()
                        } else {
                            statusText = "Swim Log account connected. Health Connect sync remains off until you enable it."
                        }
                        refreshCurrentScreen()
                        if (currentTab == Tab.HOME || currentTab == Tab.CALENDAR || currentTab == Tab.WORKOUTS || currentTab == Tab.SETTINGS) loadDashboard()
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
        cachePartition = null
        dashboardRequestId++
        dashboardLoading = false
        dashboard = null
        dashboardFetchedAt = 0L
        landActivitiesAvailable = false
        calendarRequestId++
        calendarLoadingRange = null
        calendarData = null
        calendarDataRange = null
        calendarFetchedAt = 0L
        refreshFailed = false
        lifecycleScope.launch { runCatching { serverCache.clearAll() } }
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
        val site = secretStore.endpoint() ?: return
        val partition = cachePartition ?: secretStore.ensureCachePartition().also { cachePartition = it }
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
                val response = appApi.patchPreferences(site, token, payload)
                if (!isCurrentConnection(site, token) || cachePartition != partition) {
                    updatingSettings = false
                    return@launch
                }
                val (name, zoneAndUnits) = DashboardResponseParser.parseMe(response)
                val existing = dashboard
                dashboard = DashboardData(name, zoneAndUnits.first, zoneAndUnits.second, existing?.workouts.orEmpty(), existing?.planned)
                dashboardFetchedAt = System.currentTimeMillis()
                dashboard?.let { data ->
                    val firstDay = when (configuredWeekStart) {
                        DayOfWeek.MONDAY -> "monday"
                        DayOfWeek.SATURDAY -> "saturday"
                        else -> "sunday"
                    }
                    val snapshot = ScreenCacheCodec.dashboardSnapshot(data, firstDay, landActivitiesAvailable)
                    runCatching { serverCache.write(CachePolicy.dashboardKey(partition), ScreenCacheCodec.encodeDashboard(snapshot), dashboardFetchedAt) }
                }
                statusText = "Display preferences saved."
                refreshFailed = false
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

    private enum class Tab { HOME, CALENDAR, WORKOUTS, SETTINGS, UPLOAD }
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
