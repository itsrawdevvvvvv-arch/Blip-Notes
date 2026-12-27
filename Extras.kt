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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.launch

object Cfg {
    private lateinit var prefs: SharedPreferences
    var name by mutableStateOf("Your name")
    var bio by mutableStateOf("Write something about you")
    var radius by mutableStateOf(32f)
    var overlap by mutableStateOf(54f)
    var height by mutableStateOf(150f)
    var textSize by mutableStateOf(19f)
    var titleSize by mutableStateOf(58f)
    var titleWeight by mutableStateOf(400f)
    var accent by mutableStateOf(Color.White)
    var bg by mutableStateOf(Color.Black)
    var pattern by mutableStateOf(0)
    var ruled by mutableStateOf(false)
    var speed by mutableStateOf(1f)
    var vibrate by mutableStateOf(true)
    var reduceMotion by mutableStateOf(false)
    var numbers by mutableStateOf(true)
    var labels by mutableStateOf(true)
    var font by mutableStateOf(0)
    var photo by mutableStateOf(0)
    var custom by mutableStateOf<FontFamily?>(null)
    private val defaults = listOf(Color(0xFFF08056), Color(0xFFF8D548), Color(0xFFA9D86E), Color(0xFF94B9EE), Color(0xFFF6ECC9))

    fun load(p: SharedPreferences) {
        prefs = p
        name = p.getString("name", name)!!
        bio = p.getString("bio", bio)!!
        if (!p.getBoolean("ios1", false)) p.edit().putFloat("radius", 20f).putFloat("overlap", 0f).putFloat("height", 130f)
            .putFloat("titleSize", 40f).putFloat("titleWeight", 700f).putBoolean("ios1", true).apply()
        radius = p.getFloat("radius", radius)
        overlap = p.getFloat("overlap", overlap)
        height = p.getFloat("height", height)
        textSize = p.getFloat("textSize", textSize)
        titleSize = p.getFloat("titleSize", titleSize)
        titleWeight = p.getFloat("titleWeight", titleWeight)
        accent = Color(p.getInt("accent", accent.toArgb()))
        bg = Color(p.getInt("bg", bg.toArgb()))
        pattern = p.getInt("pattern", 0)
        ruled = p.getBoolean("ruled", false)
        val savedSpeed = p.getFloat("speed", 1f)
        speed = if (savedSpeed == .7f) 1f / .7f else if (savedSpeed == 1.4f) 1f / 1.4f else savedSpeed.coerceIn(.1f, 2f)
        vibrate = p.getBoolean("vibrate", true)
        reduceMotion = p.getBoolean("reduceMotion", false)
        numbers = p.getBoolean("numbers", true)
        labels = p.getBoolean("labels", true)
        font = p.getInt("font", 0)
        try {
            p.getString("cards", null)?.split(",")?.map { Color(it.toInt()) }
                ?.takeIf { it.size == 5 }?.let { Cards.clear(); Cards.addAll(it) }
        } catch (e: Throwable) { }
    }

    fun save() = prefs.edit().putString("name", name).putString("bio", bio).putFloat("radius", radius)
        .putFloat("overlap", overlap).putFloat("height", height).putFloat("textSize", textSize)
        .putFloat("titleSize", titleSize).putFloat("titleWeight", titleWeight)
        .putInt("accent", accent.toArgb()).putInt("bg", bg.toArgb()).putInt("pattern", pattern)
        .putBoolean("ruled", ruled).putFloat("speed", speed).putBoolean("vibrate", vibrate).putBoolean("reduceMotion", reduceMotion)
        .putBoolean("numbers", numbers).putBoolean("labels", labels).putInt("font", font)
        .putString("cards", Cards.joinToString(",") { it.toArgb().toString() }).apply()

    fun loadFont(file: File): Boolean = try {
        android.graphics.Typeface.Builder(file).build()!!
        custom = FontFamily(androidx.compose.ui.text.font.Font(file))
        true
    } catch (e: Throwable) { false }

    /* colours only back to the HTML defaults, other settings untouched */
    fun resetColours() {
        accent = Color.White; bg = Color.Black
        Cards.clear(); Cards.addAll(defaults); save()
    }

