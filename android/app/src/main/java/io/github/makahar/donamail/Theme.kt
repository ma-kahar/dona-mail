package io.github.makahar.donamail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Shapes
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

typealias Notices = @Composable () -> Unit

val Blue = Color(0xFF0F6CBD)

private val light = lightColorScheme(
    primary = Blue, onPrimary = Color.White, primaryContainer = Color(0xFFE3F0FB), onPrimaryContainer = Color(0xFF07395F),
    secondary = Color(0xFF4A6B88), secondaryContainer = Color(0xFFE8F1FA), onSecondaryContainer = Color(0xFF0F3A5C),
    background = Color.White, surface = Color.White, onSurface = Color(0xFF1B1B1F), onSurfaceVariant = Color(0xFF616870),
    surfaceVariant = Color(0xFFF3F5F8), surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAFBFC),
    surfaceContainer = Color(0xFFF7F9FB), surfaceContainerHigh = Color(0xFFF1F4F8), surfaceContainerHighest = Color(0xFFEBEFF4),
    outline = Color(0xFFC3CAD2), outlineVariant = Color(0xFFE9ECF0), error = Color(0xFFC50F1F),
)
private val dark = darkColorScheme(
    primary = Color(0xFF66B2F5), onPrimary = Color(0xFF002E50), primaryContainer = Color(0xFF12426A), onPrimaryContainer = Color(0xFFD5EBFF),
    secondaryContainer = Color(0xFF1C3247), onSecondaryContainer = Color(0xFFD5EBFF), background = Color(0xFF111214),
    surface = Color(0xFF111214), onSurface = Color(0xFFECEDEF), onSurfaceVariant = Color(0xFFA9AFB7), surfaceVariant = Color(0xFF1E2024),
    surfaceContainerLowest = Color(0xFF0C0D0F), surfaceContainerLow = Color(0xFF17181B), surfaceContainer = Color(0xFF1B1D20),
    surfaceContainerHigh = Color(0xFF222428), surfaceContainerHighest = Color(0xFF2A2D31), outline = Color(0xFF4A4F56),
    outlineVariant = Color(0xFF26292D),
)

@Composable
fun isDark(theme: String) = theme == "dark" || theme == "system" && isSystemInDarkTheme()

@Composable
fun DonaTheme(theme: String, content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = if (isDark(theme)) dark else light,
    shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(20.dp)),
    content = content,
)

/** The blue bar of the main screens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun blueBar() = TopAppBarDefaults.topAppBarColors(
    containerColor = if (MaterialTheme.colorScheme.background == Color.White) Blue else MaterialTheme.colorScheme.surfaceContainer,
    titleContentColor = Color.White, navigationIconContentColor = Color.White, actionIconContentColor = Color.White,
)

@Composable
fun Back(onClick: () -> Unit) = IconButton(onClick) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }

@Composable
fun Avatar(name: String, size: Int = 40) {
    val colours = listOf(0xFF0F6CBD, 0xFFCA5010, 0xFF498205, 0xFF8764B8, 0xFF038387, 0xFFC239B3, 0xFF8E562E, 0xFF5C2E91)
    val words = name.trim().split(Regex("\\s+")).map { it.trim('"', '<', '(') }.filter { it.isNotEmpty() && it.first().isLetterOrDigit() }
    val initials = (words.firstOrNull()?.take(1).orEmpty() + if (words.size > 1) words.last().take(1) else "").uppercase().ifEmpty { "?" }
    Box(Modifier.size(size.dp).clip(CircleShape).background(Color(colours[Math.floorMod(name.lowercase().hashCode(), colours.size)])), Alignment.Center) {
        Text(initials, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = (size * 0.36f).sp)
    }
}

@Composable
fun Section(title: String) = Text(title, Modifier.padding(start = 20.dp, top = 22.dp, bottom = 6.dp),
    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)

@Composable
fun SwitchRow(title: String, checked: Boolean, detail: String = "", change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { change(!checked) }.padding(horizontal = 20.dp, vertical = 10.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, change)
    }
}

/** A row that opens a menu of choices: (value, label). */
@Composable
fun ChoiceRow(title: String, value: String, choices: List<Pair<String, String>>, change: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 20.dp, vertical = 14.dp),
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f))
            Text(choices.firstOrNull { it.first == value }?.second ?: value.ifEmpty { "Choose" }, color = MaterialTheme.colorScheme.primary,
                maxLines = 1)
        }
        DropdownMenu(open, { open = false }) {
            choices.forEach { (key, label) -> DropdownMenuItem({ Text(label) }, { open = false; change(key) }) }
        }
    }
}

/** A dialog that asks for one line of text. */
@Composable
fun Ask(title: String, label: String, close: () -> Unit, first: String = "", ok: String = "OK", done: (String) -> Unit) {
    var value by remember { mutableStateOf(first) }
    AlertDialog(close, title = { Text(title) },
        text = { OutlinedTextField(value, { value = it }, label = { Text(label) }, singleLine = true) },
        confirmButton = { TextButton({ close(); done(value.trim()) }, enabled = value.isNotBlank()) { Text(ok) } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}

@Composable
fun Confirm(title: String, text: String, ok: String, close: () -> Unit, done: () -> Unit) =
    AlertDialog(close, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton({ close(); done() }) { Text(ok) } }, dismissButton = { TextButton(close) { Text("Cancel") } })
