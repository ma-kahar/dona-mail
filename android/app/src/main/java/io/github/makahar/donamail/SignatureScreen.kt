@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.github.makahar.donamail

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.jsoup.Jsoup
import org.jsoup.safety.Safelist
import java.io.ByteArrayOutputStream
import java.util.Base64

private fun png(bitmap: Bitmap): String {
    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
    return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray())
}

/** A round coloured icon, drawn here so that the signature loads nothing from the internet. */
private fun badge(kind: String, colour: String): String? {
    val glyph = mapOf("Phone" to "✆", "Mobile" to "▯", "WhatsApp" to "W", "Email" to "✉", "Web" to "⊕", "Address" to "⌂",
        "LinkedIn" to "in", "Facebook" to "f", "Instagram" to "◎", "X" to "X", "YouTube" to "▶")[kind] ?: return null
    val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = android.graphics.Color.parseColor(colour)
    canvas.drawCircle(24f, 24f, 24f, paint)
    paint.color = android.graphics.Color.WHITE
    paint.textAlign = Paint.Align.CENTER
    paint.typeface = Typeface.DEFAULT_BOLD
    paint.textSize = if (glyph.length > 1) 26f else 30f
    canvas.drawText(glyph, 24f, 24f - (paint.ascent() + paint.descent()) / 2, paint)
    return png(bitmap)
}

/** The middle square of a photo, cut to a circle or rounded square so that every mail program shows the shape. */
private fun cut(data: ByteArray, shape: String): String? {
    val small = pictureData(data, 600)?.substringAfter(',') ?: return null
    val bytes = Base64.getDecoder().decode(small)
    val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    val side = minOf(source.width, source.height)
    val square = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side)
    val scaled = Bitmap.createScaledBitmap(square, 208, 208, true)
    val result = Bitmap.createBitmap(208, 208, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    val corner = when (shape) { "square" -> 0f; "rounded" -> 36f; else -> 104f }
    Canvas(result).drawRoundRect(RectF(0f, 0f, 208f, 208f), corner, corner, paint)
    return png(result)
}

/** HTML typed by hand, without scripts and other things an email should not carry. */
private fun clean(html: String) = Jsoup.clean(html, Safelist.relaxed()
    .addTags("font", "hr", "s")
    .addAttributes(":all", "style", "align", "bgcolor", "color")
    .addAttributes("table", "cellpadding", "cellspacing", "border", "width")
    .addAttributes("font", "face", "size")
    .addProtocols("img", "src", "data", "https"))

