package com.seven.sins.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay

@Composable
fun rememberTapOnlyFocusModifier(): Modifier {
    var allowFocus by remember { mutableStateOf(false) }
    var isFocused by remember { mutableStateOf(false) }

    LaunchedEffect(allowFocus, isFocused) {
        if (allowFocus && !isFocused) {
            delay(400L)
            if (!isFocused) {
                allowFocus = false
            }
        }
    }

    return Modifier
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.any { it.changedToDownIgnoreConsumed() }) {
                        allowFocus = true
                    }
                }
            }
        }
        .focusProperties {
            canFocus = allowFocus
        }
        .onFocusChanged { state ->
            val wasFocused = isFocused
            isFocused = state.isFocused
            if (wasFocused && !state.isFocused) {
                allowFocus = false
            }
        }
}
