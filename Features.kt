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

const val LOGO_B64 =
        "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" +
        "rwiKsiW2UkpfM23bVofHHnsSL730CjIZc93BBx9895VXXvHyM888P+3RRx89u6mp+UgpZVkI9+0tWJaqqRn32nHHHfPgxz/+sTU3" +
        "3njLAS+88MIniGjfZcsOwumnn4xZs2Y68U8GCC7ARYE4AZi/uvdkIuBcQEnZwoW+mDHWOCACME3zEMHZi4xDI7Vnmv/bM/eDfj7n" +
        "HK2tbXj8iafw9NPPIplMrjv00EPu/vKXr3j5gQf+OffZZ5+9qL298yAi0kJ475yUl5e/e9hhh9xz6aWXvPO3v926/7PPvvAJzrHv" +
        "UUcdidNOPQlTpkz2g4VCiMDeBR66BXlugC3lebqu3z8gApDSuppz7cdKWns8+PMj+h74OWfo7U3iuedfxMP/ehRt7e1bDjnk4Nu+" +
        "+tWvvPTAA/+c+9RTz1zc2dm5LIRxMYig7L3DDjv0rksvveSdm2++df9nn33m07FYfN6pp5yIE088HpWVFT4ZFyICjwD2VBLgQodS" +
        "9i1C6J/bIQEQkVDSfpYL7cg9jQAKaf184HvPr1z5Pu69936sWbeua8H8BXf/4Afffejxxx+f8fDDj10aAn/wiODoo4+67TOfufTd" +
        "n/702hOXL1/+qSmTp9Sed/7HsezgpRBCA8CgaaE1kEsAGqS01wqhH8AYS+yIAGYoZa/gjFfsScU/29P6nrnPGENzcwvuu+9BPP/C" +
        "S6pmfM2jX7vyq39PJBL6rbfedmljY+MJAEQI1cGVmprqV84995xb9t9/SfN///fPL966te7sgw46IHLRhedhr+nTIJWCECLHGgjG" +
        "B/Y0EmCMgcBsztURjBmv74AArHMA7X6S1h7R7XegWl9KiRdefBn33vsAuru715x11hl/Ouecs1dfc83Pzl+3bv0FSqmSEJpDuqjN" +
        "6dOn/+u73/3WrW+99c6E22674//putj/7LPPxEknHo9oNAIiQNO00Bpw3QAprW9omnH9dgnAT//tAeZ/f+D3NL6UEowxNDQ04M67" +
        "/oHXXns9vffee9/585//9z9uvvlvB7zwwgufT6XSM0I4Dp/outG0bNlBN3/jG//x3E9+cs0pb7+9/LLFi/ctv+STF2HWrJlQBayB" +
        "IBHsKSTAhQ4l5QNC087tlwCISEhpvySEdshYJ4BCW3M90HsEQER49dXXcdvtdyGR6P3gc5+79Pq5c+e2/+pXv/liQ0PTSSH8Ro5U" +
        "V1e/9oUvfO73nHO6/vrfXwnQIRddeD6OP/4YaJpwMwVawUKiPYEE3DjARtHZvR8bN667PwKYLG1rpdBEjZJyzIO/T4RfStju904k" +
        "Erjnnvvx2ONPWjNnzrjnhht+e9tvf/s/h7/00ktftm27JoTcyBMheO/ixfvedO21P/vXN7/5nY+9++7Ky444/NDYpZdejJqaGiil" +
        "oGlan9hAoZLiMecycQZSMLlQyxiLrOiPAE5QSj0BKDZWy3/J2bIHFdT8UkIqBdu2wTnDxo2b8de//g1r1qxrOPfcs6879dST1/74" +
        "x/91Zaj1R4818I1vXPmbzZu3Vdx00y3fnTSpdvZll30GixbOhyKC5rkEHhE4e5HdAiIAY5QIhNAhpfk5TYv4A0R4rv8vD+Ccj0nw" +
        "5/j57k/P3LdsG7Ztg0B46aVXcc01v0BDQ+Orv/nNr78cjUbtK6/8jz+G4B890t7efshPfvLTP23atKX2lltu/momYz527bW/wiOP" +
        "PgGpHCvPu+fSJX9/fQBjuu0dEQ7qNwZgWeZdmqZfJMeY/789f9+2bRARLMvCgw8+hPvv/6ecPXvW7b///e9uv+qq7537wQcffs7t" +
        "qhPK6BM1c+bMe6+//nc3/+AHPzhtxYoVXzrppOOjF198IeLxOBhj/boEYzEu4FgA9otCaMcwxlQOARCRLqX9mhDaAWOJAHLB73Tk" +
        "cYJ8ErbtpPi6u7tx88234uWXX+056aQTrrvoogve+d73fvjttrbWo0IMjX4pLy9/59vf/o+fv/feexPvvvu+7y9atKD2i1+8HLW1" +
        "E0BEPgkIwf2uRGORBIQQkFJuEyK5hLHK9nwCmGTb5nuaJmrkGAkA5hb3OATgmf22bbspvib88Y//izVr1m674orP/zgajco///nG" +
        "H6dS6ZkhdMaOGIbR9PGPn/3TBQsWNP3kJ/99dW3thPlXXvklzJo1A0QKmqZvt4x4LAjnHEopUwjjYMbYu3kxAGs657xirIz86lvZ" +
        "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" 

/* Blip logo inside the app (launcher icon still needs the workflow paste) */
@Composable
fun LogoImage(sizeDp: Int) {
    val image = remember {
        try {
            val bytes = Base64.decode(LOGO_B64, Base64.DEFAULT)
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
        val bytes = Base64.decode(LOGO_B64, Base64.DEFAULT)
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
