@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.github.makahar.donamail

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

private val longDay = DateTimeFormatter.ofPattern("EEEE, d MMMM")

private fun timeRange(event: Event) = if (event.allDay) "All day" else "${event.start.substring(11)} – ${event.end.substring(11)}"

// ---------- calendar ----------

@Composable
fun CalendarTab(model: Model, notices: Notices, bar: @Composable () -> Unit) {
    var month by remember { mutableStateOf(YearMonth.now()) }
    var day by remember { mutableStateOf(LocalDate.now()) }
    var agenda by remember { mutableStateOf(false) }
    val first = month.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val occurrences = remember(model.events, month) { Pim.occurrences(model.events, first, first.plusDays(41)) }
    val byDay = occurrences.groupBy { it.first.toLocalDate() }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { model.importEvents(it) } }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/calendar")) { uri ->
        if (uri != null) model.export("calendar.ics", Pim.writeIcs(model.events).toByteArray(), uri)
    }
    fun add() {
        val start = if (day == LocalDate.now()) LocalDateTime.now().plusHours(1).withMinute(0) else day.atTime(9, 0)
        model.screen = Screen.EditEvent(Event(start = Pim.text(start), end = Pim.text(start.plusHours(1)),
            account = model.account ?: model.accounts.firstOrNull()?.address.orEmpty()))
    }

    Scaffold(snackbarHost = notices, bottomBar = bar, topBar = {
        TopAppBar(colors = blueBar(), title = { Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy")), fontWeight = FontWeight.Bold) },
            actions = {
                IconButton({ month = month.minusMonths(1); day = month.atDay(1) }) { Icon(Icons.Outlined.ChevronLeft, "Previous month") }
                IconButton({ month = month.plusMonths(1); day = month.atDay(1) }) { Icon(Icons.Outlined.ChevronRight, "Next month") }
                IconButton({ day = LocalDate.now(); month = YearMonth.now() }) { Icon(Icons.Outlined.Today, "Today") }
                var more by remember { mutableStateOf(false) }
                IconButton({ more = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                DropdownMenu(more, { more = false }) {
                    DropdownMenuItem({ Text(if (agenda) "Month view" else "Agenda view") }, { more = false; agenda = !agenda })
                    DropdownMenuItem({ Text("Import a calendar file") }, { more = false; import.launch("*/*") })
                    DropdownMenuItem({ Text("Export all events") }, { more = false; export.launch("calendar.ics") })
                }
            })
    }, floatingActionButton = {
        FloatingActionButton({ add() }, shape = CircleShape, containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary) { Icon(Icons.Outlined.Add, "New event") }
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!agenda) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    listOf("M", "T", "W", "T", "F", "S", "S").forEach {
                        Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                (0 until 6).forEach { week ->
                    Row(Modifier.fillMaxWidth()) {
                        (0 until 7).forEach { index ->
                            val date = first.plusDays((week * 7 + index).toLong())
                            Column(Modifier.weight(1f).clickable { day = date; month = YearMonth.from(date) }.padding(vertical = 3.dp),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(34.dp).clip(CircleShape).background(when {
                                    date == day -> MaterialTheme.colorScheme.primary
                                    date == LocalDate.now() -> MaterialTheme.colorScheme.primaryContainer
                                    else -> Color.Transparent
                                }), Alignment.Center) {
                                    Text("${date.dayOfMonth}", fontSize = 14.sp, color = when {
                                        date == day -> MaterialTheme.colorScheme.onPrimary
                                        YearMonth.from(date) != month -> MaterialTheme.colorScheme.outline
                                        else -> MaterialTheme.colorScheme.onSurface
                                    })
                                }
                                Box(Modifier.size(5.dp).clip(CircleShape)
                                    .background(if (byDay[date] != null) MaterialTheme.colorScheme.primary else Color.Transparent))
                            }
                        }
                    }
                }
                HorizontalDivider()
            }
            val days = if (agenda) byDay.keys.filter { it >= LocalDate.now() }.sorted() else listOf(day)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
                if (days.isEmpty()) item { Text("No coming events this month", Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center) }
                days.forEach { date ->
                    item("day-$date") {
                        Text(date.format(longDay), Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 16.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                    val list = byDay[date].orEmpty()
                    if (list.isEmpty()) item("none-$date") {
                        Text("Nothing planned", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(list) { (_, event) ->
                        Row(Modifier.fillMaxWidth().clickable { model.screen = Screen.EditEvent(event) }.padding(16.dp, 10.dp)
                            .height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.width(4.dp).fillMaxHeight().clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                            Column(Modifier.weight(1f)) {
                                Text(event.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(timeRange(event) + if (event.location.isEmpty()) "" else " · ${event.location}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickRow(label: String, value: String, pick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = pick).padding(horizontal = 20.dp, vertical = 14.dp)) {
        Text(label, Modifier.weight(1f))
        Text(value, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun DateDialog(first: LocalDate, close: () -> Unit, done: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = first.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
    DatePickerDialog(close, confirmButton = {
        TextButton({
            close()
            state.selectedDateMillis?.let { done(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
        }) { Text("OK") }
    }, dismissButton = { TextButton(close) { Text("Cancel") } }) { DatePicker(state) }
}

@Composable
private fun TimeDialog(first: LocalTime, close: () -> Unit, done: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(first.hour, first.minute)
    AlertDialog(close, confirmButton = { TextButton({ close(); done(LocalTime.of(state.hour, state.minute)) }) { Text("OK") } },
        dismissButton = { TextButton(close) { Text("Cancel") } }, text = { TimePicker(state) })
}

@Composable
fun EventScreen(model: Model, original: Event, notices: Notices) {
    var event by remember(original.id) { mutableStateOf(original) }
    var picking by remember { mutableStateOf("") }
    val start = Pim.time(event.start)
    val end = Pim.time(event.end)
    val exists = model.events.any { it.id == event.id }
    val date = DateTimeFormatter.ofPattern("EEE, d MMM yyyy")
    var removing by remember { mutableStateOf(false) }

    fun move(to: LocalDateTime) {      // the length stays when the start moves
        val length = java.time.Duration.between(start, end)
        event = event.copy(start = Pim.text(to), end = Pim.text(to.plus(length)))
    }

    Scaffold(snackbarHost = notices, topBar = {
        TopAppBar(title = { Text(if (exists) "Event" else "New event") }, navigationIcon = { Back { model.screen = Screen.Home } }, actions = {
            if (exists) IconButton({ removing = true }) { Icon(Icons.Outlined.Delete, "Delete") }
            TextButton({
                val fixed = if (end < start) event.copy(end = event.start) else event
                model.save(fixed.copy(title = fixed.title.ifBlank { "(no title)" }))
            }) { Text("Save") }
        })
    }) { padding ->
        Column(Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState())) {
            val field = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            OutlinedTextField(event.title, { event = event.copy(title = it) }, field, label = { Text("Title") }, singleLine = true)
            SwitchRow("All day", event.allDay) { on ->
                event = event.copy(allDay = on,
                    start = Pim.text(if (on) start.toLocalDate().atStartOfDay() else start.toLocalDate().atTime(9, 0)),
                    end = Pim.text(if (on) end.toLocalDate().atStartOfDay() else end.toLocalDate().atTime(10, 0)))
            }
            PickRow("Starts", start.format(date)) { picking = "startDate" }
            if (!event.allDay) PickRow("Start time", event.start.substring(11)) { picking = "startTime" }
            PickRow("Ends", end.format(date)) { picking = "endDate" }
            if (!event.allDay) PickRow("End time", event.end.substring(11)) { picking = "endTime" }
            ChoiceRow("Repeat", event.repeat, listOf("none" to "Never", "daily" to "Every day", "weekly" to "Every week",
                "monthly" to "Every month", "yearly" to "Every year")) { event = event.copy(repeat = it) }
            if (event.repeat != "none") PickRow("Repeat until", event.until.ifEmpty { "For ever" }) { picking = "until" }
            ChoiceRow("Reminder", event.reminder?.toString() ?: "", listOf("" to "None", "0" to "At the start", "15" to "15 minutes before",
                "60" to "1 hour before", "1440" to "1 day before")) { event = event.copy(reminder = it.toIntOrNull()) }
            if (model.accounts.size > 1) ChoiceRow("Calendar", event.account, model.accounts.map { it.address to it.address }) {
                event = event.copy(account = it)
            }
            OutlinedTextField(event.location, { event = event.copy(location = it) }, field, label = { Text("Place or meeting link") })
            OutlinedTextField(event.notes, { event = event.copy(notes = it) }, field.heightIn(min = 120.dp), label = { Text("Notes") })
            Spacer(Modifier.height(24.dp))
        }
    }
    when (picking) {
        "startDate" -> DateDialog(start.toLocalDate(), { picking = "" }) { move(it.atTime(start.toLocalTime())) }
        "startTime" -> TimeDialog(start.toLocalTime(), { picking = "" }) { move(start.toLocalDate().atTime(it)) }
        "endDate" -> DateDialog(end.toLocalDate(), { picking = "" }) { event = event.copy(end = Pim.text(maxOf(start, it.atTime(end.toLocalTime())))) }
        "endTime" -> TimeDialog(end.toLocalTime(), { picking = "" }) { event = event.copy(end = Pim.text(maxOf(start, end.toLocalDate().atTime(it)))) }
        "until" -> DateDialog(event.until.ifEmpty { null }?.let { LocalDate.parse(it) } ?: start.toLocalDate(), { picking = "" }) {
            event = event.copy(until = it.toString())
        }
    }
    if (removing) Confirm("Delete this event?", if (event.repeat == "none") event.title else "All repeats of ${event.title} are deleted.",
        "Delete", { removing = false }) { model.delete(event) }
}

// ---------- contacts ----------

@Composable
fun ContactsTab(model: Model, notices: Notices, bar: @Composable () -> Unit) {
    var search by remember { mutableStateOf("") }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { model.importContacts(it) } }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/vcard")) { uri ->
        if (uri != null) model.export("contacts.vcf", Pim.writeVcards(model.contacts).toByteArray(), uri)
    }
    val shown = model.contacts.filter { c ->
        search.isBlank() || (listOf(c.name, c.company, c.phone) + c.emails).any { it.contains(search.trim(), true) }
    }.sortedBy { it.name.lowercase() }

    Scaffold(snackbarHost = notices, bottomBar = bar, topBar = {
        TopAppBar(colors = blueBar(), title = { Text("Contacts", fontWeight = FontWeight.Bold) }, actions = {
            var more by remember { mutableStateOf(false) }
            IconButton({ more = true }) { Icon(Icons.Outlined.MoreVert, "More") }
            DropdownMenu(more, { more = false }) {
                DropdownMenuItem({ Text("Import (vCard or CSV)") }, { more = false; import.launch("*/*") })
                DropdownMenuItem({ Text("Export all") }, { more = false; export.launch("contacts.vcf") })
            }
        })
    }, floatingActionButton = {
        FloatingActionButton({ model.screen = Screen.EditContact(Contact()) }, shape = CircleShape,
            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
            Icon(Icons.Outlined.PersonAdd, "New contact")
        }
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                placeholder = { Text("Search people") }, leadingIcon = { Icon(Icons.Outlined.Search, null) }, singleLine = true, shape = CircleShape)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
                if (shown.isEmpty()) item {
                    Text(if (model.contacts.isEmpty()) "No contacts yet. Add one, or import a file from Outlook or Google." else "Nobody found",
                        Modifier.fillMaxWidth().padding(40.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(shown, key = { it.id }) { person ->
                    ListItem({ Text(person.name) }, Modifier.clickable { model.screen = Screen.EditContact(person) },
                        leadingContent = { Avatar(person.name) },
                        supportingContent = { Text(person.emails.firstOrNull() ?: person.phone, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
        }
    }
}

@Composable
fun ContactScreen(model: Model, original: Contact, notices: Notices) {
    var person by remember(original.id) { mutableStateOf(original) }
    var emails by remember(original.id) { mutableStateOf(original.emails.joinToString(", ")) }
    val exists = model.contacts.any { it.id == person.id }
    val context = LocalContext.current
    var removing by remember { mutableStateOf(false) }
    fun result() = person.copy(emails = emails.split(',', ';', ' ').map { it.trim() }.filter { '@' in it },
        name = person.name.trim())

    Scaffold(snackbarHost = notices, topBar = {
        TopAppBar(title = { Text(if (exists) "Contact" else "New contact") }, navigationIcon = { Back { model.screen = Screen.Home } }, actions = {
            if (exists) IconButton({ removing = true }) { Icon(Icons.Outlined.Delete, "Delete") }
            TextButton({
                val made = result()
                if (made.name.isEmpty() && made.emails.isEmpty()) model.message = "Type a name or an email address."
                else model.save(made.copy(name = made.name.ifEmpty { made.emails.first() }))
            }) { Text("Save") }
        })
    }) { padding ->
        Column(Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState())) {
            Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(person.name.ifBlank { "?" }, 80)
                Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
                    result().emails.firstOrNull()?.let { address ->
                        AssistChip({ model.compose(to = "${person.name} <$address>") }, { Text("Email") },
                            leadingIcon = { Icon(Icons.Outlined.Mail, null, Modifier.size(16.dp)) })
                    }
                    if (person.phone.isNotBlank()) AssistChip({
                        runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(person.phone)}"))) }
                    }, { Text("Call") }, leadingIcon = { Icon(Icons.Outlined.Call, null, Modifier.size(16.dp)) })
                }
            }
            val field = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            OutlinedTextField(person.name, { person = person.copy(name = it) }, field, label = { Text("Name") }, singleLine = true)
            OutlinedTextField(emails, { emails = it }, field, label = { Text("Email addresses") })
            OutlinedTextField(person.phone, { person = person.copy(phone = it) }, field, label = { Text("Phone") }, singleLine = true)
            OutlinedTextField(person.company, { person = person.copy(company = it) }, field, label = { Text("Company") }, singleLine = true)
            OutlinedTextField(person.address, { person = person.copy(address = it) }, field, label = { Text("Address") })
            OutlinedTextField(person.birthday, { person = person.copy(birthday = it) }, field, label = { Text("Birthday (year-month-day)") }, singleLine = true)
            OutlinedTextField(person.notes, { person = person.copy(notes = it) }, field, label = { Text("Notes") })
            Spacer(Modifier.height(24.dp))
        }
    }
    if (removing) Confirm("Delete this contact?", person.name, "Delete", { removing = false }) { model.delete(person) }
}
