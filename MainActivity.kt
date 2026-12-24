@file:OptIn(ExperimentalSharedTransitionApi::class, ExperimentalTextApi::class, ExperimentalFoundationApi::class)
package com.rawdev.blip

import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Note(val id: Long, val title: String, val body: String, val color: Int, val folder: String, val pinned: Boolean = false)
data class Task(val id: Long, val text: String, val done: Boolean = false)

val Cards = mutableStateListOf(Color(0xFFF08056), Color(0xFFF8D548), Color(0xFFA9D86E), Color(0xFF94B9EE), Color(0xFFF6ECC9))
val Ink = Color(0xFF15130D)
val Outfit = FontFamily(listOf(400, 500, 600).map {
    Font(R.font.outfit, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})
fun style(size: Int, color: Color = Color.White, weight: Int = 400) =
    TextStyle(color = color, fontSize = size.sp, fontFamily = when (Cfg.font) { 1 -> FontFamily.Serif; 2 -> FontFamily.Monospace; 3 -> FontFamily.Cursive; else -> Outfit }, fontWeight = FontWeight(weight), lineHeight = (size * 1.15f).sp)

class Store(private val prefs: SharedPreferences) {
    val notes = mutableStateListOf<Note>()
    val tasks = mutableStateListOf<Task>()
    val folders = mutableStateListOf<String>()

    init {
        val saved = prefs.getString("data", null)
        if (saved == null) {
            folders.addAll(listOf("Ideas", "Work", "Personal"))
            notes.add(Note(1, "Plan for the day", "Buy food, gym, edit reel", 0, "Personal"))
            notes.add(Note(2, "Reel hook ideas", "Show the result first, then explain how.", 1, "Ideas"))
            notes.add(Note(3, "Video script", "Hook, story, payoff, call to action.", 3, "Work"))
            tasks.add(Task(1, "Write the script"))
            tasks.add(Task(2, "Record voiceover"))
        } else {
            val o = JSONObject(saved)
            val f = o.getJSONArray("folders")
            for (i in 0 until f.length()) folders.add(f.getString(i))
            val n = o.getJSONArray("notes")
            for (i in 0 until n.length()) n.getJSONObject(i).let {
                notes.add(Note(it.getLong("id"), it.getString("t"), it.getString("b"), it.getInt("c"), it.getString("k"), it.getBoolean("p")))
            }
            val t = o.getJSONArray("tasks")
            for (i in 0 until t.length()) t.getJSONObject(i).let {
                tasks.add(Task(it.getLong("id"), it.getString("t"), it.getBoolean("d")))
            }
        }
    }

    fun save() {
        val n = JSONArray()
        notes.forEach { n.put(JSONObject().put("id", it.id).put("t", it.title).put("b", it.body).put("c", it.color).put("k", it.folder).put("p", it.pinned)) }
        val t = JSONArray()
        tasks.forEach { t.put(JSONObject().put("id", it.id).put("t", it.text).put("d", it.done)) }
        prefs.edit().putString("data", JSONObject().put("notes", n).put("tasks", t).put("folders", JSONArray(folders.toList())).toString()).apply()
    }

    fun update(note: Note) {
        val i = notes.indexOfFirst { it.id == note.id }
        if (i >= 0) { notes[i] = note; save() }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(getSharedPreferences("blip", MODE_PRIVATE))
        Cfg.load(getSharedPreferences("cfg", MODE_PRIVATE))
        setContent { App(store) }
    }
}

@Composable
fun App(store: Store) {
    var open by remember { mutableStateOf<Long?>(null) }
    SharedTransitionLayout(Modifier.fillMaxSize().background(Color.Black)) {
        AnimatedContent(open, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(300)) }, label = "note") { id ->
            if (id == null) Home(store, this@SharedTransitionLayout, this) { open = it }
            else Editor(store, id, this@SharedTransitionLayout, this) { open = null }
        }
    }
}

val LocalShatter = staticCompositionLocalOf<(Burst) -> Unit> { {} }

