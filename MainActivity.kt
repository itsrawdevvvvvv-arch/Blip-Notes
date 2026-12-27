@file:OptIn(ExperimentalTextApi::class, ExperimentalFoundationApi::class)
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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Note(val id: Long, val title: String, val body: String, val color: Int, val folder: String, val pinned: Boolean = false, val cover: String = "")
data class Task(val id: Long, val text: String, val done: Boolean = false)

val Cards = mutableStateListOf(Color(0xFFF08056), Color(0xFFF8D548), Color(0xFFA9D86E), Color(0xFF94B9EE), Color(0xFFF6ECC9))
val Ink = Color(0xFF15130D)
val Outfit = FontFamily(listOf(300, 400, 500, 600, 700).map {
    Font(R.font.outfit, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})
fun style(size: Int, color: Color = Color.White, weight: Int = 400) =
    TextStyle(color = color, fontSize = size.sp, fontFamily = when (Cfg.font) { 1 -> FontFamily.Serif; 2 -> FontFamily.Monospace; 3 -> FontFamily.Cursive; 4 -> FontFamily.Default; 5 -> Cfg.custom ?: Outfit; else -> Outfit }, fontWeight = FontWeight(weight), lineHeight = (size * 1.15f).sp)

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
        } else try { read(JSONObject(saved)) } catch (e: Throwable) {
            notes.clear(); tasks.clear(); folders.clear()
            folders.addAll(listOf("Ideas", "Work", "Personal"))
        }
    }

    private fun read(o: JSONObject) {
        val f = o.optJSONArray("folders") ?: JSONArray()
        for (i in 0 until f.length()) folders.add(f.getString(i))
        val n = o.optJSONArray("notes") ?: JSONArray()
        for (i in 0 until n.length()) n.getJSONObject(i).let {
            notes.add(Note(it.getLong("id"), it.optString("t"), it.optString("b"), it.optInt("c").mod(5), it.optString("k"), it.optBoolean("p"), it.optString("v")))
        }
        val t = o.optJSONArray("tasks") ?: JSONArray()
        for (i in 0 until t.length()) t.getJSONObject(i).let {
            tasks.add(Task(it.getLong("id"), it.optString("t"), it.optBoolean("d")))
        }
    }

    fun data(): JSONObject {
        val n = JSONArray()
        notes.forEach { n.put(JSONObject().put("id", it.id).put("t", it.title).put("b", it.body).put("c", it.color).put("k", it.folder).put("p", it.pinned).put("v", it.cover)) }
        val t = JSONArray()
        tasks.forEach { t.put(JSONObject().put("id", it.id).put("t", it.text).put("d", it.done)) }
        return JSONObject().put("notes", n).put("tasks", t).put("folders", JSONArray(folders.toList()))
    }

    fun save() { prefs.edit().putString("data", data().toString()).apply() }

    /* one file holding notes, tasks and folders */
    fun backup(): String = JSONObject().put("app", "blip-notes").put("version", 1).put("data", data()).toString()

    /* reads a backup back in; returns false and changes nothing when the file is not ours */
    fun restore(text: String): Boolean {
        return try {
            val o = JSONObject(text)
            val d = o.optJSONObject("data") ?: o
            val n = d.optJSONArray("notes") ?: return false
            val t = d.optJSONArray("tasks") ?: JSONArray()
            val f = d.optJSONArray("folders") ?: JSONArray()
            val newNotes = mutableListOf<Note>()
            for (i in 0 until n.length()) n.getJSONObject(i).let {
                newNotes.add(Note(it.getLong("id"), it.optString("t"), it.optString("b"), it.optInt("c").mod(5), it.optString("k"), it.optBoolean("p"), it.optString("v")))
            }
            val newTasks = mutableListOf<Task>()
            for (i in 0 until t.length()) t.getJSONObject(i).let { newTasks.add(Task(it.getLong("id"), it.optString("t"), it.optBoolean("d"))) }
            val newFolders = mutableListOf<String>()
            for (i in 0 until f.length()) newFolders.add(f.getString(i))
            val noteIds = mutableSetOf<Long>()
            var nextNoteId = (newNotes.maxOfOrNull { it.id } ?: 0L) + 1
            val safeNotes = newNotes.map { if (noteIds.add(it.id)) it else it.copy(id = nextNoteId++) }
            val taskIds = mutableSetOf<Long>()
            var nextTaskId = (newTasks.maxOfOrNull { it.id } ?: 0L) + 1
            val safeTasks = newTasks.map { if (taskIds.add(it.id)) it else it.copy(id = nextTaskId++) }
            notes.clear(); notes.addAll(safeNotes); tasks.clear(); tasks.addAll(safeTasks)
            folders.clear(); folders.addAll(newFolders); save()
            true
        } catch (e: Throwable) { false }
    }

    fun update(note: Note) {
        val i = notes.indexOfFirst { it.id == note.id }
        if (i >= 0) { notes[i] = note; save() }
    }
}

/* card preview: markup marks are dropped, lines join into one */
fun cleanPreview(body: String) = body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
    .joinToString(" ") { line ->
        line.removePrefix("○ ").removePrefix("☐ ").removePrefix("☑ ").removePrefix("• ").removePrefix("- ")
            .removePrefix("### ").removePrefix("## ").removePrefix("# ")
            .replace("**", "").replace("__", "").replace("==", "").replace("*", "")
    }

