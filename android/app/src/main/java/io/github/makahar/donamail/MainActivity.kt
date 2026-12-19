package io.github.makahar.donamail

import android.Manifest
import android.content.Intent
import android.net.MailTo
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

class MainActivity : ComponentActivity() {
    private val model: Model by viewModels()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        if (state == null) handle(intent)
        setContent {
            val dark = isSystemInDarkTheme()
            val context = LocalContext.current
            val colors = when {
                Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                dark -> darkColorScheme(primary = Color(0xFF8CC4FF))
                else -> lightColorScheme(primary = Color(0xFF0F6CBD))
            }
            MaterialTheme(colorScheme = colors) {
                val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
                LaunchedEffect(model.accounts.isNotEmpty()) {
                    if (model.accounts.isNotEmpty() && Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                val notices = remember { SnackbarHostState() }
                LaunchedEffect(model.message) {
                    model.message?.let { notices.showSnackbar(it); model.message = null }
                }
                val host = @androidx.compose.runtime.Composable { SnackbarHost(notices) }
                BackHandler(model.screen != Screen.Inbox && model.screen !is Screen.Writing && model.accounts.isNotEmpty()) {
                    model.screen = Screen.Inbox
                }
                when (val screen = model.screen) {
                    Screen.Inbox -> InboxScreen(model, host)
                    Screen.AddAccount -> AddAccountScreen(model, host)
                    Screen.Settings -> SettingsScreen(model, host)
                    is Screen.Reading -> ReadScreen(model, screen.body, host)
                    is Screen.Writing -> ComposeScreen(model, screen, host)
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
        model.compose(Draft(to = mail.to.orEmpty(), subject = mail.subject.orEmpty(), text = mail.body.orEmpty()))
    }
}