    fun reset() {
        radius = 32f; overlap = 54f; height = 150f; textSize = 19f; titleSize = 58f; titleWeight = 400f
        accent = Color.White; bg = Color.Black; pattern = 0; ruled = false; speed = 1f
        vibrate = true; reduceMotion = false; numbers = true; labels = true; font = 0
        Cards.clear(); Cards.addAll(defaults); save()
    }
}

@Composable
fun TabIcon(kind: Int, selected: Boolean, onClick: () -> Unit) {
    val color by animateColorAsState(if (selected) Color.Black else Color.White, label = "tabColor")
    val pop by animateFloatAsState(if (selected) 1.12f else 1f, settle<Float>(stiffness = 420f, damping = .65f), label = "tabPop")
    Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClick), Alignment.Center) {
        Canvas(Modifier.size(22.dp).graphicsLayer { scaleX = pop; scaleY = pop }) {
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
        .background(Color(0xFF161616)).animateContentSize(spring(dampingRatio = .85f, stiffness = 300f * Cfg.speed * Cfg.speed)).padding(20.dp)) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, Arrangement.SpaceBetween) {
            Text(title, style = style(18)); Text(if (open) "−" else "+", style = style(18, Color.Gray))
        }
        if (open) Column(Modifier.rise(0, from = .92f)) { content() }
    }
}

