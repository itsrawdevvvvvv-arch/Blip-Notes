package com.rawdev.blip

import android.content.Context
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File

object Cfg {
    private lateinit var prefs: SharedPreferences
    var name by mutableStateOf("Your name")
    var bio by mutableStateOf("Write something about you")
    var radius by mutableStateOf(32f)
    var overlap by mutableStateOf(54f)
    var height by mutableStateOf(150f)
    var accent by mutableStateOf(Color.White)
    var bg by mutableStateOf(Color.Black)
    var photo by mutableStateOf(0)
    var font by mutableStateOf(0)

    fun load(p: SharedPreferences) {
        prefs = p
        name = p.getString("name", name)!!
        font = p.getInt("font", 0)
        p.getString("cards", null)?.split(",")?.map { Color(it.toInt()) }?.let { Cards.clear(); Cards.addAll(it) }
        bio = p.getString("bio", bio)!!
        radius = p.getFloat("radius", radius)
        overlap = p.getFloat("overlap", overlap)
        height = p.getFloat("height", height)
        accent = Color(p.getInt("accent", accent.toArgb()))
        bg = Color(p.getInt("bg", bg.toArgb()))
    }

    fun save() = prefs.edit().putString("name", name).putString("bio", bio).putFloat("radius", radius)
        .putFloat("overlap", overlap).putFloat("height", height)
        .putInt("font", font).putString("cards", Cards.joinToString(",") { it.toArgb().toString() })
        .putInt("accent", accent.toArgb()).putInt("bg", bg.toArgb()).apply()
}

@Composable
fun TabIcon(kind: Int, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(CircleShape).background(if (selected) Cfg.accent else Color.Transparent)
        .clickable(onClick = onClick), Alignment.Center) {
        val color = if (selected) Color.Black else Color.White
        Canvas(Modifier.size(22.dp)) {
            val u = size.width / 24
            val s = Stroke(1.8f * u)
            fun line(a: Float, b: Float, c: Float, d: Float) = drawLine(color, Offset(a * u, b * u), Offset(c * u, d * u), 1.8f * u, StrokeCap.Round)
            when (kind) {
                0 -> { line(5f, 4f, 19f, 4f); line(19f, 4f, 19f, 20f); line(19f, 20f, 5f, 20f); line(5f, 20f, 5f, 4f); line(9f, 9f, 15f, 9f); line(9f, 13f, 15f, 13f) }
                1 -> { drawCircle(color, 8 * u, style = s); line(8.5f, 12f, 11f, 14.5f); line(11f, 14.5f, 15.5f, 9.5f) }
                2 -> { drawCircle(color, 6 * u, Offset(11 * u, 11 * u), style = s); line(16f, 16f, 20f, 20f) }
                4 -> { drawCircle(color, 8 * u, style = s); line(12f, 7f, 12f, 12f); line(12f, 12f, 16f, 14f) }
                else -> { drawCircle(color, 4 * u, Offset(12 * u, 8 * u), style = s); line(4f, 21f, 8f, 15f); line(8f, 15f, 16f, 15f); line(16f, 15f, 20f, 21f) }
            }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(32.dp))
        .background(Color(0xFF161616)).animateContentSize().padding(20.dp)) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, Arrangement.SpaceBetween) {
            Text(title, style = style(18)); Text(if (open) "−" else "+", style = style(18, Color.Gray))
        }
        if (open) content()
    }
}

