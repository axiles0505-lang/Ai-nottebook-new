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
    private lateinit var summary: LinearLayout
    private lateinit var period: TextView
    private val bg = android.graphics.Color.parseColor("#101820")
    private val panel = android.graphics.Color.parseColor("#1B2834")
    private val ink = android.graphics.Color.parseColor("#F3F7FB")
    private val muted = android.graphics.Color.parseColor("#AABCCB")
    private val teal = android.graphics.Color.parseColor("#66E0C1")
    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()
    private fun rounded(color: Int, radius: Int = 20) = android.graphics.drawable.GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
    private fun label(value: String, size: Float, color: Int = ink, bold: Boolean = false) =
        TextView(this).apply {
            text = value; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun card(): LinearLayout = column().apply {
        background = rounded(panel); setPadding(dp(18), dp(16), dp(18), dp(16))
        layoutParams = LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(12) }
    }
    private fun action(value: String, primary: Boolean, click: () -> Unit) = Button(this).apply {
        text = value; isAllCaps = false; textSize = 14f
        setTextColor(if(primary) bg else ink)
        backgroundTintList = android.content.res.ColorStateList.valueOf(if(primary) teal else panel)
        minHeight = dp(48); setOnClickListener { click() }
    }
    private fun addSummary(title: String, value: String, detail: String, color: Int) {
        val c = card()
        c.addView(label(title, 14f, muted, true))
        c.addView(label(value, 30f, color, true))
        c.addView(label(detail, 13f, muted))
        summary.addView(c)
    }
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
        val color = when(unit) {
            "мин" -> android.graphics.Color.parseColor("#B4B5FF")
            "уд/мин" -> android.graphics.Color.parseColor("#FF9BA0")
            else -> teal
        }
        val c = card()
        charts.addView(c)
        c.addView(label(title,19f,ink,true))
        if (currentValues.isEmpty()) {
            c.addView(label("Нет данных за последние 7 дней",14f,muted))
            return
        }
        val avg = currentValues.average()
        c.addView(label(display(avg,unit),28f,color,true))
        c.addView(label("Среднее по дням с данными · ${currentValues.size}/7",13f,muted))
        if(currentValues.size >= 4 && previousValues.size >= 4) {
            val old = previousValues.average()
            val delta = avg-old
            val sign = if(delta > 0) "+" else if(delta < 0) "−" else ""
            c.addView(label("К прошлой неделе: "+sign+display(kotlin.math.abs(delta),unit)+" · ранее "+display(old,unit),14f,muted))
        } else c.addView(label("Для сравнения нужно ≥ 4 дня данных в каждой неделе.",13f,muted))
        val max = (currentValues.maxOrNull() ?: 1L).coerceAtLeast(1L)
        val fmt = DateTimeFormatter.ofPattern("dd.MM")
        for(day in recent) {
            val value = metric(day)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(0,dp(9),0,0) }
            row.addView(label(day.date.format(fmt),12f,muted),LinearLayout.LayoutParams(dp(48),-2))
            val track = android.widget.FrameLayout(this).apply { background = rounded(bg,6) }
            if(value != null) {
                val bar = android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
                    this.max = 1000
                    progress = (value.toDouble()/max*1000).toInt().coerceIn(0,1000)
                    progressTintList = android.content.res.ColorStateList.valueOf(color)
                    progressBackgroundTintList = android.content.res.ColorStateList.valueOf(bg)
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                track.addView(bar,android.widget.FrameLayout.LayoutParams(-1,-1))
            }
            row.addView(track,LinearLayout.LayoutParams(0,dp(12),1f))
            val v = label(value?.let { display(it.toDouble(),unit) } ?: "—",12f,ink)
            v.gravity = android.view.Gravity.END
            row.addView(v,LinearLayout.LayoutParams(dp(91),-2))
            c.addView(row)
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
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = 0
        val root = column().apply { setBackgroundColor(bg); fitsSystemWindows = true }
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val layout = column().apply { setPadding(dp(20),dp(20),dp(20),dp(24)) }
        layout.addView(label("AI GARMIN",13f,teal,true))
        layout.addView(label("Health",38f,ink,true))
        layout.addView(label("MARQ Gen 2  ·  Личный обзор",14f,muted))
        period = label("Последние 7 полных дней",14f,muted).apply { setPadding(0,dp(22),0,dp(8)) }
        layout.addView(period)
        val status = card()
        status.addView(label("СИНХРОНИЗАЦИЯ",12f,teal,true))
        report = label("Читаю данные…",14f,ink).apply { setTextIsSelectable(true) }
        status.addView(report)
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(action("Разрешения",false) {
            if(HealthConnectClient.getSdkStatus(this) == HealthConnectClient.SDK_AVAILABLE) request.launch(permissions)
            else report.text = "Health Connect недоступен."
        },LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd = dp(8) })
        refresh = action("Обновить",true) { load() }
        buttons.addView(refresh,LinearLayout.LayoutParams(0,-2,1f))
        status.addView(buttons)
        layout.addView(status)
        layout.addView(label("Последний полный день",20f,ink,true).apply { setPadding(0,dp(8),0,dp(12)) })
        summary = column(); layout.addView(summary)
        layout.addView(label("Динамика за неделю",20f,ink,true).apply { setPadding(0,dp(12),0,dp(12)) })
        charts = column(); layout.addView(charts)
        layout.addView(label("Данные Garmin Connect через Health Connect. Сведения остаются на телефоне. Сон распределён по календарным суткам; средний пульс не является пульсом покоя. Это не медицинская оценка.",13f,muted))
        layout.addView(action("Конфиденциальность",false) { startActivity(Intent(this,HealthPrivacyActivity::class.java)) })
        scroll.addView(layout); root.addView(scroll,LinearLayout.LayoutParams(-1,-1))
        setContentView(root)
        load()
    }

    private fun load() {
        if (!::report.isInitialized || !refresh.isEnabled) return
        refresh.isEnabled = false
        charts.removeAllViews()
        summary.removeAllViews()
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
                period.text = today.minusDays(7).format(DateTimeFormatter.ofPattern("dd.MM")) + " — " + today.minusDays(1).format(DateTimeFormatter.ofPattern("dd.MM.yyyy")) + " · 7 дней"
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
                report.text = "Дни с данными: $dataDays из 7." +
                    if(dataDays == 0) "\nСинхронизируй Garmin Connect и проверь передачу в Health Connect." else "\nИсточник: Garmin Connect · обновлено сейчас."
                val last = days.first()
                val date = last.date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
                addSummary("Сон · "+date,last.sleep?.let { display(it.toDouble(),"мин") } ?: "—","Сессии сна за календарные сутки",android.graphics.Color.parseColor("#B4B5FF"))
                addSummary("Пульс · "+date,last.pulse?.let { display(it.toDouble(),"уд/мин") } ?: "—","Среднее по измерениям за сутки",android.graphics.Color.parseColor("#FF9BA0"))
                addSummary("Активность · "+date,last.steps?.let { display(it.toDouble(),"шагов") } ?: "—","Шаги за сутки",teal)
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
            text = "AI Garmin Health читает шаги, пульс и сессии сна из Health Connect только для отображения локального отчёта. Модуль не сохраняет эти сведения, не отправляет их в сеть и не записывает данные в Health Connect. Разрешения можно отозвать в системных настройках Health Connect."
        })
        layout.addView(Button(this).apply { text = "Закрыть"; setOnClickListener { finish() } })
        setContentView(layout)
    }
}