@Composable
private fun Swatches(label: String, colors: List<Color>, current: Color, pick: (Color) -> Unit) {
    Text(label, style = style(14, Color.Gray), modifier = Modifier.padding(top = 16.dp, bottom = 10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        colors.forEach { c ->
            val on = c == current
            val ring by animateDpAsState(if (on) 3.dp else 1.dp, spring(dampingRatio = .78f, stiffness = 420f * Cfg.speed * Cfg.speed), label = "ring")
            val line by animateColorAsState(if (on) Color.Gray else Color(0x55FFFFFF), label = "ringLine")
            val pop by animateFloatAsState(if (on) 1.12f else 1f, settle<Float>(stiffness = 420f, damping = .65f), label = "swatchPop")
            Box(Modifier.size(42.dp).graphicsLayer { scaleX = pop; scaleY = pop }.clip(CircleShape).background(c)
                .border(ring, line, CircleShape)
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
    Row(Modifier.cascade(0), verticalAlignment = Alignment.CenterVertically) {
        LogoImage(54)
        Spacer(Modifier.width(14.dp))
        Text("Profile", style = style(Cfg.titleSize.toInt(), weight = Cfg.titleWeight.toInt()))
    }
    Column(Modifier.cascade(1).padding(vertical = 22.dp).fillMaxWidth().clip(RoundedCornerShape(Cfg.radius.dp))
        .background(Brush.linearGradient(listOf(Color.White, Cfg.accent))).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(128.dp).clip(CircleShape).background(Ink).clickable { picker.launch("image/*") }, Alignment.Center) {
            if (photo != null) Image(photo, "Profile photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Text("+", style = style(48))
        }
        Spacer(Modifier.height(14.dp))
        Field(Cfg.name, "Name", style(30, Ink, 600).copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth()) { Cfg.name = it.take(24); Cfg.save() }
        Field(Cfg.bio, "Bio", style(14, Ink.copy(alpha = .6f)).copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth()) { Cfg.bio = it.take(60); Cfg.save() }
        Text("${store.notes.size} notes, ${store.notes.count { it.pinned }} pinned, ${store.tasks.count { it.done }} tasks done",
            style = style(14, Ink, 500), modifier = Modifier.padding(top = 16.dp))
    }
    if (photo != null) Text("Remove photo", style = style(14, Color.Gray), modifier = Modifier.cascade(2).clickable { file.delete(); Cfg.photo++ }.padding(bottom = 12.dp))
    Box(Modifier.cascade(3)) { Group("Colours") {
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
        Row(Modifier.padding(top = 8.dp)) {
            Pill("Reset colours to default", false) { Cfg.resetColours(); status = "Default colours back" }
        }
        Choice("Pattern", listOf("Dots" to 0, "Lines" to 1, "Plain" to 2), Cfg.pattern) { Cfg.pattern = it }
        Swatches("Background", listOf(Color.Black, Color(0xFF0B1024), Color(0xFF08170F), Color(0xFF180B1B)), Cfg.bg) { Cfg.bg = it }
    }
    }
    Box(Modifier.cascade(4)) { Group("Layout") {
        Range("Rounded corners", Cfg.radius, 6f..48f) { Cfg.radius = it }
        Range("Card stacking (left gives gaps)", Cfg.overlap, -14f..54f) { Cfg.overlap = it }
        Range("Card height", Cfg.height, 130f..200f) { Cfg.height = it }
        Choice("Timeline numbers", listOf("Show" to true, "Hide" to false), Cfg.numbers) { Cfg.numbers = it }
        Choice("Folder labels", listOf("Show" to true, "Hide" to false), Cfg.labels) { Cfg.labels = it }
    } }
    Box(Modifier.cascade(5)) { Group("Typography") {
        Choice("Font", listOf("Modern" to 0, "Serif" to 1, "Mono" to 2, "Hand" to 3, "System" to 4, "Imported" to 5), Cfg.font) { Cfg.font = it }
        Range("Title size", Cfg.titleSize, 36f..72f) { Cfg.titleSize = it }
        Range("Title weight", Cfg.titleWeight, 300f..700f) { Cfg.titleWeight = it }
        var note by remember { mutableStateOf("Import a font file") }
        val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) {
                val target = File(context.filesDir, "font_new")
                context.contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } }
                if (Cfg.loadFont(target)) {
                    val kept = File(context.filesDir, "font")
                    target.copyTo(kept, overwrite = true)
                    Cfg.loadFont(kept); Cfg.font = 5; Cfg.save()
                } else note = "That file is not a font"
            }
        }
        Spacer(Modifier.height(12.dp))
        Pill(note, false) { fontPicker.launch("*/*") }
    } }
    Box(Modifier.cascade(6)) { Group("Editor") {
        Range("Text size", Cfg.textSize, 15f..26f) { Cfg.textSize = it }
        Choice("Paper", listOf("Plain" to false, "Ruled" to true), Cfg.ruled) { Cfg.ruled = it }
    } }
    Box(Modifier.cascade(7)) { Group("Motion and feel") {
        SpeedSlider()
        Choice("Vibration", listOf("On" to true, "Off" to false), Cfg.vibrate) { Cfg.vibrate = it }
        Choice("Reduce motion (plain fades)", listOf("On" to true, "Off" to false), Cfg.reduceMotion) { Cfg.reduceMotion = it }
    } }
    Box(Modifier.cascade(8)) { Group("Voice typing") { VoiceSettings() } }
    Box(Modifier.cascade(9)) { Group("Backup") { BackupGroup(store) } }
    Box(Modifier.cascade(10)) { Group("App icon") {
        Text("Put the decided Blip logo on your home screen as a shortcut. The app drawer icon changes with the workflow file.", style = style(14, Color.Gray), modifier = Modifier.padding(top = 12.dp, bottom = 12.dp))
        Pill("Add Blip logo to home screen", true) { pinLogoShortcut(context) }
    } }
    Box(Modifier.cascade(11)) { Pill("Reset look to default", false) { Cfg.reset() } }
}