fun wordCount(body: String) = body.replace(Regex("[○☐☑•#*=_]"), " ").split(Regex("\\s+")).count { it.isNotBlank() }

/* marks every hit of the query inside a text */
fun marked(text: String, query: String): AnnotatedString {
    if (query.isBlank()) return AnnotatedString(text)
    val out = AnnotatedString.Builder(text)
    var at = 0
    while (true) {
        val i = text.indexOf(query, at, ignoreCase = true)
        if (i < 0) break
        out.addStyle(SpanStyle(background = Ink, color = Color.White), i, i + query.length)
        at = i + query.length
    }
    return out.toAnnotatedString()
}

class MainActivity : ComponentActivity() {
    private lateinit var store: Store
    private var incoming by mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(getSharedPreferences("blip", MODE_PRIVATE))
        Cfg.load(getSharedPreferences("cfg", MODE_PRIVATE))
        java.io.File(filesDir, "font").let { if (it.exists()) Cfg.loadFont(it) }
        handleShare(intent)
        AutoBackup.maybeRun(this, store)
        setContent { App(store, incoming) }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    /* Share-to-Blip: text shared from any app becomes a note */
    private fun handleShare(intent: android.content.Intent?) {
        if (intent?.action != android.content.Intent.ACTION_SEND) return
        if (intent.type?.startsWith("text/") != true) return
        val text = intent.getStringExtra(android.content.Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (text.isEmpty()) return
        val subject = intent.getStringExtra(android.content.Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        val note = Note(System.currentTimeMillis(), subject.ifEmpty { localTitle(text) }, text, 0, "")
        store.notes.add(0, note)
        store.save()
        incoming = note.id
    }
}

@Composable
fun App(store: Store, incoming: Long? = null) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Long?>(null) }
    var last by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(open) { if (open != null) last = open }
    LaunchedEffect(incoming) { if (incoming != null) open = incoming }
    val shown = open ?: last
    /* HTML openEd/closeEd: clip-path morphs from the tapped card to full screen,
       600ms in / 560ms out, easing E. The card itself never moves and home stays
       composed underneath, so there is no overlap pop like the old shared-element. */
    val morph = remember { Animatable(0f) }
    LaunchedEffect(open) {
        if (open != null) {
            morph.snapTo(0f)
            morph.animateTo(1f, tween(ms(600), easing = Smooth))
        } else if (last != null) {
            morph.animateTo(0f, tween(ms(560), easing = Smooth))
            last = null
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Home(store) { open = it }
        val id = shown
        if (id != null && (open != null || morph.value > 0f)) {
            val p = morph.value
            val bounds = Nav.cardBounds[id]
            val noteColor = Cards[store.notes.firstOrNull { it.id == id }?.color ?: 4]
            val paper = lerp(noteColor, Color(0xFFFDF8E6), .55f)
            Box(Modifier.fillMaxSize()
                .graphicsLayer {
                    val b = bounds
                    if (b != null) {
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(
                            (b.left + b.width / 2) / size.width, (b.top + b.height / 2) / size.height)
                    }
                    scaleX = .35f + .65f * p
                    scaleY = .18f + .82f * p
                    alpha = (.25f + .75f * p).coerceIn(0f, 1f)
                }
                .clip(RoundedCornerShape((Cfg.radius * (1f - p)).dp))
                .background(lerp(noteColor, paper, p))) {
                Box(Modifier.fillMaxSize().graphicsLayer {
                    /* HTML editor children: opacity 0 scale(.92) -> 1, delayed */
                    val child = ((p - .3f) / .7f).coerceIn(0f, 1f)
                    alpha = child
                    scaleX = .92f + .08f * child
                    scaleY = scaleX
                }) {
                    Editor(store, id) { open = null }
                }
            }
        }
    }
}

val LocalShatter = staticCompositionLocalOf<(Burst) -> Unit> { {} }

@Composable
fun Pill(text: String, on: Boolean, onHold: () -> Unit = {}, onClick: () -> Unit) {
    val bg by animateColorAsState(if (on) Color.White else Color(0xFF1D1D1D), label = "pill")
    val touch = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) .95f else 1f, settle<Float>(stiffness = 600f, damping = .65f), label = "press")
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    Box(Modifier.graphicsLayer { scaleX = press; scaleY = press }.height(48.dp).clip(CircleShape).background(bg).combinedClickable(touch, androidx.compose.foundation.LocalIndication.current, onClick = {
        if (Cfg.vibrate) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        onClick()
    }, onLongClick = onHold)
        .padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
        Text(text, style = style(16, if (on) Color.Black else Color.White, 500))
    }
}

@Composable
fun Field(value: String, hint: String, textStyle: TextStyle, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE, onChange: (String) -> Unit) {
    val centred = textStyle.textAlign == TextAlign.Center
    BasicTextField(value, onChange, modifier, textStyle = textStyle, maxLines = maxLines, cursorBrush = SolidColor(textStyle.color),
        decorationBox = { inner ->
            Box(Modifier.fillMaxWidth(),
                contentAlignment = if (centred) Alignment.Center else Alignment.CenterStart,
                propagateMinConstraints = true) {
                if (value.isEmpty()) Text(hint, style = textStyle, modifier = Modifier.alpha(.35f))
                inner()
            }
        })
}

