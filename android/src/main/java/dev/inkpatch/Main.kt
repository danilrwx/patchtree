package dev.inkpatch

import android.os.Bundle
import androidx.activity.*
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.*

class Main : ComponentActivity() {
    private var callback by mutableStateOf<android.net.Uri?>(null)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        callback = intent.data
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        val store = Store(this)
        setContent {
            val scope = rememberCoroutineScope()
            val ui = remember { Reader(store, scope).apply { openHome() } }
            LaunchedEffect(callback) {
                callback?.let { ui.completeGitlab(it) }
                callback = null
            }
            val system = LocalDensity.current
            val scale = ui.interfaceSize / 100f
            val density =
                remember(system, scale) { Density(system.density * scale, system.fontScale) }
            CompositionLocalProvider(
                LocalDensity provides density,
                LocalInterfaceScale provides scale,
                LocalCode provides ui.codeStyle(),
                LocalHiddenBars provides ui.hiddenBars(),
            ) {
                ui.App()
            }
        }
    }
}

internal val LocalHiddenBars = compositionLocalOf { 0 }

@Composable
internal fun ApplyBars(bars: WindowInsetsControllerCompat, hidden: Int) {
    val view = androidx.compose.ui.platform.LocalView.current
    val current by rememberUpdatedState(hidden)
    DisposableEffect(bars, view) {
        val previous = bars.systemBarsBehavior
        val listener =
            android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused ->
                if (focused && current != 0) bars.hide(current)
            }
        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        onDispose {
            if (view.viewTreeObserver.isAlive)
                view.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
            bars.systemBarsBehavior = previous
        }
    }
    LaunchedEffect(bars, hidden) {
        val visible = WindowInsetsCompat.Type.systemBars() and hidden.inv()
        if (visible != 0) bars.show(visible)
        if (hidden != 0) {
            bars.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(hidden)
        }
    }
}

// Compose popups and modal sheets have their own window and system bar policy.
@Composable
internal fun OverlayBars() {
    val hidden = LocalHiddenBars.current
    if (hidden == 0 || android.os.Build.VERSION.SDK_INT < 30) return
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(view, hidden) {
        fun apply() {
            view.windowInsetsController?.let { controller ->
                controller.systemBarsBehavior =
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(hidden)
            }
        }
        val listener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { if (it) apply() }
        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        apply()
        onDispose {
            if (view.viewTreeObserver.isAlive)
                view.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
        }
    }
}
