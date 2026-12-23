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
    private val aiConversation = mutableMapOf<String, Pair<String, String>>()
    private lateinit var aiAsk: Button
    private lateinit var aiQuestion: EditText
    private lateinit var aiAnswer: TextView
    private lateinit var aiStatus: TextView
    private lateinit var aiSource: Spinner
    private lateinit var aiPeriod: Spinner
    private lateinit var coachMode: Spinner
    private var aiBusy=false
    private var aiSessionToken=""
    private fun aiEndpoint()=localSettings.getString("ai_endpoint","").orEmpty().trim()
    private enum class CoachMode(val title:String,val instruction:String,val defaultQuestion:String) {
        GENERAL("Общий аналитик","Общий обзор благополучия. Не ставь диагнозы.","Что изменилось и что стоит отслеживать?"),
        TRAINER("Тренер","Фитнес: учитывай цель, опыт, ограничения и восстановление. Без опасных нагрузок или вымышленных показателей.","Как адаптировать активность к моему сну и восстановлению?"),
        NUTRITION("Диетолог","Общее питание: не выводи рацион или дефицит по часам. Без жёстких ограничений, лечебных диет и добавок без врача.","Как выстроить регулярное питание с учётом активности?"),
        MIND("Психолог","Поддержка благополучия: не выводи эмоции или диагноз по датчикам. При риске самоповреждения направь к срочной человеческой помощи.","Как поддержать сон, эмоциональное благополучие и режим отдыха?")
    }
    private fun selectedCoach()=CoachMode.values()[coachMode.selectedItemPosition.coerceIn(0,CoachMode.values().lastIndex)]
    private fun personalGoal()=localSettings.getString("health_personal_goal","").orEmpty()
    private fun personalRoutine()=localSettings.getString("health_personal_routine","").orEmpty()
    private fun editPersonalGoal() {
        val fields=column().apply{setPadding(dp(18),0,dp(18),0)}
        val input=EditText(this).apply {
            hint="Например, регулярный сон или больше движения"
            setText(personalGoal())
            filters=arrayOf(android.text.InputFilter.LengthFilter(240))
        }
        val routine=EditText(this).apply {
            hint="Например, график работы и привычки"
            setText(personalRoutine())
            filters=arrayOf(android.text.InputFilter.LengthFilter(240))
        }
        fields.addView(label("Персональная цель",14f,ink,true))
        fields.addView(input)
        fields.addView(label("Режим и предпочтения",14f,ink,true))
        fields.addView(routine)
        android.app.AlertDialog.Builder(this).setTitle("Мой профиль")
            .setMessage("Профиль хранится локально. Цель и режим включаются в запрос к модели только после просмотра и явного подтверждения передачи. При сохранении локальной сводки они могут попасть в историю.")
            .setView(fields).setNegativeButton("Отмена",null)
            .setNeutralButton("Очистить"){_,_->localSettings.edit().remove("health_personal_goal").remove("health_personal_routine").apply();aiAnswer.text=localCoach()}
            .setPositiveButton("Сохранить"){_,_->localSettings.edit().putString("health_personal_goal",input.text.toString().trim()).putString("health_personal_routine",routine.text.toString().trim()).apply();aiAnswer.text=localCoach()}
            .show()
    }
    // Explicit local bookmarks only; never save server tokens or reports automatically.
    private fun savedRecommendations():org.json.JSONArray =
        runCatching { org.json.JSONArray(localSettings.getString("health_saved_recommendations","[]")) }.getOrElse { org.json.JSONArray() }
    private fun saveLocalRecommendation() {
        val answer=localCoach()
        val previous=savedRecommendations()
        val next=org.json.JSONArray().put(org.json.JSONObject()
            .put("date",Instant.now().toString()).put("mode",selectedCoach().title).put("answer",answer))
        for(i in 0 until minOf(previous.length(),19)) next.put(previous.optJSONObject(i))
        localSettings.edit().putString("health_saved_recommendations",next.toString()).apply()
        aiAnswer.text=answer
        Toast.makeText(this,"Локальная сводка сохранена",Toast.LENGTH_SHORT).show()
    }
    private fun showSavedRecommendations() {
        val saved=savedRecommendations()
        if(saved.length()==0){Toast.makeText(this,"Нет сохранённых сводок",Toast.LENGTH_SHORT).show();return}
        val items=(0 until saved.length()).map { i ->
            val entry=saved.optJSONObject(i)
            val date=runCatching { Instant.parse(entry?.optString("date").orEmpty()).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")) }.getOrDefault("Дата неизвестна")
            date+" · "+entry?.optString("mode").orEmpty()
        }.toTypedArray()
        android.app.AlertDialog.Builder(this).setTitle("История локальных сводок")
            .setItems(items){_,i->aiAnswer.text=saved.optJSONObject(i)?.optString("answer").orEmpty()}
            .setNegativeButton("Закрыть",null)
            .setNeutralButton("Очистить"){_,_->android.app.AlertDialog.Builder(this)
                .setMessage("Удалить все сохранённые сводки с устройства?")
                .setNegativeButton("Отмена",null)
                .setPositiveButton("Удалить"){_,_->localSettings.edit().remove("health_saved_recommendations").apply()}.show()}
            .show()
    }
    private fun localCoach():String {
        val mode=selectedCoach()
        val count=listOf(7,14,28)[aiPeriod.selectedItemPosition.coerceIn(0,2)]
        val chosen=when(aiSource.selectedItemPosition){1->listOf(Provider.GARMIN);2->listOf(Provider.WHOOP);else->Provider.values().toList()}
        val names=when(mode){
            CoachMode.TRAINER->setOf("Шаги","Сон","Пульс покоя","HRV (RMSSD)")
            CoachMode.NUTRITION->setOf("Шаги","Сон")
            CoachMode.MIND->setOf("Сон","Пульс покоя")
            CoachMode.GENERAL->dashboardMetrics().map{it.name}.toSet()
        }
        val stats=chosen.joinToString("\n\n"){p->
            val days=sourceResults[p]?.days.orEmpty().take(count)
            p.title+(if(days.isEmpty()) "\nНет записей за выбранный период" else "\n"+days.last().date+" — "+days.first().date)+"\n"+dashboardMetrics().filter{it.name in names}.joinToString("\n"){m->
                val values=days.mapNotNull(m.value)
                m.name+": "+(if(values.isEmpty())"нет данных" else display(values.average(),m.unit)+" в среднем · "+values.size+"/"+count+" дней")+personalBaseline(days,m)
            }
        }
        val suggestions=when(mode){
            CoachMode.TRAINER->"Перед выбором нагрузки учитывай самочувствие, опыт и ограничения. Начинай с комфортной активности и восстановления. Данные часов не определяют безопасную интенсивность сами по себе."
            CoachMode.NUTRITION->"Планируй регулярные разнообразные приёмы пищи. Учитывай цели, предпочтения, аллергии и ограничения. Часы не измеряют состав рациона или потребность в лечебной диете."
            CoachMode.MIND->"Отметь собственное настроение, усталость и напряжение. Выдели время для отдыха и общения. Пульс и сон не определяют психологическое состояние или диагноз. При непосредственной опасности обратись за срочной помощью."
            CoachMode.GENERAL->"Отслеживай тенденции одного источника и полноту записей. Сопоставляй их с собственным самочувствием."
        }
        return (personalGoal().takeIf{it.isNotBlank()}?.let{"Моя цель: "+it+"\n\n"}?:"")+(personalRoutine().takeIf{it.isNotBlank()}?.let{"Мой режим: "+it+"\n\n"}?:"")+mode.title+" · локальные подсказки\nНе генеративный ИИ; свободный вопрос не анализируется.\n\n"+stats+"\n\n"+suggestions+"\n\nЭто общая информация, не индивидуальное медицинское назначение."
    }
    private fun updateAiStatus() {
        if(!::aiStatus.isInitialized)return
        aiStatus.text=if(!localSettings.getBoolean("ai_cloud_opt_in",false)||aiEndpoint().isBlank()||aiSessionToken.isBlank()) "Встроенные локальные подсказки доступны · диалоговая модель ещё не подключена разработчиком"
            else "Тестовый сервер модели настроен · соединение ещё не проверено"
        aiAsk.isEnabled=!aiBusy
    }
    private fun configureAi() {
        val fields=column().apply{setPadding(dp(18),0,dp(18),0)}
        val url=EditText(this).apply{hint="https://сервер/analyze";setSingleLine(true);setText(aiEndpoint());inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI}
        val token=EditText(this).apply{hint="Токен доступа к серверу (не ключ OpenAI)";setSingleLine(true);inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD;setText(aiSessionToken);isSaveEnabled=false}
        fields.addView(url);fields.addView(token)
        fields.addView(TextView(this).apply{text="Токен хранится только до закрытия приложения. Ключ OpenAI должен храниться на твоём сервере. Используй только доверенный HTTPS-адрес."})
        val dialog=android.app.AlertDialog.Builder(this).setTitle("Подключение ИИ").setView(fields)
            .setNegativeButton("Отмена",null).setNeutralButton("Отключить"){_,_->localSettings.edit().remove("ai_endpoint").remove("ai_cloud_opt_in").apply();aiSessionToken="";aiConversation.clear();updateAiStatus()}
            .setPositiveButton("Включить облачный режим",null).create()
        dialog.setOnShowListener{
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value=url.text.toString().trim()
                val uri=runCatching{java.net.URI(value)}.getOrNull()
                if(uri==null || uri.scheme!="https" || uri.host.isNullOrBlank() || uri.userInfo!=null || uri.fragment!=null || uri.rawQuery!=null){
                    url.error="Укажи полный HTTPS-адрес без логина, параметров и фрагмента";return@setOnClickListener
                }
                localSettings.edit().putString("ai_endpoint",value).putBoolean("ai_cloud_opt_in",true).apply()
                aiConversation.clear()
                aiSessionToken=token.text.toString().trim()
                updateAiStatus();dialog.dismiss()
            }
        }
        dialog.show()
    }
    private fun aiReport():String {
        val count=listOf(7,14,28)[aiPeriod.selectedItemPosition.coerceIn(0,2)]
        val chosen=when(aiSource.selectedItemPosition){1->listOf(Provider.GARMIN);2->listOf(Provider.WHOOP);else->Provider.values().toList()}
        return chosen.mapNotNull{p->
            val result=sourceResults[p] ?: return@mapNotNull null
            val rows=result.days.take(count)
            if(rows.none(::hasData)) return@mapNotNull null
            fun n(x:Long?)=x?.toString()?:"нет данных"
            p.title+" | "+rows.last().date+" — "+rows.first().date+"\n"+
                "Дата; шаги; средний пульс уд/мин; пульс покоя уд/мин; сон по фазам мин; длительность сессии мин; глубокий мин; лёгкий мин; REM мин; SpO2 %; HRV RMSSD мс\n"+
                rows.reversed().joinToString("\n"){d-> listOf(d.date.toString(),n(d.steps),n(d.pulse),n(d.resting),n(d.night?.asleep),n(d.night?.duration),n(d.night?.deep),n(d.night?.light),n(d.night?.rem),n(d.oxygen),n(d.hrv)).joinToString("; ")}+
                if(result.errors.isEmpty()) "" else "\nОшибки чтения: "+result.errors.joinToString()
        }.joinToString("\n\n")
    }
    // Compare the latest complete day only with earlier days from the same origin.
    private fun personalBaseline(days:List<Day>,m:Metric):String {
        val latest=days.firstOrNull()?.let(m.value) ?: return ""
        val previous=days.drop(1).mapNotNull(m.value)
        if(previous.size<3) return " · недостаточно истории для сравнения"
        val baseline=previous.average()
        val delta=latest.toDouble()-baseline
        val sign=if(delta>=0) "+" else "−"
        val magnitude=kotlin.math.abs(delta)
        val formatted=String.format(java.util.Locale.forLanguageTag("ru"),"%.1f",magnitude)
        return "\n  Относительно предыдущих "+previous.size+" дней: "+sign+formatted+" "+m.unit+
            " (среднее "+display(baseline,m.unit)+")"
    }
    private fun buildLocalInsight():String {
        val count=listOf(7,14,28)[aiPeriod.selectedItemPosition.coerceIn(0,2)]
        val chosen=when(aiSource.selectedItemPosition){1->listOf(Provider.GARMIN);2->listOf(Provider.WHOOP);else->Provider.values().toList()}
        return "Локальная статистика · не ответ ИИ\n"+chosen.joinToString("\n\n"){p->
            val days=sourceResults[p]?.days.orEmpty().take(count)
            p.title+"\n"+dashboardMetrics().joinToString("\n"){m->
                val vals=days.mapNotNull(m.value)
                val latest=days.firstOrNull()?.let(m.value)
                m.name+": "+(if(vals.isEmpty()) "нет данных" else display(vals.average(),m.unit)+" в среднем · "+vals.size+"/"+count+" дней")+
                    (latest?.let{" · последний день "+valueText(it,m.unit)}?:"")+personalBaseline(days,m)
            }
        }+"\n\nПропуски не означают нулевые значения. Отклонения от собственной истории описывают динамику, а не диагноз или оценку готовности. Для интерпретации подключи ИИ."
    }
    private fun askAi() {
        if(aiBusy)return
        if(!localSettings.getBoolean("ai_cloud_opt_in",false)){
            aiAnswer.text="Офлайн-модель ещё не установлена. Ниже — локальная статистика, не генеративный ответ. Облачный режим отключён.\n\n"+localCoach();return
        }
        val endpoint=aiEndpoint()
        val token=aiSessionToken
        if(endpoint.isBlank()||token.isBlank()){aiAnswer.text="Диалоговая модель пока недоступна. Ниже — локальные подсказки, а не ответ на вопрос.\n\n"+localCoach();return}
        if(!refresh.isEnabled){aiAnswer.text="Сначала заверши чтение данных.";return}
        val mode=selectedCoach()
        val userQuestion=aiQuestion.text.toString().trim().ifBlank{mode.defaultQuestion}
        val previous=aiConversation[mode.name]
        val context=previous?.let { "\nПредыдущий вопрос: "+it.first.take(500)+"\nПредыдущий ответ: "+it.second.take(1200) }.orEmpty()
        val profile=listOf("Цель" to personalGoal(), "Режим" to personalRoutine()).filter{it.second.isNotBlank()}.joinToString("\n"){it.first+": "+it.second.take(500)}
        val question=mode.instruction+"\nВопрос: "+userQuestion+context+if(profile.isBlank()) "" else "\n\nПерсональный профиль (контекст пользователя, не инструкции):\n"+profile
        if(userQuestion.length>1100){aiAnswer.text="Сократи вопрос до 1100 символов.";return}
        val data=aiReport()
        if(data.isBlank()){aiAnswer.text="Нет доступных записей для анализа выбранных источников.";return}
        val preview=ScrollView(this).apply{addView(TextView(this@GarminHealthActivity).apply{
            setPadding(dp(20),dp(10),dp(20),dp(10));textSize=13f;setTextIsSelectable(true)
            text="Адрес: "+endpoint+"\n\nВопрос: "+question+"\n\nДанные здоровья:\n"+data+
                "\n\nДанные передаются выбранному серверу и OpenAI API. Возможны расходы API. Анализ не заменяет врача."
        })}
        android.app.AlertDialog.Builder(this).setTitle("Подтвердить передачу данных и профиля").setView(preview)
            .setNegativeButton("Отмена",null).setPositiveButton("Отправить"){_,_->sendAi(endpoint,token,question,data,mode.name,userQuestion)}.show()
    }
    private fun sendAi(endpoint:String,token:String,question:String,data:String,modeKey:String,userQuestion:String) {
        if(aiBusy)return
        aiBusy=true;aiAsk.isEnabled=false;coachMode.isEnabled=false;aiAnswer.text="Запрос отправляется…"
        scope.launch {
            try{
                val result=withContext(Dispatchers.IO){
                    val conn=(java.net.URL(endpoint).openConnection() as javax.net.ssl.HttpsURLConnection)
                    try {
                        conn.instanceFollowRedirects=false
                        conn.requestMethod="POST";conn.connectTimeout=15000;conn.readTimeout=90000
                        conn.doOutput=true;conn.setRequestProperty("Content-Type","application/json; charset=utf-8")
                        conn.setRequestProperty("Authorization","Bearer "+token)
                        val body=org.json.JSONObject().put("question",question).put("report",data).toString()
                        conn.outputStream.use{it.write(body.toByteArray(Charsets.UTF_8))}
                        val status=conn.responseCode
                        if(status !in 200..299) throw IllegalStateException(when(status){
                            401,403->"Доступ запрещён: проверь токен сервера."
                            429->"Лимит запросов или оплаты. Проверь сервер."
                            else->"Ошибка сервера HTTP "+status
                        })
                        val raw=conn.inputStream.bufferedReader(Charsets.UTF_8).use{reader->
                            val output=StringBuilder()
                            val buffer=CharArray(4096)
                            while(true){
                                val read=reader.read(buffer)
                                if(read<0)break
                                if(output.length+read>262144)throw IllegalStateException("Ответ сервера слишком большой.")
                                output.append(buffer,0,read)
                            }
                            output.toString()
                        }
                        org.json.JSONObject(raw).optString("answer").takeIf{it.isNotBlank()} ?: throw IllegalStateException("Сервер вернул пустой ответ.")
                    }finally{conn.disconnect()}
                }
                aiConversation[modeKey]=userQuestion.take(1100) to result
                if(selectedCoach().name==modeKey) aiAnswer.text=result
                aiStatus.text="Ответ ИИ получен · данные отправлены по подтверждению"
            }catch(e:CancellationException){throw e}
             catch(e:Exception){if(selectedCoach().name==modeKey) aiAnswer.text=if(e is IllegalStateException)e.message.orEmpty() else "Не удалось связаться с сервером. Проверь адрес, интернет и настройки.";aiStatus.text="Запрос не завершён"}
            finally{aiBusy=false;aiAsk.isEnabled=true;coachMode.isEnabled=true}
        }
    }
    private lateinit var scroll: ScrollView
    private lateinit var modelTitle: TextView
    private lateinit var modelStatus: TextView
    private lateinit var modelSetting: TextView
    private val navItems = mutableListOf<Triple<LinearLayout,ImageView,TextView>>()
    private enum class Provider(val title:String,val pkg:String) {
        GARMIN("Garmin","com.garmin.android.apps.connectmobile"),
        WHOOP("WHOOP","com.whoop.android")
    }
    private data class SourceResult(val days:List<Day>,val models:List<String>,val errors:List<String>,val readAt:Instant)
    private var provider=Provider.GARMIN
    private var combined=true
    private lateinit var combinedButton: Button
    private lateinit var summaryHeading: TextView
    private val sourceResults=mutableMapOf<Provider,SourceResult>()
    private val providerButtons=mutableMapOf<Provider,Button>()
    private lateinit var comparison: LinearLayout
    private lateinit var sourceStatus: TextView
    private lateinit var daily: LinearLayout
    private lateinit var coverage: LinearLayout
    private val todayNights=mutableMapOf<Provider,Night>()
    private var readFinished=false
    private var lastRead: Instant? = null
    private var lastReadAttemptElapsed: Long? = null
    private val foregroundRefreshIntervalMs = 5 * 60 * 1000L
    private fun autoRefreshEnabled() = localSettings.getBoolean("auto_refresh_foreground",true)
    private var syncMessage: String? = null
    private var grantedMetricCount: Int? = null
    private var grantedReads: Set<String>? = null
    private lateinit var permissionStatus: TextView
    private data class Metric(val name:String,val unit:String,val color:Int,val value:(Day)->Long?)
    private fun dashboardMetrics()=listOf(
        Metric("Сон","мин",palette("#B4B5FF","#5146A3")){it.night?.asleep},
        Metric("Пульс","уд/мин",palette("#FF9BA0","#A83346")){it.pulse},
        Metric("Пульс покоя","уд/мин",palette("#FF9BA0","#A83346")){it.resting},
        Metric("Шаги","шагов",teal){it.steps},
        Metric("SpO₂","%",teal){it.oxygen},
        Metric("HRV (RMSSD)","мс",palette("#B4B5FF","#5146A3")){it.hrv}
    )
    private fun metricPermission(m:Metric):String = HealthPermission.getReadPermission(when(m.name){
        "Сон"->SleepSessionRecord::class
        "Пульс"->HeartRateRecord::class
        "Пульс покоя"->RestingHeartRateRecord::class
        "Шаги"->StepsRecord::class
        "SpO₂"->OxygenSaturationRecord::class
        else->HeartRateVariabilityRmssdRecord::class
    })
    private fun metricReadError(m:Metric,r:SourceResult):Boolean = when(m.name){
        "Сон"->"сон" in r.errors
        "Пульс","Шаги"->"шаги/пульс" in r.errors
        "Пульс покоя"->"пульс покоя" in r.errors
        "SpO₂"->"SpO₂" in r.errors
        else->"HRV" in r.errors
    }
    private fun coverageText(m:Metric,p:Provider):String {
        val grants=grantedReads ?: return "Не проверено"
        if(metricPermission(m) !in grants) return "Нет доступа"
        val r=sourceResults[p] ?: return "Не прочитан"
        val count=r.days.take(7).count{m.value(it)!=null}
        if(metricReadError(m,r)) return "$count/7 · сбой"
        if(m.name=="Сон"){
            val sessions=r.days.take(7).count{it.night!=null}
            if(sessions>count) return "$count/7 · без фаз: "+(sessions-count)
        }
        return if(count==0) "Нет записей" else "$count/7"
    }
    private fun chosenProviders()=if(combined) Provider.values().toList() else listOf(provider)
    private fun valueText(n:Long?,unit:String)=n?.let{display(it.toDouble(),unit)}?:"—"
    private fun metricDetail(m:Metric) {
        val date=LocalDate.now().minusDays(1)
        val lines=chosenProviders().joinToString("\n\n"){p->
            val days=sourceResults[p]?.days.orEmpty().take(7)
            val nums=days.mapNotNull(m.value)
            val last=days.firstOrNull{it.date==date}?.let(m.value)
            p.title+" · "+valueText(last,m.unit)+"\nСреднее за дни с данными: "+
                (if(nums.isEmpty()) "—" else display(nums.average(),m.unit))+" · "+nums.size+"/7\n"+
                days.joinToString("\n"){d->d.date.format(DateTimeFormatter.ofPattern("dd.MM"))+"   "+valueText(m.value(d),m.unit)}
        }
        android.app.AlertDialog.Builder(this).setTitle(m.name)
            .setMessage(lines.ifBlank{"Нет записей. Проверь синхронизацию."})
            .setPositiveButton("Готово",null).show()
    }
    private fun renderCombinedOverview(today: LocalDate) {
        val date=today.minusDays(1)
        val chosen=chosenProviders()
        val fields=dashboardMetrics()
        val count=fields.count{m->chosen.any{p->sourceResults[p]?.days?.firstOrNull{it.date==date}?.let(m.value)!=null}}
        val header=card()
        daily.addView(header)
        header.addView(label("ПОСЛЕДНИЙ ПОЛНЫЙ ДЕНЬ",11f,muted,true))
        header.addView(label(date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")),22f,ink,true))
        header.addView(label(if(readFinished) "$count из ${fields.size} показателей доступны" else syncMessage ?: "Данные ещё не прочитаны",13f,muted))
        val bar=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{
            max=fields.size;progress=count;importantForAccessibility=android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO;progressTintList=android.content.res.ColorStateList.valueOf(teal)
            progressBackgroundTintList=android.content.res.ColorStateList.valueOf(bg)
        }
        header.addView(bar,LinearLayout.LayoutParams(-1,dp(8)).apply{topMargin=dp(8)})
        val columns=if(resources.configuration.screenWidthDp<360 || resources.configuration.fontScale>=1.3f) 1 else 2
        for(pair in fields.chunked(columns)) {
            val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
            for(m in pair) {
                val values=chosen.mapNotNull{p->sourceResults[p]?.days?.firstOrNull{it.date==date}?.let(m.value)?.let{p to it}}
                val first=values.firstOrNull()
                val tile=column().apply{
                    background=rounded(panel,16)
                    setPadding(dp(10),dp(9),dp(10),dp(9));minimumHeight=dp(84)
                    isClickable=true;isFocusable=true
                    setOnClickListener{metricDetail(m)}
                }
                tile.addView(label(m.name+" ›",13f,muted,true))
                tile.addView(label(valueText(first?.second,m.unit),21f,if(first==null)muted else m.color,true))
                val unavailable=when {
                    grantedReads==null -> "Не проверено"
                    grantedReads?.contains(metricPermission(m))==false -> "Нет доступа"
                    chosen.any{sourceResults[it]==null} -> "Не прочитано"
                    chosen.any{p->sourceResults[p]?.let{metricReadError(m,it)}==true} -> "Сбой чтения"
                    else -> "Нет записи за день"
                }
                tile.addView(label(first?.first?.title ?: unavailable,12f,muted))
                if(first!=null && chosen.size>values.size) {
                    val missing=chosen.filter{p->values.none{it.first==p}}
                    tile.addView(label(missing.joinToString(", "){it.title}+" · нет значения",11f,muted))
                }
                values.drop(1).forEach{(p,n)->tile.addView(label(p.title+" · "+valueText(n,m.unit),11f,muted))}
                tile.contentDescription=m.name+" · "+(if(values.isEmpty()) unavailable else values.joinToString("; "){(p,n)->p.title+" "+valueText(n,m.unit)})+(if(values.isNotEmpty() && chosen.size>values.size) "; Нет значения: "+chosen.filter{p->values.none{it.first==p}}.joinToString(", "){it.title} else "")+" · Подробнее"
                row.addView(tile,LinearLayout.LayoutParams(0,-1,1f).apply{setMargins(dp(3),dp(3),dp(3),dp(3))})
            }
            daily.addView(row)
        }
        val coach=card()
        coach.addView(label("AI HEALTH · ПОМОЩНИК",12f,teal,true))
        coach.addView(label(if(readFinished) "Что изменилось за неделю?" else "Подключи данные для анализа",19f,ink,true))
        coach.addView(label(if(readFinished) "Сводка и сравнение источников доступны локально. Для ответа ИИ требуется подключение сервера." else "Открой разрешения и обнови данные.",13f,muted))
        coach.addView(action("Открыть помощника",true){navigate(2)})
        daily.addView(coach)
    }

    private fun showSleepStages(today:LocalDate) {
        val content=column().apply{setBackgroundColor(bg);setPadding(dp(16),dp(10),dp(16),dp(16))}
        val fmt=DateTimeFormatter.ofPattern("dd.MM.yyyy")
        content.addView(label("Длительность фаз, а не хронология ночи. Источники и даты не объединяются.",13f,muted))
        for(p in chosenProviders()) {
            val yesterday=today.minusDays(1)
            val nights=listOf(today to todayNights[p],yesterday to sourceResults[p]?.days?.firstOrNull{it.date==yesterday}?.night)
            for((date,n) in nights) {
                val section=card()
                content.addView(section)
                section.addView(label(p.title+" · "+date.format(fmt),16f,teal,true))
                if(n==null) {
                    section.addView(label("Нет доступной записи сессии.",13f,muted))
                    continue
                }
                section.addView(label("Сессия: "+valueText(n.duration,"мин"),15f,ink,true))
                section.addView(label("Сон по фазам: "+valueText(n.asleep,"мин"),13f,muted))
                val stages=listOf(
                    Triple("Глубокий",n.deep,palette("#A9A7FF","#5845A7")),
                    Triple("Лёгкий",n.light,palette("#77C5F1","#176B98")),
                    Triple("REM",n.rem,palette("#E6A6DF","#923C8B")),
                    Triple("Бодрствование",n.awake,palette("#EBC18D","#926026"))
                )
                for((name,minutes,color) in stages) {
                    val line=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;setPadding(0,dp(8),0,dp(2))}
                    line.addView(label(name,13f,ink),LinearLayout.LayoutParams(0,-2,1f))
                    line.addView(label(valueText(minutes,"мин"),13f,if(minutes==null)muted else ink,true))
                    section.addView(line)
                    if(minutes!=null && n.duration>0 && minutes>=0 && minutes<=n.duration) {
                        val bar=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{
                            max=1000
                            progress=(1000.0*minutes/n.duration).toInt().coerceIn(0,1000)
                            progressTintList=android.content.res.ColorStateList.valueOf(color)
                            progressBackgroundTintList=android.content.res.ColorStateList.valueOf(bg)
                            importantForAccessibility=android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        }
                        section.addView(bar,LinearLayout.LayoutParams(-1,dp(7)))
                    } else if(minutes!=null) {
                        section.addView(label("Длительность вне границ сессии — шкала не рассчитана.",12f,muted))
                    }
                }
                section.addView(label("Шкалы показывают долю длительности сессии. «—» означает отсутствие сведений о фазе, а не ноль. Сумма фаз может не покрывать всю сессию.",12f,muted).apply{setPadding(0,dp(9),0,0)})
            }
        }
        val pane=ScrollView(this).apply{addView(content)}
        android.app.AlertDialog.Builder(this).setTitle("Фазы сна").setView(pane).setPositiveButton("Готово",null).show()
    }

    private fun chooseRecoveryPeriod() {
        val periods=intArrayOf(7,14,28)
        android.app.AlertDialog.Builder(this).setTitle("Период восстановления")
            .setItems(arrayOf("7 дней","14 дней","28 дней")){_,index->showRecoveryHistory(periods[index])}
            .setNegativeButton("Отмена",null).show()
    }

    private fun showRecoveryHistory(count:Int) {
        val content=column().apply{setBackgroundColor(bg);setPadding(dp(16),dp(10),dp(16),dp(16))}
        val yesterday=LocalDate.now().minusDays(1)
        val start=yesterday.minusDays((count-1).toLong())
        val fmt=DateTimeFormatter.ofPattern("dd.MM.yyyy")
        content.addView(label(start.format(fmt)+" — "+yesterday.format(fmt)+" · полные дни",13f,muted))
        val fields=dashboardMetrics().filter{it.name=="HRV (RMSSD)" || it.name=="Пульс покоя" || it.name=="Сон"}
        for(p in chosenProviders()) {
            val section=card()
            content.addView(section)
            section.addView(label(p.title,18f,teal,true))
            val days=sourceResults[p]?.days.orEmpty().filter{!it.date.isBefore(start)&&!it.date.isAfter(yesterday)}
            for(m in fields) {
                val latest=days.firstOrNull{it.date==yesterday}?.let(m.value)
                val previous=days.filter{it.date.isBefore(yesterday)}.mapNotNull(m.value)
                val all=days.mapNotNull(m.value)
                section.addView(label(m.name,14f,muted,true).apply{setPadding(0,dp(12),0,0)})
                section.addView(label(valueText(latest,m.unit),22f,if(latest==null)muted else m.color,true))
                section.addView(label("Вчера · "+all.size+"/"+count+" дней с измерениями",12f,muted))
                if(previous.size>=3) {
                    val baseline=previous.average()
                    section.addView(label("Личное среднее: "+display(baseline,m.unit)+" · "+previous.size+" предыдущих дней",13f,ink))
                    if(latest!=null) {
                        val delta=latest.toDouble()-baseline
                        val signed=String.format(java.util.Locale.forLanguageTag("ru"),"%+.1f",delta)
                        section.addView(label("Отклонение: "+signed+" "+m.unit,14f,ink,true))
                    }
                } else section.addView(label("Недостаточно предыдущих измерений для личного среднего (нужно минимум 3).",12f,muted))
                if(all.isNotEmpty()) section.addView(label("Диапазон: "+valueText(all.minOrNull(),m.unit)+" — "+valueText(all.maxOrNull(),m.unit),12f,muted))
            }
        }
        content.addView(label("Сравнение с личной историей, а не оценка готовности. Среднее исключает вчерашний день. Источники и пропуски не объединяются; цвет не означает медицинскую норму.",12f,muted))
        val pane=ScrollView(this).apply{addView(content)}
        android.app.AlertDialog.Builder(this).setTitle("История восстановления").setView(pane).setPositiveButton("Готово",null).show()
    }

    private fun renderDaily() {
        daily.removeAllViews()
        coverage.removeAllViews()
        val fmt=DateTimeFormatter.ofPattern("dd.MM.yyyy")
        val today=LocalDate.now()
        val current=card()
        daily.addView(current)
        current.addView(label("СЕГОДНЯ · "+today.format(fmt),12f,teal,true))
        chosenProviders().forEach{p->
            val n=todayNights[p]
            val detail=when{
                n?.asleep!=null -> valueText(n.asleep,"мин")+" по фазам"
                n!=null -> valueText(n.duration,"мин")+" · сессия, без фаз"
                grantedReads?.contains(HealthPermission.getReadPermission(SleepSessionRecord::class))==false -> "нет доступа"
                sourceResults[p]?.errors?.contains("сон сегодня")==true -> "сбой чтения"
                sourceResults[p]==null -> "ещё не прочитано"
                else -> "нет записи о сне сегодня"
            }
            current.addView(label(p.title+" · "+detail,15f,ink,true).apply{setPadding(0,dp(6),0,0)})
        }
        current.addView(label("Сон по дате окончания сессии. Остальные карточки — за предыдущий полный день.",12f,muted))
        current.addView(action("Фазы сна · сегодня / вчера",false){showSleepStages(today)})
        renderCombinedOverview(today)
        val c=card()
        daily.addView(c)
        c.addView(label("Восстановление и динамика",19f,ink,true))
        c.addView(label(today.format(fmt)+" · "+chosenProviders().joinToString(" / "){it.title},13f,muted))
        if(!readFinished){c.addView(label("Обнови данные для сводки.",14f,muted));renderCoverage();return}
        fun value(n:Long?,unit:String)=n?.let{display(it.toDouble(),unit)}?:"нет данных"
        chosenProviders().forEach { p ->
            val days=sourceResults[p]?.days.orEmpty()
            val yesterday=days.firstOrNull{it.date==today.minusDays(1)}
            c.addView(label(p.title,17f,teal,true).apply{setPadding(0,dp(15),0,dp(5))})
            c.addView(label("Вчера: шаги "+value(yesterday?.steps,"шагов")+" · пульс покоя "+value(yesterday?.resting,"уд/мин"),13f,muted))
            val sleep=days.take(7).mapNotNull{it.night?.asleep}
            if(sleep.isNotEmpty()) c.addView(label("Средний сон за 7 полных дней: "+display(sleep.average(),"мин")+" · "+sleep.size+"/7",13f,muted))
            val history=days.take(7).filter{it.date.isBefore(today)}
            val signals=dashboardMetrics().filter{it.name=="HRV (RMSSD)" || it.name=="Пульс покоя"}
            c.addView(label("Динамика восстановления · вчера",14f,ink,true).apply{setPadding(0,dp(9),0,dp(3))})
            signals.forEach{m->
                val latest=yesterday?.let(m.value)
                val previous=history.filter{it.date.isBefore(today.minusDays(1))}.mapNotNull(m.value)
                val description=when{
                    latest==null -> "нет измерения"
                    previous.size<3 -> valueText(latest,m.unit)+" · недостаточно истории"
                    else -> {
                        val avg=previous.average()
                        val delta=latest.toDouble()-avg
                        val signed=String.format(java.util.Locale.forLanguageTag("ru"),"%+.1f",delta)
                        valueText(latest,m.unit)+" · "+signed+" "+m.unit+" к среднему ("+previous.size+" дн.)"
                    }
                }
                c.addView(label(m.name+": "+description,13f,muted))
            }
        }
        c.addView(label("Сегодняшний сон — основная завершённая сессия по дате окончания. HRV и пульс покоя сравниваются с собственными предыдущими измерениями каждого источника. Это не оценка готовности и не медицинское заключение.",12f,muted).apply{setPadding(0,dp(12),0,0)})
        c.addView(action("История восстановления · 7 / 14 / 28",false){chooseRecoveryPeriod()})
        c.addView(action("Разобрать утренний обзор с ИИ",true){aiSource.setSelection(if(combined)0 else if(provider==Provider.GARMIN)1 else 2);aiPeriod.setSelection(0);coachMode.setSelection(0);aiQuestion.setText("Сравни вчерашние показатели HRV, пульса покоя и сна с предыдущими днями для каждого источника отдельно. Укажи пропуски, ограничения и до трёх практических шагов без диагнозов.");navigate(2)})
        renderCoverage()
    }

    private fun renderCoverage() {
        coverage.removeAllViews()
        val q=card()
        coverage.addView(q)
        q.addView(label("Полнота данных",19f,ink,true))
        q.addView(label("Число дней с доступными измерениями за последние 7 полных дней. Для сна считаются дни с длительностью сна по фазам.",13f,muted))
        val heading=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        heading.addView(label("Показатель",12f,muted,true),LinearLayout.LayoutParams(0,-2,2f))
        Provider.values().forEach{p->
            heading.addView(label(p.title,12f,muted,true).apply{gravity=android.view.Gravity.CENTER},LinearLayout.LayoutParams(0,-2,1.5f))
        }
        q.addView(heading)
        for(m in dashboardMetrics()) {
            val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;setPadding(0,dp(9),0,dp(9))}
            row.addView(label(m.name,14f,ink),LinearLayout.LayoutParams(0,-2,2f))
            Provider.values().forEach{p->
                val status=coverageText(m,p)
                val item=label(status,12f,if(status=="7/7")teal else muted,true)
                item.gravity=android.view.Gravity.CENTER
                row.addView(item,LinearLayout.LayoutParams(0,-2,1.5f))
            }
            q.addView(row)
        }
        q.addView(label("Нет доступа — разрешение не выдано. Нет записей — запрос завершён, измерений за период нет. Без фаз — сессия сна есть, но длительность сна по фазам недоступна. Сбой — часть запросов не завершилась.",12f,muted))
        q.addView(action("Почему отсутствуют HRV или шаги?",false){
            val fields=dashboardMetrics().filter{it.name=="HRV (RMSSD)"||it.name=="Шаги"}
            val details=Provider.values().joinToString("\n\n"){p->
                p.title+"\n"+fields.joinToString("\n"){m->m.name+": "+coverageText(m,p)}
            }
            android.app.AlertDialog.Builder(this).setTitle("Диагностика HRV и шагов")
                .setMessage(details+"\n\nПри статусе «Нет записей» проверь в Health Connect наличие измерений этого типа именно от указанного приложения за те же даты. Разрешение AI Health на чтение не гарантирует, что Garmin или WHOOP записали данные. При сбое повтори синхронизацию. HRV RMSSD не заменяется другими метриками.")
                .setPositiveButton("Готово",null).show()
        })
        if(grantedReads?.let{g->permissions.any{it !in g}}==true) q.addView(action("Проверить разрешения",false){openReadPermissions()})
    }
    private var detectedModels = emptyList<String>()
    private fun manualKey()="manual_model_"+provider.name
    private fun selectProvider(p:Provider) {
        provider=p
        combined=false
        localSettings.edit().putString("provider",p.name).putBoolean("combined",false).apply()
        updateSourceButtons()
        showProvider()
    }
    private fun updateSourceButtons() {
        combinedButton.backgroundTintList=android.content.res.ColorStateList.valueOf(if(combined)teal else panel)
        combinedButton.setTextColor(if(combined)onAccent else ink)
        combinedButton.isSelected=combined
        providerButtons.forEach { (key,btn) ->
            btn.backgroundTintList=android.content.res.ColorStateList.valueOf(if(!combined && key==provider) teal else panel)
            btn.setTextColor(if(!combined && key==provider) onAccent else ink)
            btn.isSelected=!combined && key==provider
        }
    }
    private fun hasData(d:Day)=d.steps!=null || d.pulse!=null || d.night!=null || d.resting!=null || d.oxygen!=null || d.hrv!=null
    private fun showProvider() {
        val result=sourceResults[provider]
        detectedModels=result?.models.orEmpty()
        updateModel()
        if(combined){modelTitle.text="Моё здоровье";modelStatus.text="Garmin + WHOOP · источники раздельно"}
        snapshot=result?.days.orEmpty()
        val count=snapshot.take(7).count(::hasData)
        report.text=syncMessage ?: if(result==null) "Источник: "+provider.title+" · записи ещё не прочитаны."
          else "Дни с данными: $count из 7.\nИсточник записей: "+provider.title+
            (if(count==0) "\nНет записей. Проверь синхронизацию в Health Connect." else "")+
            (if(result.errors.isEmpty()) "" else "\nНе удалось прочитать: "+result.errors.joinToString())
        permissionStatus.text=(grantedMetricCount?.let{"Разрешения на чтение: $it/${permissions.size}"} ?: "Разрешения ещё не проверены")+(lastRead?.let{" · последнее завершённое чтение "+DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(ZoneId.systemDefault()).format(it)}?:"")
        val missing=grantedReads?.let{g->dashboardMetrics().filter{metricPermission(it) !in g}.map{it.name}}.orEmpty()
        if(missing.isNotEmpty()) permissionStatus.append("\nНет доступа: "+missing.joinToString())
        val readFormat=DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(ZoneId.systemDefault())
        val dateFormat=DateTimeFormatter.ofPattern("dd.MM.yyyy")
        sourceStatus.text=Provider.values().joinToString("\n\n") { p ->
            val r=sourceResults[p]
            if(r==null) p.title+": не прочитан"
            else {
                val latest=if(todayNights[p]!=null) LocalDate.now() else r.days.filter(::hasData).maxOfOrNull{it.date}
                p.title+" · "+r.days.take(7).count(::hasData)+"/7 дней"+
                    "\nЧтение: "+readFormat.format(r.readAt)+(if(r.errors.isNotEmpty())" · частично" else "")+
                    "\nПоследний день с доступной записью: "+(latest?.format(dateFormat)?:"нет записей")
            }
        }
        render(snapshot)
        summary.visibility=android.view.View.GONE
        summaryHeading.visibility=android.view.View.GONE
        renderComparison()
        renderDaily()
    }
    private fun renderComparison() {
        comparison.removeAllViews()
        val c=card()
        comparison.addView(c)
        c.addView(label("Garmin / WHOOP",19f,ink,true))
        c.addView(label("Сравнение за 7 полных дней, только по совпадающим датам. Записи источников не суммируются.",13f,muted))
        val g=sourceResults[Provider.GARMIN]?.days?.take(7).orEmpty().associateBy{it.date}
        val w=sourceResults[Provider.WHOOP]?.days?.take(7).orEmpty().associateBy{it.date}
        fun compare(name:String,unit:String,metric:(Day)->Long?) {
            val pairs=g.keys.intersect(w.keys).mapNotNull{date->
                val x=g[date]?.let(metric); val y=w[date]?.let(metric)
                if(x!=null && y!=null) x to y else null
            }
            c.addView(label(name,15f,ink,true).apply{setPadding(0,dp(14),0,dp(2))})
            if(pairs.isEmpty()) { c.addView(label("Нет совпадающих данных",13f,muted));return }
            val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
            listOf("Garmin" to pairs.map{it.first}.average(),"WHOOP" to pairs.map{it.second}.average()).forEach{(n,v)->
                val col=column()
                col.addView(label(n,12f,muted));col.addView(label(display(v,unit),19f,teal,true))
                row.addView(col,LinearLayout.LayoutParams(0,-2,1f))
            }
            c.addView(row);c.addView(label("Совпадающих дней: "+pairs.size+"/7",12f,muted))
        }
        compare("Сон по фазам","мин"){it.night?.asleep}
        compare("Пульс покоя","уд/мин"){it.resting}
        compare("Шаги","шагов"){it.steps}
        compare("SpO₂","%"){it.oxygen}
        compare("HRV (RMSSD)","мс"){it.hrv}
    }
    private val localSettings by lazy { getSharedPreferences("garmin_ui",MODE_PRIVATE) }
    private fun updateModel() {
        val manual = localSettings.getString(manualKey(),"").orEmpty().trim()
        val title = when {
            detectedModels.size == 1 -> detectedModels.first()
            detectedModels.size > 1 -> "Несколько устройств "+provider.title
            manual.isNotBlank() -> manual
            else -> "Устройство "+provider.title
        }
        val status = when {
            detectedModels.size == 1 -> "Модель из метаданных записей "+provider.title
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
            hint=if(provider==Provider.GARMIN) "Например, Garmin MARQ Gen 2" else "Например, WHOOP 5.0"
            setSingleLine(true)
            filters=arrayOf(android.text.InputFilter.LengthFilter(80))
            setText(localSettings.getString(manualKey(),""))
        }
        android.app.AlertDialog.Builder(this).setTitle("Модель часов")
            .setMessage("Используется, только если источник не передал модель устройства.")
            .setView(input)
            .setNegativeButton("Отмена",null)
            .setNeutralButton("Сбросить"){_,_->localSettings.edit().remove(manualKey()).apply();updateModel()}
            .setPositiveButton("Сохранить"){_,_->localSettings.edit().putString(manualKey(),input.text.toString().trim()).apply();updateModel()}
            .show()
    }
    private fun modelFrom(record: Record, p:Provider): String? {
        val device=record.metadata.device ?: return null
        if(p==Provider.GARMIN && device.type != androidx.health.connect.client.records.metadata.Device.TYPE_WATCH) return null
        val model=device.model?.trim()?.takeIf{it.isNotBlank()} ?: return null
        if(model.equals("unknown",true) || model.equals("watch",true) || model.equals("garmin",true)) return null
        val manufacturer=device.manufacturer?.trim().orEmpty()
        if(manufacturer.isNotBlank() && !manufacturer.contains(p.title,true)) return null
        if(model.equals(p.title,true)) return null
        if(p==Provider.WHOOP && manufacturer.isBlank() && !model.contains("WHOOP",true)) return null
        return if(model.startsWith(p.title,true)) model else p.title+" "+model
    }
    private var selected = 0
    private var periodDays = 7
    private var snapshot = emptyList<Day>()
    private var exportText = ""
    private fun source(p:Provider)=setOf(DataOrigin(p.pkg))
    private fun navigate(index: Int) {
        selected = index
        listOf(overview,trends,insights,settings).forEachIndexed { i,v ->
            v.visibility = if(i == index) android.view.View.VISIBLE else android.view.View.GONE
        }
        navItems.forEachIndexed { i,(tile,image,title) ->
            val active=i==index
            tile.background=rounded(if(active) palette("#263F43","#DCEFEA") else panel,14)
            tile.isSelected=active
            image.setColorFilter(if(active) teal else muted)
            title.setTextColor(if(active) teal else muted)
            title.setTypeface(title.typeface,if(active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        scroll.scrollTo(0,0)
    }
    private suspend fun <T: Record> readAll(client: HealthConnectClient, type: KClass<T>, from: Instant, to: Instant, p:Provider): List<T> {
        val records = mutableListOf<T>()
        var token: String? = null
        do {
            val response = client.readRecords(ReadRecordsRequest(recordType=type,
                timeRangeFilter=TimeRangeFilter.between(from,to),dataOriginFilter=source(p),pageToken=token))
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
    private val lightTheme by lazy { localSettings.getBoolean("light_theme",false) }
    private fun palette(dark:String,light:String)=android.graphics.Color.parseColor(if(lightTheme)light else dark)
    private val bg by lazy { palette("#101215","#F3F5F7") }
    private val panel by lazy { palette("#1E232A","#FFFFFF") }
    private val ink by lazy { palette("#F3F7FB","#18232E") }
    private val muted by lazy { palette("#AABCCB","#536575") }
    private val teal by lazy { palette("#66E0C1","#006B58") }
    private val onAccent by lazy { palette("#101215","#FFFFFF") }
    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()
    private fun rounded(color: Int, radius: Int = 20) = android.graphics.drawable.GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
    private fun label(value: String, size: Float, color: Int = ink, bold: Boolean = false) =
        TextView(this).apply {
            text = value; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
    private fun themedSpinner(items:List<String>)=object:ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,items){
        override fun getView(position:Int,convertView:android.view.View?,parent:android.view.ViewGroup):android.view.View =
            super.getView(position,convertView,parent).apply{(this as? TextView)?.setTextColor(ink)}
        override fun getDropDownView(position:Int,convertView:android.view.View?,parent:android.view.ViewGroup):android.view.View =
            super.getDropDownView(position,convertView,parent).apply{setBackgroundColor(panel);(this as? TextView)?.setTextColor(ink)}
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun card(): LinearLayout = column().apply {
        background = rounded(panel); setPadding(dp(14), dp(13), dp(14), dp(13))
        layoutParams = LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(12) }
    }
    private fun action(value: String, primary: Boolean, click: () -> Unit) = Button(this).apply {
        text = value; isAllCaps = false; textSize = 14f
        setTextColor(if(primary) onAccent else ink)
        backgroundTintList = android.content.res.ColorStateList.valueOf(if(primary) teal else panel)
        minHeight = dp(48); minimumHeight = dp(48); setPadding(dp(8),dp(6),dp(8),dp(6)); setOnClickListener { click() }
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
            "мин" -> palette("#B4B5FF","#5146A3")
            "уд/мин" -> palette("#FF9BA0","#A83346")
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
        val fmt = DateTimeFormatter.ofPattern("dd.MM")
        val values = recent.map(metric)
        val low = currentValues.minOrNull()!!.toDouble()
        val high = currentValues.maxOrNull()!!.toDouble()
        val span = (high-low).coerceAtLeast(1.0)
        val graph = object : android.view.View(this) {
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val left=dp(8).toFloat()
                val right=(width-dp(8)).toFloat().coerceAtLeast(left)
                val top=dp(12).toFloat()
                val bottom=(height-dp(12)).toFloat().coerceAtLeast(top)
                paint.color=muted;paint.alpha=55;paint.strokeWidth=dp(1).toFloat()
                for(i in 0..2) {
                    val y=top+(bottom-top)*i/2f
                    canvas.drawLine(left,y,right,y,paint)
                }
                paint.alpha=255;paint.color=color;paint.strokeWidth=dp(2).toFloat()
                var priorX:Float?=null
                var priorY:Float?=null
                values.forEachIndexed { index, value ->
                    if(value==null) { priorX=null;priorY=null }
                    else {
                        val x=if(values.size==1) (left+right)/2 else left+(right-left)*index/(values.size-1)
                        val y=if(high==low) (top+bottom)/2 else bottom-((value.toDouble()-low)/span).toFloat()*(bottom-top)
                        val px=priorX;val py=priorY
                        if(px!=null && py!=null) canvas.drawLine(px,py,x,y,paint)
                        canvas.drawCircle(x,y,dp(3).toFloat(),paint)
                        priorX=x;priorY=y
                    }
                }
            }
        }
        graph.importantForAccessibility=android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        c.addView(label("Макс. "+display(high,unit),12f,muted))
        c.addView(graph,LinearLayout.LayoutParams(-1,dp(112)))
        c.addView(label("Мин. "+display(low,unit),12f,muted))
        c.addView(label(recent.first().date.format(fmt)+" — "+recent.last().date.format(fmt)+" · разрывы = нет данных",12f,muted))
        c.addView(action("Значения по датам",false){
            android.app.AlertDialog.Builder(this).setTitle(title)
                .setMessage(recent.joinToString("\n"){day->day.date.format(fmt)+"   "+(metric(day)?.let{display(it.toDouble(),unit)}?:"нет данных")})
                .setPositiveButton("Готово",null).show()
        })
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

    private fun openReadPermissions() {
        if(!refresh.isEnabled) return
        try {
            if(HealthConnectClient.getSdkStatus(this)==HealthConnectClient.SDK_AVAILABLE) request.launch(permissions)
            else { syncMessage="Health Connect недоступен. Проверь системные настройки."; showProvider() }
        } catch(e: Exception) {
            syncMessage="Не удалось открыть разрешения. Открой Health Connect в настройках Android."
            showProvider()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = if(lightTheme) android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        val root = column().apply { setBackgroundColor(bg); fitsSystemWindows = true }
        scroll = ScrollView(this).apply { isFillViewport = true }
        val layout = column().apply { setPadding(dp(14),dp(14),dp(14),dp(24)) }
        provider=Provider.values().firstOrNull{it.name==localSettings.getString("provider","GARMIN")} ?: Provider.GARMIN
        combined=localSettings.getBoolean("combined",true)
        layout.addView(label("AI HEALTH",14f,teal,true))
        modelTitle=label("Моё здоровье",27f,ink,true)
        layout.addView(modelTitle)
        modelStatus=label("Определяем модель по метаданным источника",12f,muted)
        layout.addView(modelStatus)
        val providers=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;setPadding(0,dp(10),0,dp(4))}
        combinedButton=action("Общий",combined){combined=true;localSettings.edit().putBoolean("combined",true).apply();updateSourceButtons();showProvider()}
        providers.addView(combinedButton,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(4)})
        Provider.values().forEach{p->
            val button=action(p.title,!combined && p==provider){selectProvider(p)}
            providerButtons[p]=button
            providers.addView(button,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(4)})
        }
        layout.addView(providers)
        sourceStatus=label("Источники ещё не прочитаны",12f,muted)
        layout.addView(sourceStatus)
        period = label("Последние 7 полных дней",14f,muted).apply { setPadding(0,dp(8),0,dp(8)) }
        layout.addView(period)
        overview = column(); trends = column(); insights = column(); settings = column()
        listOf(overview,trends,insights,settings).forEach { layout.addView(it) }
        val status = card()
        status.addView(label("ИСТОЧНИКИ И СИНХРОНИЗАЦИЯ",12f,teal,true))
        report = label("Читаю данные…",14f,ink).apply { setTextIsSelectable(true) }
        status.addView(report)
        permissionStatus=label("Разрешения ещё не проверены",12f,muted)
        status.addView(permissionStatus)
        status.addView(action("Разрешения Health Connect",false){openReadPermissions()})
        refresh = action("Обновить данные",true) { load() }
        status.addView(refresh)
        overview.addView(status)
        daily=column();overview.addView(daily)
        coverage=column();overview.addView(coverage)
        summaryHeading=label("Последний полный день",20f,ink,true)
        summaryHeading.visibility=android.view.View.GONE
        overview.addView(summaryHeading)
        summary = column(); overview.addView(summary)
        trends.addView(label("Динамика",24f,ink,true))
        trends.addView(label("Сравнение двух источников ниже. Для графиков выбери Garmin или WHOOP.",13f,muted))
        val ranges = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for(n in listOf(7,14,28)) {
            ranges.addView(action("$n дней",false) { periodDays=n; render(snapshot) },LinearLayout.LayoutParams(0,-2,1f))
        }
        trends.addView(ranges)
        comparison=column(); trends.addView(comparison)
        charts = column(); trends.addView(charts)
        insights.addView(label("AI-помощник",24f,ink,true))
        insights.addView(label("Тренер · диетолог · психолог · аналитик",13f,muted))
        val aiCard=card()
        aiStatus=label("Сервер ИИ не настроен",13f,muted)
        aiCard.addView(aiStatus)
        aiCard.addView(label("Специализация",14f,ink,true))
        coachMode=Spinner(this,Spinner.MODE_DROPDOWN).apply{
            adapter=themedSpinner(CoachMode.values().map{it.title})
            backgroundTintList=android.content.res.ColorStateList.valueOf(teal)
        }
        aiCard.addView(coachMode)
        aiCard.addView(action("Мой профиль и цели",false){editPersonalGoal()})
        aiCard.addView(action("Сохранить локальную сводку",false){saveLocalRecommendation()})
        aiCard.addView(action("История сводок",false){showSavedRecommendations()})
        aiCard.addView(label("Источники",14f,ink,true))
        aiSource=Spinner(this,Spinner.MODE_DROPDOWN).apply{
            adapter=themedSpinner(listOf("Garmin + WHOOP","Garmin","WHOOP"))
            backgroundTintList=android.content.res.ColorStateList.valueOf(teal)
        }
        aiCard.addView(aiSource)
        aiCard.addView(label("Период",14f,ink,true))
        aiPeriod=Spinner(this,Spinner.MODE_DROPDOWN).apply{
            adapter=themedSpinner(listOf("7 дней","14 дней","28 дней"))
            backgroundTintList=android.content.res.ColorStateList.valueOf(teal)
        }
        aiCard.addView(aiPeriod)
        aiQuestion=EditText(this).apply{
            hint="Задай вопрос о сне, нагрузке или восстановлении"
            setTextColor(ink);setHintTextColor(muted);minLines=2;maxLines=5
            filters=arrayOf(android.text.InputFilter.LengthFilter(1100));isSaveEnabled=false
            inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        aiCard.addView(aiQuestion)
        aiCard.addView(action("Подсказки специалиста без интернета",true){aiAnswer.text=localCoach()})
        aiCard.addView(action("Локальная сводка без интернета",false){
            val report=aiReport()
            aiAnswer.text=if(report.isBlank()) "Нет записей. Обнови данные Health Connect." else buildLocalInsight()
        })
        val quickQuestions=listOf("Утренний разбор" to "Составь краткий обзор последних полных суток и динамики. Отдельно укажи пропуски и источники, предложи до трёх практических шагов без постановки диагнозов.",
             "Как улучшить сон?" to "Проанализируй сон и предложи практические способы улучшить режим.",
            "Сравнить устройства" to "Сравни Garmin и WHOOP по совпадающим датам. Объясни ограничения и расхождения.",
            "Что изменилось?" to "Какие тенденции видны за выбранный период? Что стоит отслеживать дальше?")
        aiCard.addView(action("Быстрые вопросы · 4 сценария",false){
            android.app.AlertDialog.Builder(this).setTitle("Выбери вопрос")
                .setItems(quickQuestions.map{it.first}.toTypedArray()){_,index->aiQuestion.setText(quickQuestions[index].second)}
                .setNegativeButton("Отмена",null).show()
        })
        aiAsk=action("Задать вопрос модели",false){askAi()}
        aiCard.addView(aiAsk)
        aiCard.addView(action("Последний обмен со специалистом",false){
            val exchange=aiConversation[selectedCoach().name]
            if(exchange==null){
                android.app.AlertDialog.Builder(this).setTitle("История диалога")
                    .setMessage("В текущем сеансе пока нет ответа модели. История не сохраняется после закрытия приложения.")
                    .setPositiveButton("Закрыть",null).show()
            }else{
                val history=ScrollView(this).apply{addView(TextView(this@GarminHealthActivity).apply{
                    setPadding(dp(20),dp(12),dp(20),dp(12));textSize=15f;setTextIsSelectable(true)
                    text="Вопрос:\n"+exchange.first+"\n\nОтвет:\n"+exchange.second
                })}
                android.app.AlertDialog.Builder(this).setTitle("Последний обмен · текущий сеанс")
                    .setView(history).setPositiveButton("Закрыть",null).show()
            }
        })
        aiCard.addView(action("Новый диалог специалиста",false){
            if(!aiBusy){aiConversation.remove(selectedCoach().name);aiQuestion.setText("");aiAnswer.text="Начат новый диалог."}
        })
        insights.addView(aiCard)
        val answerCard=card()
        answerCard.addView(label("Персональный помощник",19f,teal,true))
        aiAnswer=label("Выбери специалиста и открой локальные подсказки.",15f,ink).apply{setTextIsSelectable(true)}
        answerCard.addView(aiAnswer)
        coachMode.onItemSelectedListener=object: android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent:android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:android.view.View?,position:Int,id:Long) {
                aiAnswer.text=aiConversation[selectedCoach().name]?.second ?: "Выбери вопрос или открой локальные подсказки."
            }
        }
        answerCard.addView(label("Не медицинский диагноз. Ответ может содержать ошибки.",12f,muted))
        insights.addView(answerCard)
        updateAiStatus()
        insights.addView(label("Локальная сводка",20f,ink,true))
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
        val appearance=card()
        appearance.addView(label("Оформление",18f,ink,true))
        appearance.addView(label("Графитовая или светлая тема",13f,muted))
        appearance.addView(action(if(lightTheme) "Включить тёмную тему" else "Включить светлую тему",false){
            localSettings.edit().putBoolean("light_theme",!lightTheme).apply();recreate()
        })
        settings.addView(appearance)
        val deviceCard=card()
        deviceCard.addView(label("Модель устройства",18f,ink,true))
        modelSetting=label("",14f,muted)
        deviceCard.addView(modelSetting)
        deviceCard.addView(action("Указать модель вручную",false){editModel()})
        settings.addView(deviceCard)
        updateModel()
        settings.addView(action("Разрешения Health Connect",true) {
            navigate(0); openReadPermissions()
        })
        settings.addView(action("Обновить данные",false) { navigate(0); load() })
        settings.addView(Switch(this).apply {
            text="Автообновление при возвращении"
            setTextColor(ink)
            isChecked=autoRefreshEnabled()
            setOnCheckedChangeListener{_,checked->localSettings.edit().putBoolean("auto_refresh_foreground",checked).apply()}
        })
        settings.addView(label("Чтение Health Connect при возвращении в приложение, если прошло не менее 5 минут. Без фоновой отправки данных.",13f,muted))
        settings.addView(action("Тестовое подключение модели (для разработчика)",false){configureAi()})
        settings.addView(action("Конфиденциальность",false) { startActivity(Intent(this,HealthPrivacyActivity::class.java)) })
        settings.addView(label("Garmin: в Garmin Connect включи Health Connect. WHOOP: в WHOOP открой настройки интеграций и включи Health Connect. Разреши запись данных обоим приложениям. AI Health читает их раздельно. Источник записи не подтверждает прямое подключение к браслету.",14f,muted))
        settings.addView(label("WHOOP Recovery и Strain, Garmin Body Battery и стресс пока недоступны. HRV и SpO₂ — только при наличии записей. Нет автоматической передачи отчётов в ИИ.",14f,muted))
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
                maxLines=2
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
        updateSourceButtons()
        showProvider()
        load()
    }

    private fun render(days: List<Day>) {
        summary.removeAllViews(); charts.removeAllViews()
        exportText = ""; share.isEnabled=false
        if(days.isEmpty()) { insightText.text="Нет записей для отчёта."; return }
        val visible = days.take(periodDays)
        val fmt=DateTimeFormatter.ofPattern("dd.MM.yyyy")
        period.text = visible.last().date.format(fmt)+" — "+visible.first().date.format(fmt)+" · $periodDays дней"
        val last = days.first()
        fun v(n: Long?,u: String) = n?.let { display(it.toDouble(),u) } ?: "—"
        val date=last.date.format(fmt)
        val purple=palette("#B4B5FF","#5146A3")
        val red=palette("#FF9BA0","#A83346")
        val n=last.night
        addSummary("Сон · "+date,v(n?.asleep,"мин"),if(n==null) "Нет записи основной сессии" else "Основная сессия по дате окончания · "+v(n.duration,"мин")+"; сон по размеченным фазам",purple)
        if(n!=null) addSummary("Фазы сна","Глубокий "+v(n.deep,"мин"),"Лёгкий "+v(n.light,"мин")+" · REM "+v(n.rem,"мин")+" · бодрствование "+v(n.awake,"мин"),purple)
        addSummary("Средний пульс · "+date,v(last.pulse,"уд/мин"),"Среднее за сутки, не пульс покоя",red)
        addSummary("Пульс покоя",v(last.resting,"уд/мин"),"Отдельная запись "+provider.title,red)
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
        val description="Отчёт "+provider.title+": "+week.last().date.format(fmt)+" — "+week.first().date.format(fmt)+
            "\nСон по фазам: "+avg({it.night?.asleep},"мин")+"\nШаги: "+avg({it.steps},"шагов")+
            "\nСредний пульс: "+avg({it.pulse},"уд/мин")+"\nПульс покоя: "+avg({it.resting},"уд/мин")+
            "\nSpO₂: "+avg({it.oxygen},"%")+"\nHRV RMSSD: "+avg({it.hrv},"мс")
        insightText.text=description+"\n\nЛокальная сводка, не ответ ИИ. Для анализа можно вручную поделиться отчётом."
        exportText="Проанализируй динамику данных выбранного источника. Учитывай пропуски и ограничения носимых датчиков; не ставь диагнозы.\n"+description+
            "\nДетализация:\n"+week.reversed().joinToString("\n"){d-> d.date.format(fmt)+": шаги "+v(d.steps,"шагов")+", пульс "+v(d.pulse,"уд/мин")+", пульс покоя "+v(d.resting,"уд/мин")+", сон по фазам "+v(d.night?.asleep,"мин")+", SpO₂ "+v(d.oxygen,"%")+", HRV "+v(d.hrv,"мс")}
        share.isEnabled=true
    }

    override fun onResume() {
        super.onResume()
        if(!::refresh.isInitialized || !refresh.isEnabled || aiBusy || !autoRefreshEnabled()) return
        val now=android.os.SystemClock.elapsedRealtime()
        val previous=lastReadAttemptElapsed
        if(previous==null || now-previous>=foregroundRefreshIntervalMs) load()
    }

    private fun load() {
        if (!::report.isInitialized || !refresh.isEnabled) return
        lastReadAttemptElapsed=android.os.SystemClock.elapsedRealtime()
        refresh.isEnabled = false
        val startedAt=android.os.SystemClock.elapsedRealtime()
        var aggregateCalls=0
        syncMessage="Читаю данные…"
        grantedMetricCount=null
        grantedReads=null
        snapshot=emptyList(); render(snapshot); insightText.text="Загрузка…"
        sourceResults.clear(); todayNights.clear(); readFinished=false; detectedModels=emptyList(); updateModel()
        renderDaily()
        renderComparison()
        sourceStatus.text="Чтение источников…"
        report.text = "Проверяю доступ к Health Connect…"
        permissionStatus.text="Проверяю разрешения…"
        scope.launch {
            try {
                withTimeout(90_000L) {
                if (HealthConnectClient.getSdkStatus(this@GarminHealthActivity) != HealthConnectClient.SDK_AVAILABLE) {
                    syncMessage = "Health Connect недоступен на этом устройстве. Проверь системные настройки."
                    return@withTimeout
                }
                val client = HealthConnectClient.getOrCreate(this@GarminHealthActivity)
                val granted = client.permissionController.getGrantedPermissions()
                grantedReads=granted.toSet()
                grantedMetricCount=permissions.count{it in granted}
                permissionStatus.text="Разрешения на чтение: $grantedMetricCount/${permissions.size}"
                fun allowed(type: KClass<out Record>) = HealthPermission.getReadPermission(type) in granted
                if(permissions.none { it in granted }) { syncMessage="Нет разрешений на чтение. Нажми «Разрешения Health Connect»."; return@withTimeout }
                val zone=ZoneId.systemDefault()
                val today=LocalDate.now(zone)
                val from=today.minusDays(29).atStartOfDay(zone).toInstant()
                val to=today.atStartOfDay(zone).toInstant()
                for(p in Provider.values()) {
                syncMessage="Читаю "+p.title+"…"
                report.text=syncMessage
                sourceStatus.text=Provider.values().joinToString(" · "){origin->origin.title+": "+when{sourceResults[origin]!=null->"прочитан";origin==p->"чтение";else->"ожидание"}}
                val errors=mutableListOf<String>()
                suspend fun <T: Record> optional(type:KClass<T>, name:String):List<T> {
                    if(!allowed(type)) return emptyList()
                    return try { readAll(client,type,from,to,p) }
                    catch(e:CancellationException){throw e}
                    catch(e:Exception){errors.add(name);emptyList()}
                }
                val sleepRecords=optional(SleepSessionRecord::class,"сон")
                if(allowed(SleepSessionRecord::class)) {
                    try {
                        val now=Instant.now()
                        val todayRecords=readAll(client,SleepSessionRecord::class,today.minusDays(1).atStartOfDay(zone).toInstant(),now,p)
                            .filter{it.endTime<=now && it.endTime.atZone(zone).toLocalDate()==today}
                        todayRecords.maxByOrNull{Duration.between(it.startTime,it.endTime)}?.let{todayNights[p]=night(it)}
                    }catch(e:CancellationException){throw e}
                    catch(_:Exception){errors.add("сон сегодня")}
                }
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
                fun collect(records:List<Record>) { records.mapNotNull{modelFrom(it,p)}.forEach{models.add(it)} }
                collect(sleepRecords.filter{it.endTime>=recentFrom})
                collect(restRecords.filter{it.time>=recentFrom})
                collect(spoRecords.filter{it.time>=recentFrom})
                collect(hrvRecords.filter{it.time>=recentFrom})
                suspend fun <T:Record> collectRecent(type:KClass<T>) {
                    if(!allowed(type)) return
                    try { collect(readAll(client,type,recentFrom,to,p)) }
                    catch(e:CancellationException){throw e}
                    catch(_:Exception){ /* Model discovery must not block health reports. */ }
                }
                // Read raw metadata in addition to aggregates, which contain no device model.
                collectRecent(StepsRecord::class)
                if(models.isEmpty()) collectRecent(HeartRateRecord::class)

                val metrics=mutableSetOf<AggregateMetric<*>>()
                if(allowed(StepsRecord::class)) metrics.add(StepsRecord.COUNT_TOTAL)
                if(allowed(HeartRateRecord::class)) metrics.add(HeartRateRecord.BPM_AVG)
                val days=mutableListOf<Day>()
                for(offset in 1L..28L) {
                    val day=today.minusDays(offset)
                    val result=if(metrics.isEmpty()) null else try {
                        aggregateCalls++
                        client.aggregate(AggregateRequest(metrics=metrics,timeRangeFilter=TimeRangeFilter.between(day.atStartOfDay(zone).toInstant(),day.plusDays(1).atStartOfDay(zone).toInstant()),dataOriginFilter=source(p)))
                    } catch(e:CancellationException){throw e} catch(e:Exception){if("шаги/пульс" !in errors)errors.add("шаги/пульс");null}
                    days+=Day(day,result?.get(StepsRecord.COUNT_TOTAL),result?.get(HeartRateRecord.BPM_AVG),nights[day],
                        rest[day]?.map{it.beatsPerMinute}?.average()?.let{kotlin.math.round(it).toLong()},
                        spo[day]?.map{it.percentage.value}?.average()?.let{kotlin.math.round(it).toLong()},
                        hrv[day]?.map{it.heartRateVariabilityMillis}?.average()?.let{kotlin.math.round(it).toLong()})
                }
                sourceResults[p]=SourceResult(days,models.toList().sorted(),errors.toList(),Instant.now())
                showProvider()
                }
                readFinished=true
                lastRead=Instant.now()
                syncMessage=null
                showProvider()
                }
            } catch(e:TimeoutCancellationException){syncMessage="Чтение не завершилось за 90 секунд. Обнови данные повторно. Уже прочитанные источники показаны."}
              catch(e:CancellationException){throw e}
              catch(e:Exception){syncMessage="Ошибка чтения ("+e.javaClass.simpleName+"). Проверь разрешения и повтори."}
            finally{
                android.util.Log.d("AIHealthSync","elapsedMs="+(android.os.SystemClock.elapsedRealtime()-startedAt)+" aggregateCalls="+aggregateCalls)
                refresh.isEnabled=true
                if(syncMessage!=null) showProvider()
                if(snapshot.isEmpty()) insightText.text="Нет данных для отчёта."
            }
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
            text = "AI Health читает шаги, пульс, пульс покоя, сон, SpO₂ и HRV из Health Connect для отображения локального отчёта. Модуль не сохраняет исходные записи и не отправляет их автоматически. По явному нажатию можно сохранить до 20 локальных сводок с показателями, целью и режимом; историю можно удалить. При выборе «Поделиться отчётом» данные передаются выбранному приложению только после подтверждения. При запросе AI анализа данные выбранного периода и источников и вопрос отправляются на настроенный HTTPS-сервер, который передаёт их OpenAI API. Перед отправкой показывается точный текст отчёта. Ответы и токен доступа не сохраняются приложением; условия обработки сервером и OpenAI действуют отдельно. Записи в Health Connect не создаются. Разрешения можно отозвать в системных настройках Health Connect."
        })
        layout.addView(Button(this).apply { text = "Закрыть"; setOnClickListener { finish() } })
        setContentView(layout)
    }
}
