package com.rawdev.blip

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/* ---------- tags + checklist ---------- */

fun tagsOf(note: Note): List<String> =
    Regex("#([A-Za-z0-9_]{2,30})").findAll(note.title + " " + note.body)
        .map { it.groupValues[1].lowercase() }.distinct().take(6).toList()

fun checklistProgress(body: String): Pair<Int, Int> {
    var done = 0
    var total = 0
    body.lineSequence().forEach { line ->
        val t = line.trim()
        when {
            t.startsWith("☑") || t.startsWith("[x]", true) -> { done++; total++ }
            t.startsWith("☐") || t.startsWith("○") || t.startsWith("[ ]") -> total++
        }
    }
    return done to total
}

/* first meaningful line becomes the title when the person left it blank */
fun localTitle(body: String): String {
    val line = body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return ""
    val clean = cleanPreview(line).removePrefix("☐ ").removePrefix("☑ ").trim()
    val words = clean.split(Regex("\\s+")).take(7).joinToString(" ")
    return words.replaceFirstChar { it.uppercase() }.take(60)
}

/* ---------- AI title + tags, OCR ---------- */

private fun aiKey(context: Context) = context.getSharedPreferences("ai", 0).getString("key", "") ?: ""

fun aiTitleAndTags(context: Context, body: String): Pair<String, List<String>> {
    val key = aiKey(context)
    if (key.isBlank()) throw Exception("Add a Groq or xAI key in AI first")
    val messages = JSONArray()
        .put(JSONObject().put("role", "system").put("content",
            "You title notes. Reply with exactly two lines. Line 1: a short title, max 6 words, no quotes, same language as the note (Hindi in Roman script). Line 2: 3 hashtags like #idea #work #reel, lowercase, no spaces inside a tag."))
        .put(JSONObject().put("role", "user").put("content", body.take(4000)))
    val answer = ask(key, messages).lines().map { it.trim() }.filter { it.isNotEmpty() }
    val title = answer.firstOrNull()?.trim('"', '#', ' ')?.take(60) ?: ""
    val tags = Regex("#([A-Za-z0-9_]{2,30})").findAll(answer.drop(1).joinToString(" "))
        .map { it.groupValues[1].lowercase() }.distinct().take(3).toList()
    if (title.isEmpty()) throw Exception("AI did not return a title")
    return title to tags
}

private fun postJson(url: String, key: String, body: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.requestMethod = "POST"
    c.doOutput = true
    c.connectTimeout = 20000
    c.readTimeout = 90000
    c.setRequestProperty("Authorization", "Bearer $key")
    c.setRequestProperty("Content-Type", "application/json")
    c.outputStream.use { it.write(body.toByteArray()) }
    val code = c.responseCode
    val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
    if (code >= 400) throw Exception("OCR failed ($code): ${text.take(140)}")
    return text
}

/* photo to text with the person's own Groq / xAI key (vision model) */
fun ocrImage(context: Context, uri: Uri): String {
    val key = aiKey(context)
    if (key.isBlank()) throw Exception("Add a Groq or xAI key in AI first")
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
    val bitmap = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: throw Exception("Could not read that image")
    val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    val dataUrl = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
    val content = JSONArray()
        .put(JSONObject().put("type", "text").put("text",
            "Extract all text from this image exactly as written. Keep line breaks and lists. Write Hindi words in Roman script. Reply with the text only, no explanation."))
        .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", dataUrl)))
    val messages = JSONArray().put(JSONObject().put("role", "user").put("content", content))
    val xai = key.startsWith("xai-")
    val base = if (xai) "https://api.x.ai/v1" else "https://api.groq.com/openai/v1"
    val models = if (xai) listOf("grok-4", "grok-2-vision-1212")
        else listOf("meta-llama/llama-4-scout-17b-16e-instruct", "meta-llama/llama-4-maverick-17b-128e-instruct")
    var problem: Exception = Exception("No vision model answered")
    for (model in models) {
        try {
            val body = JSONObject().put("model", model).put("messages", messages).toString()
            val text = JSONObject(postJson("$base/chat/completions", key, body))
                .getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content").trim()
            if (text.isNotEmpty()) return text
        } catch (e: Exception) { problem = e }
    }
    throw problem
}

/* ---------- drawing page ---------- */

private data class StrokeLine(val points: List<Offset>, val color: Color, val width: Float)

