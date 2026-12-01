Warning: truncated output (original token count: 38805)
Total output lines: 2899

package com.cmolnar65.swimlog

import android.content.Intent
import android.app.AlertDialog
import android.app.DatePickerDialog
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
import android.widget.ProgressBar
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
import com.cmolnar65.swimlog.account.GoalScreenLogic
import com.cmolnar65.swimlog.account.SwimGoal
import com.cmolnar65.swimlog.account.LocationResponseParser
import com.cmolnar65.swimlog.account.SwimLocation
import com.cmolnar65.swimlog.account.DashboardData
import com.cmolnar65.swimlog.account.DashboardResponseParser
import com.cmolnar65.swimlog.account.DashboardWorkout
import com.cmolnar65.swimlog.account.DisplayUnits
import com.cmolnar65.swimlog.account.PlannedWorkoutSummary
import com.cmolnar65.swimlog.account.UnitFormatter
import com.cmolnar65.swimlog.account.WorkoutDetailParser
import com.cmolnar65.swimlog.account.WorkoutFilters
import com.cmolnar65.swimlog.account.WorkoutScreenLogic
import com.cmolnar65.swimlog.account.WorkoutPage
import com.cmolnar65.swimlog.cache.CachePolicy
import com.cmolnar65.swimlog.cache.LocalServerCache
import com.cmolnar65.swimlog.cache.ScreenCacheCodec
import com.cmolnar65.swimlog.cache.DashboardSnapshot
import com.cmolnar65.swimlog.cache.WorkoutListSnapshot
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
import java.time.YearMonth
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
    private lateinit var workoutDetailBackCallback: OnBackPressedCallback
    private lateinit var goalScreenBackCallback: OnBackPressedCallback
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
    private var workoutFilters: WorkoutFilters? = null
    private var workoutRows: List<DashboardWorkout> = emptyList()
    private var workoutPage = 0
    private var workoutPages = 1
    private var workoutTotal: Int? = null
    private var workoutListLoaded = false
    private var workoutListLoading = false
    private var workoutListError: String? = null
    private var workoutFailedPage: Int? = null
    private var workoutListFetchedAt = 0L
    private var workoutListRequestId = 0
    private var selectedWorkout: DashboardWorkout? = null
    private var workoutDetailSections: List<com.cmolnar65.swimlog.account.WorkoutDetailSection>? = null
    private var workoutDetailLoading = false
    private var workoutDetailError: String? = null
    private var workoutDetailRequestId = 0
    private var workoutReturnTab = Tab.WORKOUTS
    private var goals: List<SwimGoal>? = null
    private var goalsLoading = false
    private var goalsError: String? = null
    private var goalsRequestId = 0
    private var goalAddType: String? = null
    private var goalCreateLoading = false
    private var goalDraftValues: Map<String, String> = emptyMap()
    private var goalDraftStart: LocalDate? = null
    private var goalDraftEnd: LocalDate? = null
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
    private var uploadLocations: List<SwimLocation> = emptyList()
    private var uploadLocationsLoading = false
    private var uploadLocationsLoaded = false
    private var selectedUploadLocationId: Long? = null
    private var selectedUploadLocationName: String? = null
    private var uploadLocationsRequestId = 0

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
        workoutDetailBackCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = closeWorkoutDetails()
        }
        onBackPressedDispatcher.addCallback(this, workoutDetailBackCallback)
        goalScreenBackCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (goalAddType != null) {
                    goalAddType = null
                    renderGoals()
                } else showScreen(Tab.HOME)
            }
        }
        onBackPressedDispatcher.addCallback(this, goalScreenBackCallback)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(NAVY),
            navigationBarStyle = SystemBarStyle.light(WHITE, WHITE),
        )
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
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
        goalScreenBackCallback.isEnabled = tab == Tab.GOALS
        workoutDetailBackCallback.isEnabled = tab == Tab.WORKOUTS && selectedWorkout != null
        if (::workoutDetailBackCallback.isInitialized) {
            workoutDetailBackCallback.isEnabled = tab == Tab.WORKOUTS && selectedWorkout != null
        }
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
            Tab.GOALS -> renderGoals()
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
                page.addView(dashboardGoalsCard(info.units), cardParams())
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

    private fun dashboardGoalsCard(units: DisplayUnits): View {
        val tile = card()
        tile.addView(sectionLabel("GOALS"))
        val today = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())
        val featured = goals?.let { GoalScreenLogic.featured(it, today) }.orEmpty()
        when {
            goalsLoading && goals == null -> tile.addView(body("Loading your goals…"))
            goalsError != null && goals == null -> {
                tile.addView(body("Goals could not be loaded."))
                tile.addView(outlinedButton("Retry") { goalsError = null; loadGoals(force = true) })
            }
            featured.isEmpty() -> {
                tile.addView(title("No current or completed goals"))
                tile.addView(body("Tap to view goals or create your first goal."))
            }
            else -> featured.forEach { goal ->
                val end = goal.endDate?.format(DateTimeFormatter.ofPattern("MMM d, yyyy")) ?: ""
                tile.addView(title(goal.title))
                tile.addView(body("${goal.progressLabel(units)} · ${if (goal.status == "achieved") "Completed ${goal.completionDate?.format(DateTimeFormatter.ofPattern("MMM d, yyyy")).orEmpty()}" else "Due $end"}"))
                ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = goal.progressPercent.toInt()
                    progressTintList = android.content.res.ColorStateList.valueOf(BLUE)
                }.also { tile.addView(it, LinearLayout.LayoutParams(-1, dp(7)).apply { topMargin = dp(3); bottomMargin = dp(7) }) }
            }
        }
        tile.addView(outlinedButton("View all goals") { openGoals() })
        tile.isClickable = true
        tile.isFocusable = true
        tile.setOnClickListener { openGoals() }
        if (goals == null && !goalsLoading && goalsError == null) loadGoals()
        return tile
    }

    private fun openGoals() {
        goalAddType = null
        goalsError = null
        showScreen(Tab.GOALS)
    }

    private fun renderGoals() {
        page.removeAllViews()
        page.addView(header("Goals"))
        addFreshnessRow()
        val type = goalAddType
        if (type != null) {
            renderGoalForm(type)
            addStatus()
            return
        }
        page.addView(actionButton("‹  Back to dashboard") { showScreen(Tab.HOME) }, cardParams())
        val token = secretStore.token()
        if (!secretStore.isAppToken()) {
            page.addView(card().apply {
                addView(title("Connect your Swim Log account"))
                addView(body("Connect to view and manage your private swim goals."))
                addView(actionButton("Connect Swim Log") { startAuthorization(incremental = false) })
            }, cardParams())
            addStatus()
            return
        }
        val list = goals
        when {
            list == null && goalsLoading -> page.addView(card().apply { addView(title("Loading goals…")) }, cardParams())
            list == null && goalsError != null -> page.addView(card().apply {
                addView(title("Goals are unavailable"))
                addView(body(goalsError.orEmpty()))
                addView(actionButton("Retry") { goalsError = null; loadGoals(force = true) })
            }, cardParams())
            list == null -> page.addView(card().apply { addView(title("Loading goals…")) }, cardParams())
            list.isEmpty() -> page.addView(card().apply {
                addView(title("No goals yet"))
                addView(body("Create a private goal and track progress from your Swim Log workouts."))
            }, cardParams())
            else -> {
                val today = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())
                GoalScreenLogic.displayOrder(list, today).forEach { goal -> page.addView(goalCard(goal, dashboard?.units ?: DisplayUnits()), cardParams()) }
            }
        }
        val add = card()
        add.addView(sectionLabel("ADD A GOAL"))
        add.addView(body("Choose a goal type. Swim Log validates it against your account's workout and performance data."))
        if ("goals:write" !in secretStore.appScopes()) {
            add.addView(body("Goal creation is not enabled for this account token. Reconnect the account to request goal access."))
        } else {
            GoalScreenLogic.supportedTypes.chunked(2).forEach { pair ->
                add.addView(horizontal {
                    pair.forEach { goalType ->
                        addView(outlinedButton(GoalScreenLogic.typeLabel(goalType)) { beginGoalForm(goalType) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
                    }
                    if (pair.size == 1) addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
                })
            }
        }
        page.addView(add, cardParams())
        if (goals == null && !goalsLoading && goalsError == null) loadGoals()
        addStatus()
    }

    private fun goalCard(goal: SwimGoal, units: DisplayUnits): View = card().apply {
        addView(sectionLabel(GoalScreenLogic.typeLabel(goal.type).uppercase(Locale.getDefault())))
        addView(title(goal.title))
        val dateRange = listOfNotNull(goal.startDate, goal.endDate).distinct().joinToString(" – ") { it.format(DateTimeFormatter.ofPattern("MMM d, yyyy")) }
        if (dateRange.isNotBlank()) addView(body(dateRange))
        addView(body(goal.progressLabel(units)))
        val statusLabel = when (goal.status) {
            "achieved" -> "Completed${goal.completionDate?.let { " · ${it.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}" }.orEmpty()}"
            "missed", "expired" -> "Missed"
            else -> "${goal.progressPercent.toInt()}% complete · ${goal.status.replace('_', ' ').replaceFirstChar(Char::uppercase)}"
        }
        addView(body(statusLabel))
        ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = goal.progressPercent.toInt()
            progressTintList = android.content.res.ColorStateList.valueOf(BLUE)
        }.also { addView(it, LinearLayout.LayoutParams(-1, dp(7)).apply { topMargin = dp(3); bottomMargin = dp(6) }) }
        addView(actionButton("Delete goal") {
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Delete this goal?")
                .setMessage("Goals with recorded achievements cannot be deleted. This action cannot be undone.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ -> deleteGoal(goal) }
                .show()
        })
    }

    private fun beginGoalForm(type: String) {
        val today = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())
        val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
        goalDraftStart = if (type == "weekly_frequency") monday else today
        goalDraftEnd = when (type) {
            "monthly_distance" -> YearMonth.from(today).atEndOfMonth()
            "weekly_frequency" -> monday.plusDays(6)
            "single_performance", "pb_improvement" -> today.plusDays(90)
            else -> today.plusDays(29)
        }
        goalAddType = type
        goalDraftValues = emptyMap()
        renderGoals()
    }

    private fun renderGoalForm(type: String) {
        page.addView(actionButton("‹  Back to goals") { goalAddType = null; renderGoals() }, cardParams())
        val form = card()
        form.addView(sectionLabel("NEW GOAL"))
        form.addView(title(GoalScreenLogic.typeLabel(type)))
        form.addView(body("Progress is calculated from your private Swim Log workout records. Dates and goal rules are validated by Swim Log."))
        val fields = linkedMapOf<String, EditText>()
        goalTextField(form, fields, "title", "Title (optional)", "Give this goal a name", InputType.TYPE_CLASS_TEXT)
        if (type in setOf("single_performance", "period_distance", "single_workout_distance", "monthly_distance", "pb_improvement", "single_workout_pb")) {
            val unitSpinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Meters (m)", "Yards (yd)"))
                setSelection(if (goalDraftValues["course_unit"] == "yd" || (goalDraftValues["course_unit"] == null && dashboard?.units?.swimCourse == "yd")) 1 else 0)
            }
            form.addView(body("Swim course unit"))
            form.addView(unitSpinner)
            fields["course_unit"] = EditText(this).apply { tag = unitSpinner }
        }
        when (type) {
            "single_performance" -> {
                goalTextField(form, fields, "target_distance_value", "Race distance", "For example 50, 100, 200, 400", InputType.TYPE_CLASS_NUMBER)
                goalTextField(form, fields, "target_pace", "Target pace", "M:SS.hh per length", InputType.TYPE_CLASS_TEXT)
                addGoalEndDate(form, goalDraftEnd ?: LocalDate.now().plusDays(90))
            }
            "pb_improvement" -> {
                goalTextField(form, fields, "target_distance_value", "Race distance", "For example 50, 100, 200, 400", InputType.TYPE_CLASS_NUMBER)
                goalTextField(form, fields, "target_improvement_seconds", "Improvement target (seconds)", "For example 0.50", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
                val stroke = Spinner(this).apply {
                    adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Freestyle (FR)", "Breaststroke (BR)", "Backstroke (BACK)", "Butterfly (FLY)", "Mixed (MIXED)"))
                    setSelection(listOf("FR", "BR", "BACK", "FLY", "MIXED").indexOf(goalDraftValues["stroke"]).coerceAtLeast(0))
                }
                form.addView(body("Stroke")); form.addView(stroke)
                fields["stroke"] = EditText(this).apply { tag = stroke }
                addGoalEndDate(form, goalDraftEnd ?: LocalDate.now().plusDays(90))
            }
            "period_distance", "single_workout_distance", "single_workout_pb", "monthly_distance" -> {
                goalTextField(form, fields, "target_distance", "Target distance", "Distance in the selected course unit", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
                if (type == "single_workout_distance" || type == "single_workout_pb") goalTextField(form, fields, "target_duration", "Optional maximum time", "H:MM:SS", InputType.TYPE_CLASS_TEXT)
                if (type == "monthly_distance") {
                    goalTextField(form, fields, "start_month", "First month", "YYYY-MM", InputType.TYPE_CLASS_TEXT).setText(goalDraftValues["start_month"] ?: GoalScreenLogic.currentMonthString(goalDraftStart ?: LocalDate.now()))
                    goalTextField(form, fields, "end_month", "Last month", "YYYY-MM", InputType.TYPE_CLASS_TEXT).setText(goalDraftValues["end_month"] ?: GoalScreenLogic.currentMonthString(goalDraftEnd ?: LocalDate.now()))
                } else addGoalDateRange(form)
            }
            "weekly_frequency" -> {
                goalTextField(form, fields, "frequency_per_week", "Swims per week", "1 to 14", InputType.TYPE_CLASS_NUMBER)
                addGoalDateRange(form, weeklyBoundaries = true)
            }
            "period_duration", "single_duration" -> {
                goalTextField(form, fields, "target_duration", "Target swim time", "H:MM:SS", InputType.TYPE_CLASS_TEXT)
                addGoalDateRange(form)
            }
            "period_count" -> {
                goalTextField(form, fields, "target_count", "Number of swim workouts", "For example 12", InputType.TYPE_CLASS_NUMBER)
                addGoalDateRange(form)
            }
        }
        val save = actionButton(if (goalCreateLoading) "Saving goal…" else "Save goal") {}
        save.setOnClickListener {
            if (!goalCreateLoading) {
                try {
                    unitFieldValue(fields)?.let { fields["course_unit"]?.setText(it) }
                    strokeFieldValue(fields)?.let { fields["stroke"]?.setText(it) }
                    val values = fields.mapValues { inputValue(it.value) }.toMutableMap()
                    values["start_date"] = goalDraftStart?.toString().orEmpty()
                    values["end_date"] = goalDraftEnd?.toString().orEmpty()
                    val payload = GoalScreenLogic.createPayload(type, values)
                    goalDraftValues = values
                    goalCreateLoading = true
                    statusText = "Saving your goal…"
                    save.text = "Saving goal…"
                    save.isEnabled = false
                    createGoal(payload)
                } catch (failure: IllegalArgumentException) {
                    statusText = failure.message ?: "Check the goal details and try again."
                    addStatus()
                }
            }
        }
        save.isEnabled = "goals:write" in secretStore.appScopes()
        form.addView(save)
        if ("goals:write" !in secretStore.appScopes()) form.addView(body("Goal write access is not included in this account connection."))
        page.addView(form, cardParams())
    }

    private fun goalTextField(container: LinearLayout, fields: MutableMap<String, EditText>, key: String, label: String, hint: String, inputType: Int): EditText {
        container.addView(body(label))
        val input = EditText(this).apply {
            this.hint = hint
            this.inputType = inputType
            textSize = 15f
            setSingleLine(true)
            goalDraftValues[key]?.let { setText(it) }
        }
        container.addView(input)
        fields[key] = input
        return input
    }

    private fun addGoalEndDate(container: LinearLayout, initial: LocalDate) {
        goalDraftEnd = initial
        val button = outlinedButton("Due ${initial.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}") {}
        button.setOnClickListener {
            val date = goalDraftEnd ?: initial
            DatePickerDialog(this, { _, year, month, day ->
                goalDraftEnd = LocalDate.of(year, month + 1, day)
                (button as TextView).text = "Due ${goalDraftEnd!!.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}"
            }, date.year, date.monthValue - 1, date.dayOfMonth).show()
        }
        container.addView(body("Due date")); container.addView(button)
    }

    private fun addGoalDateRange(container: LinearLayout, weeklyBoundaries: Boolean = false) {
        var startButton: TextView? = null
        var endButton: TextView? = null
        fun update() {
            startButton?.text = "From ${goalDraftStart?.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}"
            endButton?.text = "Through ${goalDraftEnd?.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}"
        }
        fun chooseDate(isStart: Boolean) {
            val date = if (isStart) goalDraftStart ?: LocalDate.now() else goalDraftEnd ?: LocalDate.now()
            DatePickerDialog(this, { _, year, month, day ->
                val chosen = LocalDate.of(year, month + 1, day)
                if (isStart) {
                    goalDraftStart = if (weeklyBoundaries) chosen.minusDays((chosen.dayOfWeek.value - 1).toLong()) else chosen
                    if (goalDraftEnd == null || goalDraftEnd!! < goalDraftStart) goalDraftEnd = goalDraftStart!!.plusDays(if (weeklyBoundaries) 6 else 29)
                } else {
                    goalDraftEnd = if (weeklyBoundaries) chosen.plusDays((7 - chosen.dayOfWeek.value).toLong()) else chosen
                }
                update()
            }, date.year, date.monthValue - 1, date.dayOfMonth).show()
        }
        startButton = outlinedButton("From ${goalDraftStart?.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}") { chooseDate(true) } as TextView
        endButton = outlinedButton("Through ${goalDraftEnd?.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}") { chooseDate(false) } as TextView
        container.addView(body(if (weeklyBoundaries) "Complete Monday–Sunday weeks" else "Date range"))
        container.addView(startButton)
        container.addView(endButton)
    }

    private fun inputValue(input: EditText): String = input.text?.toString()?.trim().orEmpty()

    private fun unitFieldValue(fields: Map<String, EditText>): String? {
        val spinner = fields["course_unit"]?.tag as? Spinner ?: return null
        return if (spinner.selectedItemPosition == 1) "yd" else "m"
    }

    private fun strokeFieldValue(fields: Map<String, EditText>): String? {
        val spinner = fields["stroke"]?.tag as? Spinner ?: return null
        return listOf("FR", "BR", "BACK", "FLY", "MIXED").getOrNull(spinner.selectedItemPosition)
    }

    private fun loadGoals(force: Boolean = false) {
        if (goalsLoading || (!force && goals != null) || !secretStore.isAppToken()) return
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val requestId = ++goalsRequestId
        goalsLoading = true
        goalsError = null
        lifecycleScope.launch {
            try {
                val result = GoalScreenLogic.parse(appApi.get(site, token, "goals"))
                if (requestId != goalsRequestId || !isCurrentConnection(site, token)) return@launch
                goals = result
            } catch (_: AppApiNetworkException) {
                if (requestId == goalsRequestId) goalsError = "Check your connection, then retry."
            } catch (failure: AppApiRequestException) {
                if (requestId == goalsRequestId) goalsError = if (failure.status == 403) "Swim Log denied access to your goals." else "Goals could not be loaded. Try again."
            } catch (_: Exception) {
                if (requestId == goalsRequestId) goalsError = "Goals could not be loaded. Try again."
            } finally {
                if (requestId == goalsRequestId) {
                    goalsLoading = false
                    if (currentTab == Tab.GOALS) renderGoals() else if (currentTab == Tab.HOME) renderDashboard()
                }
            }
        }
    }

    private fun createGoal(payload: String) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        lifecycleScope.launch {
            try {
                appApi.postJson(site, token, "goals", payload)
                goals = null
                goalAddType = null
                goalCreateLoading = false
                goalDraftValues = emptyMap()
                statusText = "Goal saved."
                loadGoals(force = true)
                renderGoals()
            } catch (failure: AppApiRequestException) {
                goalCreateLoading = false
                statusText = if (failure.status == 403) "Goal creation access is not enabled for this account." else if (failure.status == 400) "Swim Log rejected these goal details. Check each value and try again." else "The goal could not be saved. Try again."
                renderGoals()
            } catch (_: AppApiNetworkException) {
                goalCreateLoading = false
                goals = null
                goalAddType = null
                statusText = "Connection lost while saving. Refreshing goals to check whether it was saved."
                loadGoals(force = true)
                renderGoals()
            } catch (_: Exception) {
                goalCreateLoading = false
                statusText = "The goal could not be saved. Refresh your goals before trying again."
                renderGoals()
            }
        }
    }

    private fun deleteGoal(goal: SwimGoal) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        lifecycleScope.launch {
            try {
                appApi.delete(site, token, "goals/${goal.id}")
                goals = null
                statusText = "Goal deleted."
                loadGoals(force = true)
            } catch (failure: AppApiRequestException) {
                statusText = if (failure.status == 409) "This goal has recorded achievement history and cannot be deleted." else "The goal could not be deleted. Try again."
            } catch (_: Exception) {
                statusText = "Could not reach Swim Log. Check your connection and retry."
            } finally {
                if (currentTab == Tab.GOALS) renderGoals()
            }
        }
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
        upload.addView(body("Workout location (optional)"))
        val locationNames = listOf("No location") + uploadLocations.map { it.name }
        val locationPicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, locationNames)
            setSelection(uploadLocations.indexOfFirst { it.id == selectedUploadLocationId }.let { if (it < 0) 0 else it + 1 })
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val location = uploadLocations.getOrNull(position - 1)
                    selectedUploadLocationId = location?.id
                    selectedUploadLocationName = location?.name
                }
            }
        }
        upload.addView(locationPicker)
        upload.addView(outlinedButton(if (uploadLocationsLoading) "Loading locations…" else "New Location") { showNewLocationDialog() }.apply {
            isEnabled = "workouts:write" in secretStore.appScopes() && !uploadLocationsLoading
        })
        if (uploadLocations.isEmpty() && !uploadLocationsLoading) upload.addView(body("No saved locations yet. Add a location or continue without one."))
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
        if (secretStore.isAppToken() && !uploadLocationsLoading && !uploadLocationsLoaded) loadUploadLocations()
        loadWorkoutUploadQueue()
        addStatus()
    }

    private fun renderUploadQueueEntry(item: QueuedWorkoutFile, container: LinearLayout) {
        container.addView(title(item.fileName))
        container.addView(body("${formatFileSize(item.sizeBytes)} · ${uploadStateLabel(item)}"))
        item.locationName?.let { container.addView(body("Location: $it")) }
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
                val item = workoutUploadQueue.add(uri, accountKey, selectedUploadLocationId, selectedUploadLocationName)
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

    private fun loadUploadLocations(force: Boolean = false, selectName: String? = null) {
        if (uploadLocationsLoading || (!force && uploadLocationsLoaded) || !secretStore.isAppToken()) return
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val requestId = ++uploadLocationsRequestId
        uploadLocationsLoading = true
        lifecycleScope.launch {
            try {
                val result = LocationResponseParser.parse(appApi.get(site, token, "locations"))
                if (requestId != uploadLocationsRequestId || !isCurrentConnection(site, token)) return@launch
                uploadLocations = result
                uploadLocationsLoaded = true
                val selected = result.firstOrNull { it.id == selectedUploadLocationId } ?: result.firstOrNull { it.name == selectName }
                selectedUploadLocationId = selected?.id
                selectedUploadLocationName = selected?.name
            } catch (_: Exception) {
                if (requestId == uploadLocationsRequestId) {
                    uploadLocationsLoaded = true
                    statusText = "Saved locations could not be loaded. You can still upload without a location."
                }
            } finally {
                if (requestId == uploadLocationsRequestId) {
                    uploadLocationsLoading = false
                    if (currentTab == Tab.UPLOAD) renderUploadWorkout()
                }
            }
        }
    }

    private fun showNewLocationDialog() {
        val name = EditText(this).apply { hint = "Location name"; inputType = InputType.TYPE_CLASS_TEXT; setSingleLine(true) }
        val length = EditText(this).apply { hint = "Pool length (optional)"; inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; setSingleLine(true) }
        val unit = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Meters (m)", "Yards (yd)"))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(name)
            addView(body("Pool length"))
            addView(length)
            addView(unit)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("New Location")
            .setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val locationName = name.text?.toString()?.trim().orEmpty()
                val poolLength = length.text?.toString()?.trim().orEmpty()
                if (locationName.isBlank()) {
        …13805 tokens truncated…ntentDescription = "$endLabel swim total; tap to switch period"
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
            }.apply {
                isClickable = true
                isFocusable = true
                setOnClickListener { openWorkoutDetails(workout) }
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
        if (refreshFailed && secretStore.isAppToken() && (dashboard != null || calendarData != null || workoutListLoaded)) {
            page.addView(actionButton("Retry refresh") { statusText = ""; refreshVisibleData() }, cardParams())
        }
    }

    private fun addFreshnessRow() {
        if (!secretStore.isAppToken()) return
        val savedAt = when (currentTab) {
            Tab.CALENDAR -> calendarFetchedAt
            Tab.WORKOUTS -> workoutListFetchedAt
            else -> dashboardFetchedAt
        }
        val isUpdating = dashboardLoading || (currentTab == Tab.CALENDAR && calendarLoadingRange != null) ||
            (currentTab == Tab.WORKOUTS && workoutListLoading)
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
            (currentTab == Tab.CALENDAR && calendarLoadingRange != null) ||
            (currentTab == Tab.WORKOUTS && workoutListLoading) ||
            (currentTab == Tab.GOALS && goalsLoading)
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
            Tab.GOALS -> renderGoals()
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
        if (currentTab == Tab.WORKOUTS && dashboard != null) loadWorkoutPage(1)
        if (currentTab == Tab.GOALS) loadGoals(force = true)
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
        if (currentTab == Tab.WORKOUTS && dashboard != null) loadWorkoutPage(1, force = true)
        if (currentTab == Tab.GOALS) loadGoals(force = true)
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
                            workoutListRequestId++
                            workoutListLoading = false
                            workoutDetailRequestId++
                            runCatching { serverCache.clearAll() }
                            cachePartition = secretStore.rotateCachePartition()
                            dashboard = null
                            dashboardFetchedAt = 0L
                            calendarData = null
                            calendarDataRange = null
                            calendarFetchedAt = 0L
                            workoutFilters = null
                            workoutRows = emptyList()
                            workoutPage = 0
                            workoutPages = 1
                            workoutTotal = null
                            workoutListLoaded = false
                            workoutListFetchedAt = 0L
                            workoutListError = null
                            workoutFailedPage = null
                            selectedWorkout = null
                            workoutDetailSections = null
                            workoutDetailError = null
                            workoutDetailLoading = false
                            goalsRequestId++
                            goals = null
                            goalsLoading = false
                            goalsError = null
                            goalAddType = null
                            uploadLocationsRequestId++
                            uploadLocations = emptyList()
                            uploadLocationsLoading = false
                            uploadLocationsLoaded = false
                            selectedUploadLocationId = null
                            selectedUploadLocationName = null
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
                        if (currentTab == Tab.HOME || currentTab == Tab.CALENDAR || currentTab == Tab.WORKOUTS || currentTab == Tab.SETTINGS || currentTab == Tab.GOALS) loadDashboard()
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
        workoutListRequestId++
        workoutListLoading = false
        workoutFilters = null
        workoutRows = emptyList()
        workoutPage = 0
        workoutPages = 1
        workoutTotal = null
        workoutListLoaded = false
        workoutListFetchedAt = 0L
        workoutListError = null
        workoutFailedPage = null
        selectedWorkout = null
        workoutDetailRequestId++
        workoutDetailSections = null
        workoutDetailError = null
        workoutDetailLoading = false
        goalsRequestId++
        goals = null
        goalsLoading = false
        goalsError = null
        goalAddType = null
        uploadLocationsRequestId++
        uploadLocations = emptyList()
        uploadLocationsLoading = false
        uploadLocationsLoaded = false
        selectedUploadLocationId = null
        selectedUploadLocationName = null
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

    private enum class Tab { HOME, CALENDAR, WORKOUTS, SETTINGS, UPLOAD, GOALS }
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
