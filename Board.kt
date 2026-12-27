package com.rawdev.blip

import android.content.Context
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class Piece(val id: Long, val type: Int, val value: String, val x: Float = 200f, val y: Float = 200f,
                 val scale: Float = 1f, val turn: Float = 0f, val locked: Boolean = false)

class Board(context: Context, private val note: Long) {
    private val prefs = context.getSharedPreferences("board", 0)
    val pieces = mutableStateListOf<Piece>()
    var selected by mutableStateOf<Long?>(null)

    init {
        try {
            val a = JSONArray(prefs.getString("$note", "[]"))
            for (i in 0 until a.length()) a.getJSONObject(i).let {
                pieces.add(Piece(it.getLong("id"), it.getInt("type"), it.getString("v"), it.getDouble("x").toFloat(), it.getDouble("y").toFloat(),
                    it.getDouble("s").toFloat(), it.getDouble("r").toFloat(), it.getBoolean("l")))
            }
        } catch (e: Throwable) { pieces.clear() }
    }

    fun save() {
        val a = JSONArray()
        pieces.forEach { a.put(JSONObject().put("id", it.id).put("type", it.type).put("v", it.value).put("x", it.x.toDouble())
            .put("y", it.y.toDouble()).put("s", it.scale.toDouble()).put("r", it.turn.toDouble()).put("l", it.locked)) }
        prefs.edit().putString("$note", a.toString()).apply()
    }

    fun add(type: Int, value: String) {
        val p = Piece(System.currentTimeMillis(), type, value)
        pieces.add(p); selected = p.id; save()
    }

    fun change(p: Piece) {
        val i = pieces.indexOfFirst { it.id == p.id }
        if (i >= 0) { pieces[i] = p.copy(x = p.x.coerceAtLeast(0f), y = p.y.coerceAtLeast(0f)); save() }
    }
}

@Composable
fun BoardLayer(board: Board) {
    Box(Modifier.fillMaxSize()) {
        board.pieces.forEach { p -> key(p.id) { PieceView(board, p) } }
    }
}

private val seenPieces = mutableSetOf<Long>()

@Composable
private fun PieceView(board: Board, piece: Piece) {
    val current by rememberUpdatedState(piece)
    val pop = remember { Animatable(if (piece.id in seenPieces) 1f else .2f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, settle<Float>(stiffness = 320f, damping = .7f)); seenPieces.add(piece.id) }
    Box(Modifier.offset { IntOffset(piece.x.roundToInt(), piece.y.roundToInt()) }
        .graphicsLayer(scaleX = piece.scale * pop.value, scaleY = piece.scale * pop.value, rotationZ = piece.turn)
        .then(if (board.selected == piece.id) Modifier.border(1.5.dp, if (piece.locked) Color.Red else Ink, RoundedCornerShape(12.dp)) else Modifier)
        .pointerInput(piece.id) { detectTapGestures { board.selected = current.id } }
        .pointerInput(piece.id) {
            detectTransformGestures { _, pan, zoom, rotation ->
                val c = current
                if (!c.locked) {
                    val r = Math.toRadians(c.turn.toDouble())
                    val dx = (pan.x * cos(r) - pan.y * sin(r)).toFloat() * c.scale
                    val dy = (pan.x * sin(r) + pan.y * cos(r)).toFloat() * c.scale
                    board.selected = c.id
                    board.change(c.copy(x = c.x + dx, y = c.y + dy, scale = (c.scale * zoom).coerceIn(.4f, 4f), turn = c.turn + rotation))
                }
            }
        }.padding(6.dp)) {
        when (piece.type) {
            0 -> Text(piece.value, style = style(56, Ink))
            1 -> Text(piece.value, style = style(17, Ink, 600), modifier = Modifier.widthIn(max = 180.dp)
                .clip(RoundedCornerShape(18.dp)).background(Color.White).padding(14.dp))
            else -> {
                val image = remember(piece.value) {
                    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(piece.value, size)
                    BitmapFactory.decodeFile(piece.value, BitmapFactory.Options().apply { inSampleSize = maxOf(1, size.outWidth / 800) })?.asImageBitmap()
                }
                if (image != null) Image(image, "Photo", Modifier.width(160.dp).clip(RoundedCornerShape(16.dp)),
                    contentScale = androidx.compose.ui.layout.ContentScale.FillWidth)
            }
        }
    }
}

