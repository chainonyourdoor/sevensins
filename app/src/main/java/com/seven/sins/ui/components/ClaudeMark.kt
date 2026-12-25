package com.seven.sins.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.seven.sins.R
import com.seven.sins.ui.theme.LocalClaudeColors

/**
 * Official full-color Google Antigravity emblem.
 * Pure, crisp zero-gravity levitation when floating = true (NO distracting circle halo).
 */
@Composable
fun ClaudeSparkMark(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    color: Color = Color.Unspecified,
    animated: Boolean = false,
    floating: Boolean = false
) {
    val colors = LocalClaudeColors.current
    val tintColor = if (color != Color.Unspecified) color else colors.textPrimary
    val scaleVal: Float
    val alphaVal: Float
    val floatOffsetY: Float

    if (floating || animated) {
        val transition = rememberInfiniteTransition(label = "agy_logo_anim")
        val sc by transition.animateFloat(
            initialValue = if (floating) 0.98f else 0.92f,
            targetValue = if (floating) 1.02f else 1.06f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = if (floating) 2400 else 950,
                    easing = FastOutSlowInEasing
                ),
                repeatMode = RepeatMode.Reverse
            ),
            label = "agy_scale"
        )
        val al by transition.animateFloat(
            initialValue = if (floating) 0.95f else 0.65f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = if (floating) 2400 else 950,
                    easing = FastOutSlowInEasing
                ),
                repeatMode = RepeatMode.Reverse
            ),
            label = "agy_alpha"
        )
        val dy by transition.animateFloat(
            initialValue = if (floating) -4.5f else 0f,
            targetValue = if (floating) 4.5f else 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "agy_float_y"
        )
        scaleVal = sc
        alphaVal = al
        floatOffsetY = dy
    } else {
        scaleVal = 1f
        alphaVal = 1f
        floatOffsetY = 0f
    }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_agy_logo_color),
            contentDescription = "sevensins",
            contentScale = ContentScale.Fit,
            colorFilter = ColorFilter.tint(tintColor),
            modifier = Modifier
                .size(size)
                .offset(y = floatOffsetY.dp)
                .scale(scaleVal)
                .alpha(alphaVal)
        )
    }
}

/**
 * Exact AGY Local native refresh-veil:
 * A clean, solid opaque canvas veil that fades in smoothly (170ms),
 * morphs background color cleanly across theme changes (200ms), and fades out (220ms)
 * with ZERO overlapping ghost logos or text clutter.
 */
@Composable
fun RefreshVeilOverlay(
    visible: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalClaudeColors.current
    val bg by animateColorAsState(
        targetValue = colors.bgPrimary,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "refresh_veil_bg"
    )

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing)),
        exit = fadeOut(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(bg)
        )
    }
}