@Composable
private fun BackupGroup(store: Store) {
    val context = LocalContext.current
    var status by remember { mutableStateOf("") }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) status = try {
            context.contentResolver.openOutputStream(uri)?.use { it.write(store.backup().toByteArray()) }
            "Saved ${store.notes.size} notes to the file"
        } catch (e: Throwable) { "Could not save: ${e.message}" }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) status = try {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
            if (store.restore(text)) "Restored ${store.notes.size} notes" else "That file is not a Blip backup"
        } catch (e: Throwable) { "Could not read: ${e.message}" }
    }
    Text("Keep a copy of your notes, tasks and folders in one file.", style = style(14, Color.Gray), modifier = Modifier.padding(top = 12.dp, bottom = 12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill("Export backup", false) { status = "Choose where to save"; export.launch("blip-backup.json") }
        Pill("Restore", false) { restore.launch(arrayOf("*/*")) }
    }
    Spacer(Modifier.height(18.dp))
    Text("Auto encrypted backup", style = style(17, weight = 600))
    Text("Set a password and choose a folder — Google Drive folder bhi chalega. Phir app khulte hi roz encrypted backup khud save hoga. Password bhool gaye toh backup nahi khulega, sambhal ke rakhna.",
        style = style(14, Color.Gray), modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
    var password by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) try {
            AutoBackup.chooseFolder(context, uri)
            status = "Backup folder set. Ab Backup now dabao."
        } catch (e: Throwable) { status = "Folder set nahi hua: ${e.message}" }
    }
    val encryptedRestore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            if (password.isBlank()) status = "Pehle upar wahi password likho jo backup banate time rakha tha"
            else scope.launch {
                status = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                        val plain = AutoBackup.decrypt(text, password)
                        when {
                            plain == null -> "Password galat hai ya file encrypted backup nahi hai"
                            store.restore(plain) -> "Encrypted backup restore ho gaya: ${store.notes.size} notes"
                            else -> "Backup khula lekin notes restore nahi hue"
                        }
                    } catch (e: Throwable) { "Restore failed: ${e.message}" }
                }
            }
        }
    }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0xFF262626)).padding(16.dp)) {
        Field(password, if (AutoBackup.hasPassword(context)) "Backup password (set hai, badalne ke liye naya likho)" else "Backup password rakho",
            style(14), Modifier.fillMaxWidth()) { password = it }
    }
    Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill("Set password", false) {
            if (password.length < 4) status = "Password kam se kam 4 characters ka rakho"
            else try { AutoBackup.setPassword(context, password); status = "Password set ho gaya" }
            catch (e: Throwable) { status = "Password set nahi hua: ${e.message}" }
        }
        Pill(if (AutoBackup.folderChosen(context)) "Change folder" else "Choose Drive folder", false) { folderPicker.launch(null) }
        Pill("Backup now", true) {
            status = "Backup ban raha hai…"
            scope.launch {
                status = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    AutoBackup.runNow(context, store, force = true)
                }
            }
        }
        Pill("Restore encrypted", false) { encryptedRestore.launch(arrayOf("*/*")) }
    }
    val last = AutoBackup.lastAt(context)
    Text(if (last == 0L) "Auto backup: abhi tak koi backup nahi" else
        "Last auto backup: " + java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.ENGLISH).format(java.util.Date(last)),
        style = style(13, Color.Gray), modifier = Modifier.padding(top = 10.dp))
    if (status.isNotEmpty()) Text(status, style = style(14, Color.Gray), modifier = Modifier.padding(top = 12.dp))
}

fun shareNote(context: Context, note: Note) {
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
        .putExtra(android.content.Intent.EXTRA_SUBJECT, note.title)
        .putExtra(android.content.Intent.EXTRA_TEXT, (note.title.ifEmpty { "Untitled" } + "\n\n" + note.body).trim())
    context.startActivity(android.content.Intent.createChooser(send, "Share note"))
}

/* one slider: 1x sits in the middle, 0.1x is slowest, 2x is fastest */
@Composable
private fun SpeedSlider() {
    Text("Animation speed", style = style(14, Color.Gray), modifier = Modifier.padding(top = 16.dp))
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text("%.2fx".format(Cfg.speed), style = style(26, weight = 500))
        if (Cfg.speed != 1f) Pill("Back to 1x", false) { Cfg.speed = 1f; Cfg.save() }
    }
    Slider(Cfg.speed, { Cfg.speed = it.coerceIn(.1f, 2f) }, valueRange = .1f..2f, onValueChangeFinished = { Cfg.save() },
        colors = SliderDefaults.colors(thumbColor = Cfg.accent, activeTrackColor = Cfg.accent))
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text("0.1x slow", style = style(12, Color.Gray))
        Text("1x", style = style(12, Color.Gray))
        Text("2x fast", style = style(12, Color.Gray))
    }
}

@Composable
private fun <T> Choice(label: String, options: List<Pair<String, T>>, current: T, set: (T) -> Unit) {
    Text(label, style = style(14, Color.Gray), modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        options.forEach { (name, value) -> Pill(name, value == current) { set(value); Cfg.save() } }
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
    var title = block(note.title.ifEmpty { "Untitled" }, 84f)
    var body = block(note.body, 44f)
    val wanted = title.height + body.height + 200
    if (wanted > 8000) {
        val k = 7800f / wanted
        title = block(note.title.ifEmpty { "Untitled" }, 84f * k)
        body = block(note.body, 44f * k)
    }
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