@Composable
fun Home(store: Store, open: (Long) -> Unit) {
    var tab by Nav::tab
    var folder by Nav::folder
    val drift = 0f
    var sheet by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<String?>(null) }
    var deleted by remember { mutableStateOf<Pair<Int, Note>?>(null) }
    var burst by remember { mutableStateOf<Burst?>(null) }
    var chat by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(0) }
    var tag by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    BackHandler(chat) { chat = false }
    BackHandler(sheet || naming != null) { sheet = false; naming = null }
    BackHandler(tab != 0 && !chat && !sheet && naming == null) { tab = 0 }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    LaunchedEffect(deleted) { if (deleted != null) { delay(4500); deleted = null } }

    CompositionLocalProvider(LocalShatter provides { b: Burst -> burst = b }) {
    val stepBack by animateFloatAsState(if (sheet) .96f else 1f, tween(ms(420), easing = EaseOut), label = "stepBack")
    Box(Modifier.fillMaxSize().backdrop(drift).graphicsLayer { scaleX = stepBack; scaleY = stepBack }) {
        AnimatedContent(tab, label = "tab", transitionSpec = {
            val side = if (targetState > initialState) 1 else -1
            (slideInHorizontally(glide<IntOffset>(stiffness = 260f, damping = .86f)) { side * it / 6 } +
                fadeIn(tween(ms(220), delayMillis = ms(70))) + scaleIn(tween(ms(260), delayMillis = ms(70)), initialScale = .97f)) togetherWith
                (slideOutHorizontally(tween(ms(200), easing = Smooth)) { -side * it / 10 } +
                    fadeOut(tween(ms(130))) + scaleOut(tween(ms(200), easing = Smooth), targetScale = .97f)) using SizeTransform(clip = false)
        }) { page ->
            val scroll = Nav.scrolls[page]
            var last by remember { mutableStateOf(page) }
            if (tab != page) last = tab
            val direction = if (tab == page) 1 else if (last > page) 1 else -1
            CompositionLocalProvider(LocalPage provides this, LocalDirection provides direction) {
            Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 14.dp, end = 14.dp, top = 24.dp, bottom = 130.dp)) {
                if (page == 0) {
                    Text(SimpleDateFormat("EEEE, d MMMM", Locale.ENGLISH).format(Date()), style = style(15, Color.Gray), modifier = Modifier.cascade(0))
                    Row(Modifier.cascade(0), verticalAlignment = Alignment.CenterVertically) {
                        Text("My\nNotes", style = style(Cfg.titleSize.toInt(), weight = Cfg.titleWeight.toInt()), modifier = Modifier.weight(1f))
                        LogoImage(64)
                    }
                    Row(Modifier.cascade(1).padding(vertical = 22.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                        (listOf("All") + store.folders).forEach { f ->
                            Pill(f, f == folder, onHold = {
                                if (f != "All") {
                                    store.folders.remove(f)
                                    store.notes.toList().filter { it.folder == f }.forEach { store.update(it.copy(folder = "")) }
                                    folder = "All"; store.save()
                                }
                            }) { Nav.seen.clear(); folder = f }
                        }
                        store.notes.flatMap { tagsOf(it) }.distinct().take(12).forEach { t ->
                            Pill("#$t", tag == t) { tag = if (tag == t) null else t }
                        }
                        Pill("+ Folder", false) { naming = "" }
                        Pill(when (sort) { 1 -> "Oldest first"; 2 -> "A to Z"; else -> "Newest first" }, false) { sort = (sort + 1) % 3 }
                    }
                    val inFolder = store.notes.filter { (folder == "All" || it.folder == folder) && (tag == null || tag in tagsOf(it)) }
                    val list = when (sort) {
                        1 -> inFolder.reversed()
                        2 -> inFolder.sortedBy { it.title.lowercase() }
                        else -> inFolder
                    }.sortedByDescending { it.pinned }
                    var loading by remember { mutableStateOf(true) }
                    LaunchedEffect(Unit) { delay(450); loading = false }
                    if (loading) {
                        val pulse = rememberInfiniteTransition(label = "skel")
                        val glow by pulse.animateFloat(.35f, .75f, infiniteRepeatable(tween(650, easing = EaseInOut), RepeatMode.Reverse), label = "glow")
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            repeat(3) { Box(Modifier.fillMaxWidth().height(110.dp).alpha(glow).clip(RoundedCornerShape(Cfg.radius.dp)).background(Color(0xFF232323))) }
                        }
                    } else if (list.isEmpty()) {
                        val bob = rememberInfiniteTransition(label = "empty")
                        val floatY by bob.animateFloat(0f, -12f, infiniteRepeatable(tween(1400, easing = EaseInOut), RepeatMode.Reverse), label = "floatY")
                        Column(Modifier.fillMaxWidth().padding(top = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.graphicsLayer { translationY = floatY }) { LogoImage(84) }
                            Spacer(Modifier.height(14.dp))
                            Text("No notes here yet.", style = style(20, Color.White, 500))
                            Text("Tap + New to start one.", style = style(15, Color.Gray))
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy((-Cfg.overlap).dp)) {
                        list.forEachIndexed { i, n ->
                            key(n.id) {
                                NoteCard(i + 1, n, "", { if (selected.isNotEmpty()) selected = if (n.id in selected) selected - n.id else selected + n.id else open(n.id) }, {
                                    deleted = store.notes.indexOf(n) to n
                                    store.notes.remove(n); store.save()
                                }, { store.update(n.copy(pinned = !n.pinned)) }, n.id in selected, { selected = if (n.id in selected) selected - n.id else selected + n.id })
                            }
                        }
                    }
                } else if (page == 1) Today(store)
                else if (page == 2) {
                    var query by remember { mutableStateOf("") }
                    Text("Search", style = style(Cfg.titleSize.toInt(), weight = Cfg.titleWeight.toInt()), modifier = Modifier.cascade(0))
                    Box(Modifier.cascade(1).padding(vertical = 22.dp).fillMaxWidth().clip(CircleShape).background(Color(0xFF1D1D1D)).padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Field(query, "Search your notes", style(16), Modifier.weight(1f)) { query = it }
                            Mic { query = (query + " " + it.trim()).trim().trimEnd('.') }
                        }
                    }
                    val found = store.notes.filter { (it.title + " " + it.body).contains(query, ignoreCase = true) }
                    Text(if (query.isBlank()) "${found.size} notes" else "${found.size} matching", style = style(13, Color.Gray), modifier = Modifier.padding(bottom = 10.dp))
                    if (found.isEmpty()) Text("No notes match. Try another word.", style = style(16, Color.Gray))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        found.forEachIndexed { i, n ->
                            key(n.id) {
                                NoteCard(i + 1, n, query, { open(n.id) }, {
                                    deleted = store.notes.indexOf(n) to n
                                    store.notes.remove(n); store.save()
                                }, { store.update(n.copy(pinned = !n.pinned)) }, n.id in selected, { selected = if (n.id in selected) selected - n.id else selected + n.id })
                            }
                        }
                    }
                } else if (page == 3) Profile(store)
                else ClockPage()
            }
            ScrollFades(scroll)
            }
            }
        }

        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(130.dp)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000), Color.Black))))
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Row(Modifier.clip(CircleShape).background(Color(0xFF232323)).padding(6.dp)) {
                val order = listOf(0, 1, 4, 2, 3)
                val slide by animateDpAsState((order.indexOf(tab) * 44).dp, tween(ms(500), easing = HtmlPill), label = "slide")
                Box {
                    Box(Modifier.offset(x = slide).size(40.dp).clip(CircleShape).background(Cfg.accent))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { order.forEach { i -> TabIcon(i, tab == i) { tab = i } } }
                }
            }
            Pill("+ New", true) { sheet = true }
        }

        var lastDeleted by remember { mutableStateOf<Pair<Int, Note>?>(null) }
        if (deleted != null) lastDeleted = deleted
        AnimatedVisibility(deleted != null, Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp),
            enter = fadeIn(tween(ms(160))) + slideInVertically(glide<IntOffset>(stiffness = 320f, damping = .8f)) { it / 2 } + scaleIn(tween(ms(220)), initialScale = .9f),
            exit = fadeOut(tween(ms(140))) + slideOutVertically(tween(ms(160), easing = Smooth)) { it / 3 }) {
            lastDeleted?.let { (index, note) ->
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
            enter = fadeIn(tween(ms(620)), initialAlpha = .99f), exit = fadeOut(tween(ms(450)), targetAlpha = .99f)) {
            Column(reveal(.85f, .93f).padding(8.dp).clip(RoundedCornerShape(40.dp)).background(Color(0xFF161616)).padding(14.dp), Arrangement.spacedBy(8.dp)) {
                Text("Start with", style = style(30), modifier = Modifier.padding(8.dp))
                listOf(Triple("Blank note", "", 4), Triple("Checklist", "○ First thing", 0),
                    Triple("Idea", "The idea:\n\nWhy it matters:", 1), Triple("Video script", "Hook:\n\nStory:\n\nCall to action:", 3))
                    .chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { (name, body, color) ->
                                Box(Modifier.weight(1f).rise(color, -6f, .6f, 120).height(118.dp).clip(RoundedCornerShape(32.dp)).background(Cards[color]).clickable {
                                    val n = Note(System.currentTimeMillis(), "", body, color, if (folder == "All") "" else folder)
                                    store.notes.add(0, n); store.save(); sheet = false; open(n.id)
                                }.padding(18.dp)) { Text(name, style = style(22, Ink, 500)) }
                            }
                        }
                    }
            }
        }

        AnimatedVisibility(selected.isNotEmpty(), Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp),
            enter = fadeIn(tween(ms(200), easing = EaseOut)) + slideInVertically(tween(ms(260), easing = EaseOut)) { it / 2 },
            exit = fadeOut(tween(ms(140), easing = EaseIn))) {
            Row(Modifier.clip(CircleShape).background(Color(0xFF1D1D1D)).padding(8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Box(Modifier.size(width = 54.dp, height = 40.dp)) {
                    selected.take(3).forEachIndexed { i, id ->
                        val c = Cards[store.notes.firstOrNull { it.id == id }?.color ?: 4]
                        Box(Modifier.offset(x = (i * 10).dp).size(width = 34.dp, height = 40.dp)
                            .graphicsLayer { rotationZ = (i - 1) * 8f }
                            .clip(RoundedCornerShape(10.dp)).background(c))
                    }
                }
                Text("${selected.size} selected", style = style(15, Color.White, 500))
                Pill("Pin", false) { selected.forEach { id -> store.notes.firstOrNull { it.id == id }?.let { store.update(it.copy(pinned = true)) } }; selected = emptySet() }
                Pill("Delete", false) { store.notes.removeAll { it.id in selected }; store.save(); selected = emptySet() }
                Pill("Cancel", true) { selected = emptySet() }
            }
        }
        burst?.let { Shatter(it) { burst = null } }
        AnimatedVisibility(chat, enter = fadeIn(tween(ms(600)), initialAlpha = .99f), exit = fadeOut(tween(ms(450)), targetAlpha = .99f)) {
            Box(reveal(.92f, .05f)) { Assistant(store) { chat = false } }
        }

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
fun NoteCard(number: Int, n: Note, query: String, onOpen: () -> Unit, onDelete: () -> Unit, onPin: () -> Unit = {}, selected: Boolean = false, onLong: () -> Unit = {}) {
    var area by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val shatter = LocalShatter.current
    val scope = rememberCoroutineScope()
    val burn = remember { Animatable(0f) }
    val lift = remember { Animatable(0f) }
    val tap by rememberUpdatedState(onOpen)
    val remove by rememberUpdatedState(onDelete)
    val shown = n.id in Nav.seen
    LaunchedEffect(Unit) { delay(1200); Nav.seen.add(n.id) }
    var swipeX by remember(n.id) { mutableStateOf(0f) }
    val cardColor by animateColorAsState(Cards[n.color], tween(ms(500), easing = EaseInOut), label = "cardTheme")
    Row(Modifier.rise(number, if (number % 2 == 0) 4f else -4f, .78f, skip = shown)) {
        if (Cfg.numbers) Box(Modifier.padding(top = 18.dp, end = 10.dp).size(40.dp).clip(CircleShape).background(Color(0xFF222222)), Alignment.Center) {
            Text("$number", style = style(16))
        }
        Box(Modifier.weight(1f).height(Cfg.height.dp)
            .graphicsLayer {
                val s = 1f + .025f * lift.value
                scaleX = s; scaleY = s
                translationX = swipeX
                rotationZ = swipeX / 60f
            }
            .pointerInput(n.id) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        when {
                            swipeX > 220f -> onPin()
                            swipeX < -220f -> remove()
                        }
                        swipeX = 0f
                    },
                    onDragCancel = { swipeX = 0f }
                ) { _, amount -> swipeX = (swipeX + amount).coerceIn(-320f, 320f) }
            }
            .shadow((16 * lift.value).dp, RoundedCornerShape(Cfg.radius.dp), ambientColor = Cfg.accent, spotColor = Cfg.accent)
            .clip(RoundedCornerShape(Cfg.radius.dp)).background(cardColor).border(if (selected) 4.dp else 0.dp, Color.White, RoundedCornerShape(Cfg.radius.dp))
            .background(Brush.linearGradient(listOf(Color(0x80FFFFFF), Color.Transparent, Color(0x1C000000))))
            .drawBehind {
                /* HTML .orb: radial highlight bottom-right, partly off-card */
                drawCircle(
                    Brush.radialGradient(listOf(Color.White, Color(0x55FFFFFF), Color(0x30000000)),
                        Offset(size.width - 30.dp.toPx(), size.height - 28.dp.toPx()), 54.dp.toPx()),
                    54.dp.toPx(), Offset(size.width - 30.dp.toPx(), size.height - 28.dp.toPx()))
            }
            .onGloballyPositioned { area = it.boundsInRoot(); Nav.cardBounds[n.id] = area }
            .drawWithContent { drawContent(); drawCircle(Color(0xCCE5383B), size.width * 1.2f * burn.value, Offset(size.width / 2, size.height / 3)) }
            .pointerInput(n.id) {
                detectTapGestures(
                    onPress = {
                        scope.launch { lift.animateTo(1f, settle<Float>(stiffness = 380f, damping = .7f)) }
                        tryAwaitRelease()
                        scope.launch { lift.animateTo(0f, tween(ms(220), easing = Smooth)) }
                        scope.launch { burn.animateTo(0f, tween(200)) }
                    },
                    onLongPress = { onLong() },
                    onTap = { Nav.seen.add(n.id); tap() })
            }.padding(horizontal = 18.dp, vertical = 22.dp)) {
            if (selected) Text("✓ Selected", style = style(14, Ink, 700), modifier = Modifier.align(Alignment.BottomEnd))
            if (swipeX > 40f) Text(if (n.pinned) "Unpin" else "Pin", style = style(15, Ink, 600), modifier = Modifier.align(Alignment.CenterStart))
            if (swipeX < -40f) Text("Delete", style = style(15, Color(0xFFE5383B), 600), modifier = Modifier.align(Alignment.CenterEnd))
            if (Cfg.labels) Text(n.folder, style = style(12, Ink.copy(alpha = .55f)), modifier = Modifier.align(Alignment.TopEnd))
            val coverImage = remember(n.cover) {
                val file = java.io.File(n.cover)
                if (n.cover.isEmpty() || !file.exists()) null else try {
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(file.path, bounds)
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 480) sample *= 2
                    android.graphics.BitmapFactory.decodeFile(file.path,
                        android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
                } catch (e: Throwable) { null }
            }
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f).padding(end = if (Cfg.labels && coverImage == null) 70.dp else 0.dp)) {
                    Text(marked(n.title.ifEmpty { "Untitled" }, query), style = style(23, Ink, 500), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Text(marked(cleanPreview(n.body), query), style = style(14, Ink.copy(alpha = .7f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val (doneCount, totalCount) = checklistProgress(n.body)
                    if (totalCount > 0) {
                        Spacer(Modifier.height(7.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(Ink.copy(alpha = .18f))) {
                                Box(Modifier.fillMaxWidth(doneCount.toFloat() / totalCount).fillMaxHeight().clip(CircleShape).background(Ink))
                            }
                            Text("  $doneCount/$totalCount done", style = style(11, Ink.copy(alpha = .75f), 600))
                        }
                    }
                    val noteTags = tagsOf(n)
                    if (noteTags.isNotEmpty()) {
                        Spacer(Modifier.height(5.dp))
                        Text(noteTags.take(3).joinToString("  ") { "#$it" }, style = style(11, Ink.copy(alpha = .6f), 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (coverImage != null) {
                    Spacer(Modifier.width(12.dp))
                    Image(coverImage, "Note cover", Modifier.size(width = 92.dp, height = 76.dp)
                        .clip(RoundedCornerShape(18.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                }
            }
        }
    }
}

@Composable
fun Today(store: Store) {
    var draft by remember { mutableStateOf("") }
    val progress by animateFloatAsState(if (store.tasks.isEmpty()) 0f else store.tasks.count { it.done }.toFloat() / store.tasks.size, tween(ms(700), easing = HtmlBar), label = "p")
    Text("Today", style = style(Cfg.titleSize.toInt(), weight = Cfg.titleWeight.toInt()), modifier = Modifier.cascade(0))
    Column(Modifier.cascade(1).padding(vertical = 22.dp).fillMaxWidth().clip(RoundedCornerShape(34.dp)).background(Color.White).padding(24.dp)) {
        Text("${(progress * 100).toInt().coerceIn(0, 100)}%", style = style(56, Color.Black))
        Text("of today’s plan done", style = style(16, Color.Black))
        Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(10.dp).clip(CircleShape).background(Color(0xFFEEEEEE))) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(Cards[0]))
        }
        if (store.tasks.isNotEmpty()) Row(Modifier.padding(top = 12.dp).fillMaxWidth(), Arrangement.SpaceBetween) {
            store.tasks.forEach { t ->
                val dot by animateColorAsState(if (t.done) Cards[2] else Color(0xFFDDDDDD), tween(ms(400), easing = EaseOut), label = "dot")
                Box(Modifier.size(12.dp).clip(CircleShape).background(dot))
            }
        }
    }
    store.tasks.forEachIndexed { i, t ->
        Row(Modifier.cascade(i + 2).padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val doneBg by animateColorAsState(if (t.done) Cards[2] else Color(0xFF1D1D1D), settle(stiffness = 400f, damping = .85f), label = "doneBg")
            val doneSpin by animateFloatAsState(if (t.done) 360f else 0f, tween(ms(450), easing = HtmlBounce), label = "doneSpin")
            var taskArea by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
            val shatter = LocalShatter.current
            Box(Modifier.size(44.dp).graphicsLayer { rotationZ = doneSpin }.clip(CircleShape).background(doneBg)
                .onGloballyPositioned { taskArea = it.boundsInRoot() }.clickable {
                val j = store.tasks.indexOfFirst { it.id == t.id }
                if (j >= 0) {
                    store.tasks[j] = store.tasks[j].copy(done = !t.done); store.save()
                    if (!t.done) shatter(Burst(taskArea, Cards[2]))
                }
            }, Alignment.Center) { Text("${i + 1}", style = style(16, if (t.done) Color.Black else Color.White)) }
            Row(Modifier.padding(start = 12.dp).weight(1f).clip(RoundedCornerShape(26.dp)).background(Color(0xFF191919)).padding(20.dp)) {
                Field(t.text, "Task", style(17, if (t.done) Color.Gray else Color.White), Modifier.weight(1f)) { text ->
                    val j = store.tasks.indexOfFirst { it.id == t.id }
                    if (j >= 0) { store.tasks[j] = store.tasks[j].copy(text = text); store.save() }
                }
                Text("✕", style = style(16, Color.Gray), modifier = Modifier.clickable {
                    val j = store.tasks.indexOfFirst { it.id == t.id }
                    if (j >= 0) { store.tasks.removeAt(j); store.save() }
                })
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
    if (store.tasks.any { it.done }) Row(Modifier.padding(top = 10.dp)) {
        Pill("Clear done", false) { store.tasks.removeAll { it.done }; store.save() }
    }
}

@Composable
fun Editor(store: Store, id: Long, close: () -> Unit) {
    var note by remember(id) { mutableStateOf(store.notes.firstOrNull { it.id == id } ?: Note(id, "", "", 4, "")) }
    fun change(n: Note) { note = n; store.update(n) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val saveText = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) writeText(context, uri, note)
    }
    val saveImage = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) writePng(context, uri, note)
    }
    val paper by animateColorAsState(lerp(Cards[note.color], Color(0xFFFDF8E6), if (note.color == 4) 0f else .55f), label = "paper")
    var helper by remember { mutableStateOf(false) }
    var field by remember(id) { mutableStateOf(TextFieldValue(note.body)) }
    val board = remember(id) { Board(context, id) }
    var tray by remember { mutableStateOf(0) }
    var drawing by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun toast(text: String) = android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
    fun finish() {
        if (note.title.isBlank() && note.body.isNotBlank()) change(note.copy(title = localTitle(note.body)))
        close()
    }
    val coverPicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) try {
            val file = java.io.File(context.filesDir, "cover_${id}_${System.currentTimeMillis()}")
            context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
            change(note.copy(cover = file.path))
            toast("Cover set")
        } catch (e: Throwable) { toast("Could not set cover") }
    }
    val ocrPicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && !working) {
            working = true
            scope.launch {
                try {
                    val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ocrImage(context, uri) }
                    val result = if (note.body.isBlank()) text else note.body.trimEnd() + "\n\n" + text
                    field = TextFieldValue(result, androidx.compose.ui.text.TextRange(result.length))
                    change(note.copy(body = result))
                    toast("Text added from photo")
                } catch (e: Throwable) { toast(e.message ?: "OCR failed") }
                working = false
            }
        }
    }
    BackHandler { finish() }
    Box(Modifier.fillMaxSize().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}) {
    Column(Modifier.fillMaxSize().background(paper).imePadding().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Pill("‹ Back", false) { finish() }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Mic(dark = true) { said ->
                    val piece = said.trim()
                    if (piece.isNotEmpty()) {
                        val a = minOf(field.selection.min, note.body.length)
                        val before = note.body.substring(0, a)
                        val after = note.body.substring(a)
                        val gap = if (before.isEmpty() || before.last().isWhitespace()) "" else " "
                        val result = before + gap + piece + " " + after
                        field = TextFieldValue(result, androidx.compose.ui.text.TextRange(a + gap.length + piece.length + 1))
                        change(note.copy(body = result))
                    }
                }
                Pill("AI", false) { helper = true }
                Pill(if (note.pinned) "Pinned" else "Pin", note.pinned) { change(note.copy(pinned = !note.pinned)) }
            }
        }
        Spacer(Modifier.height(10.dp))
        Field(note.title, "Title", style(52, Ink), Modifier.fillMaxWidth(), maxLines = 2) { change(note.copy(title = it)) }
        Spacer(Modifier.height(8.dp))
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
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            val pieceBottom by remember(board) { derivedStateOf { board.pieces.maxOfOrNull { it.y } ?: 0f } }
            val minHeight = with(LocalDensity.current) { (pieceBottom + 160f).toDp() }
            Box(Modifier.fillMaxWidth().heightIn(min = maxOf(300.dp, minHeight))) {
                val look = style(Cfg.textSize.toInt(), Ink).copy(lineHeight = (Cfg.textSize * 1.6f).sp)
                BasicTextField(if (field.text == note.body) field else TextFieldValue(note.body, androidx.compose.ui.text.TextRange(note.body.length)), { field = it; change(note.copy(body = it.text)) },
                    Modifier.fillMaxWidth().heightIn(min = 300.dp).drawBehind {
                        if (Cfg.ruled) {
                            val step = (Cfg.textSize * 1.6f).sp.toPx()
                            var y = step
                            while (y < size.height) { drawLine(Color(0x2215130D), Offset(0f, y), Offset(size.width, y)); y += step }
                        }
                    }, textStyle = look, visualTransformation = Markup)
                BoardLayer(board)
            }
        }
        AnimatedVisibility(field.selection.length > 0, enter = fadeIn(tween(ms(180), easing = EaseOut)) + slideInVertically(tween(ms(220), easing = EaseOut)) { it / 2 },
            exit = fadeOut(tween(ms(120), easing = EaseIn))) {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), Arrangement.Center) {
                Row(Modifier.clip(CircleShape).background(Color.Black).padding(6.dp), Arrangement.spacedBy(6.dp)) {
                    Pill("Bold", false) { wrap("**") }
                    Pill("Italic", false) { wrap("*") }
                    Pill("Mark", false) { wrap("==") }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
            Text("${wordCount(note.body)} words · Saved ✓", style = style(13, Color.Gray))
            Text("Folder: ${note.folder.ifEmpty { "None" }}", style = style(13, Color.Gray), modifier = Modifier.clickable {
                val all = listOf("") + store.folders
                change(note.copy(folder = all[(all.indexOf(note.folder) + 1) % all.size]))
            })
        }
        val trayIn = fadeIn(tween(ms(420), easing = HtmlS2)) + scaleIn(tween(ms(420), easing = HtmlS2), initialScale = .6f) + slideInVertically(tween(ms(420), easing = HtmlS2)) { it / 2 }
        val trayOut = fadeOut(tween(ms(110))) + slideOutVertically(tween(ms(150), easing = Smooth)) { it / 4 }
        AnimatedVisibility(tray == 1 || board.selected != null, enter = trayIn, exit = trayOut) { Column { BoardTools(board) } }
        AnimatedVisibility(tray == 2, enter = trayIn, exit = trayOut) { Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
            Pill("Bold", false) { wrap("**") }
            Pill("Italic", false) { wrap("*") }
            Pill("Underline", false) { wrap("__") }
            Pill("Heading", false) { wrap("## ", true) }
            Pill("Mark", false) { wrap("==") }
            Pill("Checkbox", false) { wrap("☐ ", true) }
            Pill("Done line", false) {
                val text = note.body
                val a = minOf(field.selection.min, text.length)
                val start = text.lastIndexOf('\n', a - 1) + 1
                val line = text.substring(start)
                val toggled = when {
                    line.startsWith("☐ ") -> "☑ " + line.drop(2)
                    line.startsWith("☑ ") -> "☐ " + line.drop(2)
                    line.startsWith("○ ") -> "☑ " + line.drop(2)
                    else -> "☑ " + line
                }
                val result = text.substring(0, start) + toggled
                field = TextFieldValue(result, androidx.compose.ui.text.TextRange(a))
                change(note.copy(body = result))
            }
        } }
        AnimatedVisibility(tray == 3, enter = trayIn, exit = trayOut) { Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
            Pill("Cover", false) { coverPicker.launch("image/*") }
            if (note.cover.isNotEmpty()) Pill("Remove cover", false) { change(note.copy(cover = "")) }
            Pill(if (working) "Working…" else "OCR photo", false) { if (!working) ocrPicker.launch("image/*") }
            Pill("Draw", false) { drawing = true }
            Pill(if (working) "Working…" else "AI title + tags", false) {
                if (!working && note.body.isNotBlank()) {
                    working = true
                    scope.launch {
                        try {
                            val (title, tags) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { aiTitleAndTags(context, note.body) }
                            val tagLine = tags.joinToString(" ") { "#$it" }
                            val body = if (tagLine.isEmpty() || tagsOf(note).isNotEmpty()) note.body
                                else note.body.trimEnd() + "\n\n" + tagLine
                            field = TextFieldValue(body, androidx.compose.ui.text.TextRange(body.length))
                            change(note.copy(title = title, body = body))
                            toast("Title set: $title")
                        } catch (e: Throwable) { toast(e.message ?: "AI title failed") }
                        working = false
                    }
                }
            }
            Pill("Save TXT", false) { saveText.launch("${note.title.ifEmpty { "note" }}.txt") }
            Pill("Save PNG", false) { saveImage.launch("${note.title.ifEmpty { "note" }}.png") }
            Pill("Share", false) { shareNote(context, note) }
            var holdP by remember { mutableStateOf(0f) }
            Box(Modifier.height(48.dp).clip(CircleShape).background(Color(0xFF1D1D1D))
                .pointerInput(Unit) {
                    detectTapGestures(onPress = {
                        val job = scope.launch {
                            val start = System.currentTimeMillis()
                            while (holdP < 1f) { holdP = ((System.currentTimeMillis() - start) / 900f).coerceIn(0f, 1f); delay(16) }
                            store.notes.removeAll { it.id == id }; store.save(); close()
                        }
                        tryAwaitRelease(); job.cancel(); holdP = 0f
                    })
                }.padding(horizontal = 20.dp), Alignment.Center) {
                if (holdP > 0f) Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(holdP).background(Color(0x66E5383B)))
                Text(if (holdP > 0f) "Keep holding…" else "Hold to delete", style = style(16, Color.White, 500))
            }
        } }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.Center) {
            Row(Modifier.clip(CircleShape).background(Color.Black).padding(horizontal = 6.dp, vertical = 3.dp), Arrangement.spacedBy(4.dp)) {
                ToolIcon(0, tray == 1) { tray = if (tray == 1) 0 else 1 }
                ToolIcon(1, tray == 2) { tray = if (tray == 2) 0 else 2 }
                ToolIcon(2, false) { wrap("☐ ", true) }
                ToolIcon(3, false) { change(note.copy(color = (note.color + 1) % Cards.size)) }
                ToolIcon(4, tray == 3) { tray = if (tray == 3) 0 else 3 }
            }
        }
    }
    if (drawing) DrawingSheet(
        onDone = { path, asCover ->
            if (asCover) change(note.copy(cover = path)) else board.add(2, path)
            drawing = false
            toast(if (asCover) "Drawing set as cover" else "Drawing added to note")
        },
        onCancel = { drawing = false })
    AnimatedVisibility(helper, enter = fadeIn(tween(ms(600)), initialAlpha = .99f), exit = fadeOut(tween(ms(450)), targetAlpha = .99f)) {
        Box(reveal(.7f, .05f)) {
            Assistant(store, id) { helper = false; store.notes.firstOrNull { it.id == id }?.let { note = it } }
        }
    }
    BackHandler(helper) { helper = false; store.notes.firstOrNull { it.id == id }?.let { note = it } }
    }
}

private fun lerp(a: Color, b: Color, t: Float) = androidx.compose.ui.graphics.lerp(a, b, t)
