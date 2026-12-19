package io.github.makahar.donamail

import android.Manifest
import android.content.Intent
import android.net.MailTo
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : ComponentActivity() {
    private val model: Model by viewModels()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        if (state == null) handle(intent)
        // the first web view of a run takes about a second to start: better now than on the first tap
        if (model.accounts.isNotEmpty()) window.decorView.post { runCatching { android.webkit.WebView(this).destroy() } }
        setContent {
            val dark = isDark(model.settings.theme)
            // the main screens have a blue bar behind the status bar, the others follow the theme
            LaunchedEffect(dark, model.screen == Screen.Home) {
                val light = !dark && model.screen != Screen.Home
                enableEdgeToEdge(statusBarStyle = if (light) SystemBarStyle.light(0, 0) else SystemBarStyle.dark(0))
            }
            DonaTheme(model.settings.theme) {
                val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
                LaunchedEffect(model.accounts.isNotEmpty()) {
                    if (model.accounts.isNotEmpty() && Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                val notices = remember { SnackbarHostState() }
                LaunchedEffect(model.message) {
                    model.message?.let { notices.showSnackbar(it); model.message = null }
                }
                val host: Notices = { SnackbarHost(notices) }
                // without an account there is nothing to show but the way to add one
                val screen = if (model.accounts.isEmpty()) Screen.AddAccount else model.screen
                // the keyboard of the message editor does not close by itself
                LaunchedEffect(screen.javaClass) {
                    WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
                }
                // the editors and the settings handle Back themselves
                BackHandler(screen is Screen.Reading || screen is Screen.Viewing || screen is Screen.EditEvent ||
                    screen is Screen.EditContact || screen == Screen.AddAccount && model.accounts.isNotEmpty()) {
                    model.screen = Screen.Home
                }
                when (screen) {
                    Screen.Home -> HomeScreen(model, host)
                    Screen.AddAccount -> AddAccountScreen(model, host)
                    is Screen.Options -> SettingsScreen(model, screen, host)
                    is Screen.Reading -> ReadScreen(model, screen.body, host)
                    is Screen.Writing -> ComposeScreen(model, screen, host)
                    is Screen.EditEvent -> EventScreen(model, screen.event, host)
                    is Screen.EditContact -> ContactScreen(model, screen.contact, host)
                    is Screen.Viewing -> ViewerScreen(model, screen, host)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** A tapped email address elsewhere on the phone opens a new message. */
    private fun handle(intent: Intent) {
        val data = intent.data ?: return
        if (data.scheme != "mailto" || model.accounts.isEmpty()) return
        val mail = runCatching { MailTo.parse(data.toString()) }.getOrNull() ?: return
        model.compose(to = mail.to.orEmpty(), subject = mail.subject.orEmpty(), text = mail.body.orEmpty())
    }
}