@Composable
fun Pill(text: String, on: Boolean, onHold: () -> Unit = {}, onClick: () -> Unit) {
    val bg by animateColorAsState(if (on) Color.White else Color(0xFF1D1D1D), label = "pill")
    Box(Modifier.height(48.dp).clip(CircleShape).background(bg).combinedClickable(onClick = onClick, onLongClick = onHold)
        .padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
        Text(text, style = style(16, if (on) Color.Black else Color.White, 500))
    }
}

@Composable
fun Field(value: String, hint: String, textStyle: TextStyle, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    BasicTextField(value, onChange, modifier, textStyle = textStyle, cursorBrush = SolidColor(textStyle.color),
        decorationBox = { inner -> Box { if (value.isEmpty()) Text(hint, style = textStyle, modifier = Modifier.alpha(.35f)); inner() } })
}

@Composable
fun Home(store: Store, shared: SharedTransitionScope, visible: AnimatedVisibilityScope, open: (Long) -> Unit) {
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
    var folder by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("All") }
    var sheet by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<String?>(null) }
    var deleted by remember { mutableStateOf<Pair<Int, Note>?>(null) }
    var burst by remember { mutableStateOf<Burst?>(null) }
    var chat by remember { mutableStateOf(false) }
    BackHandler(chat) { chat = false }
    BackHandler(sheet || naming != null) { sheet = false; naming = null }
    LaunchedEffect(deleted) { if (deleted != null) { delay(4500); deleted = null } }

    CompositionLocalProvider(LocalShatter provides { b: Burst -> burst = b }) {
    Box(Modifier.fillMaxSize().background(Cfg.bg).drawBehind {
        val step = 11.dp.toPx()
        var x = 0f
        while (x < size.width) {
            var y = 0f
            while (y < size.height) { drawCircle(Color(0x17FFFFFF), 1.dp.toPx(), Offset(x, y)); y += step }
            x += step
        }
    }) {
        AnimatedContent(tab, label = "tab", transitionSpec = {
            val d = if (targetState > initialState) 1 else -1
            (slideInHorizontally(spring(.75f, 300f)) { d * it / 4 } + scaleIn(initialScale = .8f) + fadeIn()) togetherWith
                (slideOutHorizontally(tween(220)) { -d * it / 4 } + scaleOut(targetScale = .8f) + fadeOut(tween(180)))
        }) { page ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 24.dp, bottom = 130.dp)) {
                if (page == 0) {
                    Text(SimpleDateFormat("EEEE, d MMMM", Locale.ENGLISH).format(Date()), style = style(15, Color.Gray))
                    Text("My\nNotes", style = style(58))
                    Row(Modifier.padding(vertical = 22.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                        (listOf("All") + store.folders).forEach { f ->
                            Pill(f, f == folder, onHold = {
                                if (f != "All") {
                                    store.folders.remove(f)
                                    store.notes.toList().filter { it.folder == f }.forEach { store.update(it.copy(folder = "")) }
                                    folder = "All"; store.save()
                                }
                            }) { folder = f }
                        }
                        Pill("+ Folder", false) { naming = "" }
                    }
                    val list = store.notes.filter { folder == "All" || it.folder == folder }.sortedByDescending { it.pinned }
                    Column(verticalArrangement = Arrangement.spacedBy((-Cfg.overlap).dp)) {
                        list.forEachIndexed { i, n ->
                            key(n.id) {
                                NoteCard(i + 1, n, shared, visible, tab == 0, { open(n.id) }) {
                                    deleted = store.notes.indexOf(n) to n
                                    store.notes.remove(n); store.save()
                                }
                            }
                        }
                    }
                } else if (page == 1) Today(store)
                else if (page == 2) {
                    var query by remember { mutableStateOf("") }
                    Text("Search", style = style(58))
                    Box(Modifier.padding(vertical = 22.dp).fillMaxWidth().clip(CircleShape).background(Color(0xFF1D1D1D)).padding(18.dp)) {
                        Field(query, "Search your notes", style(16), Modifier.fillMaxWidth()) { query = it }
                    }
                    val found = store.notes.filter { (it.title + " " + it.body).contains(query, ignoreCase = true) }
                    if (found.isEmpty()) Text("No notes match. Try another word.", style = style(16, Color.Gray))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        found.forEachIndexed { i, n ->
                            key(n.id) {
                                NoteCard(i + 1, n, shared, visible, tab == 2, { open(n.id) }) {
                                    deleted = store.notes.indexOf(n) to n
                                    store.notes.remove(n); store.save()
                                }
                            }
                        }
                    }
                } else if (page == 3) Profile(store)
                else ClockPage()
            }
        }

        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(130.dp)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000), Color.Black))))
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Row(Modifier.clip(CircleShape).background(Color(0xFF232323)).padding(6.dp), Arrangement.spacedBy(4.dp)) {
                listOf(0, 1, 4, 2, 3).forEach { i -> TabIcon(i, tab == i) { tab = i } }
            }
            Pill("+ New", true) { sheet = true }
        }

        deleted?.let { (index, note) ->
            Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp)) {
                Pill("Note deleted. Undo", true) {
                    store.notes.add(index.coerceIn(0, store.notes.size), note); store.save(); deleted = null
                }
            }
        }

        Box(Modifier.align(Alignment.TopEnd).padding(top = 20.dp, end = 14.dp)) { Pill("AI", false) { chat = true } }
        AnimatedVisibility(sheet, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color(0xBB000000)).pointerInput(Unit) { detectTapGestures { sheet = false } })
        }
        AnimatedVisibility(sheet, Modifier.align(Alignment.BottomCenter),
            enter = scaleIn(spring(.72f, 380f), .2f, TransformOrigin(.9f, 1f)) + fadeIn(),
            exit = scaleOut(tween(260), .2f, TransformOrigin(.9f, 1f)) + fadeOut(tween(260))) {
            Column(Modifier.padding(8.dp).clip(RoundedCornerShape(40.dp)).background(Color(0xFF161616)).padding(14.dp), Arrangement.spacedBy(8.dp)) {
                Text("Start with", style = style(30), modifier = Modifier.padding(8.dp))
                listOf(Triple("Blank note", "", 4), Triple("Checklist", "○ First thing", 0),
                    Triple("Idea", "The idea:\n\nWhy it matters:", 1), Triple("Video script", "Hook:\n\nStory:\n\nCall to action:", 3))
                    .chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { (name, body, color) ->
                                Box(Modifier.weight(1f).height(118.dp).clip(RoundedCornerShape(32.dp)).background(Cards[color]).clickable {
                                    val n = Note(System.currentTimeMillis(), "", body, color, if (folder == "All") "" else folder)
                                    store.notes.add(0, n); store.save(); sheet = false; open(n.id)
                                }.padding(18.dp)) { Text(name, style = style(22, Ink, 500)) }
                            }
                        }
                    }
            }
        }

        burst?.let { Shatter(it) { burst = null } }
        AnimatedVisibility(chat, enter = scaleIn(spring(.75f, 320f), .1f, TransformOrigin(.9f, .05f)) + fadeIn(),
            exit = scaleOut(tween(240), .1f, TransformOrigin(.9f, .05f)) + fadeOut(tween(240))) { Assistant(store) { chat = false } }

        naming?.let { name ->
            Box(Modifier.fillMaxSize().background(Color(0xCC000000)), Alignment.Center) {
                Column(Modifier.padding(24.dp).fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(Color(0xFF1A1A1A)).padding(20.dp), Arrangement.spacedBy(16.dp)) {
                    Field(name, "Folder name", style(22), Modifier.fillMaxWidth()) { naming = it.take(18) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("Cancel", false) { naming = null }
                        Pill("Save", true) {
                            val v = name.trim()
                            if (v.isNotEmpty() && v != "All" && v !in store.folders) { store.folders.add(v); store.save(); folder = v }
                            naming = null
                        }
                    }
                }
            }
        }
    }
}
    }

