package com.tt.notebook

import android.os.Bundle
import android.content.Intent
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.*
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class GarminHealthActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var report: TextView
    private lateinit var refresh: Button
    private val permissions = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(SleepSessionRecord::class)
    )
    private val request = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { load() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20 * resources.displayMetrics.density).toInt()
            setPadding(p,p,p,p)
        }
        layout.addView(TextView(this).apply { text = "Garmin Health"; textSize = 26f })
        layout.addView(TextView(this).apply {
            text = "Последние 7 завершённых календарных дней. Только данные Garmin Connect. Чтение на телефоне; данные не отправляются в сеть."
            textSize = 16f
        })
        layout.addView(Button(this).apply {
            text = "Разрешить чтение"
            setOnClickListener {
                if (HealthConnectClient.getSdkStatus(this@GarminHealthActivity) == HealthConnectClient.SDK_AVAILABLE) {
                    request.launch(permissions)
                } else report.text = "Health Connect недоступен. Проверь системные настройки и обновления Android."
            }
        })
        refresh = Button(this).apply { text = "Обновить отчёт"; setOnClickListener { load() } }
        layout.addView(refresh)
        report = TextView(this).apply { textSize = 16f; setTextIsSelectable(true) }
        layout.addView(report)
        layout.addView(Button(this).apply { text = "Назад"; setOnClickListener { finish() } })
        setContentView(ScrollView(this).apply { addView(layout) })
        load()
    }

    private fun load() {
        if (!::report.isInitialized || !refresh.isEnabled) return
        refresh.isEnabled = false
        report.text = "Читаю данные..."
        scope.launch {
            try {
                if (HealthConnectClient.getSdkStatus(this@GarminHealthActivity) != HealthConnectClient.SDK_AVAILABLE) {
                    report.text = "Health Connect недоступен на этом устройстве."
                    return@launch
                }
                val client = HealthConnectClient.getOrCreate(this@GarminHealthActivity)
                val granted = client.permissionController.getGrantedPermissions()
                val metrics = mutableSetOf<AggregateMetric<*>>()
                if (HealthPermission.getReadPermission(StepsRecord::class) in granted) metrics.add(StepsRecord.COUNT_TOTAL)
                if (HealthPermission.getReadPermission(HeartRateRecord::class) in granted) metrics.add(HeartRateRecord.BPM_AVG)
                if (HealthPermission.getReadPermission(SleepSessionRecord::class) in granted) metrics.add(SleepSessionRecord.SLEEP_DURATION_TOTAL)
                if (metrics.isEmpty()) {
                    report.text = "Разрешения не выданы. Нажми «Разрешить чтение»."
                    return@launch
                }
                val zone = ZoneId.systemDefault()
                val today = LocalDate.now(zone)
                val formatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
                val lines = mutableListOf<String>()
                var dataDays = 0
                for (offset in 1L..7L) {
                    val day = today.minusDays(offset)
                    val result = client.aggregate(AggregateRequest(
                        metrics = metrics,
                        timeRangeFilter = TimeRangeFilter.between(day.atStartOfDay(zone).toInstant(), day.plusDays(1).atStartOfDay(zone).toInstant()),
                        dataOriginFilter = setOf(DataOrigin("com.garmin.android.apps.connectmobile"))
                    ))
                    val steps = result[StepsRecord.COUNT_TOTAL]
                    val pulse = result[HeartRateRecord.BPM_AVG]
                    val sleep = result[SleepSessionRecord.SLEEP_DURATION_TOTAL]?.toMinutes()
                    if (steps != null || pulse != null || sleep != null) dataDays++
                    lines += day.format(formatter) + "\nШаги: " + (steps?.toString() ?: "—") +
                        "\nСредний пульс: " + (pulse?.let { "$it уд/мин" } ?: "—") +
                        "\nСессии сна: " + (sleep?.let { "${it/60} ч ${it%60} мин" } ?: "—")
                }
                report.text = "Дни с данными: $dataDays из 7.\n— нет данных или разрешения. Сон разделён по календарным суткам. Средний пульс не является пульсом покоя.\n\n" +
                    lines.joinToString("\n\n") + if (dataDays == 0) "\n\nСинхронизируй Garmin Connect и проверь передачу в Health Connect." else ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report.text = "Не удалось прочитать данные. Проверь разрешения и повтори. (" + e.javaClass.simpleName + ")"
            } finally { refresh.isEnabled = true }
        }
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

class HealthPrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32,32,32,32) }
        layout.addView(TextView(this).apply {
            textSize = 17f
            text = "AI Notebook читает шаги, пульс и сессии сна из Health Connect только для отображения локального отчёта. Модуль не сохраняет эти сведения, не отправляет их в сеть и не записывает данные в Health Connect. Разрешения можно отозвать в системных настройках Health Connect."
        })
        layout.addView(Button(this).apply { text = "Закрыть"; setOnClickListener { finish() } })
        setContentView(layout)
    }
}
