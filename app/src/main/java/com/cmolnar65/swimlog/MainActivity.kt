package com.cmolnar65.swimlog

import android.content.Intent
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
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
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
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
import com.cmolnar65.swimlog.account.CalendarPlanComparison
import com.cmolnar65.swimlog.account.CalendarPeriodSummary
import com.cmolnar65.swimlog.account.CalendarDateRange
import com.cmolnar65.swimlog.account.CalendarDateRanges
import com.cmolnar65.swimlog.account.CalendarResponseParser
import com.cmolnar65.swimlog.account.GoalScreenLogic
import com.cmolnar65.swimlog.account.SwimGoal
import com.cmolnar65.swimlog.account.LocationResponseParser
import com.cmolnar65.swimlog.account.ManualHealthDraft
import com.cmolnar65.swimlog.account.ManualHealthReading
import com.cmolnar65.swimlog.account.ManualHealthScreenModels
import com.cmolnar65.swimlog.account.SwimLocation
import com.cmolnar65.swimlog.account.DashboardData
import com.cmolnar65.swimlog.account.DashboardResponseParser
import com.cmolnar65.swimlog.account.DashboardWorkout
import com.cmolnar65.swimlog.account.DisplayUnits
import com.cmolnar65.swimlog.account.PlannedWorkoutSummary
import com.cmolnar65.swimlog.account.PlanMatchCandidate
import com.cmolnar65.swimlog.account.StructuredPrescription
import com.cmolnar65.swimlog.account.StructuredPrescriptions
import com.cmolnar65.swimlog.account.PlannedWorkoutDraft
import com.cmolnar65.swimlog.account.PlannedWorkoutRecord
import com.cmolnar65.swimlog.account.PlannedWorkoutScreenModels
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
import com.cmolnar65.swimlog.sync.HealthConnectExportPermissions
import com.cmolnar65.swimlog.sync.HealthConnectExportStateStore
import com.cmolnar65.swimlog.sync.HealthConnectExportWorker
import com.cmolnar65.swimlog.sync.HealthReader
import com.cmolnar65.swimlog.sync.SyncEngine
import com.cmolnar65.swimlog.sync.SyncFailureMessage
import com.cmolnar65.swimlog.sync.SyncWorker
import com.cmolnar65.swimlog.upload.QueuedWorkoutFile
import com.cmolnar65.swimlog.upload.WorkoutUploadQueue
import com.cmolnar65.swimlog.upload.WorkoutUploadState
import com.cmolnar65.swimlog.upload.WorkoutUploadWorker
import java.time.DayOfWeek
import java.time.Instant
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
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray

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
    private var manualHealthReadings: List<ManualHealthReading> = emptyList()
    private var manualHealthRange: CalendarDateRange? = null
    private var manualHealthFetchedAt = 0L
    private var manualHealthLoading = false
    private var manualHealthError: String? = null
    private var manualHealthRequestId = 0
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
    private var syncHealth: SyncHealthReport? = null
    private var syncHealthLoading = false
    private var syncHealthError: String? = null
    private var syncHealthFetchedAt = 0L
    private var syncHealthRequestId = 0
    private var goals: List<SwimGoal>? = null
    private var goalsLoading = false
    private var goalsError: String? = null
    private var goalsRequestId = 0
    private var goalAddType: String? = null
    private var goalEditId: Long? = null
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

    private var pendingWorkoutPhoto: ((Uri) -> Unit)? = null
    private val workoutPhotoPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val handle = pendingWorkoutPhoto
        pendingWorkoutPhoto = null
        if (uri != null) handle?.invoke(uri)
    }

    private data class PdfImportAccount(val site: String, val token: String)
    private var pendingPdfImport: PdfImportAccount? = null
    private data class PrescriptionExport(val account: PdfImportAccount, val bytes: ByteArray)
    private var pendingPrescriptionExport: PrescriptionExport? = null
    private val trainingPdfPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val account = pendingPdfImport
        pendingPdfImport = null
        if (uri != null && account != null && isCurrentConnection(account.site, account.token)) {
            uploadTrainingPdf(uri, account)
        }
    }
    private val prescriptionExportPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val export = pendingPrescriptionExport
        pendingPrescriptionExport = null
        val uri = result.data?.data
        if (result.resultCode == android.app.Activity.RESULT_OK && uri != null && export != null && isCurrentConnection(export.account.site, export.account.token)) {
            lifecycleScope.launch {
                try {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(export.bytes) }
                    }
                    android.widget.Toast.makeText(this@MainActivity, "Prescription exported.", android.widget.Toast.LENGTH_SHORT).show()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    AlertDialog.Builder(this@MainActivity).setMessage("Could not write the export to that location.")
                        .setPositiveButton("Close", null).show()
                }
            }
        }
    }

    private data class CalendarClipboard(val id: Long, val title: String, val date: LocalDate, val cut: Boolean, val site: String, val token: String)
    private var calendarClipboard: CalendarClipboard? = null
    private var eventRows: List<JsonObject>? = null
    private var eventAccount: Pair<String, String>? = null
    private var eventLoading = false
    private var eventRequestId = 0
    private var eventFailure = false
    private var eventFetchedAt = 0L

    private val workoutFilePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) queueWorkoutFile(uri)
    }

    private val healthPermissions = HealthConnectPermissions.reads
    private val exportRequiredPermissions = HealthConnectExportPermissions.required
    private val exportDataPermissions = HealthConnectExportPermissions.requested
    private var pendingHealthConnectExportSetup = false
    private var pendingOptionalExportPermissionRecovery = false
    private val exportPermissionLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { _ ->
        lifecycleScope.launch {
            val grantedNow = runCatching { HealthConnectClient.getOrCreate(this@MainActivity).permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
            if (pendingOptionalExportPermissionRecovery) {
                pendingOptionalExportPermissionRecovery = false
                if (healthConnectExportEnabled()) {
                    HealthConnectExportWorker.enqueuePending(this@MainActivity)
                    statusText = when {
                        !grantedNow.containsAll(exportRequiredPermissions) -> "Exercise and distance permissions are required. Pending exports will retry when access is restored."
                        HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND !in grantedNow -> {
                            pendingOptionalExportPermissionRecovery = true
                            requestBackgroundPermission()
                            "Background read access is required for queued export checks."
                        }
                        grantedNow.containsAll(HealthConnectExportPermissions.optional) ->
                        "Optional permissions are ready. Retrying pending workout details."
                        else -> "The workout export remains active. Optional details stay pending until their permissions are granted."
                    }
                }
            } else if (!grantedNow.containsAll(exportRequiredPermissions)) {
                pendingHealthConnectExportSetup = false
                statusText = "Health Connect exercise and distance access is required. Export was not enabled."
            } else if (HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in grantedNow) enableHealthConnectExport()
            else {
                pendingHealthConnectExportSetup = true
                requestBackgroundPermission()
            }
        }
        refreshCurrentScreen()
    }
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
        if (pendingOptionalExportPermissionRecovery) {
            pendingOptionalExportPermissionRecovery = false
            if (HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted) {
                HealthConnectExportWorker.enqueuePending(this)
                statusText = "Background access is ready. Retrying pending workout details."
            } else {
                statusText = "Pending exports remain queued until background access is restored."
            }
        } else if (HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted) {
            if (pendingHealthConnectExportSetup) {
                enableHealthConnectExport()
            } else {
                enableBackgroundSync()
                statusText = "Background sync is on. Android may defer scheduled work."
            }
        } else {
            if (pendingHealthConnectExportSetup) {
                pendingHealthConnectExportSetup = false
                statusText = "Background read access is required to check for duplicate workouts before exporting. Export was not enabled."
            } else {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(HC_BACKGROUND, false).apply()
                statusText = "Background access was not granted. Sync now remains available while the app is open."
            }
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
        installSplashScreen()
        super.onCreate(savedInstanceState)
        workoutDetailBackCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = closeWorkoutDetails()
        }
        onBackPressedDispatcher.addCallback(this, workoutDetailBackCallback)
        goalScreenBackCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (currentTab == Tab.GOALS && goalAddType != null) {
                    goalAddType = null
                    goalEditId = null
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
        }
        showScreen(Tab.HOME)
        primeLocalCache()
        handleAuthorizationRedirect(intent?.dataString)
        intent?.let { setIntent(Intent(it).apply { data = null }) }
    }

    override fun onResume() {
        super.onResume()
        if (healthConnectExportEnabled() && secretStore.isAppToken()) {
            HealthConnectExportWorker.enqueuePending(this)
            if (currentTab == Tab.SETTINGS || selectedWorkout != null) refreshCurrentScreen()
        }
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
        goalScreenBackCallback.isEnabled = tab == Tab.GOALS || tab == Tab.EVENTS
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
            Tab.ANALYTICS -> renderAnalytics()
            Tab.EVENTS -> renderEvents()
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
                page.addView(dashboardEventsCard(info.zone), cardParams())
                loadEvents()
            }
        }
        addStatus()
    }

    private data class PersonalBest(
        val distance: Int,
        val stroke: String,
        val durationMs: Long,
        val achievedAt: String?,
        val workoutId: Long?,
        val isLifetimeBest: Boolean = false,
    )
    private data class PersonalBestsData(
        val rows: List<PersonalBest>,
        val period: String,
        val currentAgeGroup: String?,
        val ageGroups: List<String>,
        val selectedAgeGroup: String?,
    )

    private var analyticsCourse: String? = null
    private var analyticsStroke: String? = null
    private var analyticsDistance: Int? = null
    private var analyticsPeriod: String? = "current"
    private var analyticsHistoricalAgeGroup: String? = null
    private data class AnalyticsQuery(val site: String, val token: String, val course: String, val period: String, val ageGroup: String)
    private data class TrainingVolumeQuery(val site: String, val token: String, val months: Int)
    private data class TrainingVolumeRow(
        val course: String,
        val stroke: String,
        val distanceNative: Double,
        val activeTimeMs: Long,
        val lengthCount: Int,
    )
    private data class TrainingVolumeCourse(
        val distanceNative: Double,
        val activeTimeMs: Long,
        val lengthCount: Int,
        val workoutCount: Int,
    )
    private data class TrainingVolumeData(
        val strokes: List<TrainingVolumeRow>,
        val courses: Map<String, TrainingVolumeCourse>,
    )
    private data class TrendSummary(
        val workouts: Int,
        val distanceMeters: Double,
        val activeTimeMs: Long,
        val poolWorkouts: Int,
        val poolDistanceMeters: Double,
        val openWaterWorkouts: Int,
        val openWaterDistanceMeters: Double,
        val workoutsPerWeek: Double,
    )
    private data class TrendPeriod(
        val period: String,
        val workouts: Int,
        val distanceMeters: Double,
        val activeTimeMs: Long,
        val poolDistanceMeters: Double,
        val openWaterDistanceMeters: Double,
        val rollingDistanceMeters: Double?,
        val rollingWorkouts: Double?,
    )
    private data class TrainingTrendsData(
        val current: TrendSummary,
        val previous: TrendSummary,
        val comparison: Map<String, Double?>,
        val window: Map<String, String>,
        val weekly: List<TrendPeriod>,
        val monthly: List<TrendPeriod>,
    )
    private data class TrainingTrendsQuery(val site: String, val token: String, val months: Int)
    private data class PoolPerformanceMonth(
        val month: String,
        val distanceNative: Double,
        val avgPace100Ms: Long?,
        val paceConsistencyCv: Double?,
        val avgStrokeCount: Double?,
        val normalizedStrokesPer25: Double?,
        val avgSwolf: Double?,
    )
    private data class PoolPerformanceGroup(
        val course: String,
        val poolLength: Double,
        val stroke: String,
        val workoutCount: Int,
        val activeLengths: Int,
        val distanceNative: Double,
        val avgPace100Ms: Long?,
        val bestPace100Ms: Long?,
        val paceConsistencyCv: Double?,
        val avgStrokeCount: Double?,
        val normalizedStrokesPer25: Double?,
        val strokeCountCoveragePercent: Double,
        val avgSwolf: Double?,
        val months: List<PoolPerformanceMonth>,
    )
    private data class RepeatMonth(
        val month: String,
        val repeatWorkoutCount: Int,
        val timedRepetitionCount: Int,
        val avgPace100Ms: Long?,
        val avgWorkoutPaceCv: Double?,
        val strokeCountSamples: Int,
        val avgStrokeCount: Double?,
        val previousMonth: String?,
        val paceChangeMs: Long?,
        val paceChangePercent: Double?,
        val strokeCountChange: Double?,
    )
    private data class RepeatSeries(
        val course: String,
        val poolLength: Double,
        val repeatDistance: Double,
        val stroke: String,
        val months: List<RepeatMonth>,
    )
    private data class RepeatSeriesKey(val course: String, val poolLength: Double, val repeatDistance: Double, val stroke: String)
    private data class PoolPerformanceData(
        val groups: List<PoolPerformanceGroup>,
        val repeatSeries: List<RepeatSeries>,
        val excluded: Map<String, Int>,
    )
    private data class PoolPerformanceQuery(
        val site: String,
        val token: String,
        val course: String,
        val stroke: String,
        val months: Int,
    )
    private var analyticsQuery: AnalyticsQuery? = null
    private var analyticsData: PersonalBestsData? = null
    private var analyticsError = false
    private var analyticsLoading = false
    private var analyticsRequestId = 0
    private var trainingVolumeMonths = 3
    private var trainingVolumeCourse: String? = null
    private var trainingVolumeStroke: String? = null
    private var trainingVolumeQuery: TrainingVolumeQuery? = null
    private var trainingVolumeData: TrainingVolumeData? = null
    private var trainingVolumeError = false
    private var trainingVolumeLoading = false
    private var trainingVolumeRequestId = 0
    private var trainingTrendsMonths = 6
    private var trainingTrendsQuery: TrainingTrendsQuery? = null
    private var trainingTrendsData: TrainingTrendsData? = null
    private var trainingTrendsError = false
    private var trainingTrendsLoading = false
    private var trainingTrendsRequestId = 0
    private var trainingTrendsWeeklyExpanded = false
    private var trainingTrendsMonthlyExpanded = false
    private var poolPerformanceCourse: String? = null
    private var poolPerformanceStroke = ""
    private var poolPerformanceMonths = 6
    private var poolPerformanceAdditionalMetrics = false
    private var poolPerformanceMonthlyExpanded = false
    private var poolPerformanceRepeatsExpanded = false
    private var poolPerformanceQuery: PoolPerformanceQuery? = null
    private var poolPerformanceData: PoolPerformanceData? = null
    private var poolPerformanceError = false
    private var poolPerformanceLoading = false
    private var poolPerformanceRequestId = 0

    private fun analyticsFilter(label: String, options: List<String>, select: (Int) -> Unit): Button =
        actionButton("$label ▾") {}.apply {
            setOnClickListener { anchor ->
                android.widget.PopupMenu(this@MainActivity, anchor).apply {
                    options.forEachIndexed { index, option -> menu.add(0, index, index, option) }
                    setOnMenuItemClickListener { item -> select(item.itemId); true }
                }.show()
            }
        }

    private fun analyticsStrokeLabel(stroke: String): String = when (stroke) {
        "FR" -> "Freestyle"
        "BR" -> "Breaststroke"
        "BACK", "BK" -> "Backstroke"
        "FLY", "BU" -> "Butterfly"
        "MIXED", "MX" -> "Mixed"
        "IM" -> "Individual medley"
        "UNKNOWN" -> "Unknown"
        "OVERALL" -> "Overall"
        else -> "Unknown stroke"
    }

    private fun parsePersonalBests(raw: String, key: String, course: String): List<PersonalBest> =
        Json.parseToJsonElement(raw).jsonObject.getValue(key).jsonArray.mapNotNull { item ->
            val row = item.jsonObject
            if (row.textValue("course_unit") != course) return@mapNotNull null
            val distance = row.textValue("distance_value")?.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            val duration = row.textValue("duration_ms")?.toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            PersonalBest(distance, row.textValue("stroke").orEmpty(), duration, row.textValue("achieved_at"),
                row.textValue("workout_id")?.toLongOrNull()?.takeIf { it > 0 },
                row.textValue("is_lifetime_best") == "true" || row.textValue("is_personal_best") == "true")
        }

    private fun parsePersonalBestsData(raw: String, course: String): PersonalBestsData {
        val root = Json.parseToJsonElement(raw).jsonObject
        val ageGroups = root["age_groups"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        return PersonalBestsData(
            rows = parsePersonalBests(raw, "personal_bests", course),
            period = root.textValue("period") ?: "lifetime",
            currentAgeGroup = root.textValue("current_age_group")?.takeIf(String::isNotBlank),
            ageGroups = ageGroups,
            selectedAgeGroup = root.textValue("selected_age_group")?.takeIf(String::isNotBlank),
        )
    }

    private fun renderAnalytics() {
        page.removeAllViews()
        page.addView(header("Analytics"))
        if (!secretStore.isAppToken()) {
            page.addView(card().apply {
                addView(body("Connect your Swim Log account to see Analytics."))
                addView(actionButton("Connect Swim Log") { startAuthorization(incremental = false) })
            }, cardParams())
            return
        }
        val course = analyticsCourse ?: dashboard?.units?.swimCourse?.takeIf { it == "m" || it == "yd" } ?: "m"
        val requestedPeriod = analyticsPeriod.orEmpty()
        val requestedAgeGroup = if ("historical" == requestedPeriod) analyticsHistoricalAgeGroup.orEmpty() else ""
        val query = AnalyticsQuery(secretStore.endpoint().orEmpty(), secretStore.token().orEmpty(), course, requestedPeriod, requestedAgeGroup)
        val matching = analyticsQuery == query
        val data = analyticsData.takeIf { matching }
        val rows = data?.rows.orEmpty()
        val historicalGroups = data?.ageGroups.orEmpty().filter { it != data?.currentAgeGroup }
        val effectivePeriod = data?.period ?: analyticsPeriod
        val periodLabel = when (effectivePeriod) {
            "current" -> data?.currentAgeGroup?.let { "Current age group ($it)" } ?: "Current age group"
            "lifetime" -> "Lifetime"
            "historical" -> "Historical age group"
            else -> "Record period"
        }
        val periodChoices = buildList {
            data?.currentAgeGroup?.let { add("current" to "Current age group ($it)") }
            add("lifetime" to "Lifetime")
            if (historicalGroups.isNotEmpty()) add("historical" to "Historical age group")
        }
        val distances = rows.map { it.distance }.distinct().sorted()
        val strokes = rows.map { it.stroke }.distinct().sortedBy(::analyticsStrokeLabel)
        page.addView(card().apply {
            addView(title("Personal Bests"))
            val courses = listOf("Meters", "Yards")
            addView(analyticsFilter(if (course == "yd") "Course: Yards" else "Course: Meters", courses) { index ->
                val next = if (index == 1) "yd" else "m"
                if (next != course) {
                    analyticsCourse = next
                    analyticsDistance = null
                    analyticsStroke = null
                    analyticsHistoricalAgeGroup = null
                    renderAnalytics()
                }
            })
            addView(analyticsFilter("Record period: $periodLabel", periodChoices.map { it.second }) { index ->
                val next = periodChoices.getOrNull(index)?.first ?: return@analyticsFilter
                analyticsPeriod = next
                analyticsHistoricalAgeGroup = if (next == "historical") {
                    analyticsHistoricalAgeGroup?.takeIf { it in historicalGroups } ?: historicalGroups.firstOrNull()
                } else null
                analyticsDistance = null
                analyticsStroke = null
                renderAnalytics()
            })
            if (effectivePeriod == "historical" && historicalGroups.isNotEmpty()) {
                val selectedAgeGroup = analyticsHistoricalAgeGroup ?: data?.selectedAgeGroup ?: historicalGroups.first()
                addView(analyticsFilter("Age group: $selectedAgeGroup", historicalGroups) { index ->
                    analyticsHistoricalAgeGroup = historicalGroups.getOrNull(index)
                    analyticsDistance = null
                    analyticsStroke = null
                    renderAnalytics()
                })
            }
            if (rows.isNotEmpty()) {
                addView(analyticsFilter(analyticsDistance?.let { "Distance: $it $course" } ?: "All distances",
                    listOf("All distances") + distances.map { "$it $course" }) { index ->
                    analyticsDistance = distances.getOrNull(index - 1)
                    renderAnalytics()
                })
                addView(analyticsFilter(analyticsStroke?.let { "Stroke: ${analyticsStrokeLabel(it)}" } ?: "All strokes",
                    listOf("All strokes") + strokes.map(::analyticsStrokeLabel)) { index ->
                    analyticsStroke = strokes.getOrNull(index - 1)
                    renderAnalytics()
                })
            }
        }, cardParams())

        val visible = rows.filter {
            (analyticsDistance == null || it.distance == analyticsDistance) &&
                (analyticsStroke == null || it.stroke == analyticsStroke)
        }.sortedWith(compareBy<PersonalBest> { it.distance }.thenBy { analyticsStrokeLabel(it.stroke) })
        when {
            matching && analyticsError -> page.addView(card().apply {
                addView(body("Could not load personal bests. Check your connection and Swim Log access."))
                addView(actionButton("Retry") { loadPersonalBests(course, force = true) })
            }, cardParams())
            !matching || data == null -> page.addView(card().apply { addView(body("Loading personal bests…")) }, cardParams())
            visible.isEmpty() -> page.addView(card().apply {
                val periodDescription = when (data.period) {
                    "current" -> "the current age group"
                    "historical" -> "age group ${data.selectedAgeGroup.orEmpty()}"
                    else -> "the lifetime record period"
                }
                addView(body(if (rows.isEmpty()) "No personal bests are available for $periodDescription and this course." else "No personal bests match these filters."))
            }, cardParams())
        }
        visible.forEach { best ->
            val label = "${best.distance} $course · ${analyticsStrokeLabel(best.stroke)}"
            page.addView(calendarEntry(R.drawable.ic_nav_analytics, label,
                listOfNotNull(raceTime(best.durationMs), best.achievedAt,
                    "★ Lifetime PB".takeIf { data?.period != "lifetime" && best.isLifetimeBest }).joinToString(" · ")).apply {
                isFocusable = true
                setOnClickListener { openBestProgression(best, course) }
            }, cardParams())
        }
        loadPersonalBests(course)
        renderTrainingVolume()
        renderTrainingTrends()
        renderPoolPerformance()
    }

    private fun parseTrainingVolume(raw: String): TrainingVolumeData {
        val response = Json.parseToJsonElement(raw).jsonObject
        val volume = response["stroke_volume"]?.jsonObject.orEmpty()
        val strokes = listOf("m", "yd").flatMap { course ->
            val courseStrokes = volume[course]?.jsonObject ?: return@flatMap emptyList()
            courseStrokes.mapNotNull { (stroke, value) ->
                val row = value as? JsonObject ?: return@mapNotNull null
                val distance = row.textValue("distance_native")?.toDoubleOrNull()?.takeIf { it >= 0.0 } ?: return@mapNotNull null
                val activeTime = row.textValue("active_time_ms")?.toLongOrNull()?.coerceAtLeast(0) ?: return@mapNotNull null
                val lengths = row.textValue("length_count")?.toIntOrNull()?.coerceAtLeast(0) ?: return@mapNotNull null
                TrainingVolumeRow(course, stroke.uppercase(Locale.ROOT), distance, activeTime, lengths)
            }
        }
        val poolCourse = response["pool_course"]?.jsonObject.orEmpty()
        val courses = listOf("m", "yd").mapNotNull { course ->
            val row = poolCourse[course]?.jsonObject ?: return@mapNotNull null
            val distance = row.textValue("distance_native")?.toDoubleOrNull()?.takeIf { it >= 0.0 } ?: return@mapNotNull null
            val activeTime = row.textValue("active_time_ms")?.toLongOrNull()?.coerceAtLeast(0) ?: return@mapNotNull null
            val lengths = row.textValue("length_count")?.toIntOrNull()?.coerceAtLeast(0) ?: return@mapNotNull null
            val workouts = row.textValue("workout_count")?.toIntOrNull()?.coerceAtLeast(0) ?: return@mapNotNull null
            course to TrainingVolumeCourse(distance, activeTime, lengths, workouts)
        }.toMap()
        return TrainingVolumeData(strokes, courses)
    }

    private fun renderTrainingVolume() {
        val site = secretStore.endpoint().orEmpty()
        val token = secretStore.token().orEmpty()
        val query = TrainingVolumeQuery(site, token, trainingVolumeMonths)
        val matching = trainingVolumeQuery == query
        val data = trainingVolumeData.takeIf { matching }
        val rows = data?.strokes.orEmpty()
        val courseOptions = listOf("All courses", "Meters", "Yards")
        val courseLabel = when (trainingVolumeCourse) {
            "m" -> "Meters"
            "yd" -> "Yards"
            else -> "All courses"
        }
        val selectedCourseRows = rows.filter { trainingVolumeCourse == null || it.course == trainingVolumeCourse }
        val strokeOptions = listOf("All strokes") + selectedCourseRows.map { it.stroke }.distinct().sortedBy(::analyticsStrokeLabel).map(::analyticsStrokeLabel)
        page.addView(card().apply {
            addView(title("Training Volume by Stroke"))
            addView(body("Active pool lengths only. Meter and yard courses stay separate; open-water swims and rest lengths are excluded."))
            addView(analyticsFilter("Period: $trainingVolumeMonths months", (1..24).map { "$it months" }) { index ->
                trainingVolumeMonths = index + 1
                trainingVolumeStroke = null
                renderAnalytics()
            })
            addView(analyticsFilter("Course: $courseLabel", courseOptions) { index ->
                trainingVolumeCourse = when (index) { 1 -> "m"; 2 -> "yd"; else -> null }
                trainingVolumeStroke = null
                renderAnalytics()
            })
            addView(analyticsFilter("Stroke: ${trainingVolumeStroke?.let(::analyticsStrokeLabel) ?: "All strokes"}", strokeOptions) { index ->
                val matchingStrokes = selectedCourseRows.map { it.stroke }.distinct().sortedBy(::analyticsStrokeLabel)
                trainingVolumeStroke = matchingStrokes.getOrNull(index - 1)
                renderAnalytics()
            })
        }, cardParams())

        when {
            matching && trainingVolumeError -> page.addView(card().apply {
                addView(body("Could not load training volume. Check your connection and Swim Log access."))
                addView(actionButton("Retry training volume") { loadTrainingVolume(force = true) })
            }, cardParams())
            !matching || data == null -> page.addView(card().apply {
                addView(body("Loading training volume…"))
            }, cardParams())
            else -> {
                val visible = selectedCourseRows.filter { trainingVolumeStroke == null || it.stroke == trainingVolumeStroke }
                if (visible.isEmpty()) {
                    page.addView(card().apply {
                        addView(body(if (rows.isEmpty()) "No active pool lengths recorded in this period." else "No training volume matches these filters."))
                    }, cardParams())
                } else {
                    listOf("m" to "Meters", "yd" to "Yards").forEach { (course, label) ->
                        val courseRows = visible.filter { it.course == course }.sortedByDescending { it.distanceNative }
                        if (courseRows.isNotEmpty()) {
                            page.addView(card().apply {
                                addView(title(label))
                                data.courses[course]?.let { total ->
                                    addView(body("Course total: ${volumeDistance(total.distanceNative)} $course · Active time: ${durationLabel(total.activeTimeMs)} · Lengths: ${total.lengthCount} · Workouts: ${total.workoutCount}"))
                                }
                                courseRows.forEach { row ->
                                    addView(calendarEntry(R.drawable.ic_nav_analytics, analyticsStrokeLabel(row.stroke),
                                        "Distance: ${volumeDistance(row.distanceNative)} $course · Active time: ${durationLabel(row.activeTimeMs)} · Lengths: ${row.lengthCount}"))
                                }
                            }, cardParams())
                        }
                    }
                }
            }
        }
        loadTrainingVolume()
    }

    private fun volumeDistance(value: Double): String = java.text.NumberFormat.getNumberInstance(Locale.getDefault()).apply {
        maximumFractionDigits = 1
        minimumFractionDigits = 0
    }.format(value)

    private fun loadTrainingVolume(force: Boolean = false) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val query = TrainingVolumeQuery(site, token, trainingVolumeMonths)
        if (!force && trainingVolumeQuery == query && (trainingVolumeData != null || trainingVolumeLoading || trainingVolumeError)) return
        if (trainingVolumeQuery?.let { it.site != site || it.token != token } == true) {
            trainingVolumeCourse = null
            trainingVolumeStroke = null
        }
        if (trainingVolumeQuery != query) trainingVolumeData = null
        trainingVolumeQuery = query
        trainingVolumeLoading = true
        trainingVolumeError = false
        val request = ++trainingVolumeRequestId
        lifecycleScope.launch {
            try {
                val data = parseTrainingVolume(appApi.get(site, token, "analytics/training-trends?months=${query.months}"))
                if (request == trainingVolumeRequestId && isCurrentConnection(site, token)) trainingVolumeData = data
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (request == trainingVolumeRequestId && isCurrentConnection(site, token)) trainingVolumeError = true
            } finally {
                if (request == trainingVolumeRequestId && isCurrentConnection(site, token)) {
                    trainingVolumeLoading = false
                    if (currentTab == Tab.ANALYTICS) renderAnalytics()
                    updateRefreshIndicator()
                }
            }
        }
    }

    private fun parseTrainingTrends(raw: String): TrainingTrendsData {
        val root = Json.parseToJsonElement(raw).jsonObject
        fun JsonObject.number(key: String): Double = textValue(key)?.toDoubleOrNull() ?: 0.0
        fun JsonObject.integer(key: String): Int = textValue(key)?.toIntOrNull() ?: 0
        fun JsonObject.long(key: String): Long = textValue(key)?.toLongOrNull() ?: 0L
        fun summary(name: String): TrendSummary {
            val row = root[name]?.jsonObject ?: error("Missing training trend summary: $name")
            return TrendSummary(
                workouts = row.integer("workout_count"),
                distanceMeters = row.number("distance_m"),
                activeTimeMs = row.long("active_time_ms"),
                poolWorkouts = row.integer("pool_workouts"),
                poolDistanceMeters = row.number("pool_distance_m"),
                openWaterWorkouts = row.integer("open_water_workouts"),
                openWaterDistanceMeters = row.number("open_water_distance_m"),
                workoutsPerWeek = row.number("workouts_per_week"),
            )
        }
        fun periods(name: String): List<TrendPeriod> = root[name]?.jsonArray?.mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            TrendPeriod(
                period = row.textValue("period").orEmpty(),
                workouts = row.integer("workout_count"),
                distanceMeters = row.number("distance_m"),
                activeTimeMs = row.long("active_time_ms"),
                poolDistanceMeters = row.number("pool_distance_m"),
                openWaterDistanceMeters = row.number("open_water_distance_m"),
                rollingDistanceMeters = row.textValue("rolling_4_week_avg_distance_m")?.toDoubleOrNull(),
                rollingWorkouts = row.textValue("rolling_4_week_avg_workouts")?.toDoubleOrNull(),
            )
        }.orEmpty()
        val comparison = root["comparison"]?.jsonObject?.mapValues { (_, value) ->
            value.jsonPrimitive.contentOrNull?.toDoubleOrNull()
        }.orEmpty()
        val window = root["window"]?.jsonObject?.mapValues { (_, value) ->
            value.jsonPrimitive.contentOrNull.orEmpty()
        }.orEmpty()
        return TrainingTrendsData(summary("current"), summary("previous"), comparison, window,
            periods("weekly"), periods("monthly"))
    }

    private fun renderTrainingTrends() {
        val site = secretStore.endpoint().orEmpty()
        val token = secretStore.token().orEmpty()
        val query = TrainingTrendsQuery(site, token, trainingTrendsMonths)
        val matching = trainingTrendsQuery == query
        val data = trainingTrendsData.takeIf { matching }
        val unit = dashboard?.units?.swimCourse?.takeIf { it == "yd" } ?: "m"
        val showSecondary = dashboard?.units?.showSecondary == true
        fun distance(meters: Double) = UnitFormatter.swim(meters, unit, showSecondary)
        fun change(key: String): String = data?.comparison?.get(key)?.let { "%+.1f%%".format(Locale.ROOT, it) } ?: "New activity"
        page.addView(card().apply {
            addView(title("Training Trends"))
            addView(body("Swimming only. Compare recorded pool and open-water distance, sessions, and active time over two rolling periods. These descriptive totals do not estimate fitness, recovery, or injury risk."))
            addView(analyticsFilter("Period: $trainingTrendsMonths months", (1..24).map { "$it months" }) { index ->
                trainingTrendsMonths = index + 1
                trainingTrendsWeeklyExpanded = false
                trainingTrendsMonthlyExpanded = false
                renderAnalytics()
            })
            if (data != null) {
                val windowText = listOfNotNull(
                    data.window["current_start"]?.take(10)?.let { "Current from $it" },
                    data.window["end"]?.take(10)?.let { "through $it" },
                    data.window["previous_start"]?.take(10)?.let { "Previous from $it" },
                ).joinToString(" · ")
                if (windowText.isNotBlank()) addView(body(windowText))
            }
        }, cardParams())

        when {
            matching && trainingTrendsError -> page.addView(card().apply {
                addView(body("Could not load training trends. Check your connection and Swim Log access."))
                addView(actionButton("Retry training trends") { loadTrainingTrends(force = true) })
            }, cardParams())
            !matching || data == null -> page.addView(card().apply {
                addView(body("Loading training trends…"))
            }, cardParams())
            else -> {
                val current = data.current
                val previous = data.previous
                page.addView(card().apply {
                    addView(title("Current Period vs Previous Period"))
                    addView(body("Distance: ${distance(current.distanceMeters)} now · ${distance(previous.distanceMeters)} previous · ${change("distance_percent")}"))
                    addView(body("Workouts: ${current.workouts} now · ${previous.workouts} previous · ${change("workouts_percent")}"))
                    addView(body("Active swim time: ${durationLabel(current.activeTimeMs)} now · ${durationLabel(previous.activeTimeMs)} previous · ${change("active_time_percent")}"))
                    addView(body("Workout frequency: ${"%.2f".format(Locale.getDefault(), current.workoutsPerWeek)} / week now · ${"%.2f".format(Locale.getDefault(), previous.workoutsPerWeek)} previous · ${change("frequency_percent")}"))
                }, cardParams())
                page.addView(card().apply {
                    addView(title("Pool vs Open Water · Current Period"))
                    addView(body("Pool: ${current.poolWorkouts} workouts · ${distance(current.poolDistanceMeters)}"))
                    addView(body("Open water: ${current.openWaterWorkouts} workouts · ${distance(current.openWaterDistanceMeters)}"))
                }, cardParams())
                if (data.weekly.isEmpty()) {
                    page.addView(card().apply { addView(title("Weekly Trend")); addView(body("No workouts are available in this period.")) }, cardParams())
                } else {
                    page.addView(card().apply {
                        addView(title("Weekly Trend"))
                        val weeks = if (trainingTrendsWeeklyExpanded) data.weekly else data.weekly.takeLast(8)
                        weeks.forEach { week ->
                            val summary = "${week.workouts} workouts · ${distance(week.distanceMeters)} · ${durationLabel(week.activeTimeMs)} active\nPool ${distance(week.poolDistanceMeters)} · Open water ${distance(week.openWaterDistanceMeters)}" +
                                (week.rollingDistanceMeters?.let { "\n4-week avg: ${distance(it)} · ${"%.2f".format(Locale.getDefault(), week.rollingWorkouts ?: 0.0)} workouts/week" } ?: "")
                            addView(calendarEntry(R.drawable.ic_nav_analytics, week.period, summary))
                        }
                        if (data.weekly.size > 8) addView(actionButton(if (trainingTrendsWeeklyExpanded) "Show fewer weeks" else "Show all ${data.weekly.size} weeks") {
                            trainingTrendsWeeklyExpanded = !trainingTrendsWeeklyExpanded
                            renderAnalytics()
                        })
                    }, cardParams())
                }
                if (data.monthly.isNotEmpty()) {
                    page.addView(card().apply {
                        addView(title("Monthly Trend"))
                        val months = if (trainingTrendsMonthlyExpanded) data.monthly else data.monthly.takeLast(6)
                        months.forEach { month ->
                            addView(calendarEntry(R.drawable.ic_nav_analytics, month.period,
                                "${month.workouts} workouts · ${distance(month.distanceMeters)} · ${durationLabel(month.activeTimeMs)} active\nPool ${distance(month.poolDistanceMeters)} · Open water ${distance(month.openWaterDistanceMeters)}"))
                        }
                        if (data.monthly.size > 6) addView(actionButton(if (trainingTrendsMonthlyExpanded) "Show fewer months" else "Show all ${data.monthly.size} months") {
                            trainingTrendsMonthlyExpanded = !trainingTrendsMonthlyExpanded
                            renderAnalytics()
                        })
                    }, cardParams())
                }
            }
        }
        loadTrainingTrends()
    }

    private fun loadTrainingTrends(force: Boolean = false) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val query = TrainingTrendsQuery(site, token, trainingTrendsMonths)
        if (!force && trainingTrendsQuery == query && (trainingTrendsData != null || trainingTrendsLoading || trainingTrendsError)) return
        if (trainingTrendsQuery != null && (trainingTrendsQuery?.site != site || trainingTrendsQuery?.token != token)) trainingTrendsData = null
        if (trainingTrendsQuery != query) trainingTrendsData = null
        trainingTrendsQuery = query
        trainingTrendsLoading = true
        trainingTrendsError = false
        val request = ++trainingTrendsRequestId
        lifecycleScope.launch {
            try {
                val data = parseTrainingTrends(appApi.get(site, token, "analytics/training-trends?months=${query.months}"))
                if (request == trainingTrendsRequestId && isCurrentConnection(site, token)) trainingTrendsData = data
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (request == trainingTrendsRequestId && isCurrentConnection(site, token)) trainingTrendsError = true
            } finally {
                if (request == trainingTrendsRequestId && isCurrentConnection(site, token)) {
                    trainingTrendsLoading = false
                    if (currentTab == Tab.ANALYTICS) renderAnalytics()
                    updateRefreshIndicator()
                }
            }
        }
    }

    private fun parsePoolPerformance(raw: String): PoolPerformanceData {
        val root = Json.parseToJsonElement(raw).jsonObject
        fun JsonObject.number(key: String): Double = textValue(key)?.toDoubleOrNull() ?: 0.0
        fun JsonObject.integer(key: String): Int = textValue(key)?.toIntOrNull() ?: 0
        fun JsonObject.optionalNumber(key: String): Double? = textValue(key)?.toDoubleOrNull()
        fun JsonObject.optionalLong(key: String): Long? = textValue(key)?.toLongOrNull()
        val groups = root["groups"]?.jsonArray?.mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            val months = row["months"]?.jsonArray?.mapNotNull { monthElement ->
                val month = monthElement as? JsonObject ?: return@mapNotNull null
                PoolPerformanceMonth(
                    month = month.textValue("month").orEmpty(),
                    distanceNative = month.number("distance_native"),
                    avgPace100Ms = month.optionalLong("avg_pace_100_ms"),
                    paceConsistencyCv = month.optionalNumber("pace_consistency_cv"),
                    avgStrokeCount = month.optionalNumber("avg_stroke_count"),
                    normalizedStrokesPer25 = month.optionalNumber("normalized_strokes_per_25"),
                    avgSwolf = month.optionalNumber("avg_swolf"),
                )
            }.orEmpty()
            PoolPerformanceGroup(
                course = row.textValue("course_unit") ?: "m",
                poolLength = row.number("pool_length"),
                stroke = row.textValue("stroke")?.uppercase(Locale.ROOT) ?: "UNKNOWN",
                workoutCount = row.integer("workout_count"),
                activeLengths = row.integer("active_lengths"),
                distanceNative = row.number("distance_native"),
                avgPace100Ms = row.optionalLong("avg_pace_100_ms"),
                bestPace100Ms = row.optionalLong("best_pace_100_ms"),
                paceConsistencyCv = row.optionalNumber("pace_consistency_cv"),
                avgStrokeCount = row.optionalNumber("avg_stroke_count"),
                normalizedStrokesPer25 = row.optionalNumber("normalized_strokes_per_25"),
                strokeCountCoveragePercent = row.number("stroke_count_coverage_percent"),
                avgSwolf = row.optionalNumber("avg_swolf"),
                months = months,
            )
        }.orEmpty()

        val repeatTrends = root["repeat_trends"]?.jsonObject
        val repeatRows = repeatTrends?.get("rows")?.jsonArray?.mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            val course = row.textValue("course_unit") ?: return@mapNotNull null
            val month = row.textValue("month") ?: return@mapNotNull null
            val key = RepeatSeriesKey(course, row.number("pool_length"), row.number("repeat_distance"),
                row.textValue("stroke")?.uppercase(Locale.ROOT) ?: "UNKNOWN")
            val point = RepeatMonth(
                month = month,
                repeatWorkoutCount = row.integer("repeat_workout_count"),
                timedRepetitionCount = row.integer("timed_repetition_count"),
                avgPace100Ms = row.optionalLong("avg_pace_100_ms"),
                avgWorkoutPaceCv = row.optionalNumber("avg_workout_pace_cv"),
                strokeCountSamples = row.integer("stroke_count_samples"),
                avgStrokeCount = row.optionalNumber("avg_stroke_count"),
                previousMonth = row.textValue("previous_month")?.takeIf(String::isNotBlank),
                paceChangeMs = row.optionalLong("pace_change_ms"),
                paceChangePercent = row.optionalNumber("pace_change_percent"),
                strokeCountChange = row.optionalNumber("stroke_count_change"),
            )
            key to point
        }.orEmpty()
        val series = repeatRows.groupBy({ it.first }, { it.second }).map { (key, months) ->
            RepeatSeries(key.course, key.poolLength, key.repeatDistance, key.stroke, months.sortedBy { it.month })
        }.sortedWith(compareBy<RepeatSeries> { it.course }.thenBy { it.poolLength }.thenBy { it.repeatDistance }.thenBy { it.stroke })
        val excluded = repeatTrends?.get("excluded")?.jsonObject?.mapValues { (_, value) ->
            value.jsonPrimitive.contentOrNull?.toIntOrNull() ?: 0
        }.orEmpty()
        return PoolPerformanceData(groups, series, excluded)
    }

    private fun renderPoolPerformance() {
        val course = poolPerformanceCourse
            ?: dashboard?.units?.swimCourse?.takeIf { it == "yd" } ?: "m"
        val site = secretStore.endpoint().orEmpty()
        val token = secretStore.token().orEmpty()
        val query = PoolPerformanceQuery(site, token, course, poolPerformanceStroke, poolPerformanceMonths)
        val matching = poolPerformanceQuery == query
        val data = poolPerformanceData.takeIf { matching }
        val strokes = listOf("", "FR", "BR", "BACK", "FLY", "MIXED", "UNKNOWN")
        val strokeLabels = listOf("All strokes", "Freestyle", "Breaststroke", "Backstroke", "Butterfly", "Mixed", "Unknown")
        val courseLabel = if (course == "yd") "Yards" else "Meters"
        page.addView(card().apply {
            addView(title("Pool Performance and Efficiency"))
            addView(body("Metrics use recorded active pool lengths only. Meter and yard courses, pool lengths, and strokes stay separate. Missing timing and stroke-count data are not estimated."))
            addView(analyticsFilter("Course: $courseLabel", listOf("Meters", "Yards")) { index ->
                poolPerformanceCourse = if (index == 1) "yd" else "m"
                renderAnalytics()
            })
            addView(analyticsFilter("Stroke: ${strokeLabels[strokes.indexOf(poolPerformanceStroke).coerceAtLeast(0)]}", strokeLabels) { index ->
                poolPerformanceStroke = strokes.getOrElse(index) { "" }
                renderAnalytics()
            })
            addView(analyticsFilter("Period: $poolPerformanceMonths months", (1..24).map { "$it months" }) { index ->
                poolPerformanceMonths = index + 1
                poolPerformanceMonthlyExpanded = false
                poolPerformanceRepeatsExpanded = false
                renderAnalytics()
            })
            addView(actionButton(if (poolPerformanceAdditionalMetrics) "Additional metrics: On" else "Additional metrics: Off") {
                poolPerformanceAdditionalMetrics = !poolPerformanceAdditionalMetrics
                renderAnalytics()
            })
            addView(body("Average pace is distance-weighted over timed lengths; a lower time is faster. Pace variation (CV) needs at least two timed lengths; lower values mean steadier pace. SWOLF combines seconds and recorded strokes for the same length and should only be compared within the same pool length, stroke, and recording convention."))
        }, cardParams())

        when {
            matching && poolPerformanceError -> page.addView(card().apply {
                addView(body("Could not load pool performance analytics. Check your connection and Swim Log access."))
                addView(actionButton("Retry pool analytics") { loadPoolPerformance(force = true) })
            }, cardParams())
            !matching || data == null -> page.addView(card().apply { addView(body("Loading pool performance analytics…")) }, cardParams())
            data.groups.isEmpty() -> page.addView(card().apply {
                addView(body("No qualifying active length data are available for these filters."))
                addPoolExclusionSummary(data)
            }, cardParams())
            else -> {
                page.addView(card().apply {
                    addView(title("Summary"))
                    data.groups.forEach { group ->
                        addView(calendarEntry(R.drawable.ic_nav_analytics,
                            "${volumeDistance(group.poolLength)} $course pool · ${analyticsStrokeLabel(group.stroke)}",
                            "${group.workoutCount} workouts · ${volumeDistance(group.distanceNative)} $course · Avg pace / 100 $course: ${poolPace(group.avgPace100Ms)} · Avg SWOLF: ${poolNumber(group.avgSwolf)}"))
                        if (poolPerformanceAdditionalMetrics) {
                            addView(body("${group.activeLengths} active lengths · Fastest pace / 100: ${poolPace(group.bestPace100Ms)} · Pace variation: ${poolPercent(group.paceConsistencyCv)} · Avg strokes/length: ${poolNumber(group.avgStrokeCount)} · Strokes/25 $course: ${poolNumber(group.normalizedStrokesPer25)} · Count coverage: ${poolPercent(group.strokeCountCoveragePercent)}"))
                        }
                    }
                }, cardParams())

                val monthRows = data.groups.flatMap { group -> group.months.map { group to it } }
                if (monthRows.isNotEmpty()) {
                    page.addView(card().apply {
                        addView(title("Monthly Trends"))
                        val visibleMonths = if (poolPerformanceMonthlyExpanded) monthRows else data.groups.flatMap { group ->
                            group.months.takeLast(6).map { group to it }
                        }.sortedBy { it.second.month }
                        visibleMonths.forEach { (group, month) ->
                            var detail = "${volumeDistance(group.poolLength)} $course pool · ${analyticsStrokeLabel(group.stroke)} · ${volumeDistance(month.distanceNative)} $course · Avg pace / 100: ${poolPace(month.avgPace100Ms)} · SWOLF: ${poolNumber(month.avgSwolf)}"
                            if (poolPerformanceAdditionalMetrics) detail += " · CV: ${poolPercent(month.paceConsistencyCv)} · Strokes/length: ${poolNumber(month.avgStrokeCount)} · Strokes/25: ${poolNumber(month.normalizedStrokesPer25)}"
                            addView(calendarEntry(R.drawable.ic_nav_analytics, month.month, detail))
                        }
                        if (monthRows.size > 12) addView(actionButton(if (poolPerformanceMonthlyExpanded) "Show fewer monthly results" else "Show all ${monthRows.size} monthly results") {
                            poolPerformanceMonthlyExpanded = !poolPerformanceMonthlyExpanded
                            renderAnalytics()
                        })
                    }, cardParams())
                }

                page.addView(card().apply {
                    addView(title("Comparable Repeat-Length Trends"))
                    addView(body("Rows compare active repeats with the same course, measured pool length, repeat distance, and single stroke. Pace includes only workouts with at least two timed comparable repeats. Stroke averages use recorded counts only. Month changes compare adjacent complete months; a negative pace change means a lower time per 100 course units. Interval-set boundaries are not reconstructed."))
                    val repeatRows = data.repeatSeries.flatMap { series -> series.months.map { series to it } }
                    if (repeatRows.isEmpty()) {
                        addView(body("No comparable repeat-length measurements are available for these filters and dates."))
                    } else {
                        val visibleRepeats = if (poolPerformanceRepeatsExpanded) repeatRows else data.repeatSeries.flatMap { series ->
                            series.months.takeLast(6).map { series to it }
                        }.sortedBy { it.second.month }
                        visibleRepeats.forEach { (series, month) ->
                            val paceChange = month.paceChangeMs?.let { delta ->
                                val sign = if (delta >= 0) "+" else "−"
                                "$sign${durationLabel(kotlin.math.abs(delta))}" + (month.paceChangePercent?.let { " (${"%+.1f".format(Locale.getDefault(), it)}%)" } ?: "")
                            } ?: "—"
                            val strokeChange = month.strokeCountChange?.let { "%+.1f".format(Locale.getDefault(), it) } ?: "—"
                            val details = "${month.repeatWorkoutCount} workouts · ${month.timedRepetitionCount} timed repeats · Avg pace / 100: ${poolPace(month.avgPace100Ms)} · Within-workout pace CV: ${poolPercent(month.avgWorkoutPaceCv)} · Stroke samples: ${month.strokeCountSamples}, avg/repeat: ${poolNumber(month.avgStrokeCount)} · Pace change: $paceChange · Stroke-count change: $strokeChange"
                            val label = "${month.month} · ${volumeDistance(series.poolLength)} $course pool · ${volumeDistance(series.repeatDistance)} $course repeat · ${analyticsStrokeLabel(series.stroke)}"
                            addView(calendarEntry(R.drawable.ic_nav_analytics, label, details))
                        }
                        if (repeatRows.size > 12) addView(actionButton(if (poolPerformanceRepeatsExpanded) "Show fewer repeat results" else "Show all ${repeatRows.size} repeat results") {
                            poolPerformanceRepeatsExpanded = !poolPerformanceRepeatsExpanded
                            renderAnalytics()
                        })
                    }
                    addPoolExclusionSummary(data)
                }, cardParams())
            }
        }
        loadPoolPerformance()
    }

    private fun LinearLayout.addPoolExclusionSummary(data: PoolPerformanceData) {
        val labels = linkedMapOf(
            "inactive_length" to "Non-active lengths",
            "missing_workout" to "Missing workout IDs",
            "invalid_course" to "Unknown courses",
            "missing_pool_length" to "Missing measured pool lengths",
            "missing_stroke" to "Missing strokes",
            "unknown_stroke" to "Unknown strokes",
            "mixed_stroke" to "Mixed-stroke lengths",
            "invalid_repeat_distance" to "Missing or invalid repeat distances",
            "missing_month" to "Unusable workout dates",
            "untimed_repetition" to "Untimed lengths excluded from pace",
            "single_timed_repeat_workout" to "Single timed lengths excluded from pace consistency",
            "missing_stroke_count" to "Missing stroke counts excluded from stroke averages",
        )
        val summary = labels.mapNotNull { (key, label) -> data.excluded[key]?.takeIf { it > 0 }?.let { "$label: $it" } }
        if (summary.isNotEmpty()) addView(body("Excluded or unmeasured readings: ${summary.joinToString(" · ")}"))
    }

    private fun poolPace(ms: Long?): String = ms?.let(::durationLabel) ?: "—"
    private fun poolNumber(value: Double?): String = value?.let { "%.1f".format(Locale.getDefault(), it) } ?: "—"
    private fun poolPercent(value: Double?): String = value?.let { "%.1f%%".format(Locale.getDefault(), it) } ?: "—"

    private fun loadPoolPerformance(force: Boolean = false) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        if (poolPerformanceQuery?.let { it.site != site || it.token != token } == true) {
            poolPerformanceCourse = null
            poolPerformanceStroke = ""
            poolPerformanceData = null
            poolPerformanceMonthlyExpanded = false
            poolPerformanceRepeatsExpanded = false
        }
        val course = poolPerformanceCourse ?: dashboard?.units?.swimCourse?.takeIf { it == "yd" } ?: "m"
        val query = PoolPerformanceQuery(site, token, course, poolPerformanceStroke, poolPerformanceMonths)
        if (!force && poolPerformanceQuery == query && (poolPerformanceData != null || poolPerformanceLoading || poolPerformanceError)) return
        if (poolPerformanceQuery != query) poolPerformanceData = null
        poolPerformanceQuery = query
        poolPerformanceLoading = true
        poolPerformanceError = false
        val request = ++poolPerformanceRequestId
        lifecycleScope.launch {
            try {
                val path = "analytics/pool?course=${query.course}&months=${query.months}" + query.stroke.takeIf(String::isNotBlank)?.let { "&stroke=$it" }.orEmpty()
                val data = parsePoolPerformance(appApi.get(site, token, path))
                if (request == poolPerformanceRequestId && isCurrentConnection(site, token)) poolPerformanceData = data
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (request == poolPerformanceRequestId && isCurrentConnection(site, token)) poolPerformanceError = true
            } finally {
                if (request == poolPerformanceRequestId && isCurrentConnection(site, token)) {
                    poolPerformanceLoading = false
                    if (currentTab == Tab.ANALYTICS) renderAnalytics()
                    updateRefreshIndicator()
                }
            }
        }
    }

    private fun loadPersonalBests(course: String, force: Boolean = false) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val period = analyticsPeriod.orEmpty()
        val ageGroup = if (period == "historical") analyticsHistoricalAgeGroup.orEmpty() else ""
        val query = AnalyticsQuery(site, token, course, period, ageGroup)
        if (!force && analyticsQuery == query && (analyticsData != null || analyticsLoading || analyticsError)) return
        if (analyticsQuery != query) analyticsData = null
        analyticsQuery = query
        analyticsLoading = true
        analyticsError = false
        val request = ++analyticsRequestId
        lifecycleScope.launch {
            try {
                val path = "personal-bests?course=${query.course}" +
                    query.period.takeIf(String::isNotBlank)?.let { "&period=$it" }.orEmpty() +
                    query.ageGroup.takeIf(String::isNotBlank)?.let { "&age_group=${Uri.encode(it)}" }.orEmpty()
                val data = parsePersonalBestsData(appApi.get(site, token, path), course)
                if (request == analyticsRequestId && isCurrentConnection(site, token)) analyticsData = data
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (request == analyticsRequestId && isCurrentConnection(site, token)) analyticsError = true
            } finally {
                if (request == analyticsRequestId && isCurrentConnection(site, token)) {
                    analyticsLoading = false
                    if (currentTab == Tab.ANALYTICS) renderAnalytics()
                    updateRefreshIndicator()
                }
            }
        }
    }

    private fun openBestProgression(best: PersonalBest, course: String) {
        val stroke = if (best.stroke in setOf("FR", "BR", "BACK", "FLY", "MIXED")) "&stroke=${best.stroke}" else ""
        val path = "progression?distance=${best.distance}&course=$course$stroke"
        readOwnerObject(path, "Personal best progression") { data, site, token ->
            val rows = parsePersonalBests(data.toString(), "progression", course)
            val fields = card()
            fields.addView(title("${best.distance} $course · ${analyticsStrokeLabel(best.stroke)}"))
            fields.addView(body("Personal best: ${raceTime(best.durationMs)}"))
            val dialog = AlertDialog.Builder(this).setTitle("Personal best progression")
                .setView(ScrollView(this).apply { addView(fields) }).setPositiveButton("Close", null).show()
            fun openSource(id: Long) {
                if (!isCurrentConnection(site, token)) return
                dialog.dismiss()
                readOwnerObject("workouts/$id", "Recorded workout") { workout, _, _ ->
                    DashboardResponseParser.parseWorkoutRows(
                        JsonArray(listOf(workout)), dashboard?.zone ?: ZoneId.systemDefault(),
                    ).firstOrNull()?.let(::openWorkoutDetails)
                }
            }
            best.workoutId?.let { id -> fields.addView(actionButton("Open personal best workout") { openSource(id) }) }
            if (rows.isEmpty()) fields.addView(body("No progression entries are available."))
            rows.forEach { row ->
                val label = listOfNotNull(raceTime(row.durationMs), row.achievedAt).joinToString(" · ")
                val id = row.workoutId
                if (id != null) fields.addView(outlinedButton(label) { openSource(id) })
                else fields.addView(body(label))
            }
        }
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
        if (secretStore.isAppToken()) page.addView(card().apply {
            addView(title("Heart-rate zones"))
            addView(actionButton("Edit zone thresholds") { editHeartRateZones() })
        }, cardParams())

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

        val analyticsSettings = card()
        analyticsSettings.addView(sectionLabel("ANALYTICS"))
        analyticsSettings.addView(body("Choose the saved rolling period for Training Volume by Stroke. This preference is shared with your Swim Log account."))
        addTrainingVolumePeriodSelector(analyticsSettings)
        page.addView(analyticsSettings, cardParams())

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
        hc.addView(body("Health Connect sync imports the data types you allow into Swim Log. Workout export is separate and writes swims and other workouts available to your account after checking for duplicates."))
        hc.addView(toggleRow("Enable Health Connect sync", healthConnectEnabled(), enabled = true) { checked ->
            setHealthConnectEnabled(checked)
        })
        hc.addView(body("Send workouts saved in Swim Log to Health Connect. Swim Log checks for matching sessions from other apps and skips workouts originally imported from Health Connect. Heart-rate samples, calorie totals, and GPS routes are sent when available. If optional access is denied or revoked, the base workout can still be sent; the optional item stays pending and can be retried after access is restored."))
        hc.addView(toggleRow("Send Swim Log workouts to Health Connect", healthConnectExportEnabled(), enabled = secretStore.isAppToken()) { checked ->
            setHealthConnectExportEnabled(checked)
        })
        if (healthConnectExportEnabled()) {
            hc.addView(actionButton("Check Swim Log for new workouts") {
                HealthConnectExportWorker.enqueueRecent(this)
                statusText = "Checking Swim Log for new workouts to send."
                refreshCurrentScreen()
            })
            hc.addView(actionButton("Send workouts from a previous period") { selectHealthConnectExportRange() })
            val accountKey = secretStore.workoutUploadAccountKey()
            val exportStatuses = accountKey?.let { HealthConnectExportStateStore.forAccount(this, it) }.orEmpty()
            if (exportStatuses.isNotEmpty()) {
                hc.addView(sectionLabel("RECENT HEALTH CONNECT EXPORTS"))
                val pending = exportStatuses.count { it.hasPendingOptional }
                hc.addView(body(if (pending == 0) "No workouts or optional details are waiting for access or retry." else "$pending workout${if (pending == 1) " is" else "s are"} waiting for access or retry."))
                exportStatuses.take(12).forEach { exportStatus ->
                    hc.addView(card().apply {
                        addView(title(exportStatus.label))
                        addView(body("Workout: ${exportStatusLabel(exportStatus.workout)}"))
                        addView(body("Heart rate: ${exportStatusLabel(exportStatus.heartRate)} · Calories: ${exportStatusLabel(exportStatus.calories)} · Route: ${exportStatusLabel(exportStatus.route)}"))
                        when {
                            exportStatus.route == HealthConnectExportStateStore.SWIMLOG_PERMISSION_REQUIRED ->
                                addView(actionButton("Grant Swim Log route access") { startAuthorizationForScope("location:read") })
                            exportStatus.hasPendingOptional -> addView(actionButton("Review permissions and retry") { requestOptionalExportPermissions() })
                            exportStatus.workout == HealthConnectExportStateStore.RETRYING ->
                                addView(actionButton("Retry export") { HealthConnectExportWorker.enqueueWorkout(this@MainActivity, exportStatus.workoutId) })
                        }
                    }, cardParams())
                }
            }
        }
        hc.addView(toggleRow("Allow background sync", backgroundSyncEnabled(), enabled = secretStore.hasHealthConnectScope()) { checked ->
            if (checked) requestBackgroundPermission() else {
                SyncWorker.cancel(this)
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(HC_BACKGROUND, false).apply()
                statusText = "Background sync is off."
            }
        })
        if (healthConnectEnabled()) hc.addView(actionButton("Sync now") { syncNow() })
        page.addView(hc, cardParams())

        val manualHealth = card()
        manualHealth.addView(sectionLabel("MANUAL HEALTH ENTRIES"))
        manualHealth.addView(title(if (secretStore.hasManualHealthScope()) "Manual entries enabled" else "Manual entries disabled"))
        manualHealth.addView(body("This permission lets the app save and view only readings entered manually in the app. It does not grant access to Health Connect, Garmin, or iHealth measurements."))
        if (secretStore.hasManualHealthScope()) {
            manualHealth.addView(actionButton("Turn off manual health entries") { revokeManualHealthAccess() })
        } else if (secretStore.isAppToken()) {
            manualHealth.addView(actionButton("Enable manual health entries") { startAuthorizationForScope("health:write") })
        }
        page.addView(manualHealth, cardParams())

        if (secretStore.isAppToken()) {
            loadSyncHealth()
            page.addView(serverSyncHealthCard(), cardParams())
        }

        val privacy = card()
        privacy.addView(sectionLabel("PRIVACY"))
        privacy.addView(body("Health Connect access is read only. You choose which workout and measurement types Android permits. Records are sent over HTTPS to your connected Swim Log account and are stored privately. You can turn off Health Connect sync here; Health Connect permissions can also be changed in Android Settings."))
        page.addView(privacy, cardParams())
        addStatus()
    }

    private fun serverSyncHealthCard(): View = card().apply {
        addView(sectionLabel("SERVER SYNC HEALTH"))
        addView(body("Status reported by your Swim Log server. A successful Health Connect batch means the server processed that upload; it does not prove every source record was available."))

        val report = syncHealth
        when {
            report == null && syncHealthLoading -> addView(body("Loading server sync health…"))
            report == null && syncHealthError != null -> addView(body(syncHealthError.orEmpty()))
            report == null -> addView(body("Server sync status will load when account data is ready."))
            report.providers.isEmpty() -> addView(body("The server has no provider status to report yet."))
            else -> {
                report.providers.sortedBy { if (it.name.equals("Health Connect", ignoreCase = true)) 0 else 1 }
                    .forEachIndexed { index, provider ->
                        if (index > 0) addView(separator())
                        addView(title(provider.name))
                        addView(body(provider.status.label))
                        val timestamps = buildList {
                            provider.lastAttemptSeconds?.let { add("Last attempt: ${syncHealthTime(it)}") }
                            provider.lastSuccessSeconds?.let { add("Last successful sync: ${syncHealthTime(it)}") }
                            provider.lastCompletedScanSeconds?.let { add("Last completed scan: ${syncHealthTime(it)}") }
                            provider.lastPartialScanSeconds?.let { add("Last partial scan: ${syncHealthTime(it)}") }
                            provider.nextScheduledSeconds?.let { add("Next scheduled: ${syncHealthTime(it)}") }
                        }
                        timestamps.forEach { addView(body(it)) }
                        if (provider.counts.isNotEmpty()) {
                            addView(body(provider.counts.entries.joinToString(" · ") { (key, value) ->
                                "${syncHealthCountLabel(key)}: $value"
                            }))
                        }
                    }
                syncHealthError?.let { addView(body("Refresh failed. Showing the last server status. $it")) }
                if (syncHealthFetchedAt > 0) addView(body("Updated ${syncHealthTime(syncHealthFetchedAt / 1000)}"))
            }
        }
        addView(outlinedButton(if (syncHealthLoading) "Refreshing server status…" else "Refresh server status") {
            loadSyncHealth(force = true)
        }.apply {
            isEnabled = secretStore.isAppToken() && !syncHealthLoading
        })
    }

    private fun syncHealthTime(epochSeconds: Long): String = runCatching {
        Instant.ofEpochSecond(epochSeconds)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("MMM d, yyyy h:mm a", Locale.getDefault()))
    }.getOrDefault("Unknown time")

    private fun syncHealthCountLabel(key: String): String = when (key) {
        "workouts" -> "Workouts"
        "measurements" -> "Measurements"
        "added" -> "Added"
        "updated" -> "Updated"
        "skipped" -> "Skipped"
        "already" -> "Already present"
        "imported" -> "Imported"
        "duplicates" -> "Duplicates"
        "possible_duplicates" -> "Possible duplicates"
        "retry" -> "Retry"
        "rejected" -> "Rejected"
        "conflicts" -> "Conflicts"
        "failed" -> "Failed"
        "invalid" -> "Invalid"
        "pending" -> "Pending"
        "open_water_review" -> "Open-water review"
        else -> key.replace('_', ' ').replaceFirstChar(Char::uppercase)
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
        goalEditId = null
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
            "not_started" -> "Not started"
            else -> "${goal.progressPercent.toInt()}% complete · ${goal.status.replace('_', ' ').replaceFirstChar(Char::uppercase)}"
        }
        addView(body(statusLabel))
        ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = goal.progressPercent.toInt()
            progressTintList = android.content.res.ColorStateList.valueOf(BLUE)
        }.also { addView(it, LinearLayout.LayoutParams(-1, dp(7)).apply { topMargin = dp(3); bottomMargin = dp(6) }) }
        if (!goal.hasAchievementHistory && "goals:write" in secretStore.appScopes()) {
            addView(actionButton("Edit goal") { beginEditGoal(goal) })
        }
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
        goalEditId = null
        goalDraftValues = emptyMap()
        renderGoals()
    }

    private fun beginEditGoal(goal: SwimGoal) {
        goalEditId = goal.id
        goalAddType = goal.type
        goalDraftValues = GoalScreenLogic.editValues(goal)
        goalDraftStart = goal.startDate
        goalDraftEnd = goal.endDate
        renderGoals()
    }

    private fun renderGoalForm(type: String) {
        page.addView(actionButton("‹  Back to goals") { goalAddType = null; goalEditId = null; renderGoals() }, cardParams())
        val form = card()
        form.addView(sectionLabel(if (goalEditId == null) "NEW GOAL" else "EDIT GOAL"))
        form.addView(title(GoalScreenLogic.typeLabel(type)))
        form.addView(body("Progress is calculated from your private Swim Log workout records. Dates and goal rules are validated by Swim Log."))
        if (type in setOf("single_workout_distance", "single_duration", "single_workout_pb")) {
            form.addView(body("A single-workout goal stays at zero and Not started until one recorded swim meets the full target. Shorter workouts do not count as partial progress."))
        }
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
        val save = actionButton(if (goalCreateLoading) "Saving goal…" else if (goalEditId == null) "Save goal" else "Save changes") {}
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
                    val editId = goalEditId
                    if (editId == null) createGoal(payload) else updateGoal(editId, payload)
                } catch (failure: IllegalArgumentException) {
                    statusText = failure.message ?: "Check the goal details and try again."
                    addStatus()
                }
            }
        }
        save.isEnabled = "goals:write" in secretStore.appScopes() && !goalCreateLoading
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
                goalEditId = null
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
                goalEditId = null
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

    private fun updateGoal(goalId: Long, payload: String) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        lifecycleScope.launch {
            try {
                appApi.patchJson(site, token, "goals/$goalId", payload)
                goals = null
                goalAddType = null
                goalEditId = null
                goalCreateLoading = false
                goalDraftValues = emptyMap()
                statusText = "Goal updated."
                loadGoals(force = true)
                renderGoals()
            } catch (failure: AppApiRequestException) {
                goalCreateLoading = false
                statusText = when (failure.status) {
                    403 -> "Goal editing access is not enabled for this account."
                    409 -> "This goal has achievement history and cannot be edited."
                    400 -> "Swim Log rejected these goal details. Check each value and try again."
                    else -> "The goal could not be updated. Try again."
                }
                renderGoals()
            } catch (_: AppApiNetworkException) {
                goalCreateLoading = false
                goals = null
                goalAddType = null
                goalEditId = null
                statusText = "Connection lost while saving. Refreshing goals to check whether the update was saved."
                loadGoals(force = true)
                renderGoals()
            } catch (_: Exception) {
                goalCreateLoading = false
                statusText = "The goal could not be updated. Refresh your goals before trying again."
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

        if ("workouts:write" in secretStore.appScopes()) {
            page.addView(outlinedButton("Review pending uploads") { showPendingUploadReviews() }, cardParams())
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
                    name.error = "Enter a location name."
                    return@setOnClickListener
                }
                if (poolLength.isNotBlank() && (poolLength.toDoubleOrNull() == null || poolLength.toDouble() <= 0)) {
                    length.error = "Enter a pool length greater than zero."
                    return@setOnClickListener
                }
                dialog.dismiss()
                createLocation(locationName, poolLength.takeIf(String::isNotBlank), if (unit.selectedItemPosition == 1) "yd" else "m")
            }
        }
        dialog.show()
    }

    private fun createLocation(name: String, poolLength: String?, poolUnit: String) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val payload = LocationResponseParser.createPayload(name, poolLength, poolUnit)
        statusText = "Saving location…"
        lifecycleScope.launch {
            try {
                val response = appApi.postJson(site, token, "locations", payload)
                val created = LocationResponseParser.parseCreated(response)
                selectedUploadLocationId = created?.id
                selectedUploadLocationName = created?.name ?: name
                statusText = "Location saved."
                loadUploadLocations(force = true, selectName = created?.name ?: name)
            } catch (failure: AppApiRequestException) {
                statusText = if (failure.status == 403) "Location creation access is not enabled for this account." else if (failure.status == 400) "Swim Log could not save this location. Check the name and pool length." else "The location could not be saved. Try again."
                refreshCurrentScreen()
            } catch (_: Exception) {
                statusText = "Connection lost while saving; refreshing locations to check whether it was added."
                loadUploadLocations(force = true, selectName = name)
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
        page.addView(outlinedButton("Prescription library") { showPrescriptionLibrary() }, cardParams())
        if ("planning:write" in secretStore.appScopes()) {
            page.addView(actionButton("Duplicate calendar week") {
                showBatchPlanning(CalendarDateRanges.startOfWeek(date, configuredWeekStart))
            }, cardParams())
        }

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
            val month = if (calendarMonthMode) YearMonth.from(date) else null
            val totals = if (month != null) {
                visibleData.monthTotals?.takeIf { it.start == month.atDay(1).toString() }
            } else visibleData.weeks.firstOrNull {
                it.start == range.start.toString() && it.end == range.endInclusive.toString()
            }
            if (totals != null) {
                page.addView(calendarTotalsCard(totals, month, info.units), cardParams())
            } else if (month != null) {
                page.addView(card().apply {
                    addView(sectionLabel("MONTHLY SWIM TOTALS"))
                    if (calendarLoadingRange == range) addView(body("Loading monthly totals…"))
                    else {
                        addView(body("Monthly totals are unavailable."))
                        addView(outlinedButton("Retry monthly totals") { loadCalendar(range, force = true) })
                    }
                }, cardParams())
            }
            page.addView(selectedDateDetails(visibleData, date))
            if (secretStore.hasManualHealthScope()) loadManualHealthMeasurements(range)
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
            if (selectedWorkout != null) {
                renderWorkoutDetails(selectedWorkout!!, info?.units ?: DisplayUnits())
            } else if (info == null) {
                val loading = card()
                loading.addView(title(if (dashboardLoading || statusText.isBlank()) "Loading your account…" else "Workouts are unavailable"))
                if (!dashboardLoading && statusText.isNotBlank()) loading.addView(actionButton("Retry loading workouts") { statusText = ""; loadDashboard(force = true) })
                page.addView(loading, cardParams())
                if (!dashboardLoading && statusText.isBlank()) loadDashboard()
            } else {
                if ("workouts:write" in secretStore.appScopes()) {
                    page.addView(actionButton("Log a workout") { chooseManualWorkout() }, cardParams())
                    page.addView(outlinedButton("Review pending uploads") { showPendingUploadReviews() }, cardParams())
                }
                if ("reconciliation:read" in secretStore.appScopes()) {
                    page.addView(outlinedButton("Review possible duplicates") { showDuplicateReviews() }, cardParams())
                }
                val filters = workoutFilters ?: WorkoutFilters.default(LocalDate.now(info.zone)).also { workoutFilters = it }
                page.addView(card().apply {
                    addView(horizontal {
                        val span = "${filters.startDate.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))} – ${filters.endDate.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}"
                        addView(LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(sectionLabel("WORKOUT HISTORY"))
                            addView(body(span))
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        val activeFilters = filters.activeCount(LocalDate.now(info.zone))
                        addView(outlinedButton("Filters${activeFilters.takeIf { it > 0 }?.let { " · $it" }.orEmpty()}") { showWorkoutFilters(filters, info.units) })
                    })
                }, cardParams())
                if (workoutListError != null && !workoutListLoaded) {
                    page.addView(card().apply {
                        addView(title("Could not load workouts"))
                        addView(body(workoutListError.orEmpty()))
                        addView(actionButton("Retry") { workoutListError = null; loadWorkoutPage(1, force = true) })
                    }, cardParams())
                } else if (!workoutListLoaded && workoutListLoading) {
                    page.addView(card().apply { addView(title("Loading workouts…")) }, cardParams())
                } else if (!workoutListLoaded) {
                    page.addView(card().apply { addView(title("Loading workouts…")) }, cardParams())
                    if (!workoutListLoading && workoutListError == null) loadWorkoutPage(1)
                } else {
                    val visible = WorkoutScreenLogic.filter(workoutRows, filters)
                    if (visible.isEmpty()) {
                        page.addView(card().apply {
                            addView(title(if (workoutListLoading) "Loading workouts…" else "No matching workouts"))
                            addView(body("Try changing or clearing the filters."))
                        }, cardParams())
                    } else {
                        page.addView(body("${visible.size} shown${workoutTotal?.let { " · $it total" }.orEmpty()}"), LinearLayout.LayoutParams(-1, -2).apply {
                            leftMargin = dp(20); rightMargin = dp(20); bottomMargin = dp(6)
                        })
                        page.addView(workoutRowsCard(visible, info.units), cardParams())
                    }
                    if (workoutPage < workoutPages) {
                        page.addView(card().apply {
                            addView(actionButton(if (workoutListLoading) "Loading more…" else "Load more workouts") {
                                if (!workoutListLoading) loadWorkoutPage(workoutPage + 1)
                            })
                            if (filters.locationQuery.isNotBlank() || filters.minimumDistanceMeters != null || filters.maximumDistanceMeters != null) {
                                addView(body("Location and distance filters apply to loaded results. Load more to search older workouts."))
                            }
                        }, cardParams())
                    }
                    if (workoutListError != null) page.addView(card().apply {
                        addView(body(workoutListError.orEmpty()))
                        addView(actionButton(if (workoutFailedPage == 1) "Retry refresh" else "Retry loading more") {
                            val retryPage = workoutFailedPage ?: (workoutPage + 1)
                            workoutListError = null
                            loadWorkoutPage(retryPage, force = true)
                        })
                    }, cardParams())
                }
            }
        }
        addStatus()
    }

    private fun workoutRowsCard(workouts: List<DashboardWorkout>, units: DisplayUnits): View = card().apply {
        if (workouts.isEmpty()) addView(body("No matching workouts."))
        workouts.forEachIndexed { index, workout ->
            if (index > 0) addView(separator())
            val row = horizontal {
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(workoutIcon(workout.type))
                    contentDescription = activityLabel(workout.type)
                }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { rightMargin = dp(12) })
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(title(activityLabel(workout.type)))
                    addView(body(workout.start.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy · h:mm a", Locale.getDefault()))))
                    workout.location?.let { addView(body(it)) }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                val distance = UnitFormatter.workoutDistance(workout, units).orEmpty()
                addView(TextView(this@MainActivity).apply {
                    text = distance
                    textSize = 14f
                    setTextColor(NAVY)
                    gravity = Gravity.CENTER_VERTICAL
                })
                isClickable = true
                isFocusable = true
                setOnClickListener { openWorkoutDetails(workout) }
            }
            addView(row)
        }
    }

    private fun showWorkoutFilters(current: WorkoutFilters, units: DisplayUnits) {
        val types = listOf(null) + WorkoutScreenLogic.activityTypes.filter { landActivitiesAvailable || it in setOf("pool", "open_water") }
        val typeNames = listOf("All workout types") + types.drop(1).map { activityLabel(it.orEmpty()) }
        val typePicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, typeNames)
            setSelection(types.indexOf(current.workoutType).coerceAtLeast(0))
        }
        val presets = listOf("Last 30 days", "Last 90 days", "Last 6 months", "Year to date", "Custom range")
        fun presetFor(filters: WorkoutFilters): Int {
            val today = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())
            val ranges = listOf(
                WorkoutScreenLogic.datePreset(today, "30 days"),
                WorkoutScreenLogic.datePreset(today, "90 days"),
                WorkoutScreenLogic.datePreset(today, "6 months"),
                WorkoutScreenLogic.datePreset(today, "Year to date"),
            )
            return ranges.indexOfFirst { it.first == filters.startDate && it.second == filters.endDate }.takeIf { it >= 0 } ?: 4
        }
        var startDate = current.startDate
        var endDate = current.endDate
        val presetPicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, presets)
            setSelection(presetFor(current))
        }
        val startButton = outlinedButton("From ${startDate.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}") {}
        val endButton = outlinedButton("Through ${endDate.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}") {}
        fun updateDateButtons() {
            (startButton as? TextView)?.text = "From ${startDate.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}"
            (endButton as? TextView)?.text = "Through ${endDate.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}"
        }
        fun chooseDate(initial: LocalDate, onChosen: (LocalDate) -> Unit) {
            DatePickerDialog(this, { _, year, month, day -> onChosen(LocalDate.of(year, month + 1, day)) }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
        }
        startButton.setOnClickListener { chooseDate(startDate) { startDate = it; presetPicker.setSelection(4); updateDateButtons() } }
        endButton.setOnClickListener { chooseDate(endDate) { endDate = it; presetPicker.setSelection(4); updateDateButtons() } }
        presetPicker.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position == 4) return
                val today = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())
                val presetKey = when (position) {
                    1 -> "90 days"
                    2 -> "6 months"
                    3 -> "Year to date"
                    else -> "30 days"
                }
                val range = WorkoutScreenLogic.datePreset(today, presetKey)
                startDate = range.first
                endDate = range.second
                updateDateButtons()
            }
        }
        val locationInput = EditText(this).apply {
            hint = "Location contains…"
            setSingleLine(true)
            setText(current.locationQuery)
        }
        val minInput = EditText(this).apply {
            hint = "Minimum"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(current.minimumDistanceMeters?.let { UnitFormatter.distanceFromMeters(it, UnitFormatter.workoutUnit(types[typePicker.selectedItemPosition], units)).toString() }.orEmpty())
        }
        val maxInput = EditText(this).apply {
            hint = "Maximum"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(current.maximumDistanceMeters?.let { UnitFormatter.distanceFromMeters(it, UnitFormatter.workoutUnit(types[typePicker.selectedItemPosition], units)).toString() }.orEmpty())
        }
        val unitLabel = TextView(this).apply {
            textSize = 12f
            setTextColor(MUTED)
            text = "Distance range in ${UnitFormatter.workoutUnit(types[typePicker.selectedItemPosition], units)}"
            setPadding(0, dp(4), 0, dp(2))
        }
        typePicker.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                unitLabel.text = "Distance range in ${UnitFormatter.workoutUnit(types[position], units)}"
            }
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(sectionLabel("WORKOUT TYPE")); addView(typePicker)
            addView(sectionLabel("DATE SPAN"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }); addView(presetPicker)
            addView(horizontal { addView(startButton, LinearLayout.LayoutParams(0, -2, 1f)); addView(endButton, LinearLayout.LayoutParams(0, -2, 1f)) })
            addView(sectionLabel("LOCATION"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }); addView(locationInput)
            addView(sectionLabel("DISTANCE RANGE"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }); addView(unitLabel)
            addView(horizontal { addView(minInput, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) }); addView(maxInput, LinearLayout.LayoutParams(0, -2, 1f)) })
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(form) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Filter workouts")
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Clear", null)
            .setPositiveButton("Apply", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val default = WorkoutFilters.default(LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault()))
                applyWorkoutFilters(default)
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (endDate.isBefore(startDate)) {
                    (endButton as? TextView)?.error = "End date must be on or after the start date"
                    return@setOnClickListener
                }
                val unit = UnitFormatter.workoutUnit(types[typePicker.selectedItemPosition], units)
                val minValue = minInput.text.toString().trim().takeIf(String::isNotEmpty)?.toDoubleOrNull()
                val maxValue = maxInput.text.toString().trim().takeIf(String::isNotEmpty)?.toDoubleOrNull()
                if ((!minInput.text.isNullOrBlank() && minValue == null) || (!maxInput.text.isNullOrBlank() && maxValue == null)) {
                    minInput.error = if (minValue == null && !minInput.text.isNullOrBlank()) "Enter a number" else null
                    maxInput.error = if (maxValue == null && !maxInput.text.isNullOrBlank()) "Enter a number" else null
                    return@setOnClickListener
                }
                val minMeters = minValue?.let { UnitFormatter.distanceToMeters(it, unit) }
                val maxMeters = maxValue?.let { UnitFormatter.distanceToMeters(it, unit) }
                if (minMeters != null && maxMeters != null && minMeters > maxMeters) {
                    maxInput.error = "Maximum must be at least the minimum"
                    return@setOnClickListener
                }
                applyWorkoutFilters(
                    WorkoutFilters(types[typePicker.selectedItemPosition], startDate, endDate, locationInput.text.toString().trim(), minMeters, maxMeters),
                )
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun applyWorkoutFilters(filters: WorkoutFilters) {
        val old = workoutFilters
        val serverFilterChanged = old == null || old.workoutType != filters.workoutType || old.startDate != filters.startDate || old.endDate != filters.endDate
        workoutFilters = filters
        workoutListError = null
        workoutFailedPage = null
        if (serverFilterChanged) {
            workoutListRequestId++
            workoutListLoading = false
            workoutListLoaded = false
            workoutRows = emptyList()
            workoutPage = 0
            workoutPages = 1
            workoutTotal = null
            workoutListFetchedAt = 0L
        }
        renderWorkouts()
    }

    private fun openWorkoutDetails(workout: DashboardWorkout) {
        workoutReturnTab = currentTab
        selectedWorkout = workout
        workoutDetailSections = null
        workoutDetailError = null
        workoutDetailLoading = false
        currentTab = Tab.WORKOUTS
        workoutDetailBackCallback.isEnabled = true
        showScreen(Tab.WORKOUTS)
        loadWorkoutDetails(workout.id)
    }

    private fun closeWorkoutDetails() {
        workoutDetailRequestId++
        selectedWorkout = null
        workoutDetailSections = null
        workoutDetailError = null
        workoutDetailLoading = false
        workoutDetailBackCallback.isEnabled = false
        showScreen(workoutReturnTab)
    }

    private fun renderWorkoutDetails(workout: DashboardWorkout, units: DisplayUnits) {
        page.addView(actionButton("‹  Back to workouts") { closeWorkoutDetails() }, cardParams())
        page.addView(card().apply {
            addView(sectionLabel("WORKOUT"))
            addView(title(activityLabel(workout.type)))
            addView(body(workout.start.format(DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy · h:mm a", Locale.getDefault()))))
            UnitFormatter.workoutDistance(workout, units)?.let { addView(body("Distance: $it")) }
            workout.elapsedMs?.let { addView(body("Duration: ${durationLabel(it)}")) }
            workout.location?.let { addView(body("Location: $it")) }
            workout.primaryStroke?.let { addView(body("Primary stroke: ${it.replaceFirstChar(Char::uppercase)}")) }
            workout.averageHeartRate?.let { addView(body("Average heart rate: ${it.toInt()} bpm")) }
            workout.maxHeartRate?.let { addView(body("Maximum heart rate: ${it.toInt()} bpm")) }
            workout.averageCadence?.let { addView(body("Average cadence: ${it.toInt()}")) }
            workout.maxCadence?.let { addView(body("Maximum cadence: ${it.toInt()}")) }
        }, cardParams())
        page.addView(workoutActionsMenu(workout), cardParams())
        if (healthConnectExportEnabled()) {
            val accountKey = secretStore.workoutUploadAccountKey()
            val exportStatus = accountKey?.let { HealthConnectExportStateStore.get(this, it, workout.id) }
            page.addView(card().apply {
                addView(sectionLabel("HEALTH CONNECT EXPORT"))
                if (exportStatus == null) {
                    addView(body("This workout has not been checked for export on this device yet."))
                    addView(actionButton("Send to Health Connect") { HealthConnectExportWorker.enqueueWorkout(this@MainActivity, workout.id) })
                } else {
                    addView(body("Workout: ${exportStatusLabel(exportStatus.workout)}"))
                    addView(body("Heart rate: ${exportStatusLabel(exportStatus.heartRate)} · Calories: ${exportStatusLabel(exportStatus.calories)} · Route: ${exportStatusLabel(exportStatus.route)}"))
                    when {
                        exportStatus.route == HealthConnectExportStateStore.SWIMLOG_PERMISSION_REQUIRED ->
                            addView(actionButton("Grant Swim Log route access") { startAuthorizationForScope("location:read") })
                        exportStatus.hasPendingOptional -> addView(actionButton("Review permissions and retry") { requestOptionalExportPermissions() })
                        exportStatus.workout == HealthConnectExportStateStore.RETRYING ->
                            addView(actionButton("Retry export") { HealthConnectExportWorker.enqueueWorkout(this@MainActivity, workout.id) })
                    }
                }
            }, cardParams())
        }
        when {
            workoutDetailLoading -> page.addView(card().apply { addView(title("Loading workout details…")) }, cardParams())
            workoutDetailError != null -> page.addView(card().apply {
                addView(title("Workout details unavailable"))
                addView(body(workoutDetailError.orEmpty()))
                addView(actionButton("Retry") { loadWorkoutDetails(workout.id) })
            }, cardParams())
            workoutDetailSections != null -> workoutDetailSections.orEmpty().forEach { section ->
                val sectionCard = card()
                val sectionContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                section.rows.forEach { sectionContent.addView(body(it)) }
                if (section.performances.isNotEmpty()) {
                    sectionContent.addView(body("Pace comparison · longer bars are faster"))
                    section.performances.forEach { tile ->
                        sectionContent.addView(workoutPerformanceTile(tile), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
                    }
                }
                section.tiles.forEach { tile ->
                    sectionContent.addView(workoutDetailTile(tile), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
                }
                if (section.collapsedByDefault) {
                    val indicator = TextView(this).apply {
                        text = "⌄"
                        textSize = 18f
                        setTextColor(MUTED)
                    }
                    val header = horizontal {
                        addView(sectionLabel(section.title.uppercase(Locale.getDefault())), LinearLayout.LayoutParams(0, -2, 1f))
                        addView(indicator)
                    }.apply {
                        isClickable = true
                        isFocusable = true
                        contentDescription = "${section.title}. Expand details."
                        ViewCompat.setStateDescription(this, "Collapsed")
                    }
                    sectionContent.visibility = View.GONE
                    sectionCard.addView(header)
                    sectionCard.addView(sectionContent)
                    header.setOnClickListener {
                        val expanded = sectionContent.visibility != View.VISIBLE
                        sectionContent.visibility = if (expanded) View.VISIBLE else View.GONE
                        indicator.text = if (expanded) "⌃" else "⌄"
                        header.contentDescription = "${section.title}. ${if (expanded) "Collapse" else "Expand"} details."
                        ViewCompat.setStateDescription(header, if (expanded) "Expanded" else "Collapsed")
                    }
                } else {
                    sectionCard.addView(sectionLabel(section.title.uppercase(Locale.getDefault())))
                    sectionCard.addView(sectionContent)
                }
                page.addView(sectionCard, cardParams())
            }
        }
    }

    private fun workoutActionsMenu(workout: DashboardWorkout): View {
        val actions = linkedMapOf<String, () -> Unit>(
            "Heart-rate zones" to { showWorkoutZones(workout.id) },
            "Workout photos" to { showWorkoutPhotos(workout.id) },
        )
        actions["View route"] = { showSavedWorkoutRoute(workout.id) }
        if ("imports:read" in secretStore.appScopes()) actions["Source history"] = { showRecordedWorkoutSources(workout.id) }
        actions["Linked plan and prescription"] = { showRecordedWorkoutAssociations(workout.id) }
        val canEdit = "workouts:write" in secretStore.appScopes()
        if (canEdit) {
            actions["Public visibility"] = { editWorkoutVisibility(workout.id) }
            actions["Edit location"] = { loadWorkoutLocations(workout) }
            actions["Edit notes"] = { openRecordedWorkoutEditor(workout, manual = false) }
            if (workout.type == "pool" && workout.sourceType == "manual") {
                actions["Edit manual pool workout"] = { openRecordedWorkoutEditor(workout, manual = true) }
            }
            actions["Rebuild workout"] = { checkWorkoutRebuild(workout.id) }
        }
        if (workout.type == "pool" || workout.type == "open_water") {
            actions["Create planned workout"] = {
                showPlannedWorkoutForm(
                    date = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault()),
                    recordedSwim = workout,
                )
            }
        }
        if (workout.type == "pool") {
            actions["Create plan with swim sets"] = { previewSwimPlan(workout.id) }
        }
        if (canEdit) actions["Delete workout"] = { confirmWorkoutDelete(workout.id) }

        return actionButton("Workout actions ▾") {}.apply {
            contentDescription = "Workout actions"
            setOnClickListener { anchor ->
                val menu = android.widget.PopupMenu(this@MainActivity, anchor)
                val options = actions.entries.toList()
                options.forEachIndexed { index, option -> menu.menu.add(0, index, index, option.key) }
                menu.setOnMenuItemClickListener { item ->
                    options[item.itemId].value.invoke()
                    true
                }
                menu.show()
            }
        }
    }

    private fun editWorkoutVisibility(id: Long) {
        val path = "workouts/$id/visibility"
        readOwnerObject(path, "Public visibility") { state, site, token ->
            val nonce = state.getValue("nonce").jsonPrimitive.content
            val revision = state.getValue("revision").jsonPrimitive.content.toInt()
            val publicWorkout = CheckBox(this).apply {
                text = "Make workout public"
                isChecked = state.textValue("visibility") in setOf("public", "legacy_public")
            }
            val publicRoute = CheckBox(this).apply {
                text = "Share GPS route publicly"
                isEnabled = publicWorkout.isChecked
                isChecked = publicWorkout.isChecked && state.textValue("route_public") == "true"
            }
            publicWorkout.setOnCheckedChangeListener { _, enabled ->
                if (!enabled) publicRoute.isChecked = false
                publicRoute.isEnabled = enabled
            }
            val fields = card().apply {
                addView(title("Current public access"))
                addView(body(workoutVisibilityStatus(state)))
                if (state.textValue("blocked_reason") == "public_results_disabled") {
                    addView(body("Public Results is off in Swimmer Configuration. Saving a public preference will not make this workout visible until that account setting is enabled."))
                }
                addView(publicWorkout)
                addView(publicRoute)
                addView(body("Public workouts are read-only. Notes, photos, and source files stay private. Public GPS sharing can expose where you started and finished, and requires your account’s public-route consent."))
            }
            planningForm("Public visibility", fields, scope = "workouts:write", submit = { origin, accessToken ->
                require(site == origin && token == accessToken) { "The account changed. Reopen the workout." }
                val isPublic = publicWorkout.isChecked
                val payload = JsonObject(mapOf(
                    "visibility" to JsonPrimitive(if (isPublic) "public" else "private"),
                    "route_public" to JsonPrimitive(isPublic && publicRoute.isChecked),
                    "nonce" to JsonPrimitive(nonce),
                    "revision" to JsonPrimitive(revision),
                ))
                try {
                    appApi.patchJson(site, token, path, payload.toString())
                } catch (failure: AppApiRequestException) {
                    when (failure.status) {
                        403 -> throw IllegalArgumentException("Access was denied or this editor expired. Reopen the visibility controls.")
                        409 -> throw IllegalArgumentException("Visibility changed elsewhere. Reopen the controls to see the current state.")
                        503 -> throw IllegalArgumentException("Sharing is unavailable on the server right now.")
                        else -> throw failure
                    }
                }
            }) { raw ->
                val saved = Json.parseToJsonElement(raw).jsonObject
                AlertDialog.Builder(this).setTitle("Visibility saved")
                    .setMessage(workoutVisibilityStatus(saved))
                    .setPositiveButton("Close", null).show()
            }
        }
    }

    private fun workoutVisibilityStatus(state: JsonObject): String {
        val workout = if (state.textValue("effective_public") == "true") "Workout is publicly viewable." else "Workout is private."
        val route = when {
            state.textValue("effective_route_public") == "true" -> "Saved GPS geometry is allowed on the public workout."
            state.textValue("route_public") == "true" -> "GPS sharing is selected but currently blocked by account or workout settings."
            else -> "GPS route is private."
        }
        return "$workout $route"
    }

    private fun showSavedWorkoutRoute(id: Long) {
        if ("location:read" !in secretStore.appScopes()) {
            AlertDialog.Builder(this).setTitle("Route access required")
                .setMessage("Reconnect and select precise workout routes during authorization. Reconnecting replaces the app token. You may need to re-enable optional permissions.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Reconnect") { _, _ -> startAuthorizationForScope(null) }.show()
            return
        }
        readOwnerObject("workouts/$id/route", "Workout route") { data, _, _ ->
            val rows = data.getValue("points").jsonArray
            val segments = mutableListOf<MutableList<WorkoutRouteView.Point>>()
            var previousSequence: Long? = null
            for (value in rows) {
                val row = value.jsonObject
                val latitude = row.textValue("latitude")?.toDoubleOrNull() ?: continue
                val longitude = row.textValue("longitude")?.toDoubleOrNull() ?: continue
                if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) continue
                val sequence = row.textValue("sequence_no")?.toLongOrNull()
                val previous = previousSequence
                if (segments.isEmpty() || (sequence != null && previous != null && sequence != previous + 1)) {
                    segments.add(mutableListOf())
                }
                segments.last().add(WorkoutRouteView.Point(latitude, longitude))
                previousSequence = sequence
            }
            val fields = card().apply {
                if (segments.none { it.size >= 2 }) {
                    addView(body("This workout has no usable saved route."))
                } else {
                    addView(WorkoutRouteView(this@MainActivity, segments), LinearLayout.LayoutParams(-1, dp(280)))
                    addView(body("Green marks the start. Dark blue marks the finish."))
                }
            }
            AlertDialog.Builder(this).setTitle("Workout route").setView(fields).setPositiveButton("Close", null).show()
        }
    }

    private fun showRecordedWorkoutSources(id: Long) {
        readOwnerObject("workouts/$id/source-history", "Source history") { data, _, _ ->
            val sources = data.getValue("sources").jsonArray
            val fields = card().apply {
                data.textValue("workout_source")?.let {
                    addView(body("Workout source: ${it.replace('_', ' ')}"))
                }
                if (sources.isEmpty()) addView(body("No file import records are attached to this workout."))
                sources.forEach { value ->
                    val source = value.jsonObject
                    addView(title(source.textValue("type").orEmpty().uppercase(Locale.ROOT)))
                    addView(body(listOfNotNull(source.textValue("imported_at"),
                        source.textValue("status")?.replace('_', ' '),
                        "Authoritative source".takeIf { source.textValue("authoritative") == "true" },
                    ).joinToString(" · ")))
                }
            }
            AlertDialog.Builder(this).setTitle("Source history")
                .setView(ScrollView(this).apply { addView(fields) }).setPositiveButton("Close", null).show()
        }
    }

    private fun showRecordedWorkoutAssociations(id: Long) {
        val route = "workouts/$id/associations"
        readOwnerObject(route, "Linked workout records") { data, site, token ->
            val plan = data["plan"] as? JsonObject
            val linked = data["structure"] as? JsonObject
            val fields = card()
            val dialog = AlertDialog.Builder(this).setTitle("Linked workout records")
                .setView(ScrollView(this).apply { addView(fields) }).setPositiveButton("Close", null).show()
            if (plan == null) {
                fields.addView(body("This workout has no matched plan."))
                return@readOwnerObject
            }
            val planId = plan.getValue("id").jsonPrimitive.content.toLong()
            fields.addView(actionButton("Plan: ${plan.textValue("title").orEmpty()}") {
                dialog.dismiss()
                if (isCurrentConnection(site, token)) loadPlannedWorkoutDetails(planId)
            })
            linked?.let { structure ->
                fields.addView(actionButton("Prescription: ${structure.textValue("title").orEmpty()}") {
                    if (isCurrentConnection(site, token)) {
                        val structureId = structure.getValue("id").jsonPrimitive.content.toLong()
                        readOwnerObject("structured-workouts/$structureId", "Linked prescription") { item, _, _ ->
                            val prescription = StructuredPrescriptions.preview(item)
                            val content = card().apply { prescription.lines.forEach { addView(body(it)) } }
                            AlertDialog.Builder(this).setTitle(prescription.title)
                                .setView(ScrollView(this).apply { addView(content) }).setPositiveButton("Close", null).show()
                        }
                    }
                })
            }
            if ("planning:write" !in secretStore.appScopes()) return@readOwnerObject
            fun removeLink(kind: String, label: String, explanation: String) {
                fields.addView(outlinedButton(label) {
                    dialog.dismiss()
                    planningForm(label, card().apply { addView(body(explanation)) }, submitLabel = "Remove link", submit = { origin, accessToken ->
                        require(origin == site && accessToken == token) { "The account changed. Reopen the workout." }
                        val payload = mutableMapOf("kind" to JsonPrimitive(kind), "plan_id" to JsonPrimitive(planId))
                        if (kind == "structure") payload["structure_id"] = JsonPrimitive(
                            checkNotNull(linked).getValue("id").jsonPrimitive.content.toLong(),
                        )
                        try {
                            appApi.postJson(site, token, route, JsonObject(payload).toString())
                        } catch (failure: AppApiRequestException) {
                            if (failure.status == 409) throw IllegalArgumentException("This link changed. Reopen the workout to refresh.")
                            throw failure
                        }
                    }) {
                        finishPlannedWorkoutChange("Workout link removed.")
                        showRecordedWorkoutAssociations(id)
                    }
                })
            }
            removeLink("plan", "Remove workout match", "The recorded workout is kept and the matched plan returns to Planned.")
            if (linked != null) removeLink("structure", "Remove prescription link", "The prescription stays in the library. The workout match and recorded history are kept.")
        }
    }

    private fun workoutStrokeColor(stroke: String?): Int? = when (stroke?.uppercase(Locale.ROOT)) {
        "FREESTYLE" -> 0xFF7A57C5.toInt()
        "MIXED" -> 0xFF3D8A58.toInt()
        "BREASTSTROKE" -> 0xFFC84545.toInt()
        "BUTTERFLY" -> 0xFF3975B8.toInt()
        "BACKSTROKE" -> 0xFFE58A32.toInt()
        else -> null
    }

    private fun workoutPerformanceTile(tile: com.cmolnar65.swimlog.account.WorkoutPerformanceTile): View {
        val accent = workoutStrokeColor(tile.stroke) ?: NAVY
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = GradientDrawable().apply {
                setColor(WHITE)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), BORDER)
            }
        }
        card.addView(View(this).apply { setBackgroundColor(accent) }, LinearLayout.LayoutParams(dp(4), -1))
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, 0, 0)
        }
        val labels = horizontal {
            addView(TextView(this@MainActivity).apply {
                text = listOf(tile.distanceLabel, tile.stroke).filter(String::isNotBlank).joinToString(" · ")
                textSize = 13f
                setTextColor(MUTED)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (tile.isPersonalBest) addView(TextView(this@MainActivity).apply {
                text = "PERSONAL BEST"
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(accent)
                contentDescription = "Personal best"
            })
        }
        content.addView(labels)
        content.addView(horizontal {
            addView(TextView(this@MainActivity).apply {
                text = tile.durationLabel
                textSize = 21f
                setTypeface(null, Typeface.BOLD)
                setTextColor(NAVY)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(this@MainActivity).apply {
                text = tile.paceLabel
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(TEXT)
                gravity = Gravity.END
                contentDescription = "Pace ${tile.paceLabel}"
            })
        })
        content.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = tile.relativePace
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFFE6EAF0.toInt())
            contentDescription = "Relative pace for ${tile.distanceLabel}; longer bars indicate faster pace among listed performances."
        }, LinearLayout.LayoutParams(-1, dp(10)).apply { topMargin = dp(7) })
        card.addView(content, LinearLayout.LayoutParams(0, -2, 1f))
        return card
    }

    private fun workoutDetailTile(tile: com.cmolnar65.swimlog.account.WorkoutDetailTile): View {
        val accent = workoutStrokeColor(tile.stroke).takeUnless { tile.isRest }
        val hasExpandableContent = tile.children.isNotEmpty() || tile.details.isNotEmpty()
        val expandedByDefault = hasExpandableContent && tile.expandedByDefault
        val tileCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(when {
                    tile.isRest -> PALE
                    accent != null -> androidx.core.graphics.ColorUtils.blendARGB(WHITE, accent, 0.18f)
                    else -> WHITE
                })
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), BORDER)
            }
            isClickable = hasExpandableContent
            isFocusable = isClickable
        }
        val detailRows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (expandedByDefault) View.VISIBLE else View.GONE
            setPadding(0, dp(6), 0, 0)
        }
        val expandIndicator = TextView(this).apply {
            text = when {
                !hasExpandableContent -> ""
                expandedByDefault -> "⌃"
                else -> "⌄"
            }
            textSize = 18f
            setTextColor(MUTED)
        }
        tileCard.addView(horizontal {
            addView(TextView(this@MainActivity).apply {
                text = tile.title
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (tile.isRest) MUTED else NAVY)
                contentDescription = tile.title
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(this@MainActivity).apply {
                text = tile.summary
                textSize = 13f
                setTextColor(TEXT)
                gravity = Gravity.END
            })
            addView(expandIndicator, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(5) })
        })
        tile.graphProgress?.let { value ->
            tileCard.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = value
                progressTintList = android.content.res.ColorStateList.valueOf(if (tile.isRest) MUTED else NAVY)
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFFE6EAF0.toInt())
                contentDescription = "Interval distance relative to the longest interval in this workout."
            }, LinearLayout.LayoutParams(-1, dp(7)).apply { topMargin = dp(4) })
        }
        tile.details.forEach { detailRows.addView(body(it)) }
        tile.children.forEach { child ->
            detailRows.addView(workoutDetailTile(child), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        }
        if (hasExpandableContent) {
            tileCard.contentDescription = "${tile.title}. ${if (expandedByDefault) "Collapse" else "Expand"} details."
            ViewCompat.setStateDescription(tileCard, if (expandedByDefault) "Expanded" else "Collapsed")
            tileCard.addView(detailRows)
            tileCard.setOnClickListener {
                val expanded = detailRows.visibility != View.VISIBLE
                detailRows.visibility = if (expanded) View.VISIBLE else View.GONE
                expandIndicator.text = if (expanded) "⌃" else "⌄"
                tileCard.contentDescription = "${tile.title}. ${if (expanded) "Collapse" else "Expand"} details."
                ViewCompat.setStateDescription(tileCard, if (expanded) "Expanded" else "Collapsed")
            }
        }
        return tileCard
    }

    private fun loadWorkoutPage(pageNumber: Int, force: Boolean = false) {
        if (!cachePrimed || workoutListLoading || dashboard == null || !secretStore.isAppToken()) return
        val filters = workoutFilters ?: WorkoutFilters.default(LocalDate.now(dashboard!!.zone)).also { workoutFilters = it }
        val partition = cachePartition ?: secretStore.ensureCachePartition().also { cachePartition = it }
        val cacheKey = CachePolicy.workoutsKey(partition, filters.startDate, filters.endDate, filters.workoutType)
        if (pageNumber == 1 && !force && workoutListLoaded && workoutFilters == filters &&
            CachePolicy.isFresh(workoutListFetchedAt, System.currentTimeMillis())
        ) return
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val requestId = ++workoutListRequestId
        workoutListLoading = true
        workoutListError = null
        workoutFailedPage = null
        updateRefreshIndicator()
        if (currentTab == Tab.WORKOUTS) renderWorkouts()
        lifecycleScope.launch {
            try {
                if (pageNumber == 1 && !force) {
                    val cached = runCatching { serverCache.read(cacheKey) }.getOrNull()
                    if (requestId != workoutListRequestId || !isCurrentConnection(site, token)) return@launch
                    if (cached != null) {
                        val snapshot = runCatching { ScreenCacheCodec.decodeWorkoutList(cached.value) }.getOrNull()
                        if (snapshot != null) {
                            workoutRows = snapshot.workouts.map { it.toWorkout() }
                            workoutPage = snapshot.page
                            workoutPages = snapshot.pages.coerceAtLeast(1)
                            workoutTotal = snapshot.total
                            workoutListFetchedAt = cached.savedAtMillis
                            workoutListLoaded = true
                            if (currentTab == Tab.WORKOUTS) renderWorkouts()
                            if (CachePolicy.isFresh(cached.savedAtMillis, System.currentTimeMillis())) return@launch
                        } else runCatching { serverCache.delete(cacheKey) }
                    }
                }

                val zone = dashboard?.zone ?: ZoneId.systemDefault()
                val parameters = mutableListOf(
                    "date_from=${filters.startDate}",
                    "date_to=${filters.endDate}",
                    "per_page=100",
                    "page=$pageNumber",
                )
                filters.workoutType?.let { parameters += "workout_type=$it" }
                if (landActivitiesAvailable) parameters += "include_land=1"
                val response = appApi.get(site, token, "workouts?${parameters.joinToString("&")}")
                val result: WorkoutPage = WorkoutScreenLogic.parsePage(response, zone)
                if (requestId != workoutListRequestId || !isCurrentConnection(site, token)) return@launch
                workoutRows = if (pageNumber == 1) result.workouts else (workoutRows + result.workouts).distinctBy { it.id }.sortedByDescending { it.start }
                workoutPage = result.page
                workoutPages = result.pages
                workoutTotal = result.total
                workoutListFetchedAt = System.currentTimeMillis()
                workoutListLoaded = true
                val snapshot = ScreenCacheCodec.workoutListSnapshot(workoutRows, workoutPage, workoutPages, workoutTotal)
                runCatching { serverCache.write(cacheKey, ScreenCacheCodec.encodeWorkoutList(snapshot), workoutListFetchedAt) }
            } catch (_: AppApiNetworkException) {
                if (requestId == workoutListRequestId && isCurrentConnection(site, token)) {
                    workoutListError = "Check your connection, then retry."
                    workoutFailedPage = pageNumber
                }
            } catch (failure: AppApiRequestException) {
                if (requestId == workoutListRequestId && isCurrentConnection(site, token)) {
                    workoutListError = if (failure.status == 403) "Swim Log denied workout history access. Check REST API Access in your account settings." else "Try again in a moment."
                    workoutFailedPage = pageNumber
                }
            } catch (_: Exception) {
                if (requestId == workoutListRequestId && isCurrentConnection(site, token)) {
                    workoutListError = "Could not load workouts. Try again."
                    workoutFailedPage = pageNumber
                }
            } finally {
                if (requestId == workoutListRequestId) {
                    workoutListLoading = false
                    updateRefreshIndicator()
                    if (currentTab == Tab.WORKOUTS) renderWorkouts()
                }
            }
        }
    }

    private fun loadWorkoutDetails(workoutId: Long) {
        if (workoutDetailLoading || !secretStore.isAppToken()) return
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val requestId = ++workoutDetailRequestId
        workoutDetailLoading = true
        workoutDetailError = null
        if (currentTab == Tab.WORKOUTS) renderWorkouts()
        lifecycleScope.launch {
            try {
                val raw = appApi.get(site, token, "workouts/$workoutId")
                val units = dashboard?.units ?: DisplayUnits()
                val sections = WorkoutDetailParser.parse(raw, UnitFormatter.workoutUnit(selectedWorkout?.type, units), units.showSecondary)
                if (requestId != workoutDetailRequestId || !isCurrentConnection(site, token)) return@launch
                val detail = Json.parseToJsonElement(raw).jsonObject
                val row = DashboardResponseParser.parseWorkoutRows(
                    kotlinx.serialization.json.JsonArray(listOf(detail)), dashboard?.zone ?: ZoneId.systemDefault(),
                ).firstOrNull()
                if (row != null && selectedWorkout?.id == row.id) selectedWorkout = row
                if (sections.isEmpty()) workoutDetailError = "No additional details are available for this workout."
                else workoutDetailSections = sections
            } catch (_: AppApiNetworkException) {
                if (requestId == workoutDetailRequestId && isCurrentConnection(site, token)) workoutDetailError = "Check your connection, then retry."
            } catch (failure: AppApiRequestException) {
                if (requestId == workoutDetailRequestId && isCurrentConnection(site, token)) {
                    workoutDetailError = if (failure.status == 404) "This workout is no longer available." else "Workout details could not be loaded. Try again."
                }
            } catch (_: Exception) {
                if (requestId == workoutDetailRequestId && isCurrentConnection(site, token)) workoutDetailError = "Workout details could not be loaded. Try again."
            } finally {
                if (requestId == workoutDetailRequestId) {
                    workoutDetailLoading = false
                    if (currentTab == Tab.WORKOUTS) renderWorkouts()
                }
            }
        }
    }

    private fun durationLabel(millis: Long): String {
        val seconds = millis.coerceAtLeast(0) / 1000
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val remainder = seconds % 60
        return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, remainder) else "%d:%02d".format(minutes, remainder)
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
        addView(actionButton("Go to date") {
            val date = calendarCursor()
            DatePickerDialog(this@MainActivity, { _, year, month, day ->
                selectedCalendarDate = LocalDate.of(year, month + 1, day)
                calendarError = null
                renderCalendar()
            }, date.year, date.monthValue - 1, date.dayOfMonth).show()
        })
        addView(outlinedButton("Events") { showScreen(Tab.EVENTS) })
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

    private fun calendarTotalsCard(period: CalendarPeriodSummary, month: YearMonth?, units: DisplayUnits): View = card().apply {
        val formatter = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())
        fun displayDate(value: String) = runCatching { LocalDate.parse(value).format(formatter) }.getOrDefault(value)
        fun totals(count: Int, distance: Double, time: Long): String = buildList {
            add("$count ${if (count == 1) "swim" else "swims"}")
            if (distance > 0) add(UnitFormatter.swim(distance, units.swimCourse, units.showSecondary))
            if (time > 0) add(durationLabel(time))
        }.joinToString(" · ")
        addView(sectionLabel(if (month == null) "WEEKLY SWIM TOTALS" else "MONTHLY SWIM TOTALS"))
        addView(title(month?.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))
            ?: "${displayDate(period.start)} – ${displayDate(period.end)}"))
        addView(body("Recorded: ${totals(period.recordedCount, period.recordedDistance, period.recordedTimeMs)}"))
        addView(body("Planned: ${totals(period.plannedCount, period.plannedDistance, period.plannedTimeMs)}"))
        if (period.plannedCount > 0) addView(body("${period.completedCount} of ${period.plannedCount} plans completed"))
        if (period.land.isNotEmpty()) {
            addView(sectionLabel("RECORDED LAND ACTIVITIES"))
            val activities = period.land.filterValues { it.count > 0 }
            if (activities.isEmpty()) addView(body("No land activities in this period."))
            activities.forEach { (type, total) ->
                val parts = mutableListOf("${total.count} ${if (total.count == 1) "workout" else "workouts"}")
                if (total.distanceSamples > 0) {
                    parts += UnitFormatter.planned(total.distanceMeters, type, units)
                    if (total.distanceSamples < total.count) parts += "distance from ${total.distanceSamples} of ${total.count}"
                } else parts += "distance unavailable"
                addView(body("${activityLabel(type)}: ${parts.joinToString(" · ")}"))
            }
        } else if (landActivitiesAvailable) {
            addView(body("Land activity totals are unavailable from this calendar response."))
        }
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
        val dayGoals = data.goals.filter { it.date == date.toString() }
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, dp(1), 0, dp(1))
            isClickable = true
            isFocusable = true
            contentDescription = buildString {
                append(date.format(DateTimeFormatter.ofPattern("MMMM d", Locale.getDefault())))
                if (dayWorkouts.isNotEmpty()) append(", ${dayWorkouts.size} workout${if (dayWorkouts.size == 1) "" else "s"}")
                if (dayPlans.isNotEmpty()) append(", ${dayPlans.size} planned workout${if (dayPlans.size == 1) "" else "s"}")
                dayGoals.forEach { append(", ${it.label}: ${it.title}") }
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
        if (dayGoals.isNotEmpty()) markers.addView(calendarDot(0xFF7A57C5.toInt()))
        dayPlans.map { it.status }.distinct().forEach { planStatus ->
            val color = when (planStatus) {
                "completed" -> BLUE
                "skipped" -> 0xFFE09A2D.toInt()
                "cancelled", "canceled" -> MUTED
                else -> 0xFF32B85A.toInt()
            }
            markers.addView(calendarDot(color))
        }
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
        addView(calendarLegendItem(null, 0xFF7A57C5.toInt(), "Goal"), LinearLayout.LayoutParams(0, dp(28), 1f))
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
        if ("workouts:write" in secretStore.appScopes()) {
            section.addView(outlinedButton("Log a workout") { chooseManualWorkout(date) }, cardParams())
        }
        val workouts = data.workouts.filter { it.start.toLocalDate() == date }.sortedBy { it.start }
        val plans = data.plans.filter { it.date == date }
        val events = data.events.filter { it.date == date }
        if ("planning:write" in secretStore.appScopes()) {
            val addPlan = actionButton("Add planned workout") { showPlannedWorkoutForm(date = date) }
            val isPastDate = date < LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())
            addPlan.isEnabled = !isPastDate
            section.addView(addPlan, cardParams())
            if (isPastDate) section.addView(body("New planned workouts can be added for today or a future date."), cardParams())
        } else {
            section.addView(card().apply {
                addView(body("Plan workouts from the calendar. This account connection needs planning write access."))
                addView(actionButton("Enable planned-workout management") { startAuthorizationForScope("planning:write") })
            }, cardParams())
        }
        if ("events:write" in secretStore.appScopes()) {
            section.addView(outlinedButton("Add event") { editEvent(initialDate = date) }, cardParams())
        }
        calendarClipboard?.takeIf { isCurrentConnection(it.site, it.token) }?.let { clip ->
            if (!date.isBefore(LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())) &&
                (!clip.cut || clip.date != date) && "planning:write" in secretStore.appScopes()) {
                section.addView(actionButton("Paste ${clip.title}") { pasteCalendarPlan(clip, date) }, cardParams())
            }
        }
        val goalMarkers = data.goals.filter { it.date == date.toString() }
        goalMarkers.forEach { marker ->
            val progress = marker.progressPercent?.let { "${it.toInt()}% complete" }
            val status = marker.status?.replace('_', ' ')?.replaceFirstChar(Char::uppercase)
            section.addView(calendarEntry(R.drawable.ic_calendar_marker, "${marker.label}: ${marker.title}",
                listOfNotNull(status, progress).joinToString(" · ")).apply {
                isFocusable = true
                setOnClickListener { openGoals() }
            }, cardParams())
        }
        if (workouts.isEmpty() && plans.isEmpty() && events.isEmpty() && goalMarkers.isEmpty()) {
            section.addView(card().apply { addView(body("No workouts, plans, or events for this day.")) }, cardParams())
        }
        workouts.forEach { workout ->
            val detail = buildList {
                UnitFormatter.workoutDistance(workout, dashboard?.units ?: DisplayUnits())?.let(::add)
                workout.start.format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())).let(::add)
            }.joinToString(" · ")
            section.addView(calendarEntry(workoutIcon(workout.type), activityLabel(workout.type), detail).apply {
                isFocusable = true
                setOnClickListener { openWorkoutDetails(workout) }
            }, cardParams())
        }
        plans.forEach { plan ->
            val prefix = PlannedWorkoutScreenModels.statusLabel(plan.status)
            val details = buildList {
                plan.distanceMeters?.let { add(UnitFormatter.planned(it, plan.type, dashboard?.units ?: DisplayUnits())) }
                PlannedWorkoutScreenModels.durationLabel(plan.durationMs)?.let { add(it) }
                plan.startTime?.let { formatCalendarTime(it)?.let(::add) }
            }.joinToString(" · ")
            section.addView(calendarEntry(R.drawable.ic_calendar_marker, "$prefix: ${plan.title}", details).apply {
                isClickable = true
                isFocusable = true
                setOnClickListener { loadPlannedWorkoutDetails(plan.id) }
                contentDescription = "$prefix: ${plan.title}. Tap to view and manage planned workout."
            }, cardParams())
        }
        events.forEach { event ->
            val details = listOfNotNull(event.startTime?.let(::formatCalendarTime), event.location).joinToString(" · ").ifBlank { "Event" }
            section.addView(calendarEntry(R.drawable.ic_calendar_marker, event.title, details).apply {
                isFocusable = true
                setOnClickListener { openEvent(event.id) }
            }, cardParams())
        }
        section.addView(manualHealthSection(date), cardParams())
        return section
    }

    private fun loadPlannedWorkoutDetails(id: Long) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val loading = AlertDialog.Builder(this)
            .setTitle("Planned workout")
            .setMessage("Loading details…")
            .setNegativeButton("Close", null)
            .create()
        loading.show()
        lifecycleScope.launch {
            try {
                val raw = appApi.get(site, token, "planned-workouts/$id")
                val plan = PlannedWorkoutScreenModels.parse(raw)
                if (!loading.isShowing || !isCurrentConnection(site, token)) return@launch
                val matchedId = plan.completedWorkoutId
                val calendar = calendarData
                var matched = matchedId?.let { workoutId -> calendar?.workouts?.firstOrNull { it.id == workoutId } }
                val comparison = calendar?.plans?.firstOrNull { it.id == id }?.comparison
                    ?.takeIf { it.actualWorkoutId == matchedId }
                if (matched == null && matchedId != null) {
                    try {
                        val detail = Json.parseToJsonElement(appApi.get(site, token, "workouts/$matchedId")).jsonObject
                        matched = DashboardResponseParser.parseWorkoutRows(
                            JsonArray(listOf(detail)), dashboard?.zone ?: ZoneId.systemDefault(),
                        ).firstOrNull { it.id == matchedId }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Plan details are still available when the recorded workout cannot be loaded.
                    }
                }
                if (!loading.isShowing || !isCurrentConnection(site, token)) return@launch
                loading.dismiss()
                if (isCurrentConnection(site, token)) {
                    showPlannedWorkoutDetails(plan, matched, comparison)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (loading.isShowing && isCurrentConnection(site, token)) {
                    loading.dismiss()
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Could not load planned workout")
                        .setMessage("Check your connection and try again.")
                        .setPositiveButton("Retry") { _, _ -> loadPlannedWorkoutDetails(id) }
                        .setNegativeButton("Close", null)
                        .show()
                }
            }
        }
    }

    private fun plannedActualSummary(
        plan: PlannedWorkoutRecord,
        workout: DashboardWorkout?,
        comparison: CalendarPlanComparison?,
        units: DisplayUnits,
    ): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(sectionLabel("PLANNED VS. RECORDED"))
        val actualDistance = comparison?.actualDistance ?: workout?.distanceMeters
        val movingMs = workout?.movingMs?.takeIf { it > 0 }
        val actualTime = comparison?.actualTimeMs ?: movingMs ?: workout?.elapsedMs
        val timeBasis = when (comparison?.timeBasis ?: if (movingMs != null) "moving_time" else "elapsed_time") {
            "moving_time" -> "moving time"
            else -> "elapsed time"
        }
        fun distance(value: Double?) = value?.let { UnitFormatter.planned(it, plan.type, units) } ?: "—"
        fun duration(value: Long?) = value?.let(::durationLabel) ?: "—"
        fun compare(label: String, planned: String?, recorded: String?, difference: String? = null) {
            if (planned == null && recorded == null) return
            addView(title(label))
            addView(body("Planned: ${planned ?: "—"}\nRecorded: ${recorded ?: "—"}"))
            difference?.let { addView(body(it)) }
        }
        fun timeDifference(seconds: Long, positive: String, negative: String, same: String): String = when {
            seconds > 0 -> "${durationLabel(seconds * 1000)} $positive"
            seconds < 0 -> "${durationLabel(-seconds * 1000)} $negative"
            else -> same
        }
        val zone = dashboard?.zone ?: ZoneId.systemDefault()
        val scheduled = plan.startTime?.let { time ->
            runCatching { plan.date.atTime(java.time.LocalTime.parse(time)).atZone(zone) }.getOrNull()
        }
        val recorded = workout?.start
        val startDifference = comparison?.startDifferenceSeconds ?: if (scheduled != null && recorded != null) {
            java.time.Duration.between(scheduled, recorded).seconds
        } else null
        val clock = DateTimeFormatter.ofPattern("MMM d, yyyy · h:mm a", Locale.getDefault())
        compare("Start time", scheduled?.format(clock), recorded?.format(clock),
            startDifference?.let { timeDifference(it, "later", "earlier", "On schedule") })

        val distanceDifference = if (plan.distanceMeters != null && actualDistance != null) {
            val delta = actualDistance - plan.distanceMeters
            if (kotlin.math.abs(delta) < 0.001) "Matches planned distance"
            else "${distance(kotlin.math.abs(delta))} ${if (delta > 0) "more" else "less"} than planned"
        } else null
        compare("Distance", plan.distanceMeters?.let(::distance), actualDistance?.let(::distance), distanceDifference)
        val durationDifference = if (plan.durationMs != null && actualTime != null) {
            val delta = actualTime - plan.durationMs
            when {
                delta > 0 -> "${durationLabel(delta)} longer than planned"
                delta < 0 -> "${durationLabel(-delta)} shorter than planned"
                else -> "Matches planned duration"
            }
        } else null
        compare("Duration", plan.durationMs?.let(::duration), actualTime?.let { "${duration(it)} ($timeBasis)" }, durationDifference)

        if (plan.type == "pool") {
            val recordedCourse = comparison?.actualPoolCourse ?: workout?.courseUnit
            fun course(value: String?) = when (value?.lowercase(Locale.ROOT)) {
                "m" -> "Meters"
                "yd" -> "Yards"
                else -> null
            }
            fun poolLength(meters: Double?, unit: String?): String? = meters?.let {
                val yards = unit.equals("yd", ignoreCase = true)
                val length = if (yards) it / 0.9144 else it
                val display = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(length)
                "$display ${if (yards) "yd" else "m"}"
            }
            compare("Pool course", course(plan.poolCourse), course(recordedCourse))
            compare("Pool length", poolLength(plan.poolLengthMeters, plan.poolCourse),
                poolLength(comparison?.actualPoolLength ?: workout?.poolLengthMeters, recordedCourse))
        }
        fun stroke(value: String?) = when (value?.trim()?.uppercase(Locale.ROOT)) {
            "FR", "FREE", "FREESTYLE" -> "Freestyle"
            "BR", "BREASTSTROKE" -> "Breaststroke"
            "BK", "BACK", "BACKSTROKE" -> "Backstroke"
            "BU", "FL", "FLY", "BUTTERFLY" -> "Butterfly"
            "MX", "MIXED" -> "Mixed"
            "IM", "MEDLEY", "INDIVIDUAL MEDLEY" -> "Individual medley"
            else -> null
        }
        compare("Primary stroke", stroke(plan.primaryStroke), stroke(comparison?.actualStroke ?: workout?.primaryStroke))
        if (comparison == null && workout == null) addView(body("Recorded workout details are unavailable."))
    }

    private fun showPlannedWorkoutDetails(
        plan: PlannedWorkoutRecord,
        matched: DashboardWorkout?,
        comparison: CalendarPlanComparison?,
    ) {
        val units = dashboard?.units ?: DisplayUnits()
        var detailDialog: AlertDialog? = null
        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
            addView(body("${PlannedWorkoutScreenModels.statusLabel(plan.status)} · ${plan.date.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault()))}"))
            plan.startTime?.let { addView(body("Start: ${formatCalendarTime(it) ?: it}")) }
            addView(body(if (plan.type == "open_water") "Open water" else "Pool"))
            plan.distanceMeters?.let { addView(body("Distance: ${UnitFormatter.planned(it, plan.type, units)}")) }
            PlannedWorkoutScreenModels.durationLabel(plan.durationMs)?.let { addView(body("Duration: $it")) }
            if (plan.type == "pool") {
                plan.poolLengthMeters?.let {
                    val shown = if (plan.poolCourse == "yd") it / 0.9144 else it
                    addView(body("Pool length: ${"%.2f".format(Locale.getDefault(), shown)} ${plan.poolCourse ?: units.swimCourse}"))
                }
                plan.primaryStroke?.let { addView(body("Stroke: $it")) }
            }
            plan.instructions?.let { addView(sectionLabel("WORKOUT INSTRUCTIONS")); addView(body(it)) }
            plan.notes?.let { addView(sectionLabel("NOTES")); addView(body(it)) }
            addView(actionButton("Structured prescription") {
                detailDialog?.dismiss()
                showPrescription(plan)
            })
            plan.completedWorkoutId?.let { workoutId ->
                addView(body("Matched to recorded workout #$workoutId"))
                addView(plannedActualSummary(plan, matched, comparison, units))
                matched?.let { workout ->
                    addView(actionButton("View recorded workout") {
                        detailDialog?.dismiss()
                        openWorkoutDetails(workout)
                    })
                }
            }
            if ("planning:write" !in secretStore.appScopes()) {
                addView(body("Reconnect with planned-workout access to make changes."))
                addView(actionButton("Enable planned-workout management") { startAuthorizationForScope("planning:write") })
            } else {
                addView(actionButton("Edit planned workout") { detailDialog?.dismiss(); showPlannedWorkoutForm(plan = plan) })
                fun addAction(action: PlanAction) {
                    addView(actionButton(action.label) {
                        detailDialog?.dismiss()
                        showPlanAction(plan, action)
                    })
                }
                if (plan.status == "planned" && plan.completedWorkoutId == null) addAction(PlanAction.MOVE)
                addView(actionButton("Copy to calendar clipboard") {
                    detailDialog?.dismiss()
                    copyCalendarPlan(plan, cut = false)
                })
                if (plan.status == "planned" && plan.completedWorkoutId == null) {
                    addView(actionButton("Cut to calendar clipboard") {
                        detailDialog?.dismiss()
                        copyCalendarPlan(plan, cut = true)
                    })
                }
                addAction(PlanAction.DUPLICATE)
                addView(actionButton("Repeat plan") {
                    detailDialog?.dismiss()
                    showBatchPlanning(plan.date, plan.id)
                })
                when (plan.status) {
                    "planned" -> if (plan.completedWorkoutId == null) {
                        addAction(PlanAction.SKIP)
                        addAction(PlanAction.CANCEL)
                    }
                    "skipped", "cancelled", "canceled" -> addAction(PlanAction.RESTORE)
                }
                if (plan.completedWorkoutId != null) {
                    addAction(PlanAction.UNMATCH)
                } else if (plan.status == "planned") {
                    addView(actionButton("Match recorded workout") {
                        detailDialog?.dismiss()
                        showPlanMatchCandidates(plan)
                    })
                }
                addAction(PlanAction.DELETE)
            }
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(details) }
        detailDialog = AlertDialog.Builder(this)
            .setTitle(plan.title)
            .setView(scroll)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun showPlannedWorkoutForm(
        date: LocalDate = calendarCursor(),
        plan: PlannedWorkoutRecord? = null,
        recordedSwim: DashboardWorkout? = null,
    ) {
        if ("planning:write" !in secretStore.appScopes()) {
            startAuthorizationForScope("planning:write")
            return
        }
        val units = dashboard?.units ?: DisplayUnits()
        var selectedDate = plan?.date ?: date
        var selectedTime = plan?.startTime?.take(5)
        val initialDistanceUnit = units.swimCourse
        val initialPoolCourse = plan?.poolCourse
            ?: recordedSwim?.courseUnit?.takeIf { it in setOf("m", "yd") }
            ?: units.swimCourse
        val initialStroke = plan?.primaryStroke ?: when (recordedSwim?.primaryStroke?.trim()?.uppercase(Locale.ROOT)) {
            "FR", "FREE", "FREESTYLE" -> "FR"
            "BR", "BREASTSTROKE" -> "BR"
            "BK", "BACK", "BACKSTROKE" -> "BACK"
            "BU", "FL", "FLY", "BUTTERFLY" -> "FLY"
            "MX", "MIXED" -> "MIXED"
            "IM", "MEDLEY", "INDIVIDUAL MEDLEY" -> "IM"
            else -> ""
        }
        fun displayDistance(meters: Double?, unit: String): String = meters?.let {
            "%.1f".format(Locale.ROOT, if (unit == "yd") it / 0.9144 else it).let { value ->
                if (value.endsWith(".0")) value.dropLast(2) else value
            }
        }.orEmpty()
        val dateButton = Button(this)
        val timeButton = Button(this)
        val timeEnabled = CheckBox(this).apply { text = "Set start time"; isChecked = selectedTime != null }
        fun updateDate() { dateButton.text = selectedDate.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault())) }
        fun updateTime() { timeButton.text = selectedTime?.let { formatCalendarTime(it) ?: it } ?: "Choose time"; timeButton.isEnabled = timeEnabled.isChecked }
        updateDate(); updateTime()
        dateButton.setOnClickListener {
            DatePickerDialog(this, { _, year, month, day -> selectedDate = LocalDate.of(year, month + 1, day); updateDate() }, selectedDate.year, selectedDate.monthValue - 1, selectedDate.dayOfMonth).show()
        }
        timeEnabled.setOnCheckedChangeListener { _, enabled -> if (!enabled) selectedTime = null; updateTime() }
        timeButton.setOnClickListener {
            val current = selectedTime?.let { runCatching { java.time.LocalTime.parse(it) }.getOrNull() } ?: java.time.LocalTime.of(6, 0)
            TimePickerDialog(this, { _, hour, minute -> selectedTime = "%02d:%02d".format(hour, minute); timeEnabled.isChecked = true; updateTime() }, current.hour, current.minute, false).show()
        }

        val titleInput = EditText(this).apply { hint = "Workout title"; setSingleLine(true); setText(plan?.title ?: recordedSwim?.let { activityLabel(it.type) }.orEmpty()) }
        val typeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Pool", "Open water"))
            setSelection(if ((plan?.type ?: recordedSwim?.type) == "open_water") 1 else 0)
        }
        val distanceInput = EditText(this).apply {
            hint = "Optional planned distance (${initialDistanceUnit})"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(displayDistance(plan?.distanceMeters ?: recordedSwim?.distanceMeters?.takeIf { it > 0 && it.isFinite() }, initialDistanceUnit))
            setSingleLine(true)
        }
        val durationInput = EditText(this).apply {
            hint = "Optional duration (M:SS or H:MM:SS)"
            inputType = InputType.TYPE_CLASS_TEXT
            setText(PlannedWorkoutScreenModels.durationLabel(plan?.durationMs ?: recordedSwim?.movingMs?.takeIf { it >= 1000 } ?: recordedSwim?.elapsedMs?.takeIf { it >= 1000 }).orEmpty())
            setSingleLine(true)
        }
        val courseSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Meters", "Yards"))
            setSelection(if (initialPoolCourse == "yd") 1 else 0)
        }
        val poolLengthInput = EditText(this).apply {
            hint = "Optional pool length (${initialPoolCourse})"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            val length = plan?.poolLengthMeters?.let { if (initialPoolCourse == "yd") it / 0.9144 else it }
            setText(length?.let { "%.2f".format(Locale.getDefault(), it).trimEnd('0').trimEnd('.') }.orEmpty())
            setSingleLine(true)
        }
        val strokeValues = listOf("Not specified", "Freestyle (FR)", "Breaststroke (BR)", "Backstroke (BACK)", "Butterfly (FLY)", "Mixed (MIXED)", "Individual medley (IM)")
        val strokeCodes = listOf("", "FR", "BR", "BACK", "FLY", "MIXED", "IM")
        val strokeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, strokeValues)
            setSelection((strokeCodes.indexOf(initialStroke).takeIf { it >= 0 } ?: 0))
        }
        val instructionsInput = EditText(this).apply { hint = "Workout instructions"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE; minLines = 3; setText(plan?.instructions.orEmpty()) }
        val notesInput = EditText(this).apply { hint = "Private notes"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE; minLines = 2; setText(plan?.notes.orEmpty()) }
        val poolFields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(body("Pool course")); addView(courseSpinner)
            addView(poolLengthInput)
            addView(body("Primary stroke")); addView(strokeSpinner)
        }
        fun updatePoolFields() { poolFields.visibility = if (typeSpinner.selectedItemPosition == 0) View.VISIBLE else View.GONE }
        typeSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = updatePoolFields()
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        val saveError = body("").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(body("Date")); addView(dateButton)
            addView(timeEnabled); addView(timeButton)
            addView(body("Title")); addView(titleInput)
            addView(body("Workout type")); addView(typeSpinner)
            addView(distanceInput); addView(durationInput)
            addView(poolFields)
            addView(body("Workout instructions")); addView(instructionsInput)
            addView(body("Private notes")); addView(notesInput)
            addView(saveError)
        }
        updatePoolFields()
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (plan == null) "Add planned workout" else "Edit planned workout")
            .setView(ScrollView(this).apply { isFillViewport = true; addView(form) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (plan == null) "Add" else "Save", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    val today = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())
                    if (selectedDate < today && (plan == null || selectedDate != plan.date)) {
                        throw IllegalArgumentException("New dates must be today or a future day.")
                    }
                    val selectedType = if (typeSpinner.selectedItemPosition == 1) "open_water" else "pool"
                    val selectedCourse = if (courseSpinner.selectedItemPosition == 1) "yd" else "m"
                    val draft = PlannedWorkoutDraft(
                        date = selectedDate,
                        startTime = if (timeEnabled.isChecked) selectedTime else null,
                        title = titleInput.text.toString(),
                        type = selectedType,
                        distance = distanceInput.text.toString(),
                        distanceUnit = units.swimCourse,
                        duration = durationInput.text.toString(),
                        poolLength = poolLengthInput.text.toString(),
                        poolCourse = selectedCourse,
                        primaryStroke = strokeCodes.getOrElse(strokeSpinner.selectedItemPosition) { "" },
                        instructions = instructionsInput.text.toString(),
                        notes = notesInput.text.toString(),
                    )
                    val payload = PlannedWorkoutScreenModels.payload(draft)
                    savePlannedWorkout(plan?.id, selectedDate, payload, dialog, saveError, openCalendar = recordedSwim != null)
                } catch (failure: IllegalArgumentException) {
                    val message = failure.message ?: "Check the planned workout details."
                    when {
                        message.contains("date", ignoreCase = true) -> dateButton.error = message
                        message.contains("time", ignoreCase = true) -> timeButton.error = message
                        message.contains("distance", ignoreCase = true) -> distanceInput.error = message
                        message.contains("duration", ignoreCase = true) -> durationInput.error = message
                        message.contains("pool length", ignoreCase = true) -> poolLengthInput.error = message
                        else -> titleInput.error = message
                    }
                }
            }
        }
        dialog.show()
    }

    private fun savePlannedWorkout(id: Long?, date: LocalDate, payload: String, dialog: AlertDialog, error: TextView, openCalendar: Boolean) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
        save.isEnabled = false
        cancel.isEnabled = false
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        error.text = "Saving planned workout…"
        lifecycleScope.launch {
            try {
                if (id == null) appApi.postJson(site, token, "planned-workouts", payload)
                else appApi.patchJson(site, token, "planned-workouts/$id", payload)
                dialog.dismiss()
                if (!isCurrentConnection(site, token)) return@launch
                selectedCalendarDate = date
                finishPlannedWorkoutChange(if (id == null) "Planned workout added." else "Planned workout saved.")
                if (openCalendar) {
                    closeWorkoutDetails()
                    showScreen(Tab.CALENDAR)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error.text = when (failure) {
                    is AppApiNetworkException -> "Could not confirm the save. Check your connection and calendar before retrying."
                    is AppApiRequestException -> when (failure.status) {
                        403 -> "Swim Log denied planning write access."
                        404 -> if (id == null) "The server does not support adding plans." else "This plan is no longer available."
                        else -> "Swim Log could not save this plan. Check the details and try again."
                    }
                    else -> "Could not save the planned workout. Try again."
                }
            } finally {
                if (dialog.isShowing) {
                    save.isEnabled = true
                    cancel.isEnabled = true
                    dialog.setCancelable(true)
                }
            }
        }
    }

    private fun chooseManualWorkout(date: LocalDate = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())) {
        val types = listOf("pool") + if (landActivitiesAvailable)
            listOf("running", "walking", "cycling", "hiking", "indoor_rowing") else emptyList()
        AlertDialog.Builder(this).setTitle("Log a workout")
            .setItems(types.map(::activityLabel).toTypedArray()) { _, index ->
                if (types[index] == "pool") createManualPoolWorkout(date)
                else createManualLandWorkout(types[index], date)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun createManualPoolWorkout(date: LocalDate) {
        readOwnerObject("locations", "Log pool workout") { data, site, token ->
            val courses = data.getValue("locations").jsonArray.map { it.jsonObject }
            val unit = dashboard?.units?.swimCourse ?: "m"
            val clock = java.time.LocalTime.now(dashboard?.zone ?: ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT))
            val source = JsonObject(mapOf(
                "workout" to JsonObject(mapOf(
                    "workout_start" to JsonPrimitive("$date $clock"),
                    "pool_length_unit" to JsonPrimitive(unit),
                )),
                "segments" to JsonArray(emptyList()),
            ))
            val editor = ManualPoolWorkoutEditor(this, source)
            val location = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                    listOf("No location") + courses.map { it.textValue("name").orEmpty() })
            }
            val notes = EditText(this).apply { hint = "Workout notes (optional)"; minLines = 2 }
            val fields = card().apply {
                addView(body("Location"))
                addView(location)
                addView(notes)
                addView(editor.view)
            }
            planningForm("Log pool workout", fields, scope = "workouts:write", submit = { origin, accessToken ->
                require(origin == site && accessToken == token) { "The account changed. Reopen the editor." }
                val metadata = JsonObject(mapOf("location_id" to (courses.getOrNull(location.selectedItemPosition - 1)?.get("id") ?: JsonNull),
                    "notes" to JsonPrimitive(notes.text.toString())))
                appApi.postJson(site, token, "workouts", editor.document(metadata).toString())
            }, onSaved = ::manualWorkoutCreated)
        }
    }

    private fun createManualLandWorkout(type: String, initialDate: LocalDate) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        var date = initialDate
        val clock = EditText(this).apply {
            hint = "Start time HH:MM"
            setText(java.time.LocalTime.now(dashboard?.zone ?: ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)))
        }
        fun numberInput(label: String) = EditText(this).apply {
            hint = label
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val distance = numberInput("Distance (optional)")
        val duration = numberInput("Duration in minutes (optional)")
        val units = listOf("m", "km", "mi")
        val unit = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, units)
            val preferences = dashboard?.units ?: DisplayUnits()
            setSelection(units.indexOf(UnitFormatter.workoutUnit(type, preferences)).coerceAtLeast(0))
        }
        val fields = card().apply {
            addView(planningDateButton(date) { date = it })
            addView(clock)
            addView(distance)
            addView(unit)
            addView(duration)
        }
        planningForm("Log ${activityLabel(type).lowercase(Locale.ROOT)}", fields, scope = "workouts:write", submit = { origin, accessToken ->
            require(origin == site && accessToken == token) { "The account changed. Reopen the editor." }
            val time = clock.text.toString().trim()
            require(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]").matches(time)) { "Enter the local start time as HH:MM." }
            fun optional(input: EditText, label: String): String {
                val value = input.text.toString().trim().replace(',', '.')
                require(value.isEmpty() || value.toDoubleOrNull()?.let { it.isFinite() && it in 0.0..1_000_000.0 } == true) {
                    "Enter a valid $label."
                }
                return value
            }
            val payload = JsonObject(mapOf(
                "activity" to JsonPrimitive(type), "start" to JsonPrimitive("${date}T$time"),
                "distance" to JsonPrimitive(optional(distance, "distance")), "distance_unit" to JsonPrimitive(unit.selectedItem.toString()),
                "duration_minutes" to JsonPrimitive(optional(duration, "duration")),
            ))
            appApi.postJson(site, token, "workouts", payload.toString())
        }, onSaved = ::manualWorkoutCreated)
    }

    private fun manualWorkoutCreated(raw: String) {
        val id = Json.parseToJsonElement(raw).jsonObject.getValue("workout_id").jsonPrimitive.content.toLong()
        refreshRecordedWorkout(id, "Workout saved.")
    }

    private fun reviewWorkoutSummary(row: JsonObject): String = buildList {
        row.textValue("start")?.let(::add)
        row.textValue("distance_m")?.toDoubleOrNull()?.let {
            add(UnitFormatter.planned(it, row.textValue("type") ?: "pool", dashboard?.units ?: DisplayUnits()))
        }
        (row.textValue("duration_ms") ?: row.textValue("elapsed_time_ms"))?.toLongOrNull()?.let { add(durationLabel(it)) }
    }.joinToString(" · ").ifBlank { "No summary available" }

    private fun showPendingUploadReviews() {
        readOwnerObject("workouts/import-reviews", "Uploads waiting for review") { data, site, token ->
            val reviews = data.getValue("reviews").jsonArray.map { it.jsonObject }
            val fields = card()
            val dialog = AlertDialog.Builder(this).setTitle("Uploads waiting for review")
                .setView(ScrollView(this).apply { addView(fields) }).setNegativeButton("Close", null).show()
            if (reviews.isEmpty()) fields.addView(body("No uploads are waiting for review."))
            reviews.forEach { review ->
                val existing = review.getValue("existing").jsonObject
                fields.addView(actionButton("Review ${review.textValue("source").orEmpty().uppercase(Locale.ROOT)} upload") {
                    if (!isCurrentConnection(site, token)) return@actionButton
                    dialog.dismiss()
                    showPendingUploadReview(review.getValue("id").jsonPrimitive.content.toLong())
                })
                fields.addView(body(reviewWorkoutSummary(existing)))
            }
        }
    }

    private fun showPendingUploadReview(id: Long) {
        val route = "workouts/import-reviews/$id"
        readOwnerObject(route, "Compare upload") { data, site, token ->
            val comparison = card().apply {
                addView(title("Incoming upload"))
                addView(body(reviewWorkoutSummary(data.getValue("incoming").jsonObject)))
                addView(title("Existing workout"))
                addView(body(reviewWorkoutSummary(data.getValue("existing").jsonObject)))
            }
            val choices = listOf("Attach to existing workout", "Import as a separate workout")
            val picker = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                    listOf("Choose an action") + choices)
            }
            comparison.addView(picker)
            planningForm("Resolve upload", comparison, scope = "workouts:write", submitLabel = "Confirm", submit = { origin, accessToken ->
                require(origin == site && accessToken == token) { "The account changed. Reopen the review." }
                val choice = when (picker.selectedItemPosition) {
                    1 -> "attach"
                    2 -> "separate"
                    else -> throw IllegalArgumentException("Choose how to import this upload.")
                }
                try {
                    val accountKey = secretStore.workoutUploadAccountKey()
                    val queued = workoutUploadQueue.entries().firstOrNull {
                        it.accountKey == accountKey && it.reviewImportId == id && it.state == WorkoutUploadState.REVIEW_REQUIRED
                    }
                    require(isCurrentConnection(site, token)) { "The account changed. Reopen the review." }
                    val payload = mutableMapOf("choice" to JsonPrimitive(choice))
                    queued?.locationId?.let { payload["location_id"] = JsonPrimitive(it) }
                    val response = appApi.postJson(site, token, route, JsonObject(payload).toString())
                    if (queued != null && isCurrentConnection(site, token)) {
                        runCatching { workoutUploadQueue.finish(queued.id, WorkoutUploadState.IMPORTED, "Upload review resolved in Swim Log.") }
                        refreshWorkoutUploadQueue()
                    }
                    response
                } catch (failure: AppApiRequestException) {
                    if (failure.status == 404 || failure.status == 409) throw IllegalArgumentException("This upload changed or its source is unavailable. Reopen the review list.")
                    throw failure
                }
            }) { raw ->
                val workoutId = Json.parseToJsonElement(raw).jsonObject.getValue("workout_id").jsonPrimitive.content.toLong()
                refreshRecordedWorkout(workoutId, "Upload review resolved.")
                showPendingUploadReviews()
            }
        }
    }

    private fun showDuplicateReviews(pageNumber: Int = 1) {
        readOwnerObject("workout-reconciliation/candidates?page=$pageNumber", "Review possible duplicates") { data, site, token ->
            val pairs = data.getValue("pairs").jsonArray.map { it.jsonObject }
            val pages = data.textValue("pages")?.toIntOrNull() ?: 0
            val fields = card()
            val dialog = AlertDialog.Builder(this).setTitle("Possible duplicate workouts")
                .setView(ScrollView(this).apply { addView(fields) }).setNegativeButton("Close", null).show()
            if (pairs.isEmpty()) fields.addView(body("No candidates on this page."))
            pairs.forEach { pair ->
                val first = pair.getValue("a").jsonObject
                val decision = pair.getValue("decision").jsonObject.textValue("status").orEmpty()
                fields.addView(actionButton("${activityLabel(first.textValue("type").orEmpty())} · ${first.textValue("start").orEmpty()}") {
                    if (!isCurrentConnection(site, token)) return@actionButton
                    dialog.dismiss()
                    showDuplicatePair(pair, pageNumber, site, token)
                })
                fields.addView(body(decision.replaceFirstChar(Char::uppercase)))
            }
            if (pageNumber > 1) fields.addView(actionButton("Previous page") { dialog.dismiss(); showDuplicateReviews(pageNumber - 1) })
            if (pageNumber < pages) fields.addView(actionButton("Next page") { dialog.dismiss(); showDuplicateReviews(pageNumber + 1) })
        }
    }

    private fun showDuplicatePair(pair: JsonObject, pageNumber: Int, site: String, token: String) {
        val a = pair.getValue("a").jsonObject
        val b = pair.getValue("b").jsonObject
        val decision = pair.getValue("decision").jsonObject
        val status = decision.textValue("status")
        val preferred = decision.textValue("preferred_workout_id")
        val fields = card().apply {
            addView(title("Workout A · ${pair.textValue("source_a").orEmpty()}"))
            addView(body(reviewWorkoutSummary(a)))
            addView(title("Workout B · ${pair.textValue("source_b").orEmpty()}"))
            addView(body(reviewWorkoutSummary(b)))
            addView(body("Current decision: ${status.orEmpty()}" + when (preferred) {
                a.textValue("id") -> " · Workout A counts toward totals"
                b.textValue("id") -> " · Workout B counts toward totals"
                else -> ""
            }))
            val flags = (pair["comparison"] as? JsonObject)?.get("conflicts")?.jsonArray.orEmpty()
            if (flags.isNotEmpty()) addView(body("Differences: " + flags.joinToString(", ") { it.jsonPrimitive.content.replace('_', ' ') }))
            addView(body("Linking keeps both workouts and counts the preferred workout toward totals."))
        }
        if ("reconciliation:write" !in secretStore.appScopes()) {
            AlertDialog.Builder(this).setTitle("Duplicate comparison")
                .setView(ScrollView(this).apply { addView(fields) })
                .setPositiveButton("Back") { _, _ -> showDuplicateReviews(pageNumber) }.show()
            return
        }
        val choices = listOf("Choose a decision", "Link and prefer workout A", "Link and prefer workout B", "Dismiss suggestion") +
            if (status in setOf("linked", "dismissed")) listOf("Clear decision") else emptyList()
        val choice = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, choices)
        }
        fields.addView(choice)
        planningForm("Review duplicate pair", fields, scope = "reconciliation:write", submit = { origin, accessToken ->
            require(origin == site && accessToken == token) { "The account changed. Reopen the list." }
            val selection = choice.selectedItemPosition
            val action = when (selection) {
                1, 2 -> "link"
                3 -> "dismiss"
                4 -> "clear"
                else -> throw IllegalArgumentException("Choose a decision.")
            }
            val payload = mutableMapOf(
                "a" to a.getValue("id"), "b" to b.getValue("id"), "action" to JsonPrimitive(action),
                "revision" to decision.getValue("revision"),
            )
            if (action == "link") payload["preferred_workout_id"] = (if (selection == 1) a else b).getValue("id")
            try {
                appApi.postJson(site, token, "workout-reconciliation/review", JsonObject(payload).toString())
            } catch (failure: AppApiRequestException) {
                if (failure.status == 409) throw IllegalArgumentException("This review changed on the server. Reopen the list.")
                throw failure
            }
        }) {
            loadDashboard(force = true)
            calendarDataRange?.let { loadCalendar(it, force = true) }
            showDuplicateReviews(pageNumber)
        }
    }

    private fun showTrainingCollections() {
        readOwnerObject("training-plan-collections", "Training plans") { data, site, token ->
            val fields = card()
            val collections = data.getValue("collections").jsonArray.map { it.jsonObject }
            val dialog = AlertDialog.Builder(this).setTitle("Imported training plans")
                .setView(ScrollView(this).apply { addView(fields) }).setNegativeButton("Close", null).show()
            if (collections.isEmpty()) fields.addView(body("Import a PDF plan to schedule its workouts together."))
            collections.forEach { collection ->
                fields.addView(actionButton(collection.textValue("title").orEmpty()) {
                    if (!isCurrentConnection(site, token)) return@actionButton
                    dialog.dismiss()
                    scheduleTrainingCollection(collection.getValue("id").jsonPrimitive.content.toLong())
                })
            }
        }
    }

    private fun scheduleTrainingCollection(id: Long) {
        val route = "training-plan-collections/$id/schedule"
        readOwnerObject(route, "Schedule training plan") { data, site, token ->
            val rows = data.getValue("workouts").jsonArray.map { it.jsonObject }
            val today = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())
            val assignments = linkedMapOf<String, LocalDate>()
            val fields = card()
            fields.addView(title(data.textValue("title").orEmpty()))
            fields.addView(body("Choose a date for each workout you want to schedule."))
            rows.forEach { row ->
                val workoutId = row.getValue("id").jsonPrimitive.content
                fields.addView(body(row.textValue("title").orEmpty()))
                if (row.textValue("scheduled") == "true") {
                    fields.addView(body("Already scheduled"))
                } else {
                    val choose = planningDateButton(today) { date -> assignments[workoutId] = date }
                    choose.text = "Choose date"
                    fields.addView(choose)
                    fields.addView(outlinedButton("Skip this workout") {
                        assignments.remove(workoutId)
                        choose.text = "Choose date"
                    })
                }
            }
            if (rows.none { it.textValue("scheduled") != "true" }) {
                AlertDialog.Builder(this).setTitle("Schedule training plan")
                    .setMessage("There are no unscheduled workouts in this collection.")
                    .setPositiveButton("Back") { _, _ -> showTrainingCollections() }.show()
                return@readOwnerObject
            }
            var firstDate: LocalDate? = null
            planningForm("Schedule training plan", fields, submitLabel = "Schedule", submit = { origin, accessToken ->
                require(origin == site && accessToken == token) { "The account changed. Reopen the training plan." }
                require(assignments.isNotEmpty()) { "Choose a date for at least one workout." }
                require(assignments.values.none { it.isBefore(today) }) { "Choose today or a future date." }
                firstDate = assignments.values.minOrNull()
                val payload = JsonObject(mapOf("assignments" to JsonObject(assignments.mapValues { JsonPrimitive(it.value.toString()) })))
                appApi.postJson(site, token, route, payload.toString())
            }) { _ ->
                firstDate?.let { selectedCalendarDate = it }
                showScreen(Tab.CALENDAR)
                finishPlannedWorkoutChange("Training plan workouts scheduled.")
                android.widget.Toast.makeText(this, "Training plan workouts scheduled.", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun readOwnerObject(route: String, heading: String, ready: (JsonObject, String, String) -> Unit) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val loading = AlertDialog.Builder(this).setTitle(heading).setMessage("Loading…")
            .setNegativeButton("Cancel", null).show()
        lifecycleScope.launch {
            try {
                val data = Json.parseToJsonElement(appApi.get(site, token, route)).jsonObject
                if (!loading.isShowing || !isCurrentConnection(site, token)) return@launch
                ready(data, site, token)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (loading.isShowing && isCurrentConnection(site, token)) {
                    val message = when ((failure as? AppApiRequestException)?.status) {
                        404 -> "This feature or record is unavailable on your Swim Log server."
                        409 -> "This prescription is locked by recorded workout history."
                        400 -> "Swim Log could not process this request. Check the source instructions or settings."
                        else -> "Could not load this information. Check your connection and access."
                    }
                    AlertDialog.Builder(this@MainActivity).setTitle(heading).setMessage(message)
                        .setPositiveButton("Close", null).show()
                }
            } finally {
                loading.dismiss()
            }
        }
    }

    private fun editHeartRateZones() {
        readOwnerObject("me/heart-rate-zones", "Heart-rate zones") { data, site, token ->
            val starts = data.getValue("starts").jsonArray
            val fields = card()
            fields.addView(body("Enter the minimum BPM for each zone. Leave all five blank to clear your zones."))
            val inputs = (0..4).map { index ->
                EditText(this).apply {
                    hint = "Zone ${index + 1} minimum BPM"
                    inputType = InputType.TYPE_CLASS_NUMBER
                    setText(starts.getOrNull(index)?.jsonPrimitive?.content.orEmpty())
                    fields.addView(this)
                }
            }
            planningForm("Edit heart-rate zones", fields, scope = "preferences:write", submit = { origin, accessToken ->
                require(origin == site && accessToken == token) { "The account changed. Reopen Settings." }
                val values = inputs.map { it.text.toString().trim() }
                val zones = if (values.all(String::isEmpty)) emptyList() else values.map {
                    (it.toIntOrNull()?.takeIf { bpm -> bpm in 30..240 })
                        ?: throw IllegalArgumentException("Enter all five thresholds from 30 to 240 BPM.")
                }
                require(zones.zipWithNext().all { (a, b) -> a < b }) { "Thresholds must increase from Zone 1 to Zone 5." }
                appApi.patchJson(site, token, "me/heart-rate-zones",
                    JsonObject(mapOf("starts" to JsonArray(zones.map { JsonPrimitive(it) }))).toString())
            }) { android.widget.Toast.makeText(this, "Heart-rate zones saved.", android.widget.Toast.LENGTH_SHORT).show() }
        }
    }

    private fun showWorkoutZones(id: Long) {
        readOwnerObject("workouts/$id/heart-rate-zones", "Heart-rate zones") { data, _, _ ->
            val analysis = data["analysis"] as? JsonObject
            val coverage = analysis?.textValue("coverage_ms")?.toLongOrNull() ?: 0L
            val fields = card()
            when {
                data.textValue("configured") != "true" -> fields.addView(body("Set your five zones in Settings first."))
                coverage <= 0L -> fields.addView(body("This workout has insufficient measured heart-rate samples."))
                analysis != null -> {
                    fields.addView(body("Measured coverage: ${durationLabel(coverage)}"))
                    fun addZone(label: String, duration: Long, percent: Double) {
                        fields.addView(body("$label · ${durationLabel(duration)} · ${"%.1f".format(percent)}%"))
                        fields.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                            max = 1000
                            progress = (percent * 10).toInt().coerceIn(0, max)
                            contentDescription = "$label, ${durationLabel(duration)}"
                        })
                    }
                    analysis.getValue("zones").jsonArray.forEach {
                        val zone = it.jsonObject
                        val min = zone.textValue("min")
                        val range = zone.textValue("max")?.let { max -> "$min–$max" } ?: "$min+"
                        addZone("Zone ${zone.textValue("number")} · ${zone.textValue("label")} · $range BPM",
                            zone.textValue("duration_ms")?.toLongOrNull() ?: 0L,
                            zone.textValue("percent")?.toDoubleOrNull() ?: 0.0)
                    }
                    addZone("Below Zone 1", analysis.textValue("below_zone_one_ms")?.toLongOrNull() ?: 0,
                        analysis.textValue("below_zone_one_percent")?.toDoubleOrNull() ?: 0.0)
                    analysis.textValue("unmeasured_ms")?.toLongOrNull()?.let {
                        fields.addView(body("Unmeasured workout time: ${durationLabel(it)}"))
                    }
                    fields.addView(body("Percentages use measured time. Gaps are excluded."))
                }
            }
            AlertDialog.Builder(this).setTitle("Heart-rate zones")
                .setView(ScrollView(this).apply { addView(fields) }).setPositiveButton("Close", null).show()
        }
    }

    private fun copyCalendarPlan(plan: PlannedWorkoutRecord, cut: Boolean) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        calendarClipboard = CalendarClipboard(plan.id, plan.title, plan.date, cut, site, token)
        android.widget.Toast.makeText(this, "Select a destination day, then tap Paste.", android.widget.Toast.LENGTH_SHORT).show()
        if (currentTab == Tab.CALENDAR) renderCalendar()
    }

    private fun pasteCalendarPlan(clip: CalendarClipboard, destination: LocalDate) {
        val fields = card().apply {
            addView(body("${if (clip.cut) "Move" else "Copy"} ${clip.title} to $destination?"))
        }
        planningForm("Paste planned workout", fields, submitLabel = "Paste", submit = { site, token ->
            require(site == clip.site && token == clip.token) { "The account changed. Copy the plan again." }
            require(!destination.isBefore(LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault()))) { "Choose today or a future date." }
            val action = if (clip.cut) "move" else "duplicate"
            val key = if (clip.cut) "date" else "planned_date"
            appApi.postJson(site, token, "planned-workouts/${clip.id}/$action",
                JsonObject(mapOf(key to JsonPrimitive(destination.toString()))).toString())
        }) {
            if (clip.cut && calendarClipboard == clip) calendarClipboard = null
            finishPlannedWorkoutChange(if (clip.cut) "Planned workout moved." else "Planned workout copied.")
        }
    }

    private fun previewPrescriptionRegeneration(plan: PlannedWorkoutRecord) {
        val route = "planned-workouts/${plan.id}/regenerate-structure"
        readOwnerObject(route, "Regenerate prescription") { data, site, token ->
            val current = StructuredPrescriptions.preview(JsonObject(data + ("document" to data.getValue("current_document"))))
            val proposed = StructuredPrescriptions.preview(data)
            val hash = data.getValue("preview_hash").jsonPrimitive.content
            val fields = card().apply {
                addView(body("This replaces the linked prescription for every plan that uses it."))
                data["warnings"]?.jsonArray.orEmpty().forEach { addView(body(it.jsonPrimitive.content)) }
                addView(title("Current prescription"))
                current.lines.forEach { addView(body(it)) }
                addView(title("Proposed prescription"))
                proposed.lines.forEach { addView(body(it)) }
            }
            planningForm("Regenerate prescription", fields, submitLabel = "Apply", submit = { origin, accessToken ->
                require(origin == site && accessToken == token) { "The account changed. Preview again." }
                try {
                    appApi.postJson(site, token, route, JsonObject(mapOf("preview_hash" to JsonPrimitive(hash))).toString())
                } catch (failure: AppApiRequestException) {
                    if (failure.status == 409) throw IllegalArgumentException("The prescription changed or is locked. Reopen the plan and preview again.")
                    throw failure
                }
            }) { showPrescription(plan) }
        }
    }

    private fun JsonObject.textValue(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

    private fun loadEvents(force: Boolean = false) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val account = site to token
        if (eventAccount != account) {
            eventRows = null
            eventLoading = false
            eventFailure = false
            eventFetchedAt = 0L
            eventAccount = account
        }
        if (!force && (eventLoading || eventFailure || CachePolicy.isFresh(eventFetchedAt, System.currentTimeMillis()))) return
        val requestId = ++eventRequestId
        eventLoading = true
        eventFailure = false
        lifecycleScope.launch {
            try {
                val raw = appApi.get(site, token, "event-records?view=all")
                val rows = Json.parseToJsonElement(raw).jsonObject.getValue("events").jsonArray.map { it.jsonObject }
                if (requestId != eventRequestId || !isCurrentConnection(site, token)) return@launch
                eventRows = rows
                eventFetchedAt = System.currentTimeMillis()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requestId == eventRequestId && isCurrentConnection(site, token)) eventFailure = true
            } finally {
                if (requestId == eventRequestId && eventAccount == account && isCurrentConnection(site, token)) {
                    eventLoading = false
                    if (currentTab == Tab.EVENTS || currentTab == Tab.HOME) renderCurrentTab()
                    updateRefreshIndicator()
                }
            }
        }
    }

    private fun visibleEvents(): List<JsonObject>? =
        eventRows?.takeIf { eventAccount == (secretStore.endpoint() to secretStore.token()) }

    private fun eventRow(event: JsonObject): View {
        val id = event.getValue("id").jsonPrimitive.content.toLong()
        val date = event.getValue("event_date").jsonPrimitive.content
        val summary = listOfNotNull(date, event.textValue("event_time")?.let(::formatCalendarTime),
            "${event.textValue("distance_value")} ${event.textValue("course_unit")} · ${event.textValue("stroke")}").joinToString(" · ")
        return calendarEntry(R.drawable.ic_calendar_marker, event.textValue("event_name").orEmpty(), summary).apply {
            isFocusable = true
            setOnClickListener { openEvent(id) }
        }
    }

    private fun dashboardEventsCard(zone: ZoneId): View = card().apply {
        addView(title("Upcoming events"))
        val today = LocalDate.now(zone)
        val rows = visibleEvents()?.filter { row ->
            row.textValue("event_date")?.let { it >= today.toString() && it <= today.plusDays(90).toString() } == true
        }?.sortedBy { it.textValue("event_date") }
        when {
            rows == null -> addView(body(if (eventFailure) "Could not load events." else "Loading events…"))
            rows.isEmpty() -> addView(body("No events in the next 90 days."))
            else -> rows.forEach { addView(eventRow(it)) }
        }
        addView(outlinedButton("View all events") { showScreen(Tab.EVENTS) })
    }

    private fun renderEvents() {
        page.removeAllViews()
        page.addView(header("Events"))
        page.addView(outlinedButton("Back to dashboard") { showScreen(Tab.HOME) }, cardParams())
        if (!secretStore.isAppToken()) {
            page.addView(actionButton("Connect Swim Log") { startAuthorization(incremental = false) }, cardParams())
            return
        }
        if ("events:write" in secretStore.appScopes()) {
            page.addView(actionButton("Add event") { editEvent() }, cardParams())
        }
        val rows = visibleEvents()
        val today = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault()).toString()
        if (eventFailure) page.addView(actionButton("Retry loading events") { loadEvents(force = true) }, cardParams())
        when {
            rows == null && !eventFailure -> page.addView(card().apply { addView(body("Loading events…")) }, cardParams())
            rows?.isEmpty() == true -> page.addView(card().apply { addView(body("No events yet.")) }, cardParams())
            rows != null -> {
                val (upcoming, past) = rows.partition { it.textValue("event_date").orEmpty() >= today }
                listOf("Upcoming" to upcoming.sortedBy { it.textValue("event_date") },
                    "Past" to past.sortedByDescending { it.textValue("event_date") }).forEach { (label, group) ->
                    if (group.isNotEmpty()) page.addView(card().apply {
                        addView(title(label))
                        group.forEach { addView(eventRow(it)) }
                    }, cardParams())
                }
            }
        }
        loadEvents()
        addStatus()
    }

    private fun openEvent(id: Long) {
        readOwnerObject("event-records/$id", "Event details") { event, site, token ->
            val fields = card()
            val dialog = AlertDialog.Builder(this).setTitle(event.textValue("event_name"))
                .setView(ScrollView(this).apply { addView(fields) }).setPositiveButton("Close", null).show()
            fields.addView(body(listOfNotNull(event.textValue("event_date"), event.textValue("event_time")?.let(::formatCalendarTime)).joinToString(" · ")))
            fields.addView(body("${event.textValue("distance_value")} ${event.textValue("course_unit")} · ${event.textValue("stroke")}"))
            event.textValue("result_time_ms")?.toLongOrNull()?.let { fields.addView(body("Race time: ${raceTime(it)}")) }
            event.textValue("placement")?.let { fields.addView(body("Placement: $it")) }
            event.textValue("notes")?.takeIf(String::isNotBlank)?.let { fields.addView(body(it)) }
            if ("events:write" in secretStore.appScopes()) {
                fields.addView(actionButton("Edit event") {
                    dialog.dismiss()
                    if (isCurrentConnection(site, token)) editEvent(event = event)
                })
                fields.addView(actionButton("Edit race result") {
                    dialog.dismiss()
                    if (isCurrentConnection(site, token)) editEventResult(id, event, site, token)
                })
                fields.addView(outlinedButton("Delete event") {
                    dialog.dismiss()
                    planningForm("Delete event", card().apply { addView(body("Permanently delete this event and its result?")) },
                        scope = "events:write", submitLabel = "Delete", submit = { origin, accessToken ->
                            require(origin == site && accessToken == token) { "The account changed. Reopen the event." }
                            appApi.delete(site, token, "event-records/$id")
                        }) { refreshEventsAfterChange() }
                })
            }
        }
    }

    private fun editEvent(event: JsonObject? = null, initialDate: LocalDate = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())) {
        readOwnerObject("locations", "Event locations") { data, site, token ->
            val locations = data.getValue("locations").jsonArray.map { it.jsonObject }
            val locationIds = listOf(JsonNull) + locations.map { it.getValue("id") }
            val id = event?.textValue("id")
            var date = event?.textValue("event_date")?.let(LocalDate::parse) ?: initialDate
            val fields = card()
            fun field(label: String, key: String): EditText = EditText(this).apply {
                hint = label
                setText(event?.textValue(key).orEmpty())
                fields.addView(this)
            }
            fun choice(label: String, options: List<String>, selected: Int): Spinner {
                fields.addView(body(label))
                return Spinner(this).apply {
                    adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, options)
                    setSelection(selected.coerceAtLeast(0))
                    fields.addView(this)
                }
            }
            val name = field("Event name", "event_name")
            fields.addView(planningDateButton(date) { date = it })
            val time = field("Start time HH:MM (optional)", "event_time")
            val distances = listOf("50", "100", "200", "500", "800", "1000", "1500", "1650", "2000", "2500", "3300", "5000")
            val distance = choice("Distance", distances, distances.indexOf(event?.textValue("distance_value").orEmpty()))
            val unit = choice("Course unit", listOf("m", "yd"), if ((event?.textValue("course_unit") ?: dashboard?.units?.swimCourse) == "yd") 1 else 0)
            val strokes = listOf("FR", "BR", "BACK", "FLY", "MIXED")
            val stroke = choice("Stroke", strokes, strokes.indexOf(event?.textValue("stroke").orEmpty()))
            val location = choice("Location", listOf("No location") + locations.map { it.textValue("name").orEmpty() },
                locationIds.indexOfFirst { it.jsonPrimitive.contentOrNull == event?.textValue("location_id") })
            val notes = field("Event notes", "notes")
            planningForm(if (id == null) "Add event" else "Edit event", fields, scope = "events:write", submit = { origin, accessToken ->
                require(origin == site && accessToken == token) { "The account changed. Reopen the event." }
                val heading = name.text.toString().trim()
                val clock = time.text.toString().trim()
                require(heading.isNotEmpty()) { "Enter an event name." }
                require(clock.isEmpty() || Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]").matches(clock)) { "Enter start time as HH:MM." }
                val payload = JsonObject(mapOf(
                    "event_name" to JsonPrimitive(heading), "event_date" to JsonPrimitive(date.toString()),
                    "event_time" to JsonPrimitive(clock), "distance_value" to JsonPrimitive(distance.selectedItem.toString().toInt()),
                    "course_unit" to JsonPrimitive(unit.selectedItem.toString()), "stroke" to JsonPrimitive(stroke.selectedItem.toString()),
                    "location_id" to locationIds[location.selectedItemPosition], "notes" to JsonPrimitive(notes.text.toString()),
                )).toString()
                if (id == null) appApi.postJson(site, token, "event-records", payload)
                else appApi.patchJson(site, token, "event-records/$id", payload)
            }) { refreshEventsAfterChange() }
        }
    }

    private fun raceTime(ms: Long): String {
        val base = durationLabel(ms)
        return "$base.${(ms % 1000).toString().padStart(3, '0')}"
    }

    private fun editEventResult(id: Long, event: JsonObject, site: String, token: String) {
        val time = EditText(this).apply {
            hint = "Race time (MM:SS or HH:MM:SS, optional decimals)"
            setText(event.textValue("result_time_ms")?.toLongOrNull()?.let(::raceTime).orEmpty())
        }
        val placement = EditText(this).apply {
            hint = "Placement (optional)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(event.textValue("placement").orEmpty())
        }
        val fields = card().apply { addView(time); addView(placement) }
        planningForm("Edit race result", fields, scope = "events:write", submit = { origin, accessToken ->
            require(origin == site && accessToken == token) { "The account changed. Reopen the event." }
            val race = time.text.toString().trim()
            val place = placement.text.toString().trim()
            require(race.isEmpty() || Regex("(?:[0-9]{1,2}:)?[0-9]{1,3}:[0-5][0-9](?:[.][0-9]{1,3})?").matches(race)) { "Enter time as MM:SS or HH:MM:SS." }
            require(place.isEmpty() || (place.toIntOrNull() ?: 0) > 0) { "Enter a positive placement." }
            appApi.patchJson(site, token, "event-records/$id/result", JsonObject(mapOf(
                "time" to JsonPrimitive(race), "placement" to JsonPrimitive(place),
            )).toString())
        }) { refreshEventsAfterChange(); openEvent(id) }
    }

    private fun refreshEventsAfterChange() {
        eventFetchedAt = 0L
        loadEvents(force = true)
        val range = CalendarDateRanges.visible(calendarCursor(), calendarMonthMode, configuredWeekStart)
        loadCalendar(range, force = true)
        android.widget.Toast.makeText(this, "Event changes saved.", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun planningDateButton(initial: LocalDate, onDate: (LocalDate) -> Unit): Button {
        var date = initial
        return Button(this).apply {
            text = initial.toString()
            setOnClickListener {
                DatePickerDialog(this@MainActivity, { _, year, month, day ->
                    date = LocalDate.of(year, month + 1, day)
                    onDate(date)
                    text = date.toString()
                }, date.year, date.monthValue - 1, date.dayOfMonth).show()
            }
        }
    }

    private fun openRecordedWorkoutEditor(workout: DashboardWorkout, manual: Boolean) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val route = "workouts/${workout.id}"
        val loading = AlertDialog.Builder(this).setMessage("Loading workout for editing…")
            .setNegativeButton("Cancel", null).show()
        lifecycleScope.launch {
            try {
                val raw = appApi.get(site, token, if (manual) "$route/manual-document" else "$route/edit-metadata")
                val response = Json.parseToJsonElement(raw).jsonObject
                if (!loading.isShowing || !isCurrentConnection(site, token)) return@launch
                if (manual) {
                    val editor = ManualPoolWorkoutEditor(this@MainActivity, response.getValue("document").jsonObject)
                    val fields = card().apply { addView(editor.view) }
                    planningForm("Edit manual pool workout", fields, scope = "workouts:write", submit = { origin, accessToken ->
                        require(origin == site && accessToken == token) { "The account changed. Reopen the workout." }
                        // Read current metadata because location and notes may have changed since the source was saved.
                        val metadata = Json.parseToJsonElement(appApi.get(site, token, "$route/edit-metadata")).jsonObject
                        require(isCurrentConnection(site, token)) { "The account changed. Reopen the workout." }
                        appApi.patchJson(site, token, route, JsonObject(mapOf("document" to editor.document(metadata))).toString())
                    }) { refreshRecordedWorkout(workout.id, "Manual workout saved.") }
                } else {
                    val notes = EditText(this@MainActivity).apply {
                        hint = "Workout notes"
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        minLines = 4
                        setText(response.getValue("notes").jsonPrimitive.content)
                    }
                    planningForm("Edit workout notes", card().apply { addView(notes) }, scope = "workouts:write", submit = { origin, accessToken ->
                        require(origin == site && accessToken == token) { "The account changed. Reopen the workout." }
                        appApi.patchJson(site, token, route, JsonObject(mapOf("notes" to JsonPrimitive(notes.text.toString()))).toString())
                    }) { refreshRecordedWorkout(workout.id, "Workout notes saved.") }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (loading.isShowing && isCurrentConnection(site, token)) {
                    val message = if (failure is AppApiRequestException && failure.status == 404)
                        "The workout source or editing API is unavailable on this Swim Log server."
                    else "Could not load the workout for editing. Check your connection and access."
                    AlertDialog.Builder(this@MainActivity).setMessage(message).setPositiveButton("Close", null).show()
                }
            } finally {
                loading.dismiss()
            }
        }
    }

    private fun checkWorkoutRebuild(id: Long) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val route = "workouts/$id/rebuild"
        val loading = AlertDialog.Builder(this).setMessage("Checking preserved source files…")
            .setNegativeButton("Cancel", null).show()
        lifecycleScope.launch {
            try {
                val raw = appApi.get(site, token, route)
                val eligible = Json.parseToJsonElement(raw).jsonObject.getValue("eligible").jsonPrimitive.content == "true"
                if (!loading.isShowing || !isCurrentConnection(site, token)) return@launch
                if (!eligible) {
                    AlertDialog.Builder(this@MainActivity).setTitle("Rebuild unavailable")
                        .setMessage("This workout has no usable preserved FIT, CSV, GPX, or TCX source.")
                        .setPositiveButton("Close", null).show()
                    return@launch
                }
                val fields = card().apply {
                    addView(body("Reprocess the preserved files and recalculate workout details and performances? Location, notes, and photo links are kept."))
                }
                planningForm("Rebuild workout", fields, scope = "workouts:write", submitLabel = "Rebuild", submit = { origin, accessToken ->
                    require(origin == site && accessToken == token) { "The account changed. Reopen the workout." }
                    try {
                        appApi.postJson(site, token, route, "{}")
                    } catch (failure: AppApiRequestException) {
                        if (failure.status == 409) throw IllegalArgumentException("A required preserved file is no longer available.")
                        throw failure
                    }
                }) { refreshRecordedWorkout(id, "Workout rebuilt.") }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (loading.isShowing && isCurrentConnection(site, token)) {
                    AlertDialog.Builder(this@MainActivity).setMessage("Could not check rebuild availability. Check your connection and Swim Log server version.")
                        .setPositiveButton("Close", null).show()
                }
            } finally {
                loading.dismiss()
            }
        }
    }

    private fun confirmWorkoutDelete(id: Long) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val fields = card().apply {
            addView(body("Delete this recorded workout from Swim Log? This cannot be undone."))
        }
        planningForm("Delete workout", fields, scope = "workouts:write", submitLabel = "Delete", submit = { origin, accessToken ->
            require(origin == site && accessToken == token) { "The account changed. Reopen the workout." }
            appApi.delete(site, token, "workouts/$id")
        }) {
            workoutRows = workoutRows.filterNot { it.id == id }
            dashboard = dashboard?.let { it.copy(workouts = it.workouts.filterNot { row -> row.id == id }) }
            calendarData = calendarData?.let { it.copy(workouts = it.workouts.filterNot { row -> row.id == id }) }
            if (selectedWorkout?.id == id) closeWorkoutDetails()
            refreshRecordedWorkout(id, "Workout deleted.")
        }
    }

    private fun refreshRecordedWorkout(id: Long, message: String) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        statusText = message
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
        workoutListFetchedAt = 0L
        workoutListRequestId++
        workoutListLoading = false
        loadWorkoutPage(1, force = true)
        loadDashboard(force = true)
        calendarDataRange?.let { loadCalendar(it, force = true) }
        if (selectedWorkout?.id == id && isCurrentConnection(site, token)) {
            workoutDetailRequestId++
            workoutDetailLoading = false
            workoutDetailSections = null
            loadWorkoutDetails(id)
        }
    }

    private fun showWorkoutPhotos(workoutId: Long) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val route = "workouts/$workoutId/photos"
        val canWrite = "workouts:write" in secretStore.appScopes()
        val photos = card()
        val feedback = body("Loading photos…").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val dialog = AlertDialog.Builder(this).setTitle("Workout photos")
            .setView(ScrollView(this).apply { addView(photos) })
            .setNegativeButton("Close", null).show()
        photos.addView(feedback)
        val controls = mutableListOf<Button>()
        var saving = false

        fun refresh() {
            dialog.dismiss()
            if (isCurrentConnection(site, token)) showWorkoutPhotos(workoutId)
        }

        fun changePhoto(request: suspend () -> Unit) {
            if (saving || !dialog.isShowing || !isCurrentConnection(site, token)) return
            saving = true
            controls.forEach { it.isEnabled = false }
            dialog.setCancelable(false)
            val close = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
            close.isEnabled = false
            feedback.text = "Saving photo change…"
            lifecycleScope.launch {
                try {
                    request()
                    refresh()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    feedback.text = when {
                        failure is AppApiRequestException && failure.status == 409 -> "Photos changed on the server. Reopen this screen to refresh."
                        failure is AppApiRequestException && failure.status == 403 -> "Swim Log denied workout write access."
                        failure is AppApiNetworkException -> "Could not confirm the save. Reopen this screen before trying again."
                        failure is IllegalArgumentException -> "Choose a readable image that can be saved as a JPEG under 4 MiB."
                        else -> "Swim Log could not save the photo change."
                    }
                } finally {
                    saving = false
                    controls.forEach { it.isEnabled = true }
                    dialog.setCancelable(true)
                    close.isEnabled = true
                }
            }
        }

        fun pickPhoto(replaceId: Long?) {
            pendingWorkoutPhoto = { uri ->
                changePhoto {
                    val image = encodeWorkoutPhoto(uri)
                    val fields = mutableMapOf("image" to JsonPrimitive(image))
                    replaceId?.let { fields["replace_id"] = JsonPrimitive(it) }
                    if (!isCurrentConnection(site, token)) throw AppApiRequestException(403)
                    appApi.postJson(site, token, route, JsonObject(fields).toString())
                }
            }
            workoutPhotoPicker.launch("image/*")
        }

        lifecycleScope.launch {
            try {
                val raw = appApi.get(site, token, route)
                val ids = Json.parseToJsonElement(raw).jsonObject.getValue("photo_ids").jsonArray
                    .map { it.jsonPrimitive.content.toLong() }
                if (!dialog.isShowing || !isCurrentConnection(site, token)) return@launch
                feedback.text = if (ids.isEmpty()) "No photos attached." else ""
                ids.forEachIndexed { index, id ->
                    val image = ImageView(this@MainActivity).apply {
                        contentDescription = "Workout photo ${index + 1}"
                        adjustViewBounds = true
                    }
                    photos.addView(body("Photo ${index + 1}"))
                    photos.addView(image)
                    if (canWrite) {
                        controls += actionButton("Replace photo ${index + 1}") { pickPhoto(id) }.also { photos.addView(it) }
                        controls += actionButton("Remove photo ${index + 1}") {
                            AlertDialog.Builder(this@MainActivity).setTitle("Remove photo from workout?")
                                .setMessage("The image stays in the WordPress Media Library.")
                                .setNegativeButton("Keep", null).setPositiveButton("Remove") { _, _ ->
                                    changePhoto { appApi.delete(site, token, "$route/$id") }
                                }.show()
                        }.also { photos.addView(it) }
                    }
                    lifecycleScope.launch {
                        try {
                            val response = appApi.get(site, token, "$route/$id")
                            val encoded = Json.parseToJsonElement(response).jsonObject.getValue("image").jsonPrimitive.content
                            val thumbnail = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                require(encoded.length <= 5_592_408)
                                val bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
                                android.graphics.ImageDecoder.decodeBitmap(
                                    android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)),
                                ) { decoder, info, _ ->
                                    val ratio = maxOf(info.size.width, info.size.height).coerceAtLeast(800) / 800.0
                                    decoder.setTargetSize((info.size.width / ratio).toInt().coerceAtLeast(1),
                                        (info.size.height / ratio).toInt().coerceAtLeast(1))
                                }
                            }
                            if (dialog.isShowing && isCurrentConnection(site, token)) image.setImageBitmap(thumbnail)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            if (dialog.isShowing) image.contentDescription = "Photo ${index + 1} preview unavailable"
                        }
                    }
                }
                if (canWrite && ids.size < 3) {
                    controls += actionButton("Add photo") { pickPhoto(null) }.also { photos.addView(it) }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (dialog.isShowing) feedback.text =
                    if (failure is AppApiRequestException && failure.status == 404) "Photo management requires a Swim Log server with the workout photo API."
                    else "Could not load workout photos. Check your connection and reopen this screen."
            }
        }
    }

    private suspend fun encodeWorkoutPhoto(uri: Uri): String =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val bitmap = try {
                android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    val ratio = maxOf(info.size.width, info.size.height).coerceAtLeast(1600) / 1600.0
                    decoder.setTargetSize((info.size.width / ratio).toInt().coerceAtLeast(1),
                        (info.size.height / ratio).toInt().coerceAtLeast(1))
                }
            } catch (failure: java.io.IOException) {
                throw IllegalArgumentException("Could not decode the selected image.", failure)
            }
            try {
                val output = java.io.ByteArrayOutputStream()
                require(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, output) &&
                    output.size() in 1..4_194_304)
                android.util.Base64.encodeToString(output.toByteArray(), android.util.Base64.NO_WRAP)
            } finally {
                bitmap.recycle()
            }
        }

    private fun loadWorkoutLocations(workout: DashboardWorkout) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val loading = AlertDialog.Builder(this).setTitle("Edit location")
            .setMessage("Loading saved locations…").setNegativeButton("Close", null).show()
        lifecycleScope.launch {
            try {
                val raw = appApi.get(site, token, "locations")
                require(Json.parseToJsonElement(raw).jsonObject["locations"] is kotlinx.serialization.json.JsonArray)
                if (loading.isShowing && isCurrentConnection(site, token)) {
                    loading.dismiss()
                    showWorkoutLocationEditor(workout, LocationResponseParser.parse(raw), site, token)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (loading.isShowing && isCurrentConnection(site, token)) {
                    AlertDialog.Builder(this@MainActivity).setTitle("Could not load locations")
                        .setMessage("Check your connection or Swim Log access.")
                        .setPositiveButton("Retry") { _, _ -> loadWorkoutLocations(workout) }
                        .setNegativeButton("Close", null).show()
                }
            } finally {
                loading.dismiss()
            }
        }
    }

    private fun showWorkoutLocationEditor(
        workout: DashboardWorkout,
        locations: List<SwimLocation>,
        site: String,
        token: String,
    ) {
        val picker = Spinner(this).apply {
            val options = listOf("Choose a location", "No location") + locations.map { it.name } + "New location"
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, options)
        }
        val newName = EditText(this).apply {
            hint = "New location name"
            setSingleLine(true)
            visibility = View.GONE
        }
        val newPosition = locations.size + 2
        picker.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                newName.visibility = if (position == newPosition) View.VISIBLE else View.GONE
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        val fields = card().apply {
            addView(body(workout.location?.let { "Current location: $it" } ?: "No location assigned"))
            addView(picker)
            addView(newName)
        }
        var created: SwimLocation? = null
        var savedName: String? = null
        planningForm("Edit location", fields, scope = "workouts:write", submit = { origin, accessToken ->
            require(origin == site && accessToken == token) { "The Swim Log connection changed. Reopen the workout." }
            val position = picker.selectedItemPosition
            require(position in 1..newPosition) { "Choose a location or select No location." }
            val location = when (position) {
                1 -> null
                newPosition -> {
                    val name = newName.text.toString().trim()
                    require(name.isNotEmpty()) { "Enter a location name." }
                    (created?.takeIf { it.name == name } ?: locations.firstOrNull { it.name.equals(name, true) }
                        ?: LocationResponseParser.parseCreated(appApi.postJson(site, token, "locations",
                            LocationResponseParser.createPayload(name, null, null)))
                            ?.also { created = it }
                        ?: throw AppApiRequestException())
                }
                else -> locations[position - 2]
            }
            savedName = location?.name
            val payload = JsonObject(mapOf("location_id" to (location?.let { JsonPrimitive(it.id) }
                ?: kotlinx.serialization.json.JsonNull)))
            appApi.patchJson(site, token, "workouts/${workout.id}", payload.toString())
        }) {
            fun update(row: DashboardWorkout) = if (row.id == workout.id) row.copy(location = savedName) else row
            selectedWorkout = selectedWorkout?.let(::update)
            workoutRows = workoutRows.map(::update)
            dashboard = dashboard?.let { it.copy(workouts = it.workouts.map(::update)) }
            calendarData = calendarData?.let { it.copy(workouts = it.workouts.map(::update)) }
            workoutListFetchedAt = 0L
            statusText = "Workout location saved."
            refreshCurrentScreen()
            loadDashboard(force = true)
            calendarDataRange?.let { loadCalendar(it, force = true) }
        }
    }

    private fun planningForm(
        heading: String,
        fields: LinearLayout,
        submit: suspend (String, String) -> String,
        scope: String = "planning:write",
        submitLabel: String = "Save",
        onSaved: (String) -> Unit,
    ) {
        val feedback = body("").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        fields.addView(feedback)
        val dialog = AlertDialog.Builder(this).setTitle(heading)
            .setView(ScrollView(this).apply { addView(fields) })
            .setNegativeButton("Close", null).setPositiveButton(submitLabel, null).show()
        val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val close = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
        save.setOnClickListener {
            val site = secretStore.endpoint() ?: return@setOnClickListener
            val token = secretStore.token() ?: return@setOnClickListener
            if (scope !in secretStore.appScopes()) {
                feedback.text = "Reconnect to enable write access for this change."
                return@setOnClickListener
            }
            save.isEnabled = false
            close.isEnabled = false
            dialog.setCancelable(false)
            feedback.text = "Saving…"
            lifecycleScope.launch {
                try {
                    val result = submit(site, token)
                    if (isCurrentConnection(site, token)) onSaved(result)
                    dialog.dismiss()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    feedback.text = when (failure) {
                        is IllegalArgumentException -> failure.message ?: "Check the form."
                        is AppApiNetworkException -> "Could not confirm the save. Check Swim Log before retrying."
                        else -> "Swim Log rejected the request. Check permissions, dates, and whether the item is locked. For bulk changes, check the calendar before retrying."
                    }
                } finally {
                    if (dialog.isShowing) {
                        save.isEnabled = true
                        close.isEnabled = true
                        dialog.setCancelable(true)
                    }
                }
            }
        }
    }

    private fun showBatchPlanning(source: LocalDate, planId: Long? = null) {
        val today = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())
        val repeat = planId != null
        val thisWeek = CalendarDateRanges.startOfWeek(today, configuredWeekStart)
        var target = if (repeat) minOf(source.plusDays(366), maxOf(today, source.plusWeeks(1)))
            else maxOf(thisWeek, source).plusWeeks(1)
        val dateButton = planningDateButton(target) {
            target = if (repeat) it else CalendarDateRanges.startOfWeek(it, configuredWeekStart)
        }
        val days = (0..6).map { index ->
            CheckBox(this).apply {
                text = DayOfWeek.of(if (index == 0) 7 else index).getDisplayName(TextStyle.FULL, Locale.getDefault())
                isChecked = source.dayOfWeek.value % 7 == index
            }
        }
        var submittedTarget = target
        val fields = card().apply {
            addView(body(if (repeat) "Repeat on selected weekdays through the end date." else
                "Copy plans from $source through ${source.plusDays(6)}. Choose a date in the destination week."))
            addView(dateButton)
            if (repeat) days.forEach { addView(it) }
        }
        planningForm(if (repeat) "Repeat plan" else "Duplicate calendar week", fields, { site, token ->
            submittedTarget = target
            if (repeat) {
                val selected = days.indices.filter { days[it].isChecked }
                require(selected.isNotEmpty()) { "Select at least one weekday." }
                require(target >= maxOf(today, source) && target <= source.plusDays(366)) {
                    "Choose an end date within 366 days of the source plan."
                }
                appApi.postJson(site, token, "planned-workouts/$planId/recurrence",
                    """{"weekdays":$selected,"end_date":"$target"}""")
            } else {
                require(target != source && target.plusDays(6) >= today) { "Choose a different current or future week." }
                appApi.postJson(site, token, "planned-workouts/duplicate-week",
                    """{"source_start":"$source","target_start":"$target"}""")
            }
        }) { raw ->
            val rows = Json.parseToJsonElement(raw).jsonObject.getValue("planned_workouts").jsonArray
            if (!repeat) selectedCalendarDate = submittedTarget
            val message = if (rows.isEmpty()) "No plans were created." else "Created ${rows.size} planned workouts."
            finishPlannedWorkoutChange(message)
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun previewSwimPlan(id: Long) {
        if ("planning:write" !in secretStore.appScopes()) {
            startAuthorizationForScope("planning:write")
            return
        }
        val route = "planned-workouts/from-swim/$id"
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val loading = AlertDialog.Builder(this).setMessage("Loading swim sets…").setNegativeButton("Close", null).show()
        lifecycleScope.launch {
            try {
                val raw = appApi.get(site, token, route)
                if (!loading.isShowing || !isCurrentConnection(site, token)) return@launch
                val preview = Json.parseToJsonElement(raw).jsonObject
                val hash = preview.getValue("hash").jsonPrimitive.content
                val prescription = StructuredPrescriptions.preview(preview)
                val name = EditText(this@MainActivity).apply { setText(prescription.title); hint = "Plan title" }
                var date = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())
                val fields = card().apply {
                    addView(name)
                    addView(planningDateButton(date) { date = it })
                    preview["warnings"]?.jsonArray.orEmpty().forEach { addView(body(it.jsonPrimitive.content)) }
                    prescription.lines.forEach { addView(body(it)) }
                }
                loading.dismiss()
                var submittedDate = date
                planningForm("Create plan with swim sets", fields, { origin, accessToken ->
                    require(name.text.isNotBlank()) { "Enter a title." }
                    require(date >= LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())) { "Choose today or a future date." }
                    require(origin == site && accessToken == token) { "The Swim Log connection changed. Reopen the preview." }
                    submittedDate = date
                    val payload = JsonObject(mapOf("title" to JsonPrimitive(name.text.toString().trim()),
                        "source_hash" to JsonPrimitive(hash), "planned_date" to JsonPrimitive(date.toString())))
                    appApi.postJson(origin, accessToken, route, payload.toString())
                }) {
                    selectedCalendarDate = submittedDate
                    closeWorkoutDetails()
                    showScreen(Tab.CALENDAR)
                    finishPlannedWorkoutChange("Plan and prescription created.")
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (loading.isShowing && isCurrentConnection(site, token)) {
                    AlertDialog.Builder(this@MainActivity).setTitle("Swim sets unavailable")
                        .setMessage("Check the connection and server version. Conversion requires recorded pool lengths or laps with distance and stroke. You can still create a plan from the swim summary.")
                        .setPositiveButton("Close", null).show()
                }
            } finally {
                loading.dismiss()
            }
        }
    }

    private fun showPrescriptionLibrary(filter: String = "active") {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val canWrite = "planning:write" in secretStore.appScopes()
        val fields = card()
        val dialog = AlertDialog.Builder(this).setTitle("Prescription library")
            .setView(ScrollView(this).apply { addView(fields) })
            .setNegativeButton("Close", null).show()
        fields.addView(actionButton(if (filter == "hidden") "Show active prescriptions" else "Show hidden prescriptions") {
            dialog.dismiss()
            showPrescriptionLibrary(if (filter == "hidden") "active" else "hidden")
        })
        if (canWrite && filter == "active") {
            fields.addView(actionButton("Create prescription") { dialog.dismiss(); editPrescription(null) })
            fields.addView(actionButton("Schedule imported training plan") {
                dialog.dismiss()
                showTrainingCollections()
            })
            fields.addView(actionButton("Import PDF plan") {
                AlertDialog.Builder(this).setTitle("Import PDF plan")
                    .setMessage("Choose a PDF with selectable text that you have permission to import. You will review each workout before saving.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Choose PDF") { _, _ ->
                        if (isCurrentConnection(site, token)) {
                            dialog.dismiss()
                            pendingPdfImport = PdfImportAccount(site, token)
                            trainingPdfPicker.launch("application/pdf")
                        }
                    }.show()
            })
        }
        val status = body("Loading prescriptions…")
        fields.addView(status)
        lifecycleScope.launch {
            try {
                val items = StructuredPrescriptions.library(appApi.get(site, token, "structured-workouts?filter=$filter"))
                if (!dialog.isShowing || !isCurrentConnection(site, token)) return@launch
                status.text = if (items.isEmpty()) "No $filter prescriptions." else ""
                items.forEach { item ->
                    fields.addView(actionButton(item.title) {
                        if (isCurrentConnection(site, token)) {
                            dialog.dismiss()
                            showLibraryPrescription(item, filter)
                        }
                    })
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (dialog.isShowing) status.text = "Could not load prescriptions. Reopen the library to retry."
            }
        }
    }

    private fun showLibraryPrescription(item: StructuredPrescription, filter: String) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val fields = card()
        val dialog = AlertDialog.Builder(this).setTitle(item.title)
            .setView(ScrollView(this).apply { addView(fields) })
            .setNegativeButton("Back") { _, _ -> showPrescriptionLibrary(filter) }.show()
        if (item.hidden) fields.addView(body("Hidden"))
        if (item.locked) fields.addView(body("Locked by recorded workout history"))
        listOf("fit", "pdf", "txt").forEach { format ->
            fields.addView(actionButton("Export ${if (format == "txt") "text" else format.uppercase(Locale.ROOT)}") {
                if (isCurrentConnection(site, token)) exportPrescription(item.id, format)
            })
        }
        if ("planning:write" in secretStore.appScopes()) {
            if (!item.locked) fields.addView(actionButton("Edit prescription") { dialog.dismiss(); editPrescription(null, item) })
            fun lifecycleAction(action: String, label: String, explanation: String) {
                fields.addView(actionButton(label) {
                    dialog.dismiss()
                    planningForm(label, card().apply { addView(body(explanation)) }, { origin, accessToken ->
                        require(origin == site && accessToken == token) { "The Swim Log connection changed. Reopen the library." }
                        appApi.postJson(origin, accessToken, "structured-workouts/${item.id}/lifecycle",
                            JsonObject(mapOf("action" to JsonPrimitive(action))).toString())
                    }) { showPrescriptionLibrary(filter) }
                })
            }
            if (item.hidden) lifecycleAction("unhide", "Restore to active library", "The prescription will appear in the active library.")
            else lifecycleAction("hide", "Hide prescription", "The prescription will move to the hidden library. Existing workout links are kept.")
            if (!item.locked) lifecycleAction("delete", "Delete prescription", "This permanently deletes the prescription if it has no workout or plan links.")
        }
        item.lines.forEach { fields.addView(body(it)) }
    }

    private fun exportPrescription(id: Long, format: String) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val loading = AlertDialog.Builder(this).setMessage("Preparing export…").setNegativeButton("Cancel", null).show()
        lifecycleScope.launch {
            try {
                val result = Json.parseToJsonElement(appApi.get(site, token, "structured-workouts/$id/export/$format")).jsonObject
                val mime = when (format) {
                    "pdf" -> "application/pdf"
                    "txt" -> "text/plain"
                    else -> "application/octet-stream"
                }
                val bytes = android.util.Base64.decode(result.getValue("content").jsonPrimitive.content, android.util.Base64.DEFAULT)
                if (!loading.isShowing || !isCurrentConnection(site, token)) return@launch
                loading.dismiss()
                pendingPrescriptionExport = PrescriptionExport(PdfImportAccount(site, token), bytes)
                prescriptionExportPicker.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = mime
                    putExtra(Intent.EXTRA_TITLE, "swim-workout-$id.$format")
                })
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (loading.isShowing && isCurrentConnection(site, token)) {
                    AlertDialog.Builder(this@MainActivity).setMessage("Swim Log could not prepare this export. Check the connection and whether this prescription supports the selected format.")
                        .setPositiveButton("Close", null).show()
                }
            } finally {
                loading.dismiss()
            }
        }
    }

    private fun uploadTrainingPdf(uri: Uri, account: PdfImportAccount) {
        val loading = AlertDialog.Builder(this).setMessage("Reading PDF plan…").setNegativeButton("Cancel", null).show()
        lifecycleScope.launch {
            try {
                val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val limit = 10 * 1024 * 1024
                    requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            require(output.size() + count <= limit) { "Choose a PDF no larger than 10 MB." }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                }
                if (!loading.isShowing || !isCurrentConnection(account.site, account.token)) return@launch
                val raw = appApi.previewTrainingPdf(account.site, account.token, bytes)
                if (!loading.isShowing || !isCurrentConnection(account.site, account.token)) return@launch
                val preview = Json.parseToJsonElement(raw).jsonObject
                require(preview.getValue("workouts").jsonArray.isNotEmpty()) {
                    "Swim Log could not identify any workouts. Use a PDF with recognizable workout headings."
                }
                loading.dismiss()
                reviewTrainingPdf(preview, account)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (isCurrentConnection(account.site, account.token)) {
                    AlertDialog.Builder(this@MainActivity).setTitle("Could not preview PDF")
                        .setMessage(if (failure is IllegalArgumentException) failure.message
                            else "Check the connection and use a PDF with selectable workout text under 10 MB. Scanned PDFs require OCR.")
                        .setPositiveButton("Close") { _, _ -> showPrescriptionLibrary() }.show()
                }
            } finally {
                loading.dismiss()
            }
        }
    }

    private fun reviewTrainingPdf(preview: JsonObject, account: PdfImportAccount) {
        val previewToken = preview.getValue("preview_token").jsonPrimitive.content
        val candidates = preview.getValue("workouts").jsonArray.map { it.jsonObject }
        val reviews = linkedMapOf<String, JsonObject>()
        val selections = linkedMapOf<String, CheckBox>()
        val name = EditText(this).apply { hint = "Training plan name"; setSingleLine(true) }
        val fields = card().apply { addView(name) }
        candidates.forEach { candidate ->
            val sequence = candidate.getValue("sequence").jsonPrimitive.content
            val heading = candidate["heading"]?.jsonPrimitive?.content ?: "Workout $sequence"
            val selection = CheckBox(this).apply { text = "Include $heading"; isEnabled = false }
            selections[sequence] = selection
            fields.addView(selection)
            fields.addView(actionButton("Review workout $sequence") {
                reviewPdfCandidate(candidate, reviews[sequence]) { review ->
                    reviews[sequence] = review
                    selection.isEnabled = true
                    selection.isChecked = true
                }
            })
        }
        planningForm("Review and import PDF plan", fields, { site, token ->
            require(site == account.site && token == account.token) { "The Swim Log connection changed. Upload the PDF again." }
            val selected = selections.filterValues { it.isChecked }.keys
            val title = name.text.toString().trim()
            require(title.isNotEmpty()) { "Enter a training plan name." }
            require(selected.isNotEmpty()) { "Review and select at least one workout." }
            val payload = JsonObject(mapOf(
                "preview_token" to JsonPrimitive(previewToken),
                "name" to JsonPrimitive(title),
                "selected" to kotlinx.serialization.json.JsonArray(selected.map { JsonPrimitive(it.toInt()) }),
                "reviews" to JsonObject(reviews.filterKeys { it in selected }),
            ))
            try {
                appApi.postJson(site, token, "structured-workouts/pdf/import", payload.toString())
            } catch (failure: AppApiRequestException) {
                throw when (failure.status) {
                    400 -> IllegalArgumentException("Check that each reviewed distance and unit matches its edited prescription.")
                    404 -> IllegalArgumentException("The preview expired. Upload the PDF again.")
                    409 -> IllegalArgumentException("This PDF has already been imported.")
                    else -> failure
                }
            }
        }) { raw ->
            val planId = Json.parseToJsonElement(raw).jsonObject.getValue("plan_id").jsonPrimitive.content.toLong()
            android.widget.Toast.makeText(this, "PDF plan imported.", android.widget.Toast.LENGTH_LONG).show()
            scheduleTrainingCollection(planId)
        }
    }

    private fun reviewPdfCandidate(candidate: JsonObject, previous: JsonObject?, onReviewed: (JsonObject) -> Unit) {
        val assessment = candidate.getValue("review").jsonObject
        val original = candidate["document"] as? JsonObject
        val edited = previous?.get("document")?.jsonPrimitive?.content?.let { Json.parseToJsonElement(it).jsonObject }
        val editor = StructuredPrescriptionEditor(this, edited ?: original, dashboard?.units?.swimCourse ?: "m")
        val total = EditText(this).apply {
            hint = "Reviewed total distance"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(previous?.get("total")?.jsonPrimitive?.content.orEmpty())
        }
        val fields = card().apply {
            val stated = assessment["stated"] as? JsonObject
            stated?.let { addView(body("PDF total: ${it["distance"]} ${it["unit"]?.jsonPrimitive?.content}")) }
            (assessment["calculated"] as? JsonPrimitive)?.takeUnless { it is kotlinx.serialization.json.JsonNull }?.let {
                addView(body("Parsed total: $it ${assessment["unit"]?.jsonPrimitive?.content}"))
            }
            assessment["flags"]?.jsonArray.orEmpty().forEach { addView(body(it.jsonPrimitive.content)) }
            addView(title("Original PDF text"))
            candidate["source_lines"]?.jsonArray.orEmpty().forEach { addView(body(it.jsonPrimitive.content)) }
            addView(title("Reviewed prescription"))
            addView(editor.view)
            addView(total)
        }
        val feedback = body("")
        fields.addView(feedback)
        val dialog = AlertDialog.Builder(this).setTitle("Review workout")
            .setView(ScrollView(this).apply { addView(fields) })
            .setNegativeButton("Back", null).setPositiveButton("Confirm review", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            try {
                val distance = total.text.toString().trim().replace(',', '.')
                require(Regex("[0-9]+(?:[.][0-9]{1,3})?").matches(distance) &&
                    (distance.toDoubleOrNull() ?: 0.0) > 0) { "Enter a positive total with up to three decimal places." }
                val document = editor.document()
                require(kotlin.math.abs(StructuredPrescriptions.distance(document) - distance.toDouble()) <= 0.001) {
                    "The reviewed total must match the distance of the edited prescription."
                }
                onReviewed(JsonObject(mapOf(
                    "document" to JsonPrimitive(document.toString()),
                    "reviewed" to JsonPrimitive("1"),
                    "total" to JsonPrimitive(distance),
                    "unit" to document.getValue("unit"),
                )))
                dialog.dismiss()
            } catch (failure: IllegalArgumentException) {
                feedback.text = failure.message ?: "Check the prescription and total."
            }
        }
    }

    private fun editPrescription(plan: PlannedWorkoutRecord?, item: StructuredPrescription? = null) {
        if (item?.locked == true) return
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val editor = StructuredPrescriptionEditor(this, item?.document, dashboard?.units?.swimCourse ?: "m")
        val name = EditText(this).apply { hint = "Prescription title"; setText(item?.title.orEmpty()) }
        val fields = card().apply {
            addView(name)
            addView(editor.view)
        }
        planningForm(if (item == null) "Create prescription" else "Edit prescription", fields, { origin, accessToken ->
            require(origin == site && accessToken == token) { "The Swim Log connection changed. Reopen the editor." }
            val title = name.text.toString().trim()
            require(title.isNotEmpty()) { "Enter a prescription title." }
            val payload = JsonObject(mapOf("title" to JsonPrimitive(title), "document" to editor.document())).toString()
            if (item == null) appApi.postJson(origin, accessToken, "structured-workouts", payload)
            else appApi.patchJson(origin, accessToken, "structured-workouts/${item.id}", payload)
        }) {
            if (plan == null) showPrescriptionLibrary(if (item?.hidden == true) "hidden" else "active")
            else showPrescription(plan, choose = true)
        }
    }

    private fun showPrescription(plan: PlannedWorkoutRecord, choose: Boolean = false) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val route = "planned-workouts/${plan.id}/structure"
        val canWrite = "planning:write" in secretStore.appScopes()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (choose) "Choose a prescription" else "Structured prescription")
            .setView(ScrollView(this).apply { addView(content) })
            .setNegativeButton("Back") { _, _ ->
                if (choose) showPrescription(plan) else loadPlannedWorkoutDetails(plan.id)
            }
            .show()
        val feedback = body("Loading…").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        content.addView(feedback)

        fun confirmChange(item: StructuredPrescription?) {
            val confirmation = AlertDialog.Builder(this)
                .setTitle(if (item == null) "Remove prescription link?" else "Link ${item.title}?")
                .setMessage(item?.lines?.joinToString("\n") ?: "The prescription stays in your library.")
                .setNegativeButton("Back", null)
                .setPositiveButton(if (item == null) "Remove link" else "Link", null)
                .show()
            val save = confirmation.getButton(AlertDialog.BUTTON_POSITIVE)
            val back = confirmation.getButton(AlertDialog.BUTTON_NEGATIVE)
            save.setOnClickListener {
                if (!isCurrentConnection(site, token)) {
                    confirmation.setMessage("The Swim Log connection changed. Reopen the plan and try again.")
                    return@setOnClickListener
                }
                save.isEnabled = false
                back.isEnabled = false
                confirmation.setCancelable(false)
                confirmation.setMessage("Saving…")
                lifecycleScope.launch {
                    try {
                        appApi.patchJson(site, token, route, """{"structure_id":${item?.id ?: "null"}}""")
                        confirmation.dismiss()
                        dialog.dismiss()
                        if (isCurrentConnection(site, token)) {
                            finishPlannedWorkoutChange("Prescription updated.")
                            showPrescription(plan)
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        confirmation.setMessage(when {
                            failure is AppApiRequestException && failure.status == 403 -> "Swim Log denied planning write access."
                            failure is AppApiNetworkException -> "Could not confirm the change. Reopen the plan to check the current link."
                            else -> "Swim Log could not change this link. Prescriptions with recorded history may be protected."
                        })
                    } finally {
                        if (confirmation.isShowing) {
                            save.isEnabled = true
                            back.isEnabled = true
                            confirmation.setCancelable(true)
                        }
                    }
                }
            }
        }

        lifecycleScope.launch {
            try {
                if (choose) {
                    val items = StructuredPrescriptions.library(appApi.get(site, token, "structured-workouts?filter=active"))
                    if (!dialog.isShowing || !isCurrentConnection(site, token)) return@launch
                    feedback.text = if (items.isEmpty()) "There are no active prescriptions in your Swim Log library." else ""
                    if (canWrite) {
                        content.addView(actionButton("Create prescription") {
                            dialog.dismiss()
                            editPrescription(plan)
                        })
                        items.forEach { item ->
                            content.addView(actionButton("Link ${item.title}") { confirmChange(item) })
                            if (!item.locked) content.addView(outlinedButton("Edit ${item.title}") {
                                dialog.dismiss()
                                editPrescription(plan, item)
                            })
                        }
                    }
                } else {
                    val linked = StructuredPrescriptions.linked(appApi.get(site, token, route))
                    if (!dialog.isShowing || !isCurrentConnection(site, token)) return@launch
                    feedback.text = if (linked == null) "No prescription linked." else ""
                    linked?.let { item ->
                        content.addView(title(item.title))
                        item.lines.forEach { content.addView(body(it)) }
                    }
                    if (canWrite) {
                        content.addView(actionButton(if (linked == null) "Link a prescription" else "Replace prescription") {
                            dialog.dismiss()
                            showPrescription(plan, choose = true)
                        })
                        if (linked != null) {
                            content.addView(actionButton("Remove link") { confirmChange(null) })
                            if (!plan.instructions.isNullOrBlank()) {
                                content.addView(actionButton("Regenerate from plan instructions") {
                                    dialog.dismiss()
                                    previewPrescriptionRegeneration(plan)
                                })
                            }
                        }
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!dialog.isShowing || !isCurrentConnection(site, token)) return@launch
                feedback.text = "Could not load prescriptions from Swim Log."
                content.addView(actionButton("Retry") {
                    dialog.dismiss()
                    showPrescription(plan, choose)
                })
            }
        }
    }

    private fun matchCandidateLabel(candidate: PlanMatchCandidate): String = buildList {
        val time = candidate.start.substringAfter(' ', "").ifBlank { candidate.start.substringAfter('T', "") }
        add(formatCalendarTime(time) ?: candidate.start)
        candidate.distanceMeters?.let { add(UnitFormatter.planned(it, candidate.type, dashboard?.units ?: DisplayUnits())) }
        PlannedWorkoutScreenModels.durationLabel(candidate.activeTimeMs)?.let { add("Active $it") }
        add("Workout #${candidate.id}")
    }.joinToString(" · ")

    private fun showPlanMatchCandidates(plan: PlannedWorkoutRecord) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val loading = AlertDialog.Builder(this)
            .setTitle("Find recorded workouts")
            .setMessage("Loading swims for ${plan.date}…")
            .setNegativeButton("Close", null)
            .show()
        lifecycleScope.launch {
            try {
                val raw = appApi.get(site, token, "planned-workouts/${plan.id}/completion-candidates")
                val candidates = PlannedWorkoutScreenModels.parseMatchCandidates(raw)
                if (!loading.isShowing || !isCurrentConnection(site, token)) return@launch
                loading.dismiss()
                val picker = AlertDialog.Builder(this@MainActivity)
                    .setTitle("Match recorded workout")
                    .setNegativeButton("Back") { _, _ -> loadPlannedWorkoutDetails(plan.id) }
                if (candidates.isEmpty()) {
                    picker.setMessage("No recorded swims of the same type were found for ${plan.date}.")
                } else {
                    picker.setItems(candidates.map(::matchCandidateLabel).toTypedArray()) { _, index ->
                        showPlanAction(plan, PlanAction.MATCH, candidates[index])
                    }
                }
                picker.show()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!loading.isShowing || !isCurrentConnection(site, token)) return@launch
                loading.dismiss()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Could not load recorded workouts")
                    .setMessage(if (failure is AppApiRequestException && failure.status == 404)
                        "This plan is no longer available." else "Check your connection or Swim Log access and try again.")
                    .setPositiveButton("Retry") { _, _ -> showPlanMatchCandidates(plan) }
                    .setNegativeButton("Close", null)
                    .show()
            } finally {
                loading.dismiss()
            }
        }
    }

    private enum class PlanAction(val label: String, val success: String) {
        MOVE("Move", "Planned workout moved."),
        DUPLICATE("Duplicate", "Planned workout duplicated."),
        SKIP("Mark skipped", "Planned workout skipped."),
        CANCEL("Cancel plan", "Planned workout cancelled."),
        RESTORE("Restore as planned", "Planned workout restored."),
        MATCH("Confirm match", "Workout matched and plan marked completed."),
        UNMATCH("Remove workout match", "Match removed and plan restored."),
        DELETE("Delete planned workout", "Planned workout deleted."),
    }

    private fun showPlanAction(plan: PlannedWorkoutRecord, action: PlanAction, candidate: PlanMatchCandidate? = null) {
        if ("planning:write" !in secretStore.appScopes()) return
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val today = LocalDate.now(dashboard?.zone ?: ZoneId.systemDefault())
        val needsDate = action == PlanAction.MOVE || action == PlanAction.DUPLICATE
        var date = maxOf(today, plan.date)
        val dateFormat = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault())
        val dateButton = Button(this).apply {
            text = date.format(dateFormat)
            setOnClickListener {
                DatePickerDialog(this@MainActivity, { _, year, month, day ->
                    date = LocalDate.of(year, month + 1, day)
                    text = date.format(dateFormat)
                }, date.year, date.monthValue - 1, date.dayOfMonth).show()
            }
        }
        val feedback = body("").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
            addView(body(plan.title))
            when {
                needsDate -> {
                    addView(body("Choose a date today or later."))
                    addView(dateButton)
                }
                action == PlanAction.MATCH -> candidate?.let { addView(body(matchCandidateLabel(it))) }
                action == PlanAction.UNMATCH -> addView(body("The recorded workout is kept and the plan returns to Planned."))
                action == PlanAction.DELETE -> addView(body("This permanently deletes the plan. Any recorded workout is kept."))
            }
            addView(feedback)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(action.label)
            .setView(form)
            .setNegativeButton("Back") { _, _ ->
                if (action == PlanAction.MATCH) showPlanMatchCandidates(plan) else loadPlannedWorkoutDetails(plan.id)
            }
            .setPositiveButton(action.label, null)
            .create()
        dialog.setOnShowListener {
            val submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val back = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
            submit.setOnClickListener {
                if (needsDate && (date < today || (action == PlanAction.MOVE && date == plan.date))) {
                    feedback.text = if (date < today) "Choose today or a future date." else "Choose a different date."
                    return@setOnClickListener
                }
                submit.isEnabled = false
                back.isEnabled = false
                dateButton.isEnabled = false
                dialog.setCancelable(false)
                feedback.text = "Saving…"
                lifecycleScope.launch {
                    val route = "planned-workouts/${plan.id}"
                    try {
                        when (action) {
                            PlanAction.MOVE -> appApi.postJson(site, token, "$route/move", """{"date":"$date"}""")
                            PlanAction.DUPLICATE -> appApi.postJson(site, token, "$route/duplicate", """{"planned_date":"$date"}""")
                            PlanAction.MATCH -> appApi.patchJson(site, token, "$route/completed-workout", """{"workout_id":${requireNotNull(candidate).id}}""")
                            PlanAction.UNMATCH -> appApi.patchJson(site, token, "$route/completed-workout", """{"workout_id":null}""")
                            PlanAction.DELETE -> appApi.delete(site, token, route)
                            PlanAction.SKIP -> appApi.patchJson(site, token, "$route/status", """{"status":"skipped"}""")
                            PlanAction.CANCEL -> appApi.patchJson(site, token, "$route/status", """{"status":"cancelled"}""")
                            PlanAction.RESTORE -> appApi.patchJson(site, token, "$route/status", """{"status":"planned"}""")
                        }
                        dialog.dismiss()
                        if (!isCurrentConnection(site, token)) return@launch
                        if (needsDate) selectedCalendarDate = date
                        finishPlannedWorkoutChange(action.success)
                        android.widget.Toast.makeText(this@MainActivity, action.success, android.widget.Toast.LENGTH_SHORT).show()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: AppApiNetworkException) {
                        feedback.text = "Could not confirm the change. Check the calendar before trying again."
                    } catch (failure: AppApiRequestException) {
                        feedback.text = when (failure.status) {
                            403 -> "Swim Log denied planning write access."
                            404 -> "Swim Log could not find or change this plan. Refresh the calendar."
                            409 -> "This workout may already be matched. Refresh the calendar and choose again."
                            else -> "Swim Log could not apply this change. Refresh the calendar and try again."
                        }
                    } finally {
                        if (dialog.isShowing) {
                            submit.isEnabled = true
                            back.isEnabled = true
                            dateButton.isEnabled = true
                            dialog.setCancelable(true)
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun finishPlannedWorkoutChange(message: String) {
        statusText = message
        val range = CalendarDateRanges.visible(calendarCursor(), calendarMonthMode, configuredWeekStart)
        loadCalendar(range, force = true)
        loadDashboard(force = true)
        if (currentTab == Tab.CALENDAR) renderCalendar()
    }

    private fun manualHealthSection(date: LocalDate): View = card().apply {
        addView(title("Health measurements"))
        if (!secretStore.hasManualHealthScope()) {
            addView(body("Add blood pressure, heart rate, or weight readings taken outside Health Connect."))
            addView(actionButton("Enable manual health entries") { startAuthorizationForScope("health:write") })
            return@apply
        }
        val readings = manualHealthReadings.filter { it.date == date }
            .sortedBy { it.localTime?.toLocalTime() }
        if (manualHealthRange != null && manualHealthRange != CalendarDateRanges.visible(calendarCursor(), calendarMonthMode, configuredWeekStart)) {
            addView(body("Loading saved manual readings…"))
        } else if (manualHealthLoading && manualHealthRange == null) {
            addView(body("Loading saved manual readings…"))
        } else if (manualHealthError != null && manualHealthRange == null) {
            addView(body(manualHealthError.orEmpty()))
        } else if (readings.isEmpty()) {
            addView(body(if (manualHealthLoading) "Loading saved manual readings…" else "No manual readings for this day."))
        } else {
            readings.forEach { reading ->
                val time = reading.localTime?.format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()))
                addView(body(listOfNotNull(formatManualHealthReading(reading), time).joinToString(" · ")).apply {
                    setPadding(0, dp(5), 0, dp(5))
                })
            }
        }
        if (manualHealthError != null && manualHealthRange == null) {
            addView(actionButton("Retry manual readings") {
                manualHealthError = null
                manualHealthRange = null
                loadManualHealthMeasurements(CalendarDateRanges.visible(calendarCursor(), calendarMonthMode, configuredWeekStart), force = true)
            })
        }
        addView(actionButton("Add measurement") { chooseManualHealthCategory(date) })
    }

    private fun formatManualHealthReading(reading: ManualHealthReading): String {
        fun value(key: String): Double? = reading.values[key]?.value
        return when (reading.category) {
            "blood_pressure" -> {
                val systolic = value("systolic")?.toInt() ?: return "Blood pressure"
                val diastolic = value("diastolic")?.toInt() ?: return "Blood pressure"
                "$systolic/$diastolic mmHg"
            }
            "heart_rate" -> "${value("bpm")?.toInt() ?: return "Heart rate"} bpm"
            "weight" -> {
                val kg = value("weight") ?: return "Weight"
                val unit = dashboard?.units?.weight ?: "lb"
                val displayed = if (unit == "lb") kg * 2.2046226218 else kg
                "${"%.1f".format(Locale.getDefault(), displayed)} $unit"
            }
            else -> "Health measurement"
        }
    }

    private fun chooseManualHealthCategory(date: LocalDate) {
        val labels = arrayOf("Blood pressure", "Heart rate", "Weight")
        val categories = arrayOf("blood_pressure", "heart_rate", "weight")
        AlertDialog.Builder(this)
            .setTitle("Add health measurement")
            .setItems(labels) { _, index -> showManualHealthForm(categories[index], date) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showManualHealthForm(category: String, selectedDate: LocalDate) {
        var date = selectedDate
        var time = java.time.LocalTime.now().withSecond(0).withNano(0)
        val zone = ZoneId.systemDefault()
        val dateButton = Button(this)
        val timeButton = Button(this)
        fun updateDateButton() { dateButton.text = date.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault())) }
        fun updateTimeButton() { timeButton.text = time.format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())) }
        updateDateButton(); updateTimeButton()
        dateButton.setOnClickListener {
            DatePickerDialog(this, { _, year, month, day -> date = LocalDate.of(year, month + 1, day); updateDateButton() }, date.year, date.monthValue - 1, date.dayOfMonth).show()
        }
        timeButton.setOnClickListener {
            TimePickerDialog(this, { _, hour, minute -> time = java.time.LocalTime.of(hour, minute); updateTimeButton() }, time.hour, time.minute, false).show()
        }

        val weightUnit = dashboard?.units?.weight?.takeIf { it == "kg" || it == "lb" } ?: "lb"
        val weightInput = EditText(this).apply {
            hint = "Weight ($weightUnit)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            isSingleLine = true
        }
        val systolicInput = EditText(this).apply { hint = "Systolic (mmHg)"; inputType = InputType.TYPE_CLASS_NUMBER; isSingleLine = true }
        val diastolicInput = EditText(this).apply { hint = "Diastolic (mmHg)"; inputType = InputType.TYPE_CLASS_NUMBER; isSingleLine = true }
        val heartRateInput = EditText(this).apply { hint = "Heart rate (bpm)"; inputType = InputType.TYPE_CLASS_NUMBER; isSingleLine = true }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(body("Date and local time"))
            addView(horizontal { addView(dateButton, LinearLayout.LayoutParams(0, -2, 1f)); addView(timeButton, LinearLayout.LayoutParams(0, -2, 1f)) })
            when (category) {
                "blood_pressure" -> { addView(systolicInput); addView(diastolicInput) }
                "heart_rate" -> addView(heartRateInput)
                else -> addView(weightInput)
            }
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(form) }
        val label = when (category) { "blood_pressure" -> "Blood pressure"; "heart_rate" -> "Heart rate"; else -> "Weight" }
        val dialog = AlertDialog.Builder(this).setTitle(label).setView(scroll)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val draft = when (category) {
                    "blood_pressure" -> ManualHealthDraft(category, date, time, systolic = systolicInput.text.toString(), diastolic = diastolicInput.text.toString())
                    "heart_rate" -> ManualHealthDraft(category, date, time, value = heartRateInput.text.toString())
                    else -> ManualHealthDraft(category, date, time, value = weightInput.text.toString(), unit = weightUnit)
                }
                val request = runCatching { ManualHealthScreenModels.requestJson(draft, zone) }.getOrElse { failure ->
                    val message = failure.message ?: "Check the measurement and try again."
                    when (category) {
                        "blood_pressure" -> (if (systolicInput.text.isNullOrBlank() || systolicInput.text.toString().toIntOrNull() == null) systolicInput else diastolicInput).error = message
                        "heart_rate" -> heartRateInput.error = message
                        else -> weightInput.error = message
                    }
                    return@setOnClickListener
                }
                dialog.dismiss()
                saveManualHealthMeasurement(request)
            }
        }
        dialog.show()
    }

    private fun saveManualHealthMeasurement(requestJson: String) {
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        lifecycleScope.launch {
            statusText = "Saving manual health measurement…"
            refreshCurrentScreen()
            try {
                val response = appApi.postJson(site, token, "app/manual-health-measurements", requestJson)
                if (!ManualHealthScreenModels.responseIsSaved(response)) throw AppApiRequestException()
                statusText = "Manual health measurement saved."
                refreshCurrentScreen()
                manualHealthRange = null
                manualHealthFetchedAt = 0L
                val range = CalendarDateRanges.visible(calendarCursor(), calendarMonthMode, configuredWeekStart)
                loadManualHealthMeasurements(range, force = true)
            } catch (_: Exception) {
                statusText = "Could not save the manual health measurement. Check your connection and try again."
                refreshCurrentScreen()
            }
        }
    }

    private fun loadManualHealthMeasurements(range: CalendarDateRange, force: Boolean = false) {
        if (!secretStore.hasManualHealthScope() || manualHealthLoading) return
        if (!force && manualHealthRange == range && System.currentTimeMillis() - manualHealthFetchedAt < 5 * 60 * 1000L) return
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val requestId = ++manualHealthRequestId
        manualHealthLoading = true
        manualHealthError = null
        lifecycleScope.launch {
            try {
                val raw = appApi.get(site, token, "app/manual-health-measurements?start=${range.start}&end=${range.endInclusive}")
                val readings = ManualHealthScreenModels.parseReadings(raw) ?: throw AppApiRequestException()
                if (requestId != manualHealthRequestId || !isCurrentConnection(site, token)) return@launch
                manualHealthReadings = readings
                manualHealthRange = range
                manualHealthFetchedAt = System.currentTimeMillis()
            } catch (_: Exception) {
                if (requestId == manualHealthRequestId && isCurrentConnection(site, token)) {
                    manualHealthError = "Could not load manual readings. Try again while online."
                    manualHealthRange = null
                }
            } finally {
                if (requestId == manualHealthRequestId) {
                    manualHealthLoading = false
                    if (currentTab == Tab.CALENDAR) renderCalendar()
                }
            }
        }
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
            Tab.ANALYTICS to ("Analytics" to R.drawable.ic_nav_analytics),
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

    private fun addTrainingVolumePeriodSelector(container: LinearLayout) {
        val options = (1..24).toList()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(5)) }
        row.addView(TextView(this).apply { text = "Training volume period"; textSize = 14f; setTextColor(TEXT) }, LinearLayout.LayoutParams(0, -2, 1f))
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, options.map { "$it months" })
            isEnabled = secretStore.isAppToken() && dashboard != null && !updatingSettings
            setSelection((trainingVolumeMonths - 1).coerceIn(0, options.lastIndex))
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val months = options.getOrNull(position) ?: return
                    if (!updatingSettings && months != trainingVolumeMonths) {
                        savePreferences(mapOf("training_volume_months" to months), wrapInUnits = false)
                    }
                }
            }
        }
        row.addView(spinner, LinearLayout.LayoutParams(dp(150), -2))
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
            (currentTab == Tab.GOALS && goalsLoading) ||
            (currentTab == Tab.ANALYTICS && (analyticsLoading || trainingVolumeLoading || trainingTrendsLoading || poolPerformanceLoading)) ||
            ((currentTab == Tab.EVENTS || currentTab == Tab.HOME) && eventLoading)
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
            Tab.ANALYTICS -> renderAnalytics()
            Tab.EVENTS -> renderEvents()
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
        if (currentTab == Tab.SETTINGS) loadSyncHealth()
    }

    private fun refreshVisibleData() {
        if (currentTab == Tab.ANALYTICS) {
            loadPersonalBests(analyticsCourse ?: dashboard?.units?.swimCourse?.takeIf { it == "m" || it == "yd" } ?: "m", force = true)
            loadTrainingVolume(force = true)
            loadTrainingTrends(force = true)
            loadPoolPerformance(force = true)
            updateRefreshIndicator()
            return
        }
        if (currentTab == Tab.EVENTS || currentTab == Tab.HOME) loadEvents(force = true)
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
        if (currentTab == Tab.SETTINGS) loadSyncHealth(force = true)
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

    private fun clearSyncHealth() {
        syncHealthRequestId++
        syncHealth = null
        syncHealthLoading = false
        syncHealthError = null
        syncHealthFetchedAt = 0L
    }

    private fun loadSyncHealth(force: Boolean = false) {
        if (!cachePrimed || !secretStore.isAppToken()) return
        if (syncHealthLoading) {
            if (!force) return
            syncHealthRequestId++
            syncHealthLoading = false
        }
        if (!force && (syncHealthError != null ||
                (syncHealthFetchedAt > 0 && CachePolicy.isFresh(syncHealthFetchedAt, System.currentTimeMillis())))
        ) return
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val requestId = ++syncHealthRequestId
        syncHealthLoading = true
        syncHealthError = null
        lifecycleScope.launch {
            try {
                val report = SyncHealthParser.parse(appApi.get(site, token, "sync/health"))
                    ?: throw IllegalStateException("Invalid sync health response")
                if (requestId != syncHealthRequestId || !isCurrentConnection(site, token)) return@launch
                syncHealth = report
                syncHealthFetchedAt = System.currentTimeMillis()
            } catch (failure: AppApiRequestException) {
                if (requestId == syncHealthRequestId && isCurrentConnection(site, token)) {
                    syncHealthError = if (failure.status == 401 || failure.status == 403) {
                        "Server sync health is not available for this account connection."
                    } else {
                        "Could not load server sync health. Try again."
                    }
                }
            } catch (_: Exception) {
                if (requestId == syncHealthRequestId && isCurrentConnection(site, token)) {
                    syncHealthError = "Could not load server sync health. Check your connection and try again."
                }
            } finally {
                if (requestId == syncHealthRequestId) {
                    syncHealthLoading = false
                    if (currentTab == Tab.SETTINGS) renderSettings()
                }
            }
        }
    }

    private fun loadCalendar(range: CalendarDateRange, force: Boolean = false) {
        if (!cachePrimed || (!force && calendarLoadingRange == range)) return
        if (!force && calendarDataRange == range && CachePolicy.isFresh(calendarFetchedAt, System.currentTimeMillis())) return
        val month = CalendarDateRanges.monthForGrid(range)
        val requestLand = landActivitiesAvailable
        val landQuery = if (requestLand) "&include_land=1" else ""
        val site = secretStore.endpoint() ?: return
        val token = secretStore.token() ?: return
        val partition = cachePartition ?: secretStore.ensureCachePartition().also { cachePartition = it }
        val requestId = ++calendarRequestId
        val cacheKey = CachePolicy.calendarKey(partition, range) + if (requestLand) ":land" else ""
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
                            if ((month == null || cachedData.monthTotals != null) &&
                                CachePolicy.isFresh(cached.savedAtMillis, System.currentTimeMillis())) return@launch
                        }
                    }
                }

                val zone = dashboard?.zone ?: ZoneId.systemDefault()
                val raw = appApi.get(site, token, "calendar?start=${range.start}&end=${range.endInclusive}$landQuery")
                var result = CalendarResponseParser.parse(raw, zone)
                if (requestLand && !result.includesLand) {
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
                if (month != null && requestId == calendarRequestId && isCurrentConnection(site, token)) {
                    val previous = calendarData?.takeIf { calendarDataRange == range }?.monthTotals
                    val totals = try {
                        val monthly = appApi.get(site, token, "calendar?start=${month.atDay(1)}&end=${month.atEndOfMonth()}$landQuery")
                        CalendarResponseParser.monthTotals(monthly, month)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    result = result.copy(monthTotals = totals)
                    // Keep saved totals visible on a failed refresh without overwriting the stored snapshot later.
                    if (totals == null && previous != null && requestId == calendarRequestId && isCurrentConnection(site, token)) {
                        calendarData = result.copy(monthTotals = previous)
                        calendarError = "Monthly refresh failed. Showing saved totals."
                        statusText = calendarError.orEmpty()
                        refreshFailed = true
                        return@launch
                    }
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
        if (!cachePrimed || (dashboardLoading && !force)) return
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
                val savedTrainingVolumeMonths = me["preferences"]?.jsonObject?.get("training_volume_months")
                    ?.toString()?.trim('"')?.toIntOrNull()?.takeIf { it in 1..24 } ?: 3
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
                trainingVolumeMonths = savedTrainingVolumeMonths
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

    private fun startAuthorization(incremental: Boolean) = startAuthorizationForScope(if (incremental) "health_connect:write" else null)

    private fun startAuthorizationForScope(incrementalScope: String?) {
        val savedSite = secretStore.endpoint()
        if (savedSite == null) {
            if (incrementalScope != null) {
                statusText = "Connect your Swim Log account first."
                refreshCurrentScreen()
            } else promptForSite()
            return
        }
        try {
            val site = savedSite
            if (incrementalScope != null && !secretStore.isAppToken()) {
                statusText = "Connect your Swim Log account first."
                refreshCurrentScreen()
                return
            }
            val request = AppApiAuthorizationProtocol.createRequestForScope(site, incrementalScope)
            secretStore.saveAuthorizationAttemptForScope(request.pending.state, request.pending.verifier, incrementalScope)
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(request.url)))
            statusText = when (incrementalScope) {
                "health_connect:write" -> "Approve Health Connect upload in your browser to keep this account connection."
                "health:write" -> "Approve manual health entries in your browser to keep this account connection."
                "location:read" -> "Approve precise workout route access for Health Connect export."
                else -> "Sign in to Swim Log in your browser and authorize the app."
            }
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
                val incrementalScope = secretStore.authorizationIncrementalScope()
                val verifier = pending.second
                val currentToken = if (incrementalScope != null) secretStore.token() else null
                secretStore.clearAuthorizationAttempt()
                lifecycleScope.launch {
                    statusText = "Completing secure Swim Log connection…"
                    refreshCurrentScreen()
                    try {
                        val site = secretStore.endpoint() ?: throw AppApiRequestException()
                        val grant = appApi.exchange(site, callback.value, verifier, currentToken)
                        if (incrementalScope != null && (grant.token != currentToken || incrementalScope !in grant.scopes)) throw AppApiRequestException()
                        if (incrementalScope == null) {
                            clearSyncHealth()
                            manualHealthReadings = emptyList()
                            manualHealthRange = null
                            manualHealthFetchedAt = 0L
                            manualHealthError = null
                            manualHealthRequestId++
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
                            goalEditId = null
                            uploadLocationsRequestId++
                            uploadLocations = emptyList()
                            uploadLocationsLoading = false
                            uploadLocationsLoaded = false
                            selectedUploadLocationId = null
                            selectedUploadLocationName = null
                            landActivitiesAvailable = false
                        }
                        secretStore.saveAppToken(grant.token, grant.scopes)
                        if (incrementalScope == "health_connect:write") {
                            clearSyncHealth()
                            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(HC_ENABLED, true).apply()
                            statusText = "Health Connect upload is authorized. Choose Android read permissions next."
                            loadSyncHealth(force = true)
                            requestReadPermissions()
                        } else if (incrementalScope == "health:write") {
                            manualHealthReadings = emptyList()
                            manualHealthRange = null
                            manualHealthFetchedAt = 0L
                            statusText = "Manual health entries are authorized."
                        } else if (incrementalScope == "location:read") {
                            HealthConnectExportWorker.enqueuePending(this@MainActivity)
                            statusText = "Swim Log route access is authorized. Retrying pending workout routes."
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
            syncHealthFetchedAt = 0L
            syncHealthError = null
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
                syncHealthFetchedAt = 0L
                loadSyncHealth(force = true)
                refreshCurrentScreen()
            } else {
                statusText = "Health Connect sync is off."
                syncHealthFetchedAt = 0L
                loadSyncHealth(force = true)
                refreshCurrentScreen()
            }
            return
        }
        if (!secretStore.isAppToken()) { startAuthorization(incremental = false); return }
        if (!secretStore.hasHealthConnectScope()) { startAuthorization(incremental = true); return }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(HC_ENABLED, true).apply()
        requestReadPermissions()
    }

    private fun setHealthConnectExportEnabled(enabled: Boolean) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (!enabled) {
            pendingHealthConnectExportSetup = false
            pendingOptionalExportPermissionRecovery = false
            prefs.edit().putBoolean(HC_EXPORT_ENABLED, false).apply()
            HealthConnectExportWorker.cancel(this)
            statusText = "Sending Swim Log workouts to Health Connect is off."
            refreshCurrentScreen()
            return
        }
        if (!secretStore.isAppToken()) {
            statusText = "Connect to Swim Log before sending workouts to Health Connect."
            refreshCurrentScreen()
            return
        }
        lifecycleScope.launch {
            val sdk = HealthConnectClient.getSdkStatus(this@MainActivity, PROVIDER_PACKAGE)
            if (sdk != HealthConnectClient.SDK_AVAILABLE) {
                statusText = "Health Connect is unavailable. Install or update it, then try again."
                refreshCurrentScreen()
                return@launch
            }
            val client = HealthConnectClient.getOrCreate(this@MainActivity)
            val granted = client.permissionController.getGrantedPermissions()
            if (granted.containsAll(exportRequiredPermissions) && granted.containsAll(exportDataPermissions)) {
                if (HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted) enableHealthConnectExport()
                else {
                    pendingHealthConnectExportSetup = true
                    requestBackgroundPermission()
                }
            } else exportPermissionLauncher.launch(exportDataPermissions - granted)
        }
    }

    private fun requestOptionalExportPermissions() {
        if (!healthConnectExportEnabled()) return
        lifecycleScope.launch {
            val sdk = HealthConnectClient.getSdkStatus(this@MainActivity, PROVIDER_PACKAGE)
            if (sdk != HealthConnectClient.SDK_AVAILABLE) {
                statusText = "Health Connect is unavailable. Pending optional workout details will remain queued."
                refreshCurrentScreen()
                return@launch
            }
            val client = HealthConnectClient.getOrCreate(this@MainActivity)
            val granted = client.permissionController.getGrantedPermissions()
            val missing = exportDataPermissions - granted
            if (missing.isNotEmpty()) {
                pendingOptionalExportPermissionRecovery = true
                exportPermissionLauncher.launch(missing)
            } else if (HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND !in granted) {
                pendingOptionalExportPermissionRecovery = true
                requestBackgroundPermission()
            } else {
                HealthConnectExportWorker.enqueuePending(this@MainActivity)
                statusText = "Retrying pending Health Connect workout details."
                refreshCurrentScreen()
            }
        }
    }

    private fun exportStatusLabel(value: String): String = when (value) {
        HealthConnectExportStateStore.CHECKING -> "Checking source and permissions"
        HealthConnectExportStateStore.EXPORTED -> "Sent"
        HealthConnectExportStateStore.WAITING_PERMISSION -> "Waiting for Health Connect permission"
        HealthConnectExportStateStore.SWIMLOG_PERMISSION_REQUIRED -> "Swim Log route access needed"
        HealthConnectExportStateStore.NOT_AVAILABLE -> "Not available in source workout"
        HealthConnectExportStateStore.DUPLICATE -> "Skipped: matching workout already exists"
        HealthConnectExportStateStore.HEALTH_CONNECT_SOURCE -> "Skipped: originally from Health Connect"
        HealthConnectExportStateStore.RETRYING -> "Retry scheduled"
        HealthConnectExportStateStore.FAILED -> "Needs retry"
        else -> "Not checked"
    }

    private fun enableHealthConnectExport() {
        pendingHealthConnectExportSetup = false
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(HC_EXPORT_ENABLED, true).apply()
        HealthConnectExportWorker.schedule(this)
        HealthConnectExportWorker.enqueueRecent(this)
        statusText = "Swim Log workouts will be sent to Health Connect. You can choose a prior date range below."
        refreshCurrentScreen()
    }

    private fun selectHealthConnectExportRange() {
        val today = LocalDate.now()
        val first = today.minusMonths(1)
        DatePickerDialog(this, { _, year, month, day ->
            val start = LocalDate.of(year, month + 1, day)
            DatePickerDialog(this, { _, endYear, endMonth, endDay ->
                val end = LocalDate.of(endYear, endMonth + 1, endDay)
                if (end.isBefore(start)) {
                    statusText = "Choose an end date on or after the start date."
                } else {
                    HealthConnectExportWorker.enqueueRange(this, start.toString(), end.toString())
                    statusText = "Sending Swim Log workouts from $start through $end to Health Connect."
                }
                refreshCurrentScreen()
            }, today.year, today.monthValue - 1, today.dayOfMonth).apply {
                datePicker.maxDate = System.currentTimeMillis()
                setTitle("Choose the last workout date")
            }.show()
        }, first.year, first.monthValue - 1, first.dayOfMonth).apply {
            datePicker.maxDate = System.currentTimeMillis()
            setTitle("Choose the first workout date")
        }.show()
    }

    private fun healthConnectExportEnabled(): Boolean =
        getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(HC_EXPORT_ENABLED, false)

    private fun revokeManualHealthAccess() {
        AlertDialog.Builder(this)
            .setTitle("Turn off manual health entries?")
            .setMessage("The app will no longer be able to save or view manually entered readings. Existing readings remain stored privately in Swim Log.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Turn off") { _, _ ->
                val token = secretStore.token()
                val site = secretStore.endpoint()
                if (token == null || site == null) return@setPositiveButton
                lifecycleScope.launch {
                    statusText = "Removing manual health access…"
                    refreshCurrentScreen()
                    try {
                        appApi.revokeManualHealthAccess(site, token)
                        secretStore.saveAppToken(token, secretStore.appScopes() - "health:write")
                        manualHealthReadings = emptyList()
                        manualHealthRange = null
                        manualHealthFetchedAt = 0L
                        manualHealthError = null
                        manualHealthRequestId++
                        statusText = "Manual health entries are off. Existing readings remain in Swim Log."
                    } catch (_: Exception) {
                        statusText = "Could not remove manual health access. Try again while online."
                    }
                    refreshCurrentScreen()
                }
            }
            .show()
    }

    private fun disconnectAccount() {
        clearSyncHealth()
        HealthConnectExportWorker.reset(this)
        analyticsRequestId++
        analyticsQuery = null
        analyticsData = null
        analyticsCourse = null
        analyticsStroke = null
        analyticsDistance = null
        analyticsPeriod = "current"
        analyticsHistoricalAgeGroup = null
        analyticsLoading = false
        analyticsError = false
        calendarClipboard = null
        eventRows = null
        eventAccount = null
        eventRequestId++
        eventLoading = false
        eventFailure = false
        eventFetchedAt = 0L
        secretStore.clearToken()
        secretStore.clearEndpoint()
        manualHealthReadings = emptyList()
        manualHealthRange = null
        manualHealthFetchedAt = 0L
        manualHealthError = null
        manualHealthRequestId++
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
        goalEditId = null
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
            if (secretStore.isAppToken()) loadSyncHealth(force = true)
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

    private fun saveUnits(changes: Map<String, Any>) = savePreferences(changes, wrapInUnits = true)

    private fun savePreferences(changes: Map<String, Any>, wrapInUnits: Boolean) {
        val token = secretStore.token() ?: return
        val site = secretStore.endpoint() ?: return
        val partition = cachePartition ?: secretStore.ensureCachePartition().also { cachePartition = it }
        val payload = Json.encodeToString(kotlinx.serialization.json.buildJsonObject {
            val preferenceObject = kotlinx.serialization.json.buildJsonObject {
                changes.forEach { (key, value) -> when (value) {
                    is String -> put(key, kotlinx.serialization.json.JsonPrimitive(value))
                    is Boolean -> put(key, kotlinx.serialization.json.JsonPrimitive(value))
                    is Int -> put(key, kotlinx.serialization.json.JsonPrimitive(value))
                } }
            }
            if (wrapInUnits) put("units", preferenceObject) else preferenceObject.forEach { (key, value) -> put(key, value) }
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
                if (!wrapInUnits) {
                    val preferences = Json.parseToJsonElement(response).jsonObject["preferences"]?.jsonObject
                    trainingVolumeMonths = preferences?.get("training_volume_months")?.toString()?.trim('"')
                        ?.toIntOrNull()?.takeIf { it in 1..24 } ?: trainingVolumeMonths
                }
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
                statusText = "Preferences saved."
                refreshFailed = false
            } catch (_: Exception) { statusText = "Could not save preferences. Check your connection and try again." }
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

    private enum class Tab { HOME, CALENDAR, WORKOUTS, SETTINGS, UPLOAD, GOALS, EVENTS, ANALYTICS }
    companion object {
        private const val PROVIDER_PACKAGE = "com.google.android.apps.healthdata"
        private const val PREFS = "client_settings"
        private const val HC_ENABLED = "health_connect_sync_enabled"
        private const val HC_BACKGROUND = "health_connect_background_enabled"
        private const val HC_EXPORT_ENABLED = "health_connect_export_enabled"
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