@Composable
fun SignatureScreen(model: Model, address: String, notices: Notices, back: () -> Unit) {
    val saved = remember(address) { model.store.profile(address) }
    var mode by remember {
        mutableStateOf(if (saved.signatureData.isNotEmpty() || saved.signature.isBlank()) "Design" else "Write")
    }
    var data by remember {
        mutableStateOf(saved.signatureData.ifEmpty {
            mapOf("template" to "classic", "name" to model.accounts.first { it.address == address }.name, "email" to address)
        })
    }
    var html by remember { mutableStateOf(saved.signature) }
    var new by remember { mutableStateOf(saved.signatureNew) }
    var reply by remember { mutableStateOf(saved.signatureReply) }
    var notice by remember { mutableStateOf(saved.notice) }
    var noticeOn by remember { mutableStateOf(saved.noticeOn) }
    var photo by remember { mutableStateOf<ByteArray?>(null) }
    val editor = remember(mode) { Editor() }
    val dark = isDark(model.settings.theme)
    BackHandler(onBack = back)

    fun set(key: String, value: String) { data = data + (key to value) }
    val designed = { Signature.html(data, ::badge) }
    fun save() {
        fun store(signature: String, values: Map<String, String>) {
            model.store.save(address, model.store.profile(address).copy(signature = signature, signatureData = values,
                signatureNew = new, signatureReply = reply, notice = notice, noticeOn = noticeOn && notice.isNotBlank()))
            model.message = "Signature saved"
            back()
        }
        when (mode) {
            "Design" -> store(if (data["name"].isNullOrBlank()) "" else designed(), data)
            "Write" -> editor.html { typed -> store(if (plainText(typed).isBlank() && "<img" !in typed) "" else typed, emptyMap()) }
            "HTML" -> store(clean(html), emptyMap())
            else -> store(html, saved.signatureData)
        }
    }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val file = uri?.let { model.read(it) } ?: return@rememberLauncherForActivityResult
        photo = file.data
        cut(file.data, data["shape"] ?: "circle")?.let { set("photo", it) } ?: run { model.message = "That is not a picture." }
    }
    val pickLogo = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val file = uri?.let { model.read(it) } ?: return@rememberLauncherForActivityResult
        pictureData(file.data, 240)?.let { set("logo", it) } ?: run { model.message = "That is not a picture." }
    }
    val pickInline = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val file = uri?.let { model.read(it) } ?: return@rememberLauncherForActivityResult
        pictureData(file.data, 400)?.let { editor.insert("<img src=\"$it\" style=\"max-width:100%\">") }
    }

    Scaffold(snackbarHost = notices, topBar = {
        TopAppBar(title = { Text("Signature") }, navigationIcon = { Back(back) }, actions = { TextButton({ save() }) { Text("Save") } })
    }, bottomBar = {
        if (mode == "Write") FormatBar(editor, { pickInline.launch("image/*") }, Modifier.navigationBarsPadding().imePadding())
    }) { padding ->
        Column(Modifier.padding(padding).imePadding().fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                listOf("Design", "Write", "HTML", "Notice").forEach { name ->
                    FilterChip(mode == name, {
                        // what was designed can be fine-tuned by hand
                        if (mode == "Design" && name != "Design" && name != "Notice" && !data["name"].isNullOrBlank()) html = designed()
                        if (mode == "Write" && name != "Write") editor.html { html = it }
                        mode = name
                    }, { Text(name) }, shape = CircleShape)
                }
            }
            Text(address, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            when (mode) {
                "Design" -> {
                    // the preview stays on white, as most people will see it
                    Card(Modifier.fillMaxWidth().padding(16.dp), colors = CardDefaults.cardColors(Color.White)) {
                        Box(Modifier.padding(8.dp)) { HtmlBody(designed(), false) {} }
                    }
                    Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                        Signature.templates.forEach { (key, label) ->
                            FilterChip((data["template"] ?: "classic") == key, { set("template", key) }, { Text(label) })
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
                        Signature.colours.forEach { colour ->
                            val chosen = (data["colour"] ?: Signature.colours.first()) == colour
                            Box(Modifier.size(32.dp).clip(CircleShape).background(Color(android.graphics.Color.parseColor(colour)))
                                .border(if (chosen) 3.dp else 0.dp, if (chosen) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                                .clickable { set("colour", colour) })
                        }
                    }
                    Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        OutlinedButton({ pickPhoto.launch("image/*") }) { Text(if (data["photo"].isNullOrEmpty()) "Add photo" else "Change photo") }
                        OutlinedButton({ pickLogo.launch("image/*") }) { Text(if (data["logo"].isNullOrEmpty()) "Add logo" else "Change logo") }
                    }
                    if (!data["photo"].isNullOrEmpty()) {
                        ChoiceRow("Photo shape", data["shape"] ?: "circle", listOf("circle" to "Circle", "rounded" to "Rounded", "square" to "Square")) { shape ->
                            set("shape", shape)
                            photo?.let { bytes -> cut(bytes, shape)?.let { set("photo", it) } }
                                ?: run { model.message = "Choose the photo again to change its shape." }
                        }
                        TextButton({ set("photo", ""); photo = null }, Modifier.padding(horizontal = 8.dp)) { Text("Remove photo") }
                    }
                    if (!data["logo"].isNullOrEmpty()) {
                        ChoiceRow("Logo width", data["logoWidth"] ?: "120", listOf("80" to "Small", "120" to "Medium", "180" to "Large")) { set("logoWidth", it) }
                        TextButton({ set("logo", "") }, Modifier.padding(horizontal = 8.dp)) { Text("Remove logo") }
                    }
                    SwitchRow("Round icons beside the details", data["labels"] != "words") { set("labels", if (it) "icons" else "words") }
                    Signature.fields.forEach { (key, label) ->
                        OutlinedTextField(data[key].orEmpty(), { set(key, it) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp),
                            label = { Text(label) }, singleLine = key != "address")
                    }
                }
                "Write" -> key(mode) { EditorView(editor, html, dark, Modifier.fillMaxWidth().heightIn(min = 320.dp)) }
                "HTML" -> {
                    OutlinedTextField(html, { html = it }, Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 200.dp),
                        label = { Text("HTML code") })
                    if (html.isNotBlank()) Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp), colors = CardDefaults.cardColors(Color.White)) {
                        Box(Modifier.padding(8.dp)) { HtmlBody(clean(html), false) {} }
                    }
                }
                else -> {
                    SwitchRow("Add a notice under every message", noticeOn) { noticeOn = it }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                        Signature.notices.forEach { (name, text) -> SuggestionChip({ notice = text; noticeOn = true }, { Text(name) }) }
                    }
                    OutlinedTextField(notice, { notice = it }, Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 160.dp),
                        label = { Text("Notice text") })
                }
            }
            SwitchRow("Use in new messages", new) { new = it }
            SwitchRow("Use in replies and forwards", reply) { reply = it }
            Spacer(Modifier.height(24.dp))
        }
    }
}
