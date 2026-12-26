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