@Composable
fun DrawingSheet(onDone: (String, Boolean) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val strokes = remember { mutableStateListOf<StrokeLine>() }
    val current = remember { mutableStateListOf<Offset>() }
    var color by remember { mutableStateOf(Ink) }
    var width by remember { mutableStateOf(7f) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val palette = listOf(Ink, Color(0xFFE5383B), Color(0xFFF08056), Color(0xFF2E9E5B), Color(0xFF3B6FE5), Color(0xFF8B5CF6))

    fun save(asCover: Boolean) {
        if (strokes.isEmpty() || canvasSize.width == 0) {
            Toast.makeText(context, "Draw something first", Toast.LENGTH_SHORT).show()
            return
        }
        val w = 1080
        val h = (1080f * canvasSize.height / canvasSize.width).toInt().coerceIn(600, 1600)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.rgb(253, 248, 230))
        val kx = w.toFloat() / canvasSize.width
        val ky = h.toFloat() / canvasSize.height
        strokes.forEach { line ->
            val paint = android.graphics.Paint().apply {
                this.color = line.color.toArgb()
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = line.width * kx
                strokeCap = android.graphics.Paint.Cap.ROUND
                strokeJoin = android.graphics.Paint.Join.ROUND
                isAntiAlias = true
            }
            val path = android.graphics.Path()
            line.points.forEachIndexed { i, p ->
                if (i == 0) path.moveTo(p.x * kx, p.y * ky) else path.lineTo(p.x * kx, p.y * ky)
            }
            if (line.points.size == 1) canvas.drawCircle(line.points[0].x * kx, line.points[0].y * ky, line.width * kx / 2, paint.apply { style = android.graphics.Paint.Style.FILL })
            else canvas.drawPath(path, paint)
        }
        val file = File(context.filesDir, "draw_${System.currentTimeMillis()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        onDone(file.path, asCover)
    }

    Column(Modifier.fillMaxSize().background(Color(0xFFFDF8E6)).padding(14.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Pill("‹ Cancel", false) { onCancel() }
            Text("Drawing page", style = style(20, Ink, 600))
            Pill("Undo", false) { if (strokes.isNotEmpty()) strokes.removeAt(strokes.size - 1) }
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Color.White)
            .onSizeChanged { canvasSize = it }
            .pointerInput(color, width) {
                detectDragGestures(
                    onDragStart = { current.clear(); current.add(it) },
                    onDrag = { change, _ -> change.consume(); current.add(change.position) },
                    onDragEnd = {
                        if (current.isNotEmpty()) strokes.add(StrokeLine(current.toList(), color, width))
                        current.clear()
                    },
                    onDragCancel = { current.clear() })
            }) {
            Canvas(Modifier.fillMaxSize()) {
                (strokes + if (current.isNotEmpty()) listOf(StrokeLine(current.toList(), color, width)) else emptyList()).forEach { line ->
                    if (line.points.size == 1) drawCircle(line.color, line.width / 2, line.points[0])
                    else {
                        val path = Path()
                        line.points.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
                        drawPath(path, line.color, style = Stroke(line.width, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
            }
            if (strokes.isEmpty() && current.isEmpty())
                Text("Draw here", style = style(16, Color.Gray), modifier = Modifier.align(Alignment.Center))
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                palette.forEach { c ->
                    Box(Modifier.size(36.dp).clip(CircleShape).background(c)
                        .then(if (c == color) Modifier.background(Color.Transparent) else Modifier)
                        .clickable { color = c }, Alignment.Center) {
                        if (c == color) Box(Modifier.size(12.dp).clip(CircleShape).background(Color.White))
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(4f, 7f, 13f).forEach { w ->
                    Pill(if (w == 4f) "Thin" else if (w == 7f) "Mid" else "Bold", width == w) { width = w }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { Pill("Clear", false) { strokes.clear() } }
            Box(Modifier.weight(1f)) { Pill("Set as cover", false) { save(true) } }
            Box(Modifier.weight(1f)) { Pill("Add to note", true) { save(false) } }
        }
    }
}

/* ---------- encrypted auto backup to a chosen folder (Drive) ---------- */

object AutoBackup {
    private const val FILE_NAME = "blip-backup.enc.json"

    private fun prefs(context: Context) = context.getSharedPreferences("autobackup", 0)

    fun folderChosen(context: Context) = prefs(context).getString("tree", null) != null
    fun hasPassword(context: Context) = prefs(context).getString("wrapped", null) != null
    fun lastAt(context: Context) = prefs(context).getLong("lastAt", 0L)

    fun chooseFolder(context: Context, uri: Uri) {
        context.contentResolver.takePersistableUriPermission(uri,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        prefs(context).edit().putString("tree", uri.toString()).apply()
    }

    private fun wrapKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry("blip_backup_wrap", null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder("blip_backup_wrap",
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build())
        return generator.generateKey()
    }

    fun setPassword(context: Context, password: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
        val wrapped = cipher.doFinal(password.toByteArray(Charsets.UTF_8))
        prefs(context).edit()
            .putString("wrapped", Base64.encodeToString(wrapped, Base64.NO_WRAP))
            .putString("wrapIv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    private fun password(context: Context): String? {
        val wrapped = prefs(context).getString("wrapped", null) ?: return null
        val iv = prefs(context).getString("wrapIv", null) ?: return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, wrapKey(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(wrapped, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Throwable) { null }
    }

    private fun derive(password: String, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(password.toCharArray(), salt, 120_000, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    fun encrypt(plain: String, password: String): String {
        val random = SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, derive(password, salt), GCMParameterSpec(128, iv))
        val data = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return JSONObject()
            .put("app", "blip-notes-encrypted").put("v", 1)
            .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            .put("data", Base64.encodeToString(data, Base64.NO_WRAP))
            .toString()
    }

    fun decrypt(text: String, password: String): String? = try {
        val o = JSONObject(text)
        val salt = Base64.decode(o.getString("salt"), Base64.NO_WRAP)
        val iv = Base64.decode(o.getString("iv"), Base64.NO_WRAP)
        val data = Base64.decode(o.getString("data"), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, derive(password, salt), GCMParameterSpec(128, iv))
        String(cipher.doFinal(data), Charsets.UTF_8)
    } catch (e: Throwable) { null }

    /* writes the encrypted backup into the chosen folder; returns a status line */
    fun runNow(context: Context, store: Store, force: Boolean): String {
        val tree = prefs(context).getString("tree", null) ?: return "Choose a backup folder first"
        val pass = password(context) ?: return "Set a backup password first"
        val plain = store.backup()
        val hash = plain.length.toString() + ":" + plain.hashCode()
        if (!force && hash == prefs(context).getString("lastHash", null) &&
            System.currentTimeMillis() - lastAt(context) < 12 * 3600_000L) return "Already backed up"
        return try {
            val treeUri = Uri.parse(tree)
            val treeId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId)
            var existingId: String? = null
            context.contentResolver.query(childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) == FILE_NAME) existingId = cursor.getString(0)
                }
            }
            val docUri = if (existingId != null)
                DocumentsContract.buildDocumentUriUsingTree(treeUri, existingId)
            else DocumentsContract.createDocument(context.contentResolver,
                DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId),
                "application/json", FILE_NAME) ?: return "Could not create the backup file"
            context.contentResolver.openOutputStream(docUri, "wt")?.use {
                it.write(encrypt(plain, pass).toByteArray())
            } ?: return "Could not write the backup file"
            prefs(context).edit().putLong("lastAt", System.currentTimeMillis()).putString("lastHash", hash).apply()
            "Encrypted backup saved"
        } catch (e: Throwable) {
            "Backup failed: ${e.message ?: "folder not reachable"}"
        }
    }

    /* quiet daily check when the app opens */
    fun maybeRun(context: Context, store: Store) {
        if (!folderChosen(context) || !hasPassword(context)) return
        Thread { runNow(context, store, force = false) }.start()
    }
}

/* Blip logo inside the app (launcher icon still needs the workflow paste) */
@Composable
fun LogoImage(sizeDp: Int) {
    val image = remember {
        try {
            val bytes = Base64.decode(
        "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", Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let {
                it.asImageBitmap()
            }
        } catch (e: Throwable) { null }
    }
    if (image != null) androidx.compose.foundation.Image(image, "Blip Notes logo",
        Modifier.size(sizeDp.dp).clip(RoundedCornerShape((sizeDp * .24f).dp)))
}

/* decided logo as a home-screen shortcut (drawer icon needs the workflow paste) */
fun pinLogoShortcut(context: android.content.Context) {
    try {
        if (android.os.Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(android.content.pm.ShortcutManager::class.java) ?: return
        if (!manager.isRequestPinShortcutSupported) {
            android.widget.Toast.makeText(context, "Launcher does not support shortcuts", android.widget.Toast.LENGTH_LONG).show(); return
        }
        val logoB64 =
        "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"
        val bytes = Base64.decode(logoB64, Base64.DEFAULT)
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val intent = android.content.Intent(context, MainActivity::class.java).setAction(android.content.Intent.ACTION_MAIN)
        val info = android.content.pm.ShortcutInfo.Builder(context, "blip-logo")
            .setShortLabel("Blip Notes").setLongLabel("Blip Notes")
            .setIcon(android.graphics.drawable.Icon.createWithBitmap(bitmap))
            .setIntent(intent).build()
        manager.requestPinShortcut(info, null)
    } catch (e: Throwable) {
        android.widget.Toast.makeText(context, "Could not add shortcut", android.widget.Toast.LENGTH_LONG).show()
    }
}
