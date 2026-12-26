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
/* exact easings from Dev's original HTML: E, S2 and the CSS transitions */
val HtmlS2 = CubicBezierEasing(.3f, 1.45f, .4f, 1f)
val HtmlBounce = CubicBezierEasing(.3f, 2f, .4f, 1f)
val HtmlPill = CubicBezierEasing(.35f, 1.5f, .4f, 1f)
val HtmlBar = CubicBezierEasing(.3f, 1.4f, .4f, 1f)
fun ms(base: Int) = (base / Cfg.speed).toInt()

/* one spring for everything that grows or settles: quick, with a little overshoot */
fun <T> settle(stiffness: Float = 420f, damping: Float = .78f): SpringSpec<T> =
    spring(dampingRatio = damping, stiffness = stiffness * Cfg.speed * Cfg.speed)

/* the same feel for something that travels a longer way */
fun <T> glide(stiffness: Float = 280f, damping: Float = .84f): SpringSpec<T> =
    spring(dampingRatio = damping, stiffness = stiffness * Cfg.speed * Cfg.speed)

/* where the person is, kept while the editor is open */
object Nav {
    var tab by mutableStateOf(0)
    var folder by mutableStateOf("All")
    val seen = mutableSetOf<Long>()
    val cardBounds = mutableStateMapOf<Long, Rect>()
    val scrolls = List(5) { ScrollState(0) }
}

val LocalPage = compositionLocalOf<AnimatedVisibilityScope?> { null }
val LocalDirection = compositionLocalOf { 1 }

/* items settle in one after another, the way cards rise in a row */
/* HTML row entrance: translateY(-14px) scale(.94), 420ms, delay i*55, S2 */
@Composable
fun Modifier.cascade(index: Int): Modifier {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(ms(minOf(index, 12) * 55).toLong())
        p.animateTo(1f, tween(ms(420), easing = HtmlS2))
    }
    return graphicsLayer {
        val k = 1f - p.value
        translationY = -14.dp.toPx() * k
        scaleX = .94f + .06f * p.value
        scaleY = scaleX
        alpha = p.value.coerceIn(0f, 1f)
    }
}

/* a soft rise, once */
/* HTML card entrance: translateX(+-60px) rotate(+-9deg) scale(.7), 700ms, delay i*70, S2.
   With wait set (sheet options): scale(.6) rotate(-6deg), 500ms, delay 120+i*45, S2. */
@Composable
fun Modifier.rise(index: Int, tilt: Float = 0f, from: Float = .85f, wait: Int = 0, skip: Boolean = false): Modifier {
    val p = remember { Animatable(if (skip) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (p.value < 1f) {
            if (wait > 0) {
                delay(ms(wait + index * 45).toLong())
                p.animateTo(1f, tween(ms(500), easing = HtmlS2))
            } else {
                delay(ms(minOf(index, 12) * 70).toLong())
                p.animateTo(1f, tween(ms(700), easing = HtmlS2))
            }
        }
    }
    return graphicsLayer {
        val k = 1f - p.value
        if (wait > 0) {
            rotationZ = tilt * k
            scaleX = from + (1f - from) * p.value
        } else {
            val dir = if (index % 2 == 0) -1f else 1f
            translationX = 60.dp.toPx() * dir * k
            rotationZ = 9f * dir * k
            scaleX = .7f + .3f * p.value
        }
        scaleY = scaleX
        alpha = p.value.coerceIn(0f, 1f)
    }
}

/* HTML AI chat reveal: clip-path circle(20px -> 160%) at the AI button, 600ms in, 450ms out */
@Composable
fun AnimatedVisibilityScope.circleReveal(x: Float, y: Float): Modifier {
    val p by transition.animateFloat(transitionSpec = {
        if (targetState == EnterExitState.Visible) tween(ms(600), easing = Smooth)
        else tween(ms(450), easing = Smooth)
    }, label = "circleReveal") { if (it == EnterExitState.Visible) 1f else 0f }
    return Modifier.clip(GenericShape { size, _ ->
        val radius = (20f + p * 1.6f * maxOf(size.width, size.height)).coerceAtLeast(0f)
        addOval(Rect(size.width * x - radius, size.height * y - radius, size.width * x + radius, size.height * y + radius))
    })
}

/* panels grow from the corner that opened them */
@Composable
fun AnimatedVisibilityScope.reveal(x: Float, y: Float): Modifier {
    val p by transition.animateFloat(transitionSpec = {
        if (targetState == EnterExitState.Visible) tween(ms(600), easing = Smooth) else tween(ms(520), easing = Smooth)
    }, label = "reveal") { if (it == EnterExitState.Visible) 1f else 0f }
    return Modifier.graphicsLayer {
        transformOrigin = TransformOrigin(x, y)
        scaleX = .78f + .22f * p
        scaleY = scaleX
        alpha = p.coerceIn(0f, 1f)
    }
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
