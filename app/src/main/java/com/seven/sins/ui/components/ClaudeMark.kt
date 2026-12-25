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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.seven.sins.R
import com.seven.sins.ui.theme.LocalClaudeColors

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

    val scaleState: State<Float>?
    val alphaState: State<Float>?
    val floatYState: State<Float>?

    if (floating || animated) {
        val transition = rememberInfiniteTransition(label = "mark_anim")
        scaleState = transition.animateFloat(
            initialValue = if (floating) 0.98f else 0.92f,
            targetValue = if (floating) 1.02f else 1.06f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = if (floating) 2400 else 950,
                    easing = FastOutSlowInEasing
                ),
                repeatMode = RepeatMode.Reverse
            ),
            label = "mark_scale"
        )
        alphaState = transition.animateFloat(
            initialValue = if (floating) 0.95f else 0.65f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = if (floating) 2400 else 950,
                    easing = FastOutSlowInEasing
                ),
                repeatMode = RepeatMode.Reverse
            ),
            label = "mark_alpha"
        )
        floatYState = transition.animateFloat(
            initialValue = if (floating) -4.5f else 0f,
            targetValue = if (floating) 4.5f else 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "mark_float_y"
        )
    } else {
        scaleState = null
        alphaState = null
        floatYState = null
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
                .graphicsLayer {
                    val s = scaleState?.value ?: 1f
                    scaleX = s
                    scaleY = s
                    alpha = alphaState?.value ?: 1f
                    translationY = (floatYState?.value ?: 0f) * density
                }
        )
    }
}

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
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        )
    }
}
