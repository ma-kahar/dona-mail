@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package io.github.makahar.donamail

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Date

fun shortName(folder: String) = if (folder.equals("INBOX", true)) "Inbox" else folder.substringAfterLast('/').substringAfterLast('.')

private fun folderIcon(folder: String): ImageVector {
    val name = shortName(folder).lowercase()
    return when {
        name == "inbox" -> Icons.Outlined.Inbox
        "draft" in name -> Icons.Outlined.Drafts
        "sent" in name -> Icons.AutoMirrored.Outlined.Send
        "archive" in name || name == "all mail" -> Icons.Outlined.Archive
        "junk" in name || "spam" in name -> Icons.Outlined.Report
        "trash" in name || "deleted" in name -> Icons.Outlined.Delete
        else -> Icons.Outlined.Folder
    }
}

@Composable
fun HomeScreen(model: Model, notices: Notices) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    fun close() { scope.launch { drawer.close() } }
    BackHandler(model.tab != Tab.Mail) { model.tab = Tab.Mail }
    BackHandler(model.tab == Tab.Mail && model.folder != "INBOX") { model.show(model.account) }    // back leaves a folder, not the app
    BackHandler(model.query.isNotEmpty()) { model.query = ""; model.refresh() }
    BackHandler(model.selected.isNotEmpty()) { model.selected = emptySet() }
    BackHandler(drawer.isOpen) { close() }

    ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = drawer.isOpen, drawerContent = { Drawer(model, ::close) }) {
        val bar: @Composable () -> Unit = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
                listOf(Triple(Tab.Mail, "Mail", Icons.Outlined.Mail), Triple(Tab.Calendar, "Calendar", Icons.Outlined.CalendarMonth),
                    Triple(Tab.Contacts, "Contacts", Icons.Outlined.People)).forEach { (tab, label, icon) ->
                    NavigationBarItem(model.tab == tab, { model.tab = tab; model.selected = emptySet() }, { Icon(icon, null) }, label = { Text(label) })
                }
            }
        }
        val open: () -> Unit = { scope.launch { drawer.open() } }
        when (model.tab) {
            Tab.Mail -> MailTab(model, notices, bar, open)
            Tab.Calendar -> CalendarTab(model, notices, bar)
            Tab.Contacts -> ContactsTab(model, notices, bar)
        }
    }
}

