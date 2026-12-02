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
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.request.ReadRecordsRequest
import kotlin.reflect.KClass
import java.time.Duration
import java.time.Instant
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
    private lateinit var overview: LinearLayout
    private lateinit var trends: LinearLayout
    private lateinit var insights: LinearLayout
    private lateinit var settings: LinearLayout
    private lateinit var insightText: TextView
    private lateinit var share: Button
    private lateinit var scroll: ScrollView
    private lateinit var modelTitle: TextView
    private lateinit var modelStatus: TextView
    private lateinit var modelSetting: TextView
    private val navItems = mutableListOf<Triple<LinearLayout,ImageView,TextView>>()
    private var detectedModels = emptyList<String>()
    private val localSettings by lazy { getSharedPreferences("garmin_ui",MODE_PRIVATE) }
    private fun updateModel() {
        val manual = localSettings.getString("manual_model","").orEmpty().trim()
        val title = when {
            detectedModels.size == 1 -> detectedModels.first()
            detectedModels.size > 1 -> "Несколько устройств Garmin"
            manual.isNotBlank() -> manual
            else -> "Устройство Garmin"
        }
        val status = when {
            detectedModels.size == 1 -> "Модель из метаданных записей Garmin"
            detectedModels.size > 1 -> "Модели в записях: "+detectedModels.joinToString()
            manual.isNotBlank() -> "Модель указана вручную"
            else -> "Модель не передана · можно указать в настройках"
        }
        modelTitle.text=title
        modelStatus.text=status
        modelSetting.text=if(manual.isBlank()) "Ручная модель не указана." else "Ручная модель: "+manual+" (используется только при отсутствии автоопределения)"
    }
    private fun editModel() {
        val input=EditText(this).apply {
            hint="Например, Garmin MARQ Gen 2"
            setSingleLine(true)
            filters=arrayOf(android.text.InputFilter.LengthFilter(80))
            setText(localSettings.getString("manual_model",""))
        }
        android.app.AlertDialog.Builder(this).setTitle("Модель часов")
            .setMessage("Используется, только если Garmin не передал модель устройства.")
            .setView(input)
            .setNegativeButton("Отмена",null)
            .setNeutralButton("Сбросить"){_,_->localSettings.edit().remove("manual_model").apply();updateModel()}
            .setPositiveButton("Сохранить"){_,_->localSettings.edit().putString("manual_model",input.text.toString().trim()).apply();updateModel()}
            .show()
    }
    private fun modelFrom(record: Record): String? {
        val device=record.metadata.device ?: return null
        if(device.type != androidx.health.connect.client.records.metadata.Device.TYPE_WATCH) return null
        val model=device.model?.trim()?.takeIf{it.isNotBlank()} ?: return null
        if(model.equals("unknown",true) || model.equals("watch",true) || model.equals("garmin",true)) return null
        val manufacturer=device.manufacturer?.trim().orEmpty()
        if(manufacturer.isNotBlank() && !manufacturer.contains("Garmin",true)) return null
        return if(model.startsWith("Garmin",true)) model else "Garmin "+model
    }
    private var selected = 0
    private var periodDays = 7
    private var snapshot = emptyList<Day>()
    private var exportText = ""
    private val source = setOf(DataOrigin("com.garmin.android.apps.connectmobile"))
    private fun navigate(index: Int) {
        selected = index
        listOf(overview,trends,insights,settings).forEachIndexed { i,v ->
            v.visibility = if(i == index) android.view.View.VISIBLE else android.view.View.GONE
        }
        navItems.forEachIndexed { i,(tile,image,title) ->
            val active=i==index
            tile.background=rounded(if(active) android.graphics.Color.parseColor("#263F43") else panel,14)
            tile.isSelected=active
            image.setColorFilter(if(active) teal else muted)
            title.setTextColor(if(active) teal else muted)
            title.setTypeface(title.typeface,if(active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        scroll.scrollTo(0,0)
    }
    private suspend fun <T: Record> readAll(client: HealthConnectClient, type: KClass<T>, from: Instant, to: Instant): List<T> {
        val records = mutableListOf<T>()
        var token: String? = null
        do {
            val response = client.readRecords(ReadRecordsRequest(recordType=type,
                timeRangeFilter=TimeRangeFilter.between(from,to),dataOriginFilter=source,pageToken=token))
            records.addAll(response.records)
            token = response.pageToken
        } while(token != null)
        return records
    }
    private data class Night(val duration: Long, val asleep: Long?, val deep: Long?, val light: Long?, val rem: Long?, val awake: Long?)
    private fun night(record: SleepSessionRecord): Night {
        val stages = record.stages
        fun sum(vararg types: Int): Long? {
            val found = stages.filter { it.stage in types.toList() }
            return if(found.isEmpty()) null else found.sumOf { Duration.between(it.startTime,it.endTime).seconds }.div(60)
        }
        return Night(Duration.between(record.startTime,record.endTime).toMinutes(),
            sum(SleepSessionRecord.STAGE_TYPE_SLEEPING,SleepSessionRecord.STAGE_TYPE_LIGHT,SleepSessionRecord.STAGE_TYPE_DEEP,SleepSessionRecord.STAGE_TYPE_REM),
            sum(SleepSessionRecord.STAGE_TYPE_DEEP),sum(SleepSessionRecord.STAGE_TYPE_LIGHT),sum(SleepSessionRecord.STAGE_TYPE_REM),
            sum(SleepSessionRecord.STAGE_TYPE_AWAKE,SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,SleepSessionRecord.STAGE_TYPE_OUT_OF_BED))
    }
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
    private data class Day(val date: LocalDate, val steps: Long?, val pulse: Long?, val night: Night?, val resting: Long?, val oxygen: Long?, val hrv: Long?)
    private fun display(value: Double, unit: String): String =
        if (unit == "мин") {
            val m = kotlin.math.round(value).toLong()
            "${m/60} ч ${m%60} мин"
        } else "${kotlin.math.round(value).toLong()} $unit"

    private fun section(title: String, unit: String, days: List<Day>, metric: (Day) -> Long?) {
        val recent = days.take(periodDays).reversed()
        val previous = if(periodDays == 7) days.drop(7).take(7) else emptyList()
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
            c.addView(label("Нет данных за выбранный период",14f,muted))
            return
        }
        val avg = currentValues.average()
        c.addView(label(display(avg,unit),28f,color,true))
        c.addView(label("Среднее по дням с данными · ${currentValues.size}/$periodDays",13f,muted))
        if(currentValues.size >= 4 && previousValues.size >= 4) {
            val old = previousValues.average()
            val delta = avg-old
            val sign = if(delta > 0) "+" else if(delta < 0) "−" else ""
            c.addView(label("К прошлой неделе: "+sign+display(kotlin.math.abs(delta),unit)+" · ранее "+display(old,unit),14f,muted))
        } else if(periodDays == 7) c.addView(label("Для сравнения нужно ≥ 4 дня данных в каждой неделе.",13f,muted))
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
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(RestingHeartRateRecord::class),
        HealthPermission.getReadPermission(OxygenSaturationRecord::class),
        HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class)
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
        scroll = ScrollView(this).apply { isFillViewport = true }
        val layout = column().apply { setPadding(dp(20),dp(16),dp(20),dp(24)) }
        layout.addView(label("AI GARMIN HEALTH",14f,teal,true))
        modelTitle=label("Устройство Garmin",29f,ink,true)
        layout.addView(modelTitle)
        modelStatus=label("Определяем модель по данным Garmin",12f,muted)
        layout.addView(modelStatus)
        period = label("Последние 7 полных дней",14f,muted).apply { setPadding(0,dp(8),0,dp(8)) }
        layout.addView(period)
        overview = column(); trends = column(); insights = column(); settings = column()
        listOf(overview,trends,insights,settings).forEach { layout.addView(it) }
        val status = card()
        status.addView(label("СИНХРОНИЗАЦИЯ",12f,teal,true))
        report = label("Читаю данные…",14f,ink).apply { setTextIsSelectable(true) }
        status.addView(report)
        refresh = action("Обновить данные",true) { load() }
        status.addView(refresh)
        overview.addView(status)
        overview.addView(label("Последний полный день",20f,ink,true).apply { setPadding(0,dp(8),0,dp(12)) })
        summary = column(); overview.addView(summary)
        trends.addView(label("Динамика",24f,ink,true))
        val ranges = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for(n in listOf(7,14,28)) {
            ranges.addView(action("$n дней",false) { periodDays=n; render(snapshot) },LinearLayout.LayoutParams(0,-2,1f))
        }
        trends.addView(ranges)
        charts = column(); trends.addView(charts)
        insights.addView(label("Отчёт для ИИ",24f,ink,true))
        insightText = label("Сначала загрузи данные.",15f,muted).apply { setTextIsSelectable(true) }
        insights.addView(insightText)
        share = action("Поделиться отчётом",true) {
            if(exportText.isNotBlank()) android.app.AlertDialog.Builder(this)
                .setTitle("Передать данные здоровья?")
                .setMessage("Только по твоему подтверждению отчёт будет передан выбранному приложению. Например, ChatGPT, если доступен в меню. Дальнейшая обработка зависит от выбранного сервиса.")
                .setNegativeButton("Отмена",null)
                .setPositiveButton("Выбрать приложение") { _,_ ->
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type="text/plain"; putExtra(Intent.EXTRA_TEXT,exportText)
                    },"Передать отчёт"))
                }.show()
        }.apply { isEnabled=false }
        insights.addView(share)
        settings.addView(label("Настройки",24f,ink,true))
        val deviceCard=card()
        deviceCard.addView(label("Модель устройства",18f,ink,true))
        modelSetting=label("",14f,muted)
        deviceCard.addView(modelSetting)
        deviceCard.addView(action("Указать модель вручную",false){editModel()})
        settings.addView(deviceCard)
        updateModel()
        settings.addView(action("Разрешения Health Connect",true) {
            if(HealthConnectClient.getSdkStatus(this) == HealthConnectClient.SDK_AVAILABLE) request.launch(permissions)
            else report.text = "Health Connect недоступен."
        })
        settings.addView(action("Обновить данные",false) { navigate(0); load() })
        settings.addView(action("Конфиденциальность",false) { startActivity(Intent(this,HealthPrivacyActivity::class.java)) })
        settings.addView(label("Body Battery и стресс: источник пока не подключён. HRV, SpO₂ и пульс покоя отображаются только при наличии записей Garmin. Нет автоматической передачи отчётов в ИИ.",14f,muted))
        scroll.addView(layout); root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8),dp(8),dp(8),dp(8)); setBackgroundColor(panel) }
        val icons=listOf(R.drawable.ic_health_overview,R.drawable.ic_health_chart,R.drawable.ic_health_ai,R.drawable.ic_health_settings)
        listOf("Обзор","Динамика","AI анализ","Настройки").forEachIndexed { i,title ->
            val tile=column().apply {
                gravity=android.view.Gravity.CENTER
                setPadding(dp(2),dp(8),dp(2),dp(8))
                minimumHeight=dp(64); isClickable=true; isFocusable=true
                contentDescription=title
                setOnClickListener{navigate(i)}
            }
            val image=ImageView(this).apply {
                setImageResource(icons[i])
                importantForAccessibility=android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val caption=label(title,11f,muted).apply {
                gravity=android.view.Gravity.CENTER
                maxLines=1
                importantForAccessibility=android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            tile.addView(image,LinearLayout.LayoutParams(dp(24),dp(24)))
            tile.addView(caption,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(5)})
            navItems.add(Triple(tile,image,caption))
            nav.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply{marginStart=dp(2);marginEnd=dp(2)})
        }
        root.addView(nav)
        setContentView(root)
        navigate(0)
        load()
    }

    private fun render(days: List<Day>) {
        summary.removeAllViews(); charts.removeAllViews()
        exportText = ""; share.isEnabled=false
        if(days.isEmpty()) return
        val visible = days.take(periodDays)
        val fmt=DateTimeFormatter.ofPattern("dd.MM.yyyy")
        period.text = visible.last().date.format(fmt)+" — "+visible.first().date.format(fmt)+" · $periodDays дней"
        val last = days.first()
        fun v(n: Long?,u: String) = n?.let { display(it.toDouble(),u) } ?: "—"
        val date=last.date.format(fmt)
        val purple=android.graphics.Color.parseColor("#B4B5FF")
        val red=android.graphics.Color.parseColor("#FF9BA0")
        val n=last.night
        addSummary("Сон · "+date,v(n?.asleep,"мин"),if(n==null) "Нет записи основной сессии" else "Основная сессия по дате окончания · "+v(n.duration,"мин")+"; сон по размеченным фазам",purple)
        if(n!=null) addSummary("Фазы сна","Глубокий "+v(n.deep,"мин"),"Лёгкий "+v(n.light,"мин")+" · REM "+v(n.rem,"мин")+" · бодрствование "+v(n.awake,"мин"),purple)
        addSummary("Средний пульс · "+date,v(last.pulse,"уд/мин"),"Среднее за сутки, не пульс покоя",red)
        addSummary("Пульс покоя",v(last.resting,"уд/мин"),"Отдельная запись Garmin",red)
        addSummary("Активность",v(last.steps,"шагов"),"Шаги за сутки",teal)
        addSummary("SpO₂",v(last.oxygen,"%"),"Среднее доступных измерений за сутки",teal)
        addSummary("HRV (RMSSD)",v(last.hrv,"мс"),"Среднее доступных измерений за сутки",teal)
        section("Активность","шагов",days){it.steps}
        section("Средний пульс","уд/мин",days){it.pulse}
        section("Пульс покоя","уд/мин",days){it.resting}
        section("Сон по размеченным фазам","мин",days){it.night?.asleep}
        section("SpO₂","%",days){it.oxygen}
        section("HRV (RMSSD)","мс",days){it.hrv}
        val week=days.take(7)
        val hasData=week.any { it.steps!=null || it.pulse!=null || it.night!=null || it.resting!=null || it.oxygen!=null || it.hrv!=null }
        if(!hasData) { insightText.text="Нет записей для отчёта."; return }
        fun avg(metric: (Day)->Long?,unit:String):String {
            val nums=week.mapNotNull(metric)
            return if(nums.isEmpty()) "нет данных" else display(nums.average(),unit)+" (дней "+nums.size+"/7)"
        }
        val description="Отчёт Garmin: "+week.last().date.format(fmt)+" — "+week.first().date.format(fmt)+
            "\nСон по фазам: "+avg({it.night?.asleep},"мин")+"\nШаги: "+avg({it.steps},"шагов")+
            "\nСредний пульс: "+avg({it.pulse},"уд/мин")+"\nПульс покоя: "+avg({it.resting},"уд/мин")+
            "\nSpO₂: "+avg({it.oxygen},"%")+"\nHRV RMSSD: "+avg({it.hrv},"мс")
        insightText.text=description+"\n\nЛокальная сводка, не ответ ИИ. Для анализа можно вручную поделиться отчётом."
        exportText="Проанализируй динамику этих данных Garmin. Учитывай пропуски и ограничения носимых датчиков; не ставь диагнозы.\n"+description+
            "\nДетализация:\n"+week.reversed().joinToString("\n"){d-> d.date.format(fmt)+": шаги "+v(d.steps,"шагов")+", пульс "+v(d.pulse,"уд/мин")+", пульс покоя "+v(d.resting,"уд/мин")+", сон по фазам "+v(d.night?.asleep,"мин")+", SpO₂ "+v(d.oxygen,"%")+", HRV "+v(d.hrv,"мс")}
        share.isEnabled=true
    }

    private fun load() {
        if (!::report.isInitialized || !refresh.isEnabled) return
        refresh.isEnabled = false
        snapshot=emptyList(); render(snapshot); insightText.text="Загрузка…"
        detectedModels=emptyList(); updateModel()
        report.text = "Читаю данные..."
        scope.launch {
            try {
                if (HealthConnectClient.getSdkStatus(this@GarminHealthActivity) != HealthConnectClient.SDK_AVAILABLE) {
                    report.text = "Health Connect недоступен на этом устройстве."
                    return@launch
                }
                val client = HealthConnectClient.getOrCreate(this@GarminHealthActivity)
                val granted = client.permissionController.getGrantedPermissions()
                fun allowed(type: KClass<out Record>) = HealthPermission.getReadPermission(type) in granted
                if(permissions.none { it in granted }) { report.text="Открой Настройки и предоставь разрешения."; return@launch }
                val zone=ZoneId.systemDefault()
                val today=LocalDate.now(zone)
                val from=today.minusDays(29).atStartOfDay(zone).toInstant()
                val to=today.atStartOfDay(zone).toInstant()
                val errors=mutableListOf<String>()
                suspend fun <T: Record> optional(type:KClass<T>, name:String):List<T> {
                    if(!allowed(type)) return emptyList()
                    return try { readAll(client,type,from,to) }
                    catch(e:CancellationException){throw e}
                    catch(e:Exception){errors.add(name);emptyList()}
                }
                val sleepRecords=optional(SleepSessionRecord::class,"сон")
                val nights=sleepRecords.filter{it.endTime<=to}
                    .groupBy{it.endTime.atZone(zone).toLocalDate()}
                    .mapValues{(_,records)->night(records.maxByOrNull{Duration.between(it.startTime,it.endTime)}!!)}
                val restRecords=optional(RestingHeartRateRecord::class,"пульс покоя")
                val spoRecords=optional(OxygenSaturationRecord::class,"SpO₂")
                val hrvRecords=optional(HeartRateVariabilityRmssdRecord::class,"HRV")
                val rest=restRecords.groupBy{it.time.atZone(zone).toLocalDate()}
                val spo=spoRecords.groupBy{it.time.atZone(zone).toLocalDate()}
                val hrv=hrvRecords.groupBy{it.time.atZone(zone).toLocalDate()}
                val recentFrom=today.minusDays(7).atStartOfDay(zone).toInstant()
                val models=linkedSetOf<String>()
                fun collect(records:List<Record>) { records.mapNotNull(::modelFrom).forEach{models.add(it)} }
                collect(sleepRecords.filter{it.endTime>=recentFrom})
                collect(restRecords.filter{it.time>=recentFrom})
                collect(spoRecords.filter{it.time>=recentFrom})
                collect(hrvRecords.filter{it.time>=recentFrom})
                suspend fun <T:Record> collectRecent(type:KClass<T>) {
                    if(!allowed(type)) return
                    try { collect(readAll(client,type,recentFrom,to)) }
                    catch(e:CancellationException){throw e}
                    catch(_:Exception){ /* Model discovery must not block health reports. */ }
                }
                // Read raw metadata in addition to aggregates, which contain no device model.
                collectRecent(StepsRecord::class)
                if(models.isEmpty()) collectRecent(HeartRateRecord::class)
                detectedModels=models.toList().sorted()
                updateModel()
                val metrics=mutableSetOf<AggregateMetric<*>>()
                if(allowed(StepsRecord::class)) metrics.add(StepsRecord.COUNT_TOTAL)
                if(allowed(HeartRateRecord::class)) metrics.add(HeartRateRecord.BPM_AVG)
                val days=mutableListOf<Day>()
                for(offset in 1L..28L) {
                    val day=today.minusDays(offset)
                    val result=if(metrics.isEmpty()) null else try {
                        client.aggregate(AggregateRequest(metrics=metrics,timeRangeFilter=TimeRangeFilter.between(day.atStartOfDay(zone).toInstant(),day.plusDays(1).atStartOfDay(zone).toInstant()),dataOriginFilter=source))
                    } catch(e:CancellationException){throw e} catch(e:Exception){if("шаги/пульс" !in errors)errors.add("шаги/пульс");null}
                    days+=Day(day,result?.get(StepsRecord.COUNT_TOTAL),result?.get(HeartRateRecord.BPM_AVG),nights[day],
                        rest[day]?.map{it.beatsPerMinute}?.average()?.let{kotlin.math.round(it).toLong()},
                        spo[day]?.map{it.percentage.value}?.average()?.let{kotlin.math.round(it).toLong()},
                        hrv[day]?.map{it.heartRateVariabilityMillis}?.average()?.let{kotlin.math.round(it).toLong()})
                }
                val count=days.take(7).count{it.steps!=null || it.pulse!=null || it.night!=null || it.resting!=null || it.oxygen!=null || it.hrv!=null}
                report.text="Дни с данными: $count из 7.\nИсточник: Garmin Connect · прочитано сейчас."+
                    if(errors.isEmpty()) "" else "\nНе удалось прочитать: "+errors.joinToString()
                snapshot=days; render(days)
            } catch(e:CancellationException){throw e}
              catch(e:Exception){report.text="Ошибка чтения ("+e.javaClass.simpleName+"). Проверь разрешения."}
            finally{refresh.isEnabled=true; if(snapshot.isEmpty()) insightText.text="Нет данных для отчёта."}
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
            text = "AI Garmin Health читает шаги, пульс, пульс покоя, сон, SpO₂ и HRV из Health Connect для отображения локального отчёта. Модуль не сохраняет эти сведения и не отправляет их автоматически. При выборе «Поделиться отчётом» данные передаются выбранному приложению только после подтверждения. Записи в Health Connect не создаются. Разрешения можно отозвать в системных настройках Health Connect."
        })
        layout.addView(Button(this).apply { text = "Закрыть"; setOnClickListener { finish() } })
        setContentView(layout)
    }
}
