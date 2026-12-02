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
    private lateinit var charts: LinearLayout
    private data class Day(val date: LocalDate, val steps: Long?, val pulse: Long?, val sleep: Long?)
    private fun display(value: Double, unit: String): String =
        if (unit == "мин") {
            val m = kotlin.math.round(value).toLong()
            "${m/60} ч ${m%60} мин"
        } else "${kotlin.math.round(value).toLong()} $unit"

    private fun section(title: String, unit: String, days: List<Day>, metric: (Day) -> Long?) {
        val recent = days.take(7).reversed()
        val previous = days.drop(7)
        val currentValues = recent.mapNotNull(metric)
        val previousValues = previous.mapNotNull(metric)
        fun text(value: String, size: Float) = TextView(this).apply { text = value; textSize = size }
        charts.addView(text(title, 21f).apply { setPadding(0,24,0,8) })
        if (currentValues.isEmpty()) {
            charts.addView(text("Нет данных за последние 7 дней", 15f))
            return
        }
        val avg = currentValues.average()
        charts.addView(text("Среднее за дни с данными: " + display(avg, unit) + " · ${currentValues.size}/7", 16f))
        if (currentValues.size >= 4 && previousValues.size >= 4) {
            val old = previousValues.average()
            val delta = avg-old
            val sign = if (delta > 0) "+" else if (delta < 0) "−" else ""
            charts.addView(text("Предыдущая неделя: " + display(old,unit) + " · ${previousValues.size}/7. Изменение: " + sign + display(kotlin.math.abs(delta),unit), 15f))
        } else charts.addView(text("Недостаточно данных для сравнения недель (нужно минимум 4 дня в каждой).", 14f))
        val max = (currentValues.maxOrNull() ?: 1L).coerceAtLeast(1L)
        val fmt = DateTimeFormatter.ofPattern("dd.MM")
        for (day in recent) {
            val value = metric(day)
            charts.addView(text(day.date.format(fmt) + "  ·  " + (value?.let { display(it.toDouble(),unit) } ?: "нет данных"), 15f))
            if (value != null) {
                val bar = ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
                    this.max = 1000
                    progress = (value.toDouble()/max.toDouble()*1000).toInt().coerceIn(0,1000)
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                charts.addView(bar,LinearLayout.LayoutParams(-1,(12*resources.displayMetrics.density).toInt()))
            }
        }
    }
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
            text = "Последние 7 завершённых календарных дней и сравнение с предшествующими 7 днями. Только данные Garmin Connect. Чтение на телефоне; данные не отправляются в сеть."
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
        charts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        layout.addView(charts)
        layout.addView(Button(this).apply { text = "Назад"; setOnClickListener { finish() } })
        setContentView(ScrollView(this).apply { addView(layout) })
        load()
    }

    private fun load() {
        if (!::report.isInitialized || !refresh.isEnabled) return
        refresh.isEnabled = false
        charts.removeAllViews()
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
                val days = mutableListOf<Day>()
                for (offset in 1L..14L) {
                    val day = today.minusDays(offset)
                    val result = client.aggregate(AggregateRequest(
                        metrics = metrics,
                        timeRangeFilter = TimeRangeFilter.between(day.atStartOfDay(zone).toInstant(), day.plusDays(1).atStartOfDay(zone).toInstant()),
                        dataOriginFilter = setOf(DataOrigin("com.garmin.android.apps.connectmobile"))
                    ))
                    val steps = result[StepsRecord.COUNT_TOTAL]
                    val pulse = result[HeartRateRecord.BPM_AVG]
                    val sleep = result[SleepSessionRecord.SLEEP_DURATION_TOTAL]?.toMinutes()
                    days += Day(day, steps, pulse, sleep)
                }
                val dataDays = days.take(7).count { it.steps != null || it.pulse != null || it.sleep != null }
                report.text = "Дни с данными: $dataDays из 7.\nСон разделён по календарным суткам. Средний пульс не является пульсом покоя. Графики показывают измеренные значения, а не медицинскую оценку." +
                    if (dataDays == 0) "\nСинхронизируй Garmin Connect и проверь передачу в Health Connect." else ""
                section("Активность", "шагов", days) { it.steps }
                section("Средний пульс за сутки", "уд/мин", days) { it.pulse }
                section("Сессии сна", "мин", days) { it.sleep }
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
