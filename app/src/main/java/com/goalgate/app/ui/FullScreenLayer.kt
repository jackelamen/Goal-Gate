package com.goalgate.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics

/** Holds the one thing (the goal editor) that is covering the whole app right now, if any. */
class FullScreenLayer {
    var content by mutableStateOf<(@Composable () -> Unit)?>(null)
}

private val LocalFullScreenLayer = staticCompositionLocalOf<FullScreenLayer> { error("Wrap the app in FullScreenHost") }

/**
 * Lets any screen inside [content] cover the whole app, tabs included, with [FullScreen].
 *
 * This is used instead of a Dialog. A Dialog is a window of its own, and on some phones Android does
 * not tell that window how tall the navigation bar is, so its last button ends up underneath the bar.
 * The app's main window is always told.
 */
@Composable
fun FullScreenHost(content: @Composable () -> Unit) {
    val layer = remember { FullScreenLayer() }
    CompositionLocalProvider(LocalFullScreenLayer provides layer) {
        Box(Modifier.fillMaxSize()) {
            // While covered, the app underneath is hidden from screen readers too.
            Box(if (layer.content != null) Modifier.clearAndSetSemantics { } else Modifier) { content() }
            layer.content?.invoke()
        }
    }
}

/** Shows [content] over the whole app for as long as this is part of a screen. */
@Composable
fun FullScreen(content: @Composable () -> Unit) {
    val layer = LocalFullScreenLayer.current
    val latest by rememberUpdatedState(content)
    DisposableEffect(layer) {
        val shown: @Composable () -> Unit = { latest() }
        layer.content = shown
        onDispose { if (layer.content === shown) layer.content = null }
    }
}
