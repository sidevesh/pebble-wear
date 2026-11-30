package org.pebbleos.phone

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.*
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.work.*
import com.google.android.gms.wearable.*
import kotlinx.coroutines.tasks.await
import org.pebbleos.bridge.SleepTotals
import java.time.*
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

object HealthSync {
    private fun allowedSource(context: Context, source: String): Boolean =
        source.isNotBlank() && source != context.packageName && source != PebbleRegistrationService.PEBBLE_PACKAGE

    fun selectedSource(context: Context): String? =
        context.getSharedPreferences("bridge", 0).getString("source", null)
            ?.takeIf { allowedSource(context, it) }

    @Synchronized private fun revision(context:Context):Long {
        val prefs=context.getSharedPreferences("bridge",0)
        val value=maxOf(System.currentTimeMillis(),prefs.getLong("healthRevision",0)+1)
        prefs.edit().putLong("healthRevision",value).commit();return value
    }
    val permissions = setOf(HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(BasalMetabolicRateRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class))
    private suspend fun <T:Record> eachRecord(context:Context,type:kotlin.reflect.KClass<T>,source:String?=null,consume:(T)->Unit) {
        val client=HealthConnectClient.getOrCreate(context)
        var token:String?=null
        do {
            val page=client.readRecords(ReadRecordsRequest(type,TimeRangeFilter.after(Instant.now().minusSeconds(31L*86400)),
                dataOriginFilter=source?.let { setOf(DataOrigin(it)) } ?: emptySet(),pageToken=token))
            for(record in page.records) consume(record)
            token=page.pageToken
        }while(token!=null)
    }
    private suspend fun <T:Record> records(context:Context,type:kotlin.reflect.KClass<T>,source:String):List<T> {
        val result=mutableListOf<T>(); eachRecord(context,type,source) { result+=it }; return result
    }
    suspend fun sources(context: Context): List<String> {
        val granted = HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()
        val origins = mutableSetOf<String>()
        suspend fun <T : Record> include(type: kotlin.reflect.KClass<T>) {
            if (HealthPermission.getReadPermission(type) in granted)
                eachRecord(context,type) { origins += it.metadata.dataOrigin.packageName }
        }
        include(SleepSessionRecord::class); include(ActiveCaloriesBurnedRecord::class); include(BasalMetabolicRateRecord::class)
        include(ExerciseSessionRecord::class); include(StepsRecord::class); include(DistanceRecord::class); include(HeartRateRecord::class)
        return origins.filter { allowedSource(context, it) }.sorted()
    }
    suspend fun sync(context:Context,urgent:Boolean):String=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { syncInBackground(context,urgent) }
    private suspend fun syncInBackground(context: Context, urgent: Boolean): String {
        check(HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE) { "Install or update Health Connect" }
        val client = HealthConnectClient.getOrCreate(context)
        val granted = client.permissionController.getGrantedPermissions()
        reconcile(context,granted)
        if (granted.none { it in permissions }) { clear(context); return "Health access removed; imported watch data cleared." }
        val prefs = context.getSharedPreferences("bridge", 0)
        val source = selectedSource(context) ?: run {
            val previous = prefs.getString("source", null)
            if (previous != null && !allowedSource(context, previous)) {
                clear(context)
                if (prefs.getString("source", null) == previous) prefs.edit().remove("source").apply()
            }
            return "Choose a health data source in Pebble Wear."
        }
        val synced=revision(context)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val values = LongArray(300) { -1 }
        val observed = LongArray(300)
        val now = Instant.now().epochSecond
        val days = ArrayList((0..29).map { today.minusDays(it.toLong()).toString() })
        val sleepAllowed = HealthPermission.getReadPermission(SleepSessionRecord::class) in granted
        val sleeping = (if (sleepAllowed) records(context, SleepSessionRecord::class, source) else emptyList())
            .groupBy { it.endTime.atZone(zone).toLocalDate() }
        for ((day, sessions) in sleeping) {
            val index = java.time.temporal.ChronoUnit.DAYS.between(day, today).toInt()
            if (index !in 0..29) continue
            val spans = sessions.flatMap { record -> record.stages.filter {
                it.stage in setOf(SleepSessionRecord.STAGE_TYPE_SLEEPING, SleepSessionRecord.STAGE_TYPE_LIGHT,
                    SleepSessionRecord.STAGE_TYPE_DEEP, SleepSessionRecord.STAGE_TYPE_REM)
            }.map { SleepTotals.Span(it.startTime.toEpochMilli(), it.endTime.toEpochMilli()) } }
            if (spans.isNotEmpty()) { values[index * 10 + 4] = SleepTotals.seconds(spans); observed[index * 10 + 4] = now }
        }
        val active = ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL
        val basal = BasalMetabolicRateRecord.BASAL_CALORIES_TOTAL
        val energyMetrics = buildSet {
            if (HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class) in granted) add(active)
            if (HealthPermission.getReadPermission(BasalMetabolicRateRecord::class) in granted) add(basal)
        }
        val energy = if (energyMetrics.isEmpty()) emptyList() else client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(
            energyMetrics, TimeRangeFilter.between(today.minusDays(29).atStartOfDay(), LocalDateTime.now(zone)),
            Period.ofDays(1), setOf(DataOrigin(source))))
        for (day in energy) {
            val index = java.time.temporal.ChronoUnit.DAYS.between(day.startTime.toLocalDate(), today).toInt()
            if (index !in 0..29) continue
            day.result[active]?.let { values[index * 10 + 2] = it.inKilocalories.roundToLong(); observed[index * 10 + 2] = now }
            day.result[basal]?.let { values[index * 10 + 3] = it.inKilocalories.roundToLong(); observed[index * 10 + 3] = now }
        }
        val intervals = SleepTotals.merge(sleeping.values.flatten().flatMap { record -> record.stages.filter {
            it.stage in setOf(SleepSessionRecord.STAGE_TYPE_SLEEPING, SleepSessionRecord.STAGE_TYPE_LIGHT,
                SleepSessionRecord.STAGE_TYPE_DEEP, SleepSessionRecord.STAGE_TYPE_REM)
        }.map { SleepTotals.Span(it.startTime.toEpochMilli(), it.endTime.toEpochMilli()) } })
            .filter { it.endMillis() <= System.currentTimeMillis() && it.endMillis()-it.startMillis() <= 86400000 }
            .takeLast(256).flatMap { listOf(it.startMillis()/1000, it.endMillis()/1000) }.toLongArray()
        val workoutAllowed=HealthPermission.getReadPermission(ExerciseSessionRecord::class) in granted
        val workouts=(if(workoutAllowed) records(context,ExerciseSessionRecord::class,source) else emptyList())
            .filter { it.endTime<=Instant.now() }
            .sortedBy { it.endTime }.takeLast(256).flatMap { record ->
                val type=when(record.exerciseType) {
                    ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> 5L
                    ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> 6L
                    else -> 0L
                }
                if(type==0L || record.endTime.epochSecond-record.startTime.epochSecond>86400) emptyList()
                else listOf(record.startTime.epochSecond,record.endTime.epochSecond,type)
            }.toLongArray()
        val dailyMetrics=buildSet {
            if(HealthPermission.getReadPermission(StepsRecord::class) in granted) add(StepsRecord.COUNT_TOTAL)
            if(HealthPermission.getReadPermission(DistanceRecord::class) in granted) add(DistanceRecord.DISTANCE_TOTAL)
        }
        if(dailyMetrics.isNotEmpty()) for(day in client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(
            dailyMetrics,TimeRangeFilter.between(today.minusDays(29).atStartOfDay(),LocalDateTime.now(zone)),Period.ofDays(1),setOf(DataOrigin(source))))) {
            val index=java.time.temporal.ChronoUnit.DAYS.between(day.startTime.toLocalDate(),today).toInt()
            if(index !in 0..29) continue
            day.result[StepsRecord.COUNT_TOTAL]?.let { values[index*10]=it; observed[index*10]=now }
            day.result[DistanceRecord.DISTANCE_TOTAL]?.let { values[index*10+1]=it.inMeters.roundToLong(); observed[index*10+1]=now }
        }
        val heartAllowed=HealthPermission.getReadPermission(HeartRateRecord::class) in granted
        val history=sortedMapOf<Long,Pair<Long,Long>>()
        if(heartAllowed) eachRecord(context,HeartRateRecord::class,source) { record ->
            for(sample in record.samples) {
                val minute=Math.floorDiv(sample.time.epochSecond,60)*60
                if(sample.beatsPerMinute !in 1..255 || sample.time>Instant.now() || sample.time<Instant.now().minusSeconds(30L*86400)) continue
                if((history[minute]?.first ?: 0)<=sample.time.epochSecond) history[minute]=sample.time.epochSecond to sample.beatsPerMinute
            }
        }
        val heart=history.entries.toList().takeLast(43200).flatMap { listOf(it.key,it.value.second) }.toLongArray()
        val stepsAllowed=HealthPermission.getReadPermission(StepsRecord::class) in granted
        val stepIntervals=org.pebbleos.bridge.StepIntervals.Builder()
        if(stepsAllowed) eachRecord(context,StepsRecord::class,source) { record ->
            if(record.endTime<=Instant.now() && record.startTime>=Instant.now().minusSeconds(30L*86400))stepIntervals.add(record.startTime.toEpochMilli(),record.endTime.toEpochMilli(),record.count)
        }
        val measuredSteps=stepIntervals.build()
        if (selectedSource(context) != source) return "The health data source changed. Sync again to import its records."
        val request = PutDataMapRequest.create("/pebble/health/v3")
        request.dataMap.apply {
            putLong("schema", 3);
            putBoolean("stepsAllowed",stepsAllowed);putAsset("steps",Asset.createFromBytes(org.pebbleos.bridge.StepIntervals.encode(measuredSteps)))
            putBoolean("workoutsAllowed",workoutAllowed); putLongArray("workouts",workouts)
            putBoolean("heartAllowed",heartAllowed); putAsset("heart",Asset.createFromBytes(org.pebbleos.bridge.HistoryCodec.encode(heart)))
            putBoolean("sleepAllowed", sleepAllowed); putLongArray("sleep",intervals); putString("source", source); putString("zone", zone.id)
            putStringArrayList("days", days); putLongArray("values", values); putLongArray("observed", observed)
            putLong("synced", synced)
        }
        val item = request.asPutDataRequest()
        if (urgent) item.setUrgent()
        Wearable.getDataClient(context).putDataItem(item).await()
        return "Health history is ready to sync to your watch."
    }
    suspend fun clear(context: Context) {
        val request=PutDataMapRequest.create("/pebble/health/v3")
        request.dataMap.apply { putLong("schema",3);putBoolean("clear",true);putLong("synced",revision(context)) }
        Wearable.getDataClient(context).putDataItem(request.asPutDataRequest().setUrgent()).await()
        Wearable.getDataClient(context).deleteDataItems(android.net.Uri.parse("wear://*/pebble/health/v2"),DataClient.FILTER_LITERAL).await()
    }
    suspend fun reconcile(context: Context, granted: Set<String>) {
        val prefs = context.getSharedPreferences("bridge",0)
        val prior = prefs.getStringSet("healthGrants",emptySet()) ?: emptySet()
        if ((prior intersect permissions).any { it !in granted }) clear(context)
        prefs.edit().putStringSet("healthGrants",granted).apply()
    }
    fun schedule(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("health-sync", ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<HealthSyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build())
    }
}

class HealthSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        return try {
            val client = HealthConnectClient.getOrCreate(applicationContext)
            val granted = client.permissionController.getGrantedPermissions()
            HealthSync.reconcile(applicationContext,granted)
            if ("android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND" !in granted) return Result.success()
            HealthSync.sync(applicationContext, false); Result.success()
        } catch (_: SecurityException) { Result.success() }
          catch (_: Exception) { Result.retry() }
    }
}
