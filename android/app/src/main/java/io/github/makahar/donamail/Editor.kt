package io.github.makahar.donamail

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatAlignLeft
import androidx.compose.material.icons.automirrored.outlined.FormatIndentDecrease
import androidx.compose.material.icons.automirrored.outlined.FormatIndentIncrease
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject
import org.json.JSONTokener

/**
 * The formatting editor. Its page allows no scripts of its own and loads nothing from the internet (content security
 * policy below); the toolbar works by commands run from the app.
 */
class Editor {
    var view: WebView? = null

    fun command(name: String, value: String? = null) {
        val argument = if (value == null) "null" else JSONObject.quote(value)
        view?.evaluateJavascript("document.execCommand(${JSONObject.quote(name)}, false, $argument)", null)
    }

    /** Puts HTML at the cursor. */
    fun insert(html: String) = command("insertHTML", html)

    private fun value(script: String, done: (String) -> Unit) {
        val web = view ?: return
        web.evaluateJavascript(script) { done(JSONTokener(it).nextValue() as? String ?: "") }
    }

    fun html(done: (String) -> Unit) = value("document.body.innerHTML", done)

    /** The words being written, without the signature, for the grammar check and AI. */
    fun words(done: (String) -> Unit) = value(
        "(function(){var c=document.body.cloneNode(true);var s=c.querySelector('#dona-signature');if(s)s.remove();" +
            "c.style.position='absolute';c.style.left='-9999px';document.documentElement.appendChild(c);" +
            "var t=c.innerText;c.remove();return t})()", done)

    /** Replaces the first place a phrase appears, keeping the formatting around it. */
    fun replace(original: String, better: String) {
        view?.evaluateJavascript(
            "(function(a,b){var w=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT),n;while(n=w.nextNode()){" +
                "var i=n.data.indexOf(a);if(i>=0){n.data=n.data.slice(0,i)+b+n.data.slice(i+a.length);return true}}return false})" +
                "(${JSONObject.quote(original)},${JSONObject.quote(better)})", null)
    }

    /** Puts new words above the signature. */
    fun rewrite(text: String) {
        val html = "<div>" + Signature.escape(text).replace("\n", "<br>") + "</div>"
        view?.evaluateJavascript(
            "(function(h){var s=document.getElementById('dona-signature');var keep=s?'<div><br></div>'+s.outerHTML:'';" +
                "document.body.innerHTML=h+keep})(${JSONObject.quote(html)})", null)
    }
}

@SuppressLint("SetJavaScriptEnabled")   // only the app's own commands run: the page's policy blocks every script in it
@Composable
fun EditorView(editor: Editor, initial: String, dark: Boolean, modifier: Modifier = Modifier, changed: () -> Unit = {}) {
    val ink = if (dark) "#eceded" else "#1b1b1f"
    AndroidView(
        modifier = modifier.clipToBounds(),
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    override fun onPageFinished(view: WebView, url: String) { view.evaluateJavascript("document.execCommand('styleWithCSS',false,true)", null) }
                }
                setOnKeyListener { _, _, _ -> changed(); false }
                setOnTouchListener { _, _ -> changed(); false }
                loadDataWithBaseURL(null,
                    "<!DOCTYPE html><html><head><meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src data:; style-src 'unsafe-inline'\">" +
                        "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
                        "<style>body{margin:12px 16px;min-height:220px;outline:none;font-family:sans-serif;font-size:15px;color:$ink;overflow-wrap:anywhere}" +
                        "img{max-width:100%;height:auto}a{color:#0f6cbd}blockquote{border-left:3px solid #c3cad2;margin:4px 0;padding-left:10px}</style>" +
                        "</head><body contenteditable=\"true\">$initial</body></html>",
                    "text/html", "utf-8", null)
                editor.view = this
            }
        },
        onRelease = { editor.view = null; it.destroy() },
    )
}

private val textColours = listOf("#1b1b1f", "#c50f1f", "#ca5010", "#0b6a0b", "#0f6cbd", "#8764b8", "#616870")
private val markColours = listOf("transparent", "#fff59d", "#c8f7c5", "#cde8ff", "#ffd6e7")

@Composable
private fun Tool(icon: ImageVector, label: String, action: () -> Unit) =
    IconButton(action, Modifier.size(42.dp)) { Icon(icon, label, Modifier.size(21.dp)) }

@Composable
private fun Colours(icon: ImageVector, label: String, colours: List<String>, chosen: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Tool(icon, label) { open = true }
        DropdownMenu(open, { open = false }) {
            Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                colours.forEach { colour ->
                    val shade = if (colour == "transparent") Color.White else Color(android.graphics.Color.parseColor(colour))
                    Box(Modifier.size(30.dp).clip(CircleShape).background(Color.Gray).padding(1.dp).clip(CircleShape).background(shade)
                        .clickable { open = false; chosen(colour) }, Alignment.Center) { if (colour == "transparent") Text("✕", color = Color.Gray) }
                }
            }
        }
    }
}