/** Accounts down the left edge, folders of the chosen one beside them. */
@Composable
private fun Drawer(model: Model, close: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    var drafts by remember { mutableStateOf(false) }
    fun choose(action: () -> Unit) { close(); action() }
    ModalDrawerSheet(Modifier.widthIn(max = 340.dp), drawerContainerColor = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxHeight()) {
            Column(Modifier.width(68.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                @Composable fun rail(selected: Boolean, action: () -> Unit, content: @Composable () -> Unit) =
                    Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable(onClick = action), Alignment.Center) { content() }
                if (model.accounts.size > 1) rail(model.account == null, { model.show(null) }) {
                    Icon(Icons.Outlined.AllInbox, "All inboxes", tint = MaterialTheme.colorScheme.primary)
                }
                model.accounts.forEach { account ->
                    rail(model.account == account.address, { model.show(account.address) }) { Avatar(account.name.ifBlank { account.address }, 38) }
                }
                rail(false, { choose { model.screen = Screen.AddAccount } }) { Icon(Icons.Outlined.Add, "Add account") }
                rail(false, { choose { model.screen = Screen.Options() } }) { Icon(Icons.Outlined.Settings, "Settings") }
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 12.dp)) {
                val account = model.accounts.firstOrNull { it.address == model.account }
                Text(account?.name?.ifBlank { null } ?: if (model.account == null) "All inboxes" else "Mailbox",
                    Modifier.padding(start = 12.dp, top = 8.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(account?.address ?: "${model.accounts.size} account${if (model.accounts.size == 1) "" else "s"}",
                    Modifier.padding(start = 12.dp, bottom = 12.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                @Composable fun item(label: String, icon: ImageVector, selected: Boolean, badge: String = "", action: () -> Unit) =
                    NavigationDrawerItem({ Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, selected, action,
                        Modifier.height(48.dp), icon = { Icon(icon, null) }, badge = { if (badge.isNotEmpty()) Text(badge) })
                if (model.account == null) item("Inbox", Icons.Outlined.Inbox, model.folder == "INBOX") { choose { model.show(null) } }
                else (model.folders.ifEmpty { listOf("INBOX") }).forEach { folder ->
                    item(shortName(folder), folderIcon(folder), model.folder.equals(folder, true)) { choose { model.show(model.account, folder) } }
                }
                if (model.drafts.isNotEmpty()) item("Saved on this phone", Icons.Outlined.EditNote, false, "${model.drafts.size}") { drafts = true }
                if (model.account != null) item("New folder", Icons.Outlined.CreateNewFolder, false) { creating = true }
            }
        }
    }
    if (creating) Ask("New folder", "Folder name", { creating = false }, ok = "Create") { model.createFolder(it) }
    if (drafts) AlertDialog({ drafts = false }, title = { Text("Drafts on this phone") }, confirmButton = { TextButton({ drafts = false }) { Text("Close") } },
        text = {
            LazyColumn {
                items(model.drafts, key = { it.id }) { saved ->
                    Row(Modifier.fillMaxWidth().clickable { drafts = false; choose { model.openDraft(saved) } }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(saved.draft.subject.ifBlank { "(no subject)" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(saved.draft.to.ifBlank { "no recipient" }, style = MaterialTheme.typography.bodySmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton({ model.discard(saved.id) }) { Icon(Icons.Outlined.Delete, "Delete draft") }
                    }
                }
            }
        })
}

private fun dayOf(time: Long) = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()

private fun group(time: Long, today: LocalDate): String {
    val day = dayOf(time)
    val week = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    return when {
        day >= today -> "Today"
        day == today.minusDays(1) -> "Yesterday"
        day >= week -> "This week"
        day >= week.minusWeeks(1) -> "Last week"
        day.year == today.year -> day.format(DateTimeFormatter.ofPattern("MMMM"))
        else -> day.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
    }
}

@Composable
private fun MailTab(model: Model, notices: Notices, bar: @Composable () -> Unit, openDrawer: () -> Unit) {
    var searching by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("All") }
    var moving by remember { mutableStateOf<List<Header>?>(null) }
    val shown = model.rows.filter {
        when (filter) { "Unread" -> !it.seen; "Flagged" -> it.flagged; "Files" -> it.hasFiles; else -> true }
    }
    val chosen = model.rows.filter { it.key in model.selected }
    val today = LocalDate.now()

    Scaffold(
        snackbarHost = notices, bottomBar = bar,
        topBar = {
            when {
                chosen.isNotEmpty() -> TopAppBar(colors = blueBar(), title = { Text("${chosen.size}") },
                    navigationIcon = { IconButton({ model.selected = emptySet() }) { Icon(Icons.Outlined.Close, "Clear selection") } },
                    actions = {
                        IconButton({ model.act(chosen, "archive") }) { Icon(Icons.Outlined.Archive, "Archive") }
                        IconButton({ model.act(chosen, "trash") }) { Icon(Icons.Outlined.Delete, "Delete") }
                        IconButton({ model.act(chosen, if (chosen.all { it.seen }) "unseen" else "seen") }) {
                            Icon(if (chosen.all { it.seen }) Icons.Outlined.MarkEmailUnread else Icons.Outlined.MarkEmailRead, "Read or unread")
                        }
                        IconButton({ model.act(chosen, if (chosen.all { it.flagged }) "unflag" else "flag") }) { Icon(Icons.Outlined.Flag, "Flag") }
                        var more by remember { mutableStateOf(false) }
                        IconButton({ more = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                        DropdownMenu(more, { more = false }) {
                            DropdownMenuItem({ Text("Select all") }, { more = false; model.selected = shown.map { it.key }.toSet() })
                            DropdownMenuItem({ Text("Move to junk") }, { more = false; model.act(chosen, "junk") })
                            if (chosen.map { it.account }.distinct().size == 1 && model.account != null)
                                DropdownMenuItem({ Text("Move to folder") }, { more = false; moving = chosen })
                        }
                    })
                searching -> {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { if (model.query.isEmpty()) focus.requestFocus() }
                    fun leave() { searching = false; if (model.query.isNotEmpty()) { model.query = ""; model.refresh() } }
                    BackHandler { leave() }
                    TopAppBar(colors = blueBar(), navigationIcon = { Back { leave() } }, title = {
                        BasicTextField(model.query, { model.query = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                            textStyle = TextStyle(Color.White, 18.sp), cursorBrush = SolidColor(Color.White),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { model.refresh() }),
                            decorationBox = { field ->
                                if (model.query.isEmpty()) Text("Search mail", color = Color.White.copy(alpha = .7f), fontSize = 18.sp)
                                field()
                            })
                    })
                }
                else -> TopAppBar(colors = blueBar(),
                    navigationIcon = {
                        IconButton(openDrawer) {
                            val name = model.accounts.firstOrNull { it.address == model.account }?.let { it.name.ifBlank { it.address } }
                            if (name == null) Icon(Icons.Outlined.Menu, "Folders and accounts")
                            else Box(Modifier.clip(CircleShape).background(Color.White).padding(2.dp)) { Avatar(name, 32) }
                        }
                    },
                    title = {
                        Text(if (model.account == null) "Inbox" else shortName(model.folder), fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    },
                    actions = { IconButton({ searching = true }) { Icon(Icons.Outlined.Search, "Search") } })
            }
        },
        floatingActionButton = {
            if (chosen.isEmpty()) FloatingActionButton({ model.compose() }, shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
                Icon(Icons.Outlined.Edit, "New message")
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("All", "Unread", "Flagged", "Files").forEach { name ->
                    FilterChip(filter == name, { filter = name }, { Text(name) }, shape = CircleShape)
                }
            }
            PullToRefreshBox(model.busy, { model.refresh() }, Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
                    if (shown.isEmpty() && !model.busy) item {
                        Column(Modifier.fillMaxWidth().padding(64.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                            Icon(Icons.Outlined.MarkEmailRead, null, Modifier.size(56.dp), MaterialTheme.colorScheme.outline)
                            Text(if (model.query.isNotEmpty()) "Nothing found" else if (filter != "All") "No messages here" else "You are all caught up",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                        }
                    }
                    var last = ""
                    shown.forEach { row ->
                        val name = group(row.date, today)
                        if (name != last) {
                            last = name
                            item("group-$name") {
                                Text(name, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(horizontal = 16.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        item(row.key) { Swipeable(model, row) { MessageRow(model, row) } }
                    }
                    if (model.rows.size >= 50 && filter == "All") item("more") {
                        TextButton({ model.more() }, Modifier.fillMaxWidth().padding(8.dp)) { Text("Load older messages") }
                    }
                }
            }
        }
    }
    moving?.let { mails ->
        AlertDialog({ moving = null }, title = { Text("Move to") }, confirmButton = { TextButton({ moving = null }) { Text("Cancel") } },
            text = { LazyColumn { items(model.folders.filterNot { it == model.folder }) { folder ->
                ListItem({ Text(shortName(folder)) }, Modifier.clickable { moving = null; model.act(mails, "move:$folder") },
                    leadingContent = { Icon(folderIcon(folder), null) })
            } } })
    }
}

private fun swipeLook(action: String, mail: Header): Triple<ImageVector, String, Color>? = when (action) {
    "archive" -> Triple(Icons.Outlined.Archive, "Archive", Color(0xFF0B7A3E))
    "trash" -> Triple(Icons.Outlined.Delete, "Delete", Color(0xFFC50F1F))
    "flag" -> Triple(Icons.Outlined.Flag, if (mail.flagged) "Unflag" else "Flag", Color(0xFFCA5010))
    "seen" -> Triple(Icons.Outlined.MarkEmailRead, if (mail.seen) "Unread" else "Read", Blue)
    else -> null
}

@Composable
private fun Swipeable(model: Model, row: Header, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    val right = swipeLook(model.settings.swipeRight, row)
    val left = swipeLook(model.settings.swipeLeft, row)
    LaunchedEffect(state.currentValue) {
        val action = when (state.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> model.settings.swipeRight
            SwipeToDismissBoxValue.EndToStart -> model.settings.swipeLeft
            else -> return@LaunchedEffect
        }
        state.snapTo(SwipeToDismissBoxValue.Settled)
        model.act(listOf(row), when (action) {
            "flag" -> if (row.flagged) "unflag" else "flag"
            "seen" -> if (row.seen) "unseen" else "seen"
            else -> action
        })
    }
    SwipeToDismissBox(state, enableDismissFromStartToEnd = right != null && model.selected.isEmpty(),
        enableDismissFromEndToStart = left != null && model.selected.isEmpty(),
        backgroundContent = {
            val start = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            val look = if (start) right else left
            if (look != null && state.dismissDirection != SwipeToDismissBoxValue.Settled)
                Row(Modifier.fillMaxSize().background(look.third).padding(horizontal = 24.dp),
                    Arrangement.spacedBy(8.dp, if (start) Alignment.Start else Alignment.End), Alignment.CenterVertically) {
                    Icon(look.first, null, tint = Color.White)
                    Text(look.second, color = Color.White, fontWeight = FontWeight.Bold)
                }
        }) { content() }
}

@Composable
private fun MessageRow(model: Model, row: Header) {
    val context = LocalContext.current
    val selected = row.key in model.selected
    val weight = if (row.seen) FontWeight.Normal else FontWeight.Bold
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val time = if (dayOf(row.date) == LocalDate.now()) DateFormat.getTimeFormat(context).format(Date(row.date))
        else dayOf(row.date).format(DateTimeFormatter.ofPattern(if (dayOf(row.date).year == LocalDate.now().year) "d MMM" else "d MMM yy"))
    fun toggle() { model.selected = if (selected) model.selected - row.key else model.selected + row.key }
    Column(Modifier.background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
        .combinedClickable(onClick = { if (model.selected.isEmpty()) model.open(row) else toggle() }, onLongClick = { toggle() })) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 14.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp)) {
            Box(Modifier.clickable { toggle() }) {
                if (selected) Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), Alignment.Center) {
                    Icon(Icons.Outlined.Check, "Selected", tint = MaterialTheme.colorScheme.onPrimary)
                } else Avatar(row.fromName)
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!row.seen) Box(Modifier.padding(end = 6.dp).size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                    Text(row.fromName, Modifier.weight(1f), fontWeight = weight, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (row.answered) Icon(Icons.AutoMirrored.Outlined.Reply, "Answered", Modifier.size(15.dp), soft)
                    if (row.hasFiles) Icon(Icons.Outlined.AttachFile, "Has attachments", Modifier.size(15.dp), soft)
                    if (row.flagged) Icon(Icons.Filled.Flag, "Flagged", Modifier.size(16.dp), Color(0xFFC50F1F))
                    Text(time, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium,
                        color = if (row.seen) soft else MaterialTheme.colorScheme.primary, fontWeight = weight)
                }
                Text(row.subject, fontWeight = weight, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val label = when {
                    row.verdict.level == "danger" -> "Dangerous"; row.verdict.spam -> "Spam"
                    row.verdict.level == "caution" -> "Suspicious"; else -> ""
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (label.isNotEmpty()) Text(label, Modifier.padding(end = 6.dp).clip(RoundedCornerShape(4.dp))
                        .background(if (label == "Dangerous") Color(0xFFFDE7E9) else Color(0xFFFFF4CE)).padding(horizontal = 5.dp),
                        color = if (label == "Dangerous") Color(0xFF8E0B18) else Color(0xFF6B4E00),
                        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    if (row.preview.isNotEmpty()) Text(row.preview, fontSize = 14.sp, color = soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    else if (model.account == null && model.accounts.size > 1) Text(row.account, fontSize = 13.sp, color = soft, maxLines = 1)
                }
            }
        }
        HorizontalDivider(Modifier.padding(start = 64.dp), color = MaterialTheme.colorScheme.outlineVariant)
    }
}
