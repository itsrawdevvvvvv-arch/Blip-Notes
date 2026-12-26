package com.rawdev.blip

import android.Manifest
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Watch {
    var running by mutableStateOf(false)
    var since = 0L
    var before by mutableStateOf(0L)
    val laps = mutableStateListOf<Long>()
    var total by mutableStateOf(25 * 60_000L)
    var left by mutableStateOf(25 * 60_000L)
    var counting by mutableStateOf(false)
    var endsAt = 0L
}

data class Goal(val id: Int, val title: String, val at: Long, val daily: Boolean)

object Goals {
    fun load(c: Context): List<Goal> = try {
        val a = JSONArray(c.getSharedPreferences("goals", 0).getString("list", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Goal(o.getInt("id"), o.getString("t"), o.getLong("at"), o.getBoolean("d")) } }
    } catch (e: Throwable) { emptyList() }

    fun save(c: Context, list: List<Goal>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("id", it.id).put("t", it.title).put("at", it.at).put("d", it.daily)) }
        c.getSharedPreferences("goals", 0).edit().putString("list", a.toString()).apply()
    }

    private fun intent(c: Context, id: Int, title: String) = PendingIntent.getBroadcast(
        c, id, Intent(c, Alarm::class.java).putExtra("id", id).putExtra("title", title),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun schedule(c: Context, id: Int, title: String, at: Long) {
        val m = c.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT < 31 || m.canScheduleExactAlarms()) m.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(c, id, title))
        else m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(c, id, title))
    }

    fun cancel(c: Context, id: Int) = c.getSystemService(AlarmManager::class.java).cancel(intent(c, id, ""))
}

class Alarm : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED) {
            val now = System.currentTimeMillis()
            val kept = Goals.load(c).map { g ->
                if (!g.daily || g.at > now) g else {
                    val t = Calendar.getInstance().apply { timeInMillis = g.at }
                    while (t.timeInMillis <= now) t.add(Calendar.DATE, 1)
                    g.copy(at = t.timeInMillis)
                }
            }
            Goals.save(c, kept)
            kept.filter { it.at > now }.forEach { Goals.schedule(c, it.id, it.title, it.at) }
            return
        }
        val id = i.getIntExtra("id", 0)
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("blip", "Reminders", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        manager.notify(id, Notification.Builder(c, "blip").setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(i.getStringExtra("title")).setContentText("Blip reminder").setContentIntent(open).setAutoCancel(true).build())
        val list = Goals.load(c)
        val goal = list.firstOrNull { it.id == id && it.daily } ?: return
        val next = goal.copy(at = Calendar.getInstance().apply {
            timeInMillis = goal.at
            do { add(Calendar.DATE, 1) } while (timeInMillis <= System.currentTimeMillis())
        }.timeInMillis)
        Goals.save(c, list.map { if (it.id == id) next else it })
        Goals.schedule(c, id, next.title, next.at)
    }
}

private fun clock(ms: Long) = "%02d:%02d".format(ms / 60000, ms / 1000 % 60)

@Composable
fun ClockPage() {
    var mode by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
    Text("Clock", style = style(Cfg.titleSize.toInt(), weight = Cfg.titleWeight.toInt()), modifier = Modifier.cascade(0))
    Row(Modifier.cascade(1).padding(vertical = 22.dp), Arrangement.spacedBy(8.dp)) {
        listOf("Timer", "Stopwatch", "Goals").forEachIndexed { i, t -> Pill(t, mode == i) { mode = i } }
    }
    AnimatedContent(mode, label = "clock", transitionSpec = {
        (scaleIn(spring(.6f, 300f), .7f) + fadeIn()) togetherWith (scaleOut(targetScale = 1.15f) + fadeOut(tween(150)))
    }) { m ->
        Column(Modifier.cascade(2).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            when (m) { 0 -> Timer(); 1 -> Stopwatch(); else -> GoalList() }
        }
    }
}

@Composable
private fun Ring(progress: Float, label: String) {
    val p by animateFloatAsState(progress, tween(250, easing = LinearEasing), label = "ring")
    Box(Modifier.padding(vertical = 12.dp).size(260.dp), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = Stroke(18.dp.toPx(), cap = StrokeCap.Round)
            drawArc(Color(0xFF222222), 0f, 360f, false, style = s)
            drawArc(if (Cfg.accent == Color.White) Cards[0] else Cfg.accent, -90f, 360f * p, false, style = s)
        }
        Text(label, style = style(56))
    }
}

