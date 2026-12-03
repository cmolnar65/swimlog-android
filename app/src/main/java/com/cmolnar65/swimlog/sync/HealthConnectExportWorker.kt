package com.cmolnar65.swimlog.sync

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseLap
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Energy
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.Constraints
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cmolnar65.swimlog.account.AppApiClient
import com.cmolnar65.swimlog.account.AppApiRequestException
import com.cmolnar65.swimlog.security.SecretStore
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Writes swimmer-owned plugin workouts to Health Connect. It never imports Health Connect records. */
class HealthConnectExportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            val store = SecretStore(applicationContext)
            val site = store.endpoint() ?: return Result.success()
            val token = store.token() ?: return Result.success()
            val accountKey = store.workoutUploadAccountKey() ?: return Result.success()
            if (!store.isAppToken() || !applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(EXPORT_ENABLED, false)) return Result.success()
            val client = HealthConnectClient.getOrCreate(applicationContext)
            val granted = client.permissionController.getGrantedPermissions()
            // Keep this WorkRequest enqueued while permission is missing. In particular, a
            // one-time historical range export cannot be reconstructed from the change cursor.
            if (!granted.containsAll(HealthConnectExportPermissions.required)) return Result.retry()
            if (HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND !in granted) return Result.retry()
            val api = AppApiClient()
            val locationReadAllowed = "location:read" in store.appScopes()
            val pendingRetry = exportPending(api, client, site, token, accountKey, granted, locationReadAllowed)
            if (inputData.getBoolean(INPUT_PENDING_ONLY, false)) return if (pendingRetry) Result.retry() else Result.success()
            val inputId = inputData.getLong(INPUT_WORKOUT_ID, 0L)
            when {
                inputId > 0 -> exportOne(api, client, site, token, accountKey, inputId, granted, locationReadAllowed)
                inputData.getString(INPUT_DATE_FROM) != null -> exportRange(api, client, site, token, accountKey, granted, locationReadAllowed)
                else -> exportChanges(api, client, site, token, accountKey, granted, locationReadAllowed)
            }
            if (pendingRetry) Result.retry() else Result.success()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private suspend fun exportRange(api: AppApiClient, hc: HealthConnectClient, site: String, token: String, accountKey: String, granted: Set<String>, locationReadAllowed: Boolean) {
        val from = inputData.getString(INPUT_DATE_FROM) ?: return
        val to = inputData.getString(INPUT_DATE_TO) ?: return
        val datePattern = Regex("\\d{4}-\\d{2}-\\d{2}")
        require(datePattern.matches(from) && datePattern.matches(to) && from <= to)
        var page = 1
        do {
            val root = api.get(site, token, "workouts?include_land=1&date_from=$from&date_to=$to&per_page=100&page=$page").rootObject()
            val rows = root.array("workouts")
            for (summary in rows.objects()) {
                val id = summary.long("id") ?: continue
                if (summary.string("source_type") == "health_connect") continue
                exportOne(api, hc, site, token, accountKey, id, granted, locationReadAllowed)
            }
            val pages = root.long("pages")?.toInt() ?: page
            page++
        } while (page <= pages && !isStopped)
    }

    private suspend fun exportChanges(api: AppApiClient, hc: HealthConnectClient, site: String, token: String, accountKey: String, granted: Set<String>, locationReadAllowed: Boolean) {
        val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var cursor: String = prefs.getString(CURSOR_TIME, null) ?: Instant.now().minusSeconds(30).toString()
        var afterId = prefs.getLong(CURSOR_ID, 0L)
        if (prefs.getString(CURSOR_TIME, null) == null) {
            // Starting cursor covers new/updated workouts; older records are sent through the explicit range picker.
            afterId = 0L
            prefs.edit().putString(CURSOR_TIME, cursor).putLong(CURSOR_ID, afterId).apply()
        }
        repeat(50) {
            if (isStopped) return
            val cursorText = Instant.parse(cursor).let { UTC_CURSOR.format(it) }
            val path = "health-connect/export-workouts?updated_after=${encode(cursorText)}&after_id=$afterId&limit=100"
            val root = api.get(site, token, path).rootObject()
            val rows = root.array("workouts")
            if (rows.isEmpty()) {
                cursor = Instant.now().toString()
                afterId = 0L
                prefs.edit().putString(CURSOR_TIME, cursor).putLong(CURSOR_ID, afterId).apply()
                return
            }
            for (summary in rows.objects()) {
                val id = summary.long("id") ?: continue
                if (summary.string("source_type") != "health_connect") exportOne(api, hc, site, token, accountKey, id, granted, locationReadAllowed)
                val changed = summary.string("updated_at_gmt")?.let(::parseUtcServerTime) ?: continue
                afterId = id
                cursor = changed.toString()
                prefs.edit().putString(CURSOR_TIME, cursor).putLong(CURSOR_ID, afterId).apply()
            }
            if (rows.size < 100) return
        }
    }

    private suspend fun exportPending(api: AppApiClient, hc: HealthConnectClient, site: String, token: String, accountKey: String, granted: Set<String>, locationReadAllowed: Boolean): Boolean {
        var needsRetry = false
        for (id in HealthConnectExportStateStore.pendingIds(applicationContext, accountKey, granted, locationReadAllowed)) {
            if (isStopped) return needsRetry
            try {
                exportOne(api, hc, site, token, accountKey, id, granted, locationReadAllowed)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                needsRetry = true
            }
        }
        return needsRetry
    }

    private suspend fun exportOne(api: AppApiClient, hc: HealthConnectClient, site: String, token: String, accountKey: String, id: Long, granted: Set<String>, locationReadAllowed: Boolean) {
        val detail = api.get(site, token, "workouts/$id").rootObject()
        val label = listOfNotNull(detail.string("workout_type")?.replace('_', ' '), detail.string("workout_start")).joinToString(" · ").ifBlank { "Workout #$id" }
        var status = HealthConnectExportStateStore.Status(
            workoutId = id,
            accountKey = accountKey,
            label = label,
            updatedAt = System.currentTimeMillis(),
            workout = HealthConnectExportStateStore.CHECKING,
            heartRate = HealthConnectExportStateStore.CHECKING,
            calories = HealthConnectExportStateStore.CHECKING,
            route = HealthConnectExportStateStore.CHECKING,
        )
        fun saveStatus() = HealthConnectExportStateStore.save(applicationContext, status.copy(updatedAt = System.currentTimeMillis()))
        saveStatus()
        if (detail.string("source_type") == "health_connect") {
            status = status.copy(
                workout = HealthConnectExportStateStore.HEALTH_CONNECT_SOURCE,
                heartRate = HealthConnectExportStateStore.HEALTH_CONNECT_SOURCE,
                calories = HealthConnectExportStateStore.HEALTH_CONNECT_SOURCE,
                route = HealthConnectExportStateStore.HEALTH_CONNECT_SOURCE,
            )
            saveStatus()
            return
        }
        val type = when (detail.string("workout_type")) {
            "pool" -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL
            "open_water" -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER
            "running" -> if (detail.string("activity_environment") == "indoor") ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL else ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
            "walking" -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING
            "cycling" -> if (detail.string("activity_environment") == "indoor") ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY else ExerciseSessionRecord.EXERCISE_TYPE_BIKING
            "hiking" -> ExerciseSessionRecord.EXERCISE_TYPE_HIKING
            "indoor_rowing" -> ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE
            else -> {
                status = status.copy(
                    workout = HealthConnectExportStateStore.NOT_AVAILABLE,
                    heartRate = HealthConnectExportStateStore.NOT_AVAILABLE,
                    calories = HealthConnectExportStateStore.NOT_AVAILABLE,
                    route = HealthConnectExportStateStore.NOT_AVAILABLE,
                )
                saveStatus()
                return
            }
        }
        val start = detail.string("workout_start_gmt")?.let(::parseUtcServerTime)
            ?: detail.string("workout_start")?.let(::parseLocalServerTime) ?: run {
                status = status.copy(workout = HealthConnectExportStateStore.NOT_AVAILABLE, heartRate = HealthConnectExportStateStore.NOT_AVAILABLE, calories = HealthConnectExportStateStore.NOT_AVAILABLE, route = HealthConnectExportStateStore.NOT_AVAILABLE)
                saveStatus()
                return
            }
        val end = detail.string("workout_end_gmt")?.let(::parseUtcServerTime)
            ?: detail.string("workout_end")?.let(::parseLocalServerTime)
            ?: detail.long("elapsed_time_ms")?.takeIf { it > 0 }?.let(start::plusMillis)
            ?: run {
                status = status.copy(workout = HealthConnectExportStateStore.NOT_AVAILABLE, heartRate = HealthConnectExportStateStore.NOT_AVAILABLE, calories = HealthConnectExportStateStore.NOT_AVAILABLE, route = HealthConnectExportStateStore.NOT_AVAILABLE)
                saveStatus()
                return
            }
        if (!end.isAfter(start)) {
            status = status.copy(workout = HealthConnectExportStateStore.NOT_AVAILABLE, heartRate = HealthConnectExportStateStore.NOT_AVAILABLE, calories = HealthConnectExportStateStore.NOT_AVAILABLE, route = HealthConnectExportStateStore.NOT_AVAILABLE)
            saveStatus()
            return
        }
        val startZoneOffset = workoutZoneOffset(detail, "workout_start_offset_seconds", "workout_start", start)
        val endZoneOffset = workoutZoneOffset(detail, "workout_end_offset_seconds", "workout_end", end) ?: startZoneOffset
        val distanceM = detail.double("total_distance_m")?.takeIf { it > 0.0 }
        if (alreadyPresentFromAnotherApp(hc, start, end, distanceM, type)) {
            status = status.copy(
                workout = HealthConnectExportStateStore.DUPLICATE,
                heartRate = HealthConnectExportStateStore.DUPLICATE,
                calories = HealthConnectExportStateStore.DUPLICATE,
                route = HealthConnectExportStateStore.DUPLICATE,
            )
            saveStatus()
            return
        }
        val swimDetails = if (type == ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL ||
            type == ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER
        ) swimDetails(detail, start, end) else SwimDetails(emptyList(), emptyList())
        val recordId = detail.long("id") ?: id
        val identity = MessageDigest.getInstance("SHA-256").digest("$accountKey/$recordId".toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val stable = "sl-$identity"
        val sourceUpdateVersion = detail.string("updated_at_gmt")
            ?.let { runCatching { parseUtcServerTime(it).toEpochMilli() }.getOrNull() }
            ?.coerceIn(0L, (Long.MAX_VALUE - 1L) / 2L) ?: 0L
        val version = sourceUpdateVersion * 2L
        val device = sourceDevice(
            manufacturer = detail.string("device_manufacturer"),
            model = detail.string("device_model"),
        )
        val routeCapable = type != ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL
        val routeLoad = if (routeCapable && locationReadAllowed) {
            loadExerciseRoute(api, site, token, id, start, end)
        } else {
            ExerciseRouteLoad(route = null, swimLogPermissionRequired = routeCapable && !locationReadAllowed)
        }
        val exerciseRoute = routeLoad.route
        val heartRateRecord = loadHeartRateRecord(api, site, token, id, start, end, startZoneOffset, endZoneOffset, detail.string("source_type"), "$stable-heart-rate", device, version)
        val totalCalories = detail.double("total_calories_kcal")?.takeIf { it > 0.0 && it <= 1_000_000.0 }
        val routePermissionGranted = HealthConnectExportPermissions.WRITE_EXERCISE_ROUTE in granted
        val heartRatePermissionGranted = HealthConnectExportPermissions.WRITE_HEART_RATE in granted
        val caloriesPermissionGranted = HealthConnectExportPermissions.WRITE_TOTAL_CALORIES in granted
        status = status.copy(
            heartRate = when {
                heartRateRecord == null -> HealthConnectExportStateStore.NOT_AVAILABLE
                !heartRatePermissionGranted -> HealthConnectExportStateStore.WAITING_PERMISSION
                else -> HealthConnectExportStateStore.RETRYING
            },
            calories = when {
                totalCalories == null -> HealthConnectExportStateStore.NOT_AVAILABLE
                !caloriesPermissionGranted -> HealthConnectExportStateStore.WAITING_PERMISSION
                else -> HealthConnectExportStateStore.RETRYING
            },
            route = when {
                !routeCapable -> HealthConnectExportStateStore.NOT_AVAILABLE
                routeLoad.swimLogPermissionRequired -> HealthConnectExportStateStore.SWIMLOG_PERMISSION_REQUIRED
                exerciseRoute == null -> HealthConnectExportStateStore.NOT_AVAILABLE
                !routePermissionGranted -> HealthConnectExportStateStore.WAITING_PERMISSION
                else -> HealthConnectExportStateStore.RETRYING
            },
        )
        saveStatus()
        val metadata = sourceMetadata(detail.string("source_type"), "$stable-session", device, version)
        val session = ExerciseSessionRecord(
            metadata = metadata,
            startTime = start,
            startZoneOffset = startZoneOffset,
            endTime = end,
            endZoneOffset = endZoneOffset,
            exerciseType = type,
            segments = swimDetails.segments,
            laps = swimDetails.laps,
            exerciseRoute = null,
        )
        val records = mutableListOf<androidx.health.connect.client.records.Record>(session)
        if (distanceM != null) records += DistanceRecord(
            metadata = sourceMetadata(detail.string("source_type"), "$stable-distance", device, version),
            startTime = start,
            startZoneOffset = startZoneOffset,
            endTime = end,
            endZoneOffset = endZoneOffset,
            distance = Length.meters(distanceM),
        )
        try {
            hc.insertRecords(records)
            status = status.copy(workout = HealthConnectExportStateStore.EXPORTED)
            saveStatus()
        } catch (failure: Exception) {
            status = status.copy(workout = HealthConnectExportStateStore.RETRYING)
            saveStatus()
            throw failure
        }
        if (exerciseRoute != null && routePermissionGranted) {
            try {
                val routedSession = ExerciseSessionRecord(
                    metadata = sourceMetadata(detail.string("source_type"), "$stable-session", device, version + 1L),
                    startTime = start,
                    startZoneOffset = startZoneOffset,
                    endTime = end,
                    endZoneOffset = endZoneOffset,
                    exerciseType = type,
                    segments = swimDetails.segments,
                    laps = swimDetails.laps,
                    exerciseRoute = exerciseRoute,
                )
                hc.insertRecords(listOf(routedSession))
                status = status.copy(route = HealthConnectExportStateStore.EXPORTED)
                saveStatus()
            } catch (failure: Exception) {
                status = status.copy(route = HealthConnectExportStateStore.RETRYING)
                saveStatus()
                throw failure
            }
        }
        if (heartRateRecord != null && heartRatePermissionGranted) {
            try {
                hc.insertRecords(listOf(heartRateRecord))
                status = status.copy(heartRate = HealthConnectExportStateStore.EXPORTED)
                saveStatus()
            } catch (failure: Exception) {
                status = status.copy(heartRate = HealthConnectExportStateStore.RETRYING)
                saveStatus()
                throw failure
            }
        }
        if (totalCalories != null && caloriesPermissionGranted) {
            val caloriesRecord = TotalCaloriesBurnedRecord(
                startTime = start,
                startZoneOffset = startZoneOffset,
                endTime = end,
                endZoneOffset = endZoneOffset,
                energy = Energy.kilocalories(totalCalories),
                metadata = sourceMetadata(detail.string("source_type"), "$stable-total-calories", device, version),
            )
            try {
                hc.insertRecords(listOf(caloriesRecord))
                status = status.copy(calories = HealthConnectExportStateStore.EXPORTED)
                saveStatus()
            } catch (failure: Exception) {
                status = status.copy(calories = HealthConnectExportStateStore.RETRYING)
                saveStatus()
                throw failure
            }
        }
    }

    private suspend fun loadHeartRateRecord(
        api: AppApiClient,
        site: String,
        token: String,
        id: Long,
        start: Instant,
        end: Instant,
        startZoneOffset: ZoneOffset?,
        endZoneOffset: ZoneOffset?,
        sourceType: String?,
        clientRecordId: String,
        device: Device?,
        version: Long,
    ): HeartRateRecord? {
        val root = optionalEndpoint(api, site, token, "workouts/$id/heart-rate-samples") ?: return null
        val samples = root.array("samples").mapNotNull { raw ->
            val sample = runCatching { raw.jsonObject }.getOrNull() ?: return@mapNotNull null
            val time = sample.string("time_utc")?.let { runCatching { parseUtcServerTime(it) }.getOrNull() } ?: return@mapNotNull null
            val bpm = sample.long("beats_per_minute")?.takeIf { it in 1L..300L } ?: return@mapNotNull null
            if (time < start || time > end) return@mapNotNull null
            HeartRateRecord.Sample(time = time, beatsPerMinute = bpm)
        }.distinctBy { it.time }.sortedBy { it.time }
        if (samples.isEmpty()) return null
        return HeartRateRecord(
            startTime = start,
            startZoneOffset = startZoneOffset,
            endTime = end,
            endZoneOffset = endZoneOffset,
            samples = samples,
            metadata = sourceMetadata(sourceType, clientRecordId, device, version),
        )
    }

    private suspend fun loadExerciseRoute(
        api: AppApiClient,
        site: String,
        token: String,
        id: Long,
        start: Instant,
        end: Instant,
    ): ExerciseRouteLoad {
        val root = try {
            api.get(site, token, "workouts/$id/route").rootObject()
        } catch (failure: AppApiRequestException) {
            if (failure.status == 401 || failure.status == 403) return ExerciseRouteLoad(null, swimLogPermissionRequired = true)
            if (failure.status == 404) return ExerciseRouteLoad(null, swimLogPermissionRequired = false)
            throw failure
        }
        val locations = root.array("points").mapNotNull { raw ->
            val point = runCatching { raw.jsonObject }.getOrNull() ?: return@mapNotNull null
            val time = point.string("time_utc")?.let { runCatching { parseUtcServerTime(it) }.getOrNull() } ?: return@mapNotNull null
            val latitude = point.double("latitude")?.takeIf { it in -90.0..90.0 } ?: return@mapNotNull null
            val longitude = point.double("longitude")?.takeIf { it in -180.0..180.0 } ?: return@mapNotNull null
            if (time < start || time > end) return@mapNotNull null
            val altitude = point.double("altitude_m")?.takeIf { it.isFinite() && it in -1000.0..10000.0 }
            val horizontalAccuracy = point.double("horizontal_accuracy_m")?.takeIf { it.isFinite() && it in 0.0..10000.0 }
            val verticalAccuracy = point.double("vertical_accuracy_m")?.takeIf { it.isFinite() && it in 0.0..10000.0 }
            ExerciseRoute.Location(
                time = time,
                latitude = latitude,
                longitude = longitude,
                altitude = altitude?.let(Length::meters),
                horizontalAccuracy = horizontalAccuracy?.let(Length::meters),
                verticalAccuracy = verticalAccuracy?.let(Length::meters),
            )
        }.distinctBy { it.time }.sortedBy { it.time }
        return ExerciseRouteLoad(locations.takeIf { it.size >= 2 }?.let(::ExerciseRoute), swimLogPermissionRequired = false)
    }

    private suspend fun optionalEndpoint(api: AppApiClient, site: String, token: String, path: String): JsonObject? = try {
        api.get(site, token, path).rootObject()
    } catch (failure: AppApiRequestException) {
        if (failure.status in setOf(401, 403, 404)) null else throw failure
    }

    /** Maps timed pool lengths (preferred) or source laps into Health Connect session laps/stroke segments. */
    private fun swimDetails(detail: JsonObject, sessionStart: Instant, sessionEnd: Instant): SwimDetails {
        val workoutStartLocal = detail.string("workout_start")?.let { runCatching { parseLocalServerTime(it) }.getOrNull() }
        val lengths = detail.array("lengths").objects()
        val laps = detail.array("laps").objects()
        val lengthParts = timedParts(lengths, sessionStart, sessionEnd, workoutStartLocal, isLength = true)
        val parts = if (lengthParts.isNotEmpty()) lengthParts else timedParts(laps, sessionStart, sessionEnd, workoutStartLocal, isLength = false)
        return SwimDetails(
            laps = parts.map { part ->
                ExerciseLap(
                    startTime = part.start,
                    endTime = part.end,
                    length = part.distanceM?.takeIf { it > 0.0 }?.let { Length.meters(it) },
                )
            },
            segments = parts.mapNotNull { part ->
                part.strokeType?.let { ExerciseSegment(startTime = part.start, endTime = part.end, segmentType = it) }
            },
        )
    }

    private fun timedParts(
        rows: List<JsonObject>,
        sessionStart: Instant,
        sessionEnd: Instant,
        workoutStartLocal: Instant?,
        isLength: Boolean,
    ): List<TimedSwimPart> {
        var sequentialOffsetMs = 0L
        var sequentialOffsetKnown = true
        val parts = mutableListOf<TimedSwimPart>()
        rows.withIndex().sortedBy { (index, row) -> row.long("sequence_no") ?: index.toLong() }.forEach { (_, row) ->
            val explicitOffsetMs = row.long("start_offset_ms")?.takeIf { it >= 0L }
                ?: row.string("start_time")?.let { value ->
                    val rowStart = runCatching { parseLocalServerTime(value) }.getOrNull()
                    if (rowStart != null && workoutStartLocal != null) rowStart.toEpochMilli() - workoutStartLocal.toEpochMilli() else null
                }?.takeIf { it >= 0L }
            val offsetMs = explicitOffsetMs ?: sequentialOffsetMs.takeIf { sequentialOffsetKnown }
            val durationMs = row.long("elapsed_time_ms")?.takeIf { it > 0L }
            val kind = row.string("length_type")?.lowercase()
            val isRest = kind == "rest" || (isLength && row.double("distance_m") == 0.0)
            if (!isRest && offsetMs != null && durationMs != null) {
                val partStart = sessionStart.plusMillis(offsetMs)
                val partEnd = partStart.plusMillis(durationMs)
                if (partStart >= sessionStart && partEnd <= sessionEnd && partEnd.isAfter(partStart)) {
                    val distance = row.double("distance_m")?.takeIf { it > 0.0 }
                    parts += TimedSwimPart(partStart, partEnd, distance, strokeSegment(row.string("stroke")))
                }
            }
            if (offsetMs != null && durationMs != null) {
                sequentialOffsetMs = offsetMs + durationMs
                sequentialOffsetKnown = true
            } else {
                sequentialOffsetKnown = false
            }
        }
        val nonOverlapping = mutableListOf<TimedSwimPart>()
        for (part in parts.sortedBy { it.start }) {
            if (nonOverlapping.isEmpty() || !part.start.isBefore(nonOverlapping.last().end)) nonOverlapping += part
        }
        return nonOverlapping
    }

    private fun strokeSegment(stroke: String?): Int? = when (stroke?.trim()?.uppercase()) {
        "FR", "FREE", "FREESTYLE" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_FREESTYLE
        "BK", "BACK", "BACKSTROKE" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_BACKSTROKE
        "BR", "BREAST", "BREASTSTROKE" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_BREASTSTROKE
        "BU", "FL", "FLY", "BUTTERFLY" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_BUTTERFLY
        "IM", "MX", "MIXED", "MEDLEY" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_MIXED
        else -> null
    }

    private data class TimedSwimPart(
        val start: Instant,
        val end: Instant,
        val distanceM: Double?,
        val strokeType: Int?,
    )

    private data class SwimDetails(val laps: List<ExerciseLap>, val segments: List<ExerciseSegment>)
    private data class ExerciseRouteLoad(val route: ExerciseRoute?, val swimLogPermissionRequired: Boolean)

    /** Health Connect sets DataOrigin to this app; preserve the source device without claiming we recorded the activity. */
    private fun sourceMetadata(sourceType: String?, clientRecordId: String, sourceDevice: Device?, version: Long): Metadata =
        if (sourceType == "manual") {
            Metadata.manualEntry(clientRecordId = clientRecordId, clientRecordVersion = version, device = sourceDevice)
        } else {
            // FIT, FORM CSV, GPX, TCX, website, and other imported workouts were recorded elsewhere.
            Metadata.unknownRecordingMethod(clientRecordId = clientRecordId, clientRecordVersion = version, device = sourceDevice)
        }

    private fun sourceDevice(manufacturer: String?, model: String?): Device? {
        val cleanManufacturer = manufacturer?.trim()?.take(100)?.takeIf(String::isNotEmpty)
        val cleanModel = model?.trim()?.take(100)?.takeIf(String::isNotEmpty)
        if (cleanManufacturer == null && cleanModel == null) return null
        val identity = listOfNotNull(cleanManufacturer, cleanModel).joinToString(" ").lowercase()
        val type = when {
            "chest strap" in identity || "hrm-" in identity -> Device.TYPE_CHEST_STRAP
            "goggle" in identity || "form" == cleanManufacturer?.lowercase() || "form swim" in identity -> Device.TYPE_UNKNOWN
            "watch" in identity || listOf("fenix", "forerunner", "enduro", "vivoactive", "vívoactive", "instinct", "venu").any(identity::contains) -> Device.TYPE_WATCH
            "phone" in identity || "iphone" in identity || "pixel" in identity -> Device.TYPE_PHONE
            "ring" in identity -> Device.TYPE_RING
            else -> Device.TYPE_UNKNOWN
        }
        return Device(type = type, manufacturer = cleanManufacturer, model = cleanModel)
    }

    private suspend fun alreadyPresentFromAnotherApp(
        hc: HealthConnectClient,
        start: Instant,
        end: Instant,
        distanceM: Double?,
        exerciseType: Int,
    ): Boolean {
        val from = start.minusSeconds(120)
        val to = end.plusSeconds(120)
        val sessions = hc.readRecords(ReadRecordsRequest(ExerciseSessionRecord::class, timeRangeFilter = TimeRangeFilter.between(from, to))).records
        val external = sessions.filter {
            it.metadata.dataOrigin.packageName != applicationContext.packageName &&
                sameActivityFamily(it.exerciseType, exerciseType) &&
                kotlin.math.abs(it.startTime.epochSecond - start.epochSecond) <= 120 &&
                kotlin.math.abs(it.endTime.epochSecond - end.epochSecond) <= maxOf(120L, (end.epochSecond - start.epochSecond) / 10)
        }
        if (external.isEmpty()) return false
        val distances = hc.readRecords(ReadRecordsRequest(DistanceRecord::class, timeRangeFilter = TimeRangeFilter.between(from, to))).records
        return external.any { session ->
            val matchingDistance = distances.filter {
                it.metadata.dataOrigin.packageName == session.metadata.dataOrigin.packageName &&
                    it.startTime >= from && it.endTime <= to &&
                    kotlin.math.abs(it.startTime.epochSecond - session.startTime.epochSecond) <= 120 &&
                    kotlin.math.abs(it.endTime.epochSecond - session.endTime.epochSecond) <= maxOf(120L, (end.epochSecond - start.epochSecond) / 10)
            }.sumOf { it.distance.inMeters }
            distanceM == null || matchingDistance <= 0.0 || kotlin.math.abs(matchingDistance - distanceM) / distanceM <= 0.10
        }
    }

    private fun sameActivityFamily(existing: Int, requested: Int): Boolean {
        if (existing == requested) return true
        val running = setOf(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL)
        val cycling = setOf(ExerciseSessionRecord.EXERCISE_TYPE_BIKING, ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY)
        return (existing in running && requested in running) || (existing in cycling && requested in cycling)
    }

    private fun JsonObject.array(key: String): JsonArray = this[key]?.let { runCatching { it.jsonArray }.getOrNull() } ?: JsonArray(emptyList())
    private fun JsonArray.objects(): List<JsonObject> = mapNotNull { runCatching { it.jsonObject }.getOrNull() }
    private fun JsonObject.long(key: String): Long? = this[key]?.jsonPrimitive?.content?.toLongOrNull()
    private fun JsonObject.double(key: String): Double? = this[key]?.jsonPrimitive?.content?.toDoubleOrNull()
    private fun JsonObject.string(key: String): String? = this[key]?.let { value -> runCatching { value.jsonPrimitive.content }.getOrNull() }
    private fun String.rootObject(): JsonObject {
        val parsed = APP_JSON.parseToJsonElement(this).jsonObject
        return parsed["data"]?.let { runCatching { it.jsonObject }.getOrNull() } ?: parsed
    }

    private fun parseLocalServerTime(value: String): Instant = LocalDateTime.parse(value, SERVER_TIME).atZone(ZoneId.systemDefault()).toInstant()
    private fun parseUtcServerTime(value: String): Instant = LocalDateTime.parse(value, SERVER_TIME).toInstant(ZoneOffset.UTC)
    private fun workoutZoneOffset(detail: JsonObject, offsetField: String, localTimeField: String, instant: Instant): ZoneOffset? {
        val explicitSeconds = detail.long(offsetField)?.takeIf { it in -64_800L..64_800L }?.toInt()
        val seconds = explicitSeconds ?: detail.string(localTimeField)?.let { value ->
            runCatching {
                LocalDateTime.parse(value, SERVER_TIME).toEpochSecond(ZoneOffset.UTC) - instant.epochSecond
            }.getOrNull()?.takeIf { it in -64_800L..64_800L }?.toInt()
        }
        return seconds?.let { runCatching { ZoneOffset.ofTotalSeconds(it) }.getOrNull() }
    }
    private fun encode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    companion object {
        private val APP_JSON = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        private val SERVER_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        private val UTC_CURSOR = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC)
        private const val PREFS = "client_settings"
        private const val EXPORT_ENABLED = "health_connect_export_enabled"
        private const val CURSOR_TIME = "health_connect_export_cursor_time"
        private const val CURSOR_ID = "health_connect_export_cursor_id"
        private const val INPUT_WORKOUT_ID = "workout_id"
        private const val INPUT_DATE_FROM = "date_from"
        private const val INPUT_DATE_TO = "date_to"
        private const val INPUT_PENDING_ONLY = "pending_optional_only"
        private const val EXPORT_PERIODIC = "swimlog-health-connect-export-periodic"
        private const val EXPORT_ON_DEMAND = "swimlog-health-connect-export"
        private const val EXPORT_TAG = "swimlog-health-connect-export"

        fun enqueueWorkout(context: Context, id: Long) {
            val request = OneTimeWorkRequestBuilder<HealthConnectExportWorker>()
                .setInputData(androidx.work.workDataOf(INPUT_WORKOUT_ID to id))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(EXPORT_TAG)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("$EXPORT_ON_DEMAND-$id", ExistingWorkPolicy.KEEP, request)
        }

        fun enqueueRange(context: Context, from: String, to: String) {
            val request = OneTimeWorkRequestBuilder<HealthConnectExportWorker>()
                .setInputData(androidx.work.workDataOf(INPUT_DATE_FROM to from, INPUT_DATE_TO to to))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(EXPORT_TAG)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("$EXPORT_ON_DEMAND-range-$from-$to", ExistingWorkPolicy.REPLACE, request)
        }

        fun enqueueRecent(context: Context) {
            val request = OneTimeWorkRequestBuilder<HealthConnectExportWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(EXPORT_TAG)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("$EXPORT_ON_DEMAND-changes", ExistingWorkPolicy.KEEP, request)
        }

        fun enqueuePending(context: Context) {
            val request = OneTimeWorkRequestBuilder<HealthConnectExportWorker>()
                .setInputData(androidx.work.workDataOf(INPUT_PENDING_ONLY to true))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(EXPORT_TAG)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("$EXPORT_ON_DEMAND-pending", ExistingWorkPolicy.KEEP, request)
        }

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<HealthConnectExportWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(EXPORT_TAG)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(EXPORT_PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelAllWorkByTag(EXPORT_TAG)
        }

        fun reset(context: Context) {
            val accountKey = SecretStore(context).workoutUploadAccountKey()
            cancel(context)
            accountKey?.let { HealthConnectExportStateStore.clearAccount(context, it) }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(EXPORT_ENABLED, false)
                .remove(CURSOR_TIME)
                .remove(CURSOR_ID)
                .apply()
        }
    }
}

object HealthConnectExportPermissions {
    val required = setOf(
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getWritePermission(ExerciseSessionRecord::class),
        HealthPermission.getWritePermission(DistanceRecord::class),
    )
    const val WRITE_HEART_RATE = "android.permission.health.WRITE_HEART_RATE"
    const val WRITE_TOTAL_CALORIES = "android.permission.health.WRITE_TOTAL_CALORIES_BURNED"
    const val WRITE_EXERCISE_ROUTE = "android.permission.health.WRITE_EXERCISE_ROUTE"
    val optional = setOf(
        HealthPermission.getWritePermission(HeartRateRecord::class),
        HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
        WRITE_EXERCISE_ROUTE,
    )
    val requested = required + optional
}