@Composable
fun BoardTools(board: Board) {
    val context = LocalContext.current
    var panel by remember { mutableStateOf(0) }
    var sticky by remember { mutableStateOf("") }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val file = File(context.filesDir, "img_${System.currentTimeMillis()}")
            context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
            board.add(2, file.path)
        }
    }
    val chosen = board.pieces.firstOrNull { it.id == board.selected }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
        if (chosen != null) {
            Pill(if (chosen.locked) "Unlock" else "Lock", chosen.locked) { board.change(chosen.copy(locked = !chosen.locked)) }
            if (!chosen.locked) Pill("Remove", false) { board.pieces.remove(chosen); board.save() }
            Pill("Done", false) { board.selected = null }
        } else {
            Pill("Photo", false) { photo.launch("image/*") }
            Pill("Sticker", panel == 1) { panel = if (panel == 1) 0 else 1 }
            Pill("Sticky", panel == 2) { panel = if (panel == 2) 0 else 2 }
        }
    }
    if (chosen == null && panel == 1) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.SpaceBetween) {
        listOf("✨", "❤️", "🔥", "⭐", "💡", "📌", "🎯", "🚀").forEach {
            Text(it, style = style(28), modifier = Modifier.clickable { board.add(0, it); panel = 0 })
        }
    }
    if (chosen == null && panel == 2) Row(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Box(Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(Color.White).padding(14.dp)) {
            Field(sticky, "Sticky note text", style(16, Ink), Modifier.fillMaxWidth()) { sticky = it }
        }
        Pill("Add", false) { if (sticky.isNotBlank()) { board.add(1, sticky.trim()); sticky = ""; panel = 0 } }
    }
}

/* draws the floating pieces onto the exported PNG; k maps screen pixels to image pixels */
fun drawBoard(context: Context, canvas: android.graphics.Canvas, note: Long, k: Float) {
    val d = context.resources.displayMetrics.density
    Board(context, note).pieces.forEach { p ->
        val paint = android.text.TextPaint(1)
        var image: android.graphics.Bitmap? = null
        var w = 70 * d
        var h = 70 * d
        if (p.type == 2) {
            image = BitmapFactory.decodeFile(p.value, BitmapFactory.Options().apply { inSampleSize = 2 }) ?: return@forEach
            w = 160 * d; h = w * image.height / image.width
        } else if (p.type == 1) { w = 180 * d; h = 70 * d }
        canvas.save()
        canvas.translate((p.x + 6 * d + w / 2) * k, (p.y + 6 * d + h / 2) * k)
        canvas.rotate(p.turn)
        canvas.scale(p.scale * k, p.scale * k)
        if (image != null) canvas.drawBitmap(image, null, android.graphics.RectF(-w / 2, -h / 2, w / 2, h / 2), paint)
        else if (p.type == 0) { paint.textSize = 56 * d; paint.textAlign = android.graphics.Paint.Align.CENTER; canvas.drawText(p.value, 0f, 20 * d, paint) }
        else {
            paint.color = android.graphics.Color.WHITE
            canvas.drawRoundRect(-w / 2, -h / 2, w / 2, h / 2, 18 * d, 18 * d, paint)
            paint.color = android.graphics.Color.BLACK; paint.textSize = 17 * d
            val text = android.text.StaticLayout.Builder.obtain(p.value, 0, p.value.length, paint, (w - 28 * d).toInt()).build()
            canvas.translate(-w / 2 + 14 * d, -text.height / 2f)
            text.draw(canvas)
        }
        canvas.restore()
    }
}