@Composable
private fun Timer() {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Watch.counting) {
        while (Watch.counting) {
            Watch.left = maxOf(0L, Watch.endsAt - SystemClock.elapsedRealtime())
            if (Watch.left == 0L) Watch.counting = false
            delay(200)
        }
    }
    val idle = !Watch.counting && Watch.left == Watch.total
    var preset by remember { mutableStateOf(0) }
    fun set(ms: Long) { Watch.total = ms; Watch.left = ms }
    AnimatedContent(idle, label = "timer", transitionSpec = {
        (scaleIn(spring(.65f, 260f), .6f) + fadeIn()) togetherWith (scaleOut(tween(ms(220)), 1.2f) + fadeOut(tween(ms(180))))
    }) { picking ->
        if (picking) key(preset) {
            val seconds = Watch.total / 1000
            val part = remember { intArrayOf((seconds / 3600).toInt(), (seconds / 60 % 60).toInt(), (seconds % 60).toInt()) }
            fun apply() = set((part[0] * 3600L + part[1] * 60 + part[2]) * 1000)
            WheelBox {
                listOf(24 to "h", 60 to "m", 60 to "s").forEachIndexed { i, (count, unit) ->
                    Wheel(List(count) { "%02d".format(it) }, part[i]) { part[i] = it; apply() }
                    Text(unit, style = style(16, Color.Gray))
                }
            }
        } else Ring(Watch.left.toFloat() / maxOf(1L, Watch.total), clock(Watch.left + 999))
    }
    if (idle) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(1, 5, 15, 25).forEach { min -> Pill("${min}m", Watch.total == min * 60_000L) { set(min * 60_000L); preset++ } }
    }
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill(if (Watch.counting) "Pause" else "Start", true) {
            if (Watch.counting) { Watch.counting = false; Goals.cancel(context, 1) }
            else if (Watch.total > 0) {
                if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                if (Watch.left == 0L) Watch.left = Watch.total
                Watch.endsAt = SystemClock.elapsedRealtime() + Watch.left
                Watch.counting = true
                Goals.schedule(context, 1, "Timer finished", System.currentTimeMillis() + Watch.left)
            }
        }
        if (!idle) Pill("+1 min", false) {
            Watch.total += 60_000; Watch.left += 60_000
            if (Watch.counting) { Watch.endsAt += 60_000; Goals.schedule(context, 1, "Timer finished", System.currentTimeMillis() + Watch.left) }
        }
        if (!idle) Pill("Reset", false) { Watch.counting = false; Watch.left = Watch.total; Goals.cancel(context, 1) }
    }
}

@Composable
private fun Stopwatch() {
    var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Watch.running) { while (Watch.running) { now = SystemClock.elapsedRealtime(); delay(30) } }
    val time = Watch.before + if (Watch.running) maxOf(0L, now - Watch.since) else 0L
    Ring((time % 60_000) / 60_000f, clock(time) + ".%d".format(time / 100 % 10))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill("Lap", false) { if (Watch.running) Watch.laps.add(0, time) }
        Pill(if (Watch.running) "Pause" else "Start", true) {
            if (Watch.running) Watch.before += SystemClock.elapsedRealtime() - Watch.since
            else { Watch.since = SystemClock.elapsedRealtime(); now = Watch.since }
            Watch.running = !Watch.running
        }
        Pill("Reset", false) { Watch.running = false; Watch.before = 0; Watch.laps.clear() }
    }
    Watch.laps.forEachIndexed { i, lap ->
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.SpaceBetween) {
            Text("Lap ${Watch.laps.size - i}", style = style(17, Color.Gray)); Text(clock(lap) + ".%d".format(lap / 100 % 10), style = style(17))
        }
    }
}

@Composable
private fun GoalList() {
    val context = LocalContext.current
    var title by remember { mutableStateOf("") }
    val start = remember { Calendar.getInstance() }
    var hour by remember { mutableStateOf(start.get(Calendar.HOUR)) }
    var minute by remember { mutableStateOf(start.get(Calendar.MINUTE)) }
    var half by remember { mutableStateOf(start.get(Calendar.AM_PM)) }
    var daily by remember { mutableStateOf(false) }
    var list by remember { mutableStateOf(Goals.load(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS) }
    fun keep(l: List<Goal>) { list = l; Goals.save(context, l) }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color(0xFF1D1D1D)).padding(20.dp)) {
        Field(title, "What is your goal?", style(18), Modifier.fillMaxWidth()) { title = it.take(60) }
    }
    WheelBox {
        Wheel(List(12) { if (it == 0) "12" else "$it" }, hour) { hour = it }
        Text(":", style = style(28))
        Wheel(List(60) { "%02d".format(it) }, minute) { minute = it }
        Wheel(listOf("AM", "PM"), half) { half = it }
    }
    Row(Modifier.padding(vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
        Pill("Repeat daily", daily) { daily = !daily }
        Pill("Set reminder", true) {
            val t = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, hour + half * 12); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0) }
            if (t.timeInMillis <= System.currentTimeMillis()) t.add(Calendar.DATE, 1)
            val g = Goal((System.currentTimeMillis() / 1000).toInt(), title.trim().ifEmpty { "Your goal" }, t.timeInMillis, daily)
            keep(list + g); Goals.schedule(context, g.id, g.title, g.at); title = ""
        }
    }
    list.sortedBy { it.at }.forEachIndexed { i, g ->
        key(g.id) {
            Row(Modifier.rise(i).padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(Cfg.radius.dp)).background(Cards[i % Cards.size]).padding(20.dp),
                Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(g.title, style = style(21, Ink, 500))
                    Text(SimpleDateFormat("EEE, h:mm a", Locale.ENGLISH).format(Date(g.at)) + if (g.daily) ", daily" else "", style = style(14, Ink))
                }
                Text("✕", style = style(20, Ink), modifier = Modifier.clickable { Goals.cancel(context, g.id); keep(list - g) }.padding(8.dp))
            }
        }
    }
}
