@file:OptIn(ExperimentalFoundationApi::class)
package com.rawdev.blip

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot

val Smooth = CubicBezierEasing(.32f, .72f, 0f, 1f)
fun ms(base: Int) = (base * Cfg.speed).toInt()

/* where the person is, kept while the editor is open */
object Nav {
    var tab by mutableStateOf(0)
    var folder by mutableStateOf("All")
    val seen = mutableSetOf<Long>()
}

val LocalPage = compositionLocalOf<AnimatedVisibilityScope?> { null }
val LocalDirection = compositionLocalOf { 1 }

/* each item of a page folds away and unfolds in, one after another */
@Composable
fun Modifier.cascade(index: Int): Modifier {
    val scope = LocalPage.current ?: return this
    val direction = LocalDirection.current
    val order = minOf(index, 9)
    with(scope) {
        val x by transition.animateFloat(transitionSpec = {
            if (targetState == EnterExitState.Visible) tween(ms(460), ms(200 + order * 38), CubicBezierEasing(.2f, 1.25f, .4f, 1f))
            else tween(ms(220), ms(order * 20), FastOutLinearInEasing)
        }, label = "cascade") { when (it) { EnterExitState.PreEnter -> 1f; EnterExitState.Visible -> 0f; else -> -1f } }
        return this@cascade.graphicsLayer {
            val side = x * direction
            val q = abs(x).coerceIn(0f, 1f)
            scaleX = 1f - .95f * q
            translationX = side * 36.dp.toPx()
            rotationZ = side * 6f
            alpha = 1f - q
        }
    }
}

/* pops an element in once, after a short wait */
@Composable
fun Modifier.rise(index: Int, tilt: Float = 0f, from: Float = .85f, wait: Int = 0, skip: Boolean = false): Modifier {
    val p = remember { Animatable(if (skip) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (p.value < 1f) { delay(ms(wait + index * 60).toLong()); p.animateTo(1f, spring(.62f, 260f / (Cfg.speed * Cfg.speed))) }
    }
    return graphicsLayer {
        val q = 1f - p.value
        scaleX = 1f - (1f - from) * q
        scaleY = scaleX
        rotationZ = tilt * q
        translationY = 30.dp.toPx() * q
        alpha = p.value.coerceIn(0f, 1f)
    }
}

/* circle that grows out of a corner, like the button turning into the panel */
@Composable
fun AnimatedVisibilityScope.reveal(x: Float, y: Float): Modifier {
    val p by transition.animateFloat(transitionSpec = { tween(ms(if (targetState == EnterExitState.Visible) 620 else 450), easing = Smooth) }, label = "reveal") {
        if (it == EnterExitState.Visible) 1f else 0f
    }
    return Modifier.drawWithContent {
        val centre = Offset(size.width * x, size.height * y)
        val radius = 30.dp.toPx() + hypot(size.width, size.height) * p
        val circle = Path().apply { addOval(Rect(centre, radius)) }
        clipPath(circle) { this@drawWithContent.drawContent() }
    }.graphicsLayer { alpha = (p * 3f).coerceIn(0f, 1f) }
}

fun Modifier.backdrop(drift: Float): Modifier = background(Cfg.bg).drawBehind {
    drawRect(Brush.radialGradient(listOf(Cfg.accent.copy(alpha = .16f), Color.Transparent),
        Offset(size.width * (1f - drift * .35f), size.height * drift * .3f), size.width))
    val line = Color(0x12FFFFFF)
    if (Cfg.pattern == 0) {
        val step = 11.dp.toPx()
        var x = 0f
        while (x < size.width) {
            var y = 0f
            while (y < size.height) { drawCircle(Color(0x17FFFFFF), 1.dp.toPx(), Offset(x, y)); y += step }
            x += step
        }
    } else if (Cfg.pattern == 1) {
        val step = 28.dp.toPx()
        var x = 0f
        while (x < size.width) { drawLine(line, Offset(x, 0f), Offset(x, size.height)); x += step }
        var y = 0f
        while (y < size.height) { drawLine(line, Offset(0f, y), Offset(size.width, y)); y += step }
    }
}

@Composable
fun BoxScope.ScrollFades(scroll: ScrollState) {
    val top = (scroll.value / 120f).coerceIn(0f, 1f)
    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(90.dp).alpha(top)
        .background(Brush.verticalGradient(listOf(Cfg.bg, Cfg.bg.copy(alpha = .6f), Color.Transparent))))
}

/* iOS style drum wheel that loops */
@Composable
fun Wheel(items: List<String>, start: Int, onPick: (Int) -> Unit) {
    val n = items.size
    val loop = n > 2
    val state = rememberLazyListState(if (loop) n * 200 + start else start)
    val height = 46.dp
    val px = with(LocalDensity.current) { height.toPx() }
    val centre by remember { derivedStateOf { state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset > px / 2) 1 else 0 } }
    val haptic = LocalHapticFeedback.current
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(centre) {
        onPick(centre % n)
        if (!first && Cfg.vibrate) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        first = false
    }
    LazyColumn(Modifier.width(72.dp).height(height * 5), state, contentPadding = PaddingValues(vertical = height * 2),
        flingBehavior = rememberSnapFlingBehavior(state), horizontalAlignment = Alignment.CenterHorizontally) {
        items(if (loop) n * 400 else n) { i ->
            Box(Modifier.height(height).graphicsLayer {
                val d = i - state.firstVisibleItemIndex - state.firstVisibleItemScrollOffset / px
                rotationX = (-d * 24f).coerceIn(-80f, 80f)
                scaleX = 1f - abs(d).coerceAtMost(3f) * .11f
                scaleY = scaleX
                alpha = (1f - abs(d) * .36f).coerceIn(.08f, 1f)
                translationY = -d * abs(d) * 2.5f * density
            }, Alignment.Center) { Text(items[i % n], style = style(30, weight = 500)) }
        }
    }
}

@Composable
fun WheelBox(content: @Composable RowScope.() -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(36.dp)).background(Color(0xFF141414)), Alignment.Center) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(46.dp).clip(RoundedCornerShape(16.dp)).background(Cfg.accent.copy(alpha = .14f)))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}