@Composable
fun NoteCard(number: Int, n: Note, shared: SharedTransitionScope, visible: AnimatedVisibilityScope, morph: Boolean, onOpen: () -> Unit, onDelete: () -> Unit) {
    var area by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val shatter = LocalShatter.current
    val scope = rememberCoroutineScope()
    val burn = remember { Animatable(0f) }
    val tap by rememberUpdatedState(onOpen)
    val remove by rememberUpdatedState(onDelete)
    Row {
        Box(Modifier.padding(top = 18.dp, end = 10.dp).size(40.dp).clip(CircleShape).background(Color(0xFF222222)), Alignment.Center) {
            Text("$number", style = style(16))
        }
        val bounds = if (morph) with(shared) { Modifier.sharedBounds(rememberSharedContentState("note${n.id}"), visible) } else Modifier
        Box(Modifier.weight(1f).then(bounds).height(Cfg.height.dp).clip(RoundedCornerShape(Cfg.radius.dp)).background(Cards[n.color])
            .background(Brush.linearGradient(listOf(Color(0x80FFFFFF), Color.Transparent, Color(0x1C000000))))
            .onGloballyPositioned { area = it.boundsInRoot() }
            .drawWithContent { drawContent(); drawCircle(Color(0xCCE5383B), size.width * 1.2f * burn.value, Offset(size.width / 2, size.height / 3)) }
            .pointerInput(n.id) {
                detectTapGestures(
                    onPress = {
                        val job = scope.launch { delay(220); burn.animateTo(1f, tween(850)); shatter(Burst(area, Color(0xFFE5383B))); remove() }
                        tryAwaitRelease()
                        job.cancel()
                        scope.launch { burn.animateTo(0f, tween(200)) }
                    },
                    onLongPress = {},
                    onTap = { tap() })
            }.padding(horizontal = 18.dp, vertical = 22.dp)) {
            Column {
                Text(n.title.ifEmpty { "Untitled" }, style = style(23, Ink, 500), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Text(n.body.replace('\n', ' '), style = style(14, Ink.copy(alpha = .7f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun Today(store: Store) {
    var draft by remember { mutableStateOf("") }
    val progress by animateFloatAsState(if (store.tasks.isEmpty()) 0f else store.tasks.count { it.done }.toFloat() / store.tasks.size, spring(.6f), label = "p")
    Text("Today", style = style(58))
    Column(Modifier.padding(vertical = 22.dp).fillMaxWidth().clip(RoundedCornerShape(34.dp)).background(Color.White).padding(24.dp)) {
        Text("${(progress * 100).toInt().coerceIn(0, 100)}%", style = style(56, Color.Black))
        Text("of today’s plan done", style = style(16, Color.Black))
        Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(10.dp).clip(CircleShape).background(Color(0xFFEEEEEE))) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(Cards[0]))
        }
    }
    store.tasks.forEachIndexed { i, t ->
        Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(if (t.done) Cards[2] else Color(0xFF1D1D1D)).clickable {
                store.tasks[i] = t.copy(done = !t.done); store.save()
            }, Alignment.Center) { Text("${i + 1}", style = style(16, if (t.done) Color.Black else Color.White)) }
            Row(Modifier.padding(start = 12.dp).weight(1f).clip(RoundedCornerShape(26.dp)).background(Color(0xFF191919)).padding(20.dp)) {
                Field(t.text, "Task", style(17, if (t.done) Color.Gray else Color.White), Modifier.weight(1f)) {
                    store.tasks[i] = t.copy(text = it); store.save()
                }
                Text("✕", style = style(16, Color.Gray), modifier = Modifier.clickable { store.tasks.remove(t); store.save() })
            }
        }
    }
    Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Box(Modifier.weight(1f).clip(CircleShape).background(Color(0xFF262626)).padding(16.dp)) {
            Field(draft, "Add to today’s plan", style(16), Modifier.fillMaxWidth()) { draft = it }
        }
        Pill("Add", true) {
            if (draft.isNotBlank()) { store.tasks.add(Task(System.currentTimeMillis(), draft.trim())); store.save(); draft = "" }
        }
    }
}

@Composable
fun Editor(store: Store, id: Long, shared: SharedTransitionScope, visible: AnimatedVisibilityScope, close: () -> Unit) {
    var note by remember(id) { mutableStateOf(store.notes.firstOrNull { it.id == id } ?: Note(id, "", "", 4, "")) }
    fun change(n: Note) { note = n; store.update(n) }
    BackHandler { close() }
    val context = androidx.compose.ui.platform.LocalContext.current
    val saveText = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) writeText(context, uri, note)
    }
    val saveImage = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) writePng(context, uri, note)
    }
    val paper by animateColorAsState(lerp(Cards[note.color], Color(0xFFFDF8E6), if (note.color == 4) 0f else .55f), label = "paper")
    val bounds = with(shared) { Modifier.sharedBounds(rememberSharedContentState("note$id"), visible) }
    Column(Modifier.fillMaxSize().then(bounds).background(paper).imePadding().padding(18.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Pill("‹ Back", false) { close() }
            Pill(if (note.pinned) "Pinned" else "Pin", note.pinned) { change(note.copy(pinned = !note.pinned)) }
        }
        Spacer(Modifier.height(28.dp))
        Field(note.title, "Title", style(52, Ink), Modifier.fillMaxWidth()) { change(note.copy(title = it)) }
        Spacer(Modifier.height(20.dp))
        val board = remember(id) { Board(context, id) }
        var field by remember(id) { mutableStateOf(TextFieldValue(note.body)) }
        var tray by remember { mutableStateOf(0) }
        fun wrap(mark: String, line: Boolean = false) {
            val text = note.body
            val a = minOf(field.selection.min, text.length)
            val b = minOf(field.selection.max, text.length)
            val start = if (line) text.lastIndexOf('\n', a - 1) + 1 else a
            val result = if (line) text.substring(0, start) + mark + text.substring(start)
                else text.substring(0, a) + mark + text.substring(a, b) + mark + text.substring(b)
            field = TextFieldValue(result, androidx.compose.ui.text.TextRange(if (line) a + mark.length else b + mark.length))
            change(note.copy(body = result))
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            val look = style(19, Ink).copy(lineHeight = 30.sp)
            BasicTextField(if (field.text == note.body) field else TextFieldValue(note.body), { field = it; change(note.copy(body = it.text)) },
                Modifier.fillMaxWidth().heightIn(min = 300.dp), textStyle = look, visualTransformation = Markup)
        }
        BoardLayer(board)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.SpaceBetween) {
            Text("${note.body.split(Regex("\\s+")).count { it.isNotBlank() }} words", style = style(13, Color.Gray))
            Text("Folder: ${note.folder.ifEmpty { "None" }}", style = style(13, Color.Gray), modifier = Modifier.clickable {
                val all = listOf("") + store.folders
                change(note.copy(folder = all[(all.indexOf(note.folder) + 1) % all.size]))
            })
        }
        if (tray == 1 || board.selected != null) BoardTools(board)
        if (tray == 2) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
            Pill("Bold", false) { wrap("**") }
            Pill("Italic", false) { wrap("*") }
            Pill("Underline", false) { wrap("__") }
            Pill("Heading", false) { wrap("# ", true) }
            Pill("Mark", false) { wrap("==") }
            Pill("Bullet", false) { wrap("• ", true) }
        }
        if (tray == 3) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
            Pill("Save TXT", false) { saveText.launch("${note.title.ifEmpty { "note" }}.txt") }
            Pill("Save PNG", false) { saveImage.launch("${note.title.ifEmpty { "note" }}.png") }
            Pill("Delete", false) { store.notes.removeAll { it.id == id }; store.save(); close() }
        }
        Row(Modifier.fillMaxWidth().clip(CircleShape).background(Color.Black).padding(6.dp), Arrangement.SpaceBetween) {
            ToolIcon(0, tray == 1) { tray = if (tray == 1) 0 else 1 }
            ToolIcon(1, tray == 2) { tray = if (tray == 2) 0 else 2 }
            ToolIcon(2, false) { wrap("○ ", true) }
            ToolIcon(3, false) { change(note.copy(color = (note.color + 1) % Cards.size)) }
            ToolIcon(4, tray == 3) { tray = if (tray == 3) 0 else 3 }
        }
    }
}

private fun lerp(a: Color, b: Color, t: Float) = androidx.compose.ui.graphics.lerp(a, b, t)