@Composable
private fun Swatches(label: String, colors: List<Color>, current: Color, pick: (Color) -> Unit) {
    Text(label, style = style(14, Color.Gray), modifier = Modifier.padding(top = 16.dp, bottom = 10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        colors.forEach { c ->
            Box(Modifier.size(42.dp).clip(CircleShape).background(c)
                .border(if (c == current) 3.dp else 1.dp, if (c == current) Color.Gray else Color(0x55FFFFFF), CircleShape)
                .clickable { pick(c); Cfg.save() })
        }
    }
}

@Composable
private fun Range(label: String, value: Float, range: ClosedFloatingPointRange<Float>, set: (Float) -> Unit) {
    Text(label, style = style(14, Color.Gray), modifier = Modifier.padding(top = 16.dp))
    Slider(value, set, valueRange = range, onValueChangeFinished = { Cfg.save() },
        colors = SliderDefaults.colors(thumbColor = Cfg.accent, activeTrackColor = Cfg.accent))
}

@Composable
fun Profile(store: Store) {
    val context = LocalContext.current
    val file = File(context.filesDir, "pfp")
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
            Cfg.photo++
        }
    }
    val photo = remember(Cfg.photo) {
        if (!file.exists()) null else {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, size)
            val small = BitmapFactory.Options().apply { inSampleSize = maxOf(1, size.outWidth / 400) }
            BitmapFactory.decodeFile(file.path, small)?.asImageBitmap()
        }
    }
    Text("Profile", style = style(58))
    Column(Modifier.padding(vertical = 22.dp).fillMaxWidth().clip(RoundedCornerShape(Cfg.radius.dp))
        .background(Brush.linearGradient(listOf(Color.White, Cfg.accent))).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(128.dp).clip(CircleShape).background(Ink).clickable { picker.launch("image/*") }, Alignment.Center) {
            if (photo != null) Image(photo, "Profile photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Text("+", style = style(48))
        }
        Spacer(Modifier.height(14.dp))
        Field(Cfg.name, "Name", style(30, Ink, 600)) { Cfg.name = it.take(24); Cfg.save() }
        Field(Cfg.bio, "Bio", style(14, Ink.copy(alpha = .6f))) { Cfg.bio = it.take(60); Cfg.save() }
        Text("${store.notes.size} notes, ${store.notes.count { it.pinned }} pinned, ${store.tasks.count { it.done }} tasks done",
            style = style(14, Ink, 500), modifier = Modifier.padding(top = 16.dp))
    }
    Group("Colours") {
        Swatches("Accent", listOf(Color.White) + Cards.take(4), Cfg.accent) { Cfg.accent = it }
        var paste by remember { mutableStateOf("") }
        var status by remember { mutableStateOf("Import") }
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        Box(Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0xFF262626)).padding(16.dp)) {
            Field(paste, "Paste palette JSON from any AI", style(14), Modifier.fillMaxWidth()) { paste = it; status = "Import" }
        }
        Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
            Pill("Copy AI prompt", false) {
                clipboard.setText(androidx.compose.ui.text.AnnotatedString("Make a dark notes app palette. Reply with only JSON like {\"background\":\"#000000\",\"accent\":\"#ffffff\",\"cards\":[\"#f08056\",\"#f8d548\",\"#a9d86e\",\"#94b9ee\",\"#f6ecc9\"]}. background very dark, accent and 5 cards light. Theme: "))
            }
            Pill(status, true) { status = if (importPalette(paste)) "Applied" else "Invalid JSON" }
        }
        Swatches("Background", listOf(Color.Black, Color(0xFF0B1024), Color(0xFF08170F), Color(0xFF180B1B)), Cfg.bg) { Cfg.bg = it }
    }
    Group("Typography") {
        Row(Modifier.padding(top = 16.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            listOf("Modern", "Serif", "Mono", "Hand").forEachIndexed { i, n -> Pill(n, Cfg.font == i) { Cfg.font = i; Cfg.save() } }
        }
    }
    Group("Layout") {
        Range("Rounded corners", Cfg.radius, 6f..48f) { Cfg.radius = it }
        Range("Card stacking", Cfg.overlap, -14f..54f) { Cfg.overlap = it }
        Range("Card height", Cfg.height, 130f..200f) { Cfg.height = it }
    }
}

fun writeText(context: Context, uri: Uri, note: Note) {
    context.contentResolver.openOutputStream(uri)?.use { it.write("${note.title}\n\n${note.body}".toByteArray()) }
}

fun writePng(context: Context, uri: Uri, note: Note) {
    fun block(text: String, size: Float) = TextPaint(1).let { paint ->
        paint.textSize = size; paint.color = Ink.toArgb()
        paint.typeface = context.resources.getFont(R.font.outfit); paint.fontVariationSettings = "'wght' 400"
        StaticLayout.Builder.obtain(text, 0, text.length, paint, 960).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(8f, 1f).build()
    }
    val title = block(note.title.ifEmpty { "Untitled" }, 84f)
    val body = block(note.body, 44f)
    val height = minOf(8000, maxOf(1080, title.height + body.height + 200))
    val bitmap = android.graphics.Bitmap.createBitmap(1080, height, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.drawColor(Cards[note.color].toArgb())
    canvas.translate(60f, 70f); title.draw(canvas)
    canvas.translate(0f, title.height + 40f); body.draw(canvas)
    canvas.translate(-60f, 0f)
    val screen = context.resources.displayMetrics
    drawBoard(context, canvas, note.id, 1080f / screen.widthPixels)
    context.contentResolver.openOutputStream(uri)?.use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
}