@Composable
private fun Menu(icon: ImageVector, label: String, choices: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        Tool(icon, label) { open = true }
        DropdownMenu(open, { open = false }) {
            choices.forEach { (name, action) -> DropdownMenuItem({ Text(name) }, { open = false; action() }) }
        }
    }
}

@Composable
fun FormatBar(editor: Editor, picture: () -> Unit, modifier: Modifier = Modifier) {
    var linking by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = modifier) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
            Tool(Icons.Outlined.FormatBold, "Bold") { editor.command("bold") }
            Tool(Icons.Outlined.FormatItalic, "Italic") { editor.command("italic") }
            Tool(Icons.Outlined.FormatUnderlined, "Underline") { editor.command("underline") }
            Tool(Icons.Outlined.StrikethroughS, "Strike through") { editor.command("strikeThrough") }
            Menu(Icons.Outlined.FormatSize, "Text size", listOf("Small" to "2", "Normal" to "3", "Large" to "5", "Heading" to "6")
                .map { (name, size) -> name to { editor.command("fontSize", size) } })
            Menu(Icons.Outlined.TextFields, "Font", listOf("Sans serif" to "sans-serif", "Serif" to "Georgia, serif",
                "Arial" to "Arial, sans-serif", "Monospace" to "Consolas, monospace").map { (name, font) -> name to { editor.command("fontName", font) } })
            Colours(Icons.Outlined.FormatColorText, "Text colour", textColours) { editor.command("foreColor", it) }
            Colours(Icons.Outlined.BorderColor, "Highlight", markColours) { editor.command("hiliteColor", it) }
            Tool(Icons.AutoMirrored.Outlined.FormatListBulleted, "Bulleted list") { editor.command("insertUnorderedList") }
            Tool(Icons.Outlined.FormatListNumbered, "Numbered list") { editor.command("insertOrderedList") }
            Menu(Icons.AutoMirrored.Outlined.FormatAlignLeft, "Alignment", listOf("Left" to "justifyLeft", "Centre" to "justifyCenter",
                "Right" to "justifyRight", "Justify" to "justifyFull").map { (name, command) -> name to { editor.command(command) } })
            Tool(Icons.AutoMirrored.Outlined.FormatIndentIncrease, "Indent") { editor.command("indent") }
            Tool(Icons.AutoMirrored.Outlined.FormatIndentDecrease, "Outdent") { editor.command("outdent") }
            Tool(Icons.Outlined.FormatQuote, "Quote") { editor.command("formatBlock", "blockquote") }
            Tool(Icons.Outlined.Link, "Link") { linking = true }
            Tool(Icons.Outlined.Image, "Picture", picture)
            Tool(Icons.Outlined.HorizontalRule, "Line") { editor.command("insertHorizontalRule") }
            Tool(Icons.Outlined.FormatClear, "Remove formatting") { editor.command("removeFormat") }
            Tool(Icons.AutoMirrored.Outlined.Undo, "Undo") { editor.command("undo") }
            Tool(Icons.AutoMirrored.Outlined.Redo, "Redo") { editor.command("redo") }
        }
    }
    if (linking) Ask("Add a link", "Web address", { linking = false }, ok = "Add") { typed ->
        val url = if (Regex("^(https?://|mailto:|tel:)", RegexOption.IGNORE_CASE).containsMatchIn(typed)) typed else "https://$typed"
        // with words selected they become the link; otherwise the address itself is inserted
        editor.view?.evaluateJavascript("String(window.getSelection())") { selected ->
            if (selected.length > 2) editor.command("createLink", url)
            else editor.insert("<a href=\"${Signature.escape(url)}\">${Signature.escape(url)}</a>&nbsp;")
        }
    }
}

/** A picture from the phone, made small enough to travel in an email. */
fun pictureData(data: ByteArray, size: Int): String? {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= size) sample *= 2
    val source = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size,
        android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val scale = minOf(1f, size.toFloat() / maxOf(source.width, source.height))
    val small = android.graphics.Bitmap.createScaledBitmap(source, maxOf(1, (source.width * scale).toInt()), maxOf(1, (source.height * scale).toInt()), true)
    val out = java.io.ByteArrayOutputStream()
    val png = small.hasAlpha()
    small.compress(if (png) android.graphics.Bitmap.CompressFormat.PNG else android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
    return "data:image/${if (png) "png" else "jpeg"};base64," + java.util.Base64.getEncoder().encodeToString(out.toByteArray())
}
