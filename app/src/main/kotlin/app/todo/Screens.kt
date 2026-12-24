@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.todo

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.delay

private const val OPTIONS_MILLIS = 5000L
private val dateFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val dateYearFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

private typealias Key = Pair<Long, LocalDate>

@Composable
fun CurrentScreen(openedAt: LocalDateTime, notificationsOn: Boolean, openSettings: () -> Unit, go: (Screen) -> Unit) {
    val context = LocalContext.current
    val db = Db.get(context)
    val items = remember(version) { db.items(LocalDateTime.now()) }
    val completed = remember(version) { db.tickedSince(dayStart(LocalDateTime.now())) }
    var showCompleted by remember { mutableStateOf(false) }

    // Ticks whose "Skipped" and "Add comment" are showing, until OPTIONS_MILLIS after the last tap.
    // Each set is one tick: a single task or a block.
    var options by remember { mutableStateOf(listOf<Set<Key>>()) }
    var taps by remember { mutableIntStateOf(0) }
    var commenting by remember { mutableStateOf<Set<Key>?>(null) }
    LaunchedEffect(taps, commenting) {
        if (commenting == null) {
            delay(OPTIONS_MILLIS)
            options = emptyList()
        }
    }

    // Ticked tasks keep their place until the app is opened again, so nothing moves under a finger.
    val visible = items.filter { it.log == null || it.log.doneAt >= openedAt }

    fun tick(list: List<Item>) {
        val open = list.filter { it.log == null }
        db.saveLogs(open.map { Log(it.task.id, it.date, false, "", LocalDateTime.now()) })
        options = options + listOf(open.map { it.key }.toSet())
        taps++
        refresh(context)
    }

    fun untick(keys: Set<Key>) {
        db.deleteLogs(keys)
        options = options.map { it - keys }.filter { it.isNotEmpty() }
        taps++
        refresh(context)
    }

    fun change(keys: Set<Key>, edit: (Log) -> Log) {
        db.saveLogs(items.filter { it.key in keys }.mapNotNull { it.log }.map(edit))
        taps++
        refresh(context)
    }

    @Composable
    fun Options(keys: Set<Key>) {
        val logs = items.filter { it.key in keys }.mapNotNull { it.log }
        val skipped = logs.isNotEmpty() && logs.all { it.skipped }
        Row(
            Modifier.clickable { change(keys) { it.copy(skipped = !skipped) } }.padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(skipped, { on -> change(keys) { it.copy(skipped = on) } })
            Text("Skipped", style = MaterialTheme.typography.labelLarge)
        }
        TextButton({ commenting = keys }, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text(if (logs.any { it.comment.isNotEmpty() }) "Edit comment" else "Add comment")
        }
    }

    /** The options lie over the end of the row, so showing them never changes its height. */
    @Composable
    fun TickRow(
        text: String, label: String, done: Boolean, onTick: (Boolean) -> Unit, optionKeys: Set<Key>?,
        modifier: Modifier = Modifier, bold: Boolean = false, onClick: (() -> Unit)? = null,
    ) = Box(modifier.fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.CenterEnd) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(done, onTick, Modifier.semantics { contentDescription = label })
            Box(Modifier.weight(1f).clickable(enabled = onClick != null) { onClick?.invoke() }.padding(vertical = 8.dp)) {
                TickText(text, done, bold)
            }
        }
        // Keeps the buttons filled in while they fade out.
        var lastKeys by remember { mutableStateOf(emptySet<Key>()) }
        if (optionKeys != null) lastKeys = optionKeys
        AnimatedVisibility(optionKeys != null, enter = fadeIn(), exit = fadeOut()) {
            Row(Modifier.background(MaterialTheme.colorScheme.background), verticalAlignment = Alignment.CenterVertically) {
                Options(lastKeys)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar({ Text("Current tasks") }, actions = { TextButton({ go(Screen.All) }) { Text("All tasks") } })
        },
        floatingActionButton = { ExtendedFloatingActionButton({ go(Screen.Edit(null, Screen.Current)) }) { Text("Add task") } },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            if (!notificationsOn) item {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Notifications are off, so you won't be reminded.", Modifier.weight(1f), MaterialTheme.colorScheme.error)
                    TextButton(openSettings) { Text("Turn on") }
                }
            }
            if (visible.isEmpty()) item { Text("Nothing left to do.", Modifier.padding(16.dp)) }
            val groups = visible.groupBy { it.block?.let { b -> "block ${b.id}" } ?: "task ${it.task.id}" }.toList()
            items(groups.sortedBy { it.second.first().time }, key = { it.first }) { (_, group) ->
                val block = group.first().block
                Column(Modifier.padding(vertical = 4.dp)) {
                    if (block != null) {
                        val keys = group.map { it.key }.toSet()
                        val done = group.all { it.log != null }
                        TickRow(
                            block.name, "Whole block ${block.name}", done, { if (it) tick(group) else untick(keys) },
                            options.find { it.size > 1 && keys.containsAll(it) }, bold = true,
                        )
                    }
                    group.forEach { item ->
                        TickRow(
                            item.task.name, item.task.name, item.log != null,
                            { if (it) tick(listOf(item)) else untick(setOf(item.key)) },
                            options.find { it == setOf(item.key) },
                            Modifier.padding(start = if (block != null) 24.dp else 0.dp),
                            onClick = { go(Screen.Edit(item.task, Screen.Current)) },
                        )
                    }
                }
            }
            val shown = visible.map { it.key }.toSet()
            val finished = completed.filter { (task, log) -> (task.id to log.date) !in shown }
            if (finished.isNotEmpty()) item {
                Text(
                    "${if (showCompleted) "▾" else "▸"} Completed today (${finished.size})",
                    Modifier.fillMaxWidth()
                        .clickable(onClickLabel = if (showCompleted) "Collapse" else "Expand") { showCompleted = !showCompleted }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            if (showCompleted) items(finished) { (task, log) ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(true, { untick(setOf(task.id to log.date)) }, Modifier.semantics { contentDescription = task.name })
                    Column(Modifier.weight(1f).clickable { go(Screen.Edit(task, Screen.Current)) }.padding(vertical = 8.dp)) {
                        TickText(task.name, done = true)
                        val status = if (log.skipped) "Skipped" else "Done"
                        Text(
                            listOf(status, log.comment).filter { it.isNotEmpty() }.joinToString(": "),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(88.dp)) } // keeps the last row clear of the button
        }
    }

    commenting?.let { keys ->
        var text by remember { mutableStateOf(items.firstOrNull { it.key in keys }?.log?.comment.orEmpty()) }
        AlertDialog(
            onDismissRequest = { commenting = null },
            title = { Text("Comment") },
            text = {
                OutlinedTextField(text, { text = it }, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
            },
            confirmButton = {
                TextButton({
                    change(keys) { it.copy(comment = text.trim()) }
                    commenting = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton({ commenting = null }) { Text("Cancel") } },
        )
    }
}

/** Fades the text and draws a line through it as [done] changes. */
@Composable
private fun TickText(text: String, done: Boolean, bold: Boolean = false) {
    val progress by animateFloatAsState(if (done) 1f else 0f, tween(300))
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val color = LocalContentColor.current
    Text(
        text,
        Modifier.graphicsLayer { alpha = 1f - 0.5f * progress }.drawWithContent {
            drawContent()
            val lines = layout
            if (progress > 0f && lines != null) for (i in 0 until lines.lineCount) {
                val y = (lines.getLineTop(i) + lines.getLineBottom(i)) / 2
                val left = lines.getLineLeft(i)
                drawLine(color, Offset(left, y), Offset(left + (lines.getLineRight(i) - left) * progress, y), 1.5.dp.toPx())
            }
        },
        fontWeight = if (bold) FontWeight.Bold else null, maxLines = 3, overflow = TextOverflow.Ellipsis, onTextLayout = { layout = it },
    )
}

private fun Task.summary(): String = when (repeat) {
    Repeat.ONCE -> "Once, ${start.format(dateYearFormat)}"
    Repeat.DAYS -> if (every == 1) "Every day" else "Every $every days"
    Repeat.WEEKDAYS -> DayOfWeek.entries.filter { every shr it.ordinal and 1 == 1 }.joinToString { it.short() }
    Repeat.MONTHS -> (if (every == 1) "Every month" else "Every $every months") + " on day ${start.dayOfMonth}"
}

private fun DayOfWeek.short() = getDisplayName(TextStyle.SHORT, Locale.ENGLISH)

@Composable
fun AllScreen(go: (Screen) -> Unit) {
    BackHandler { go(Screen.Current) }
    val db = Db.get(LocalContext.current)
    val blocks = remember(version) { db.blocks() }
    val ticked = remember(version) { db.items(LocalDateTime.now()).filter { it.log != null }.associateBy { it.task.id } }
    val (done, open) = remember(version) { db.tasks().partition { it.repeat == Repeat.ONCE && it.id in ticked } }
    var editing by remember { mutableStateOf<Block?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                { Text("All tasks") },
                navigationIcon = { TextButton({ go(Screen.Current) }) { Text("Back") } },
                actions = { TextButton({ editing = Block(name = "", time = LocalTime.of(9, 0)) }) { Text("New block") } },
            )
        },
        floatingActionButton = { ExtendedFloatingActionButton({ go(Screen.Edit(null, Screen.All)) }) { Text("Add task") } },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            fun section(title: String, tasks: List<Task>, showTime: Boolean, onEdit: (() -> Unit)? = null) {
                item {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        if (onEdit != null) TextButton(onEdit) { Text("Edit block") }
                    }
                }
                items(tasks) { task ->
                    ListItem(
                        supportingContent = {
                            Column {
                                Text(task.summary() + if (showTime) " at ${task.time}" else "")
                                ticked[task.id]?.let {
                                    val next = task.nextAfter(it.date)?.let { date -> ", next on ${date.format(dateFormat)}" }.orEmpty()
                                    Text((if (it.log!!.skipped) "✓ Skipped" else "✓ Done") + next, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        },
                        modifier = Modifier.clickable { go(Screen.Edit(task, Screen.All)) },
                    ) { Text(task.name) }
                }
            }
            for (block in blocks) {
                section("${block.name}, ${block.time}", open.filter { it.blockId == block.id }, false) { editing = block }
            }
            section("No block", open.filter { it.blockId == null }, true)
            if (done.isNotEmpty()) section("Finished", done, false)
            item { Spacer(Modifier.height(88.dp)) }
        }
    }
    editing?.let { BlockDialog(it, { editing = null }) { editing = null } }
}

@Composable
private fun BlockDialog(block: Block, onClose: () -> Unit, onSaved: (Long) -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(block.name) }
    var time by remember { mutableStateOf(block.time) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (block.id == 0L) "New block" else "Edit block") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    name, { name = it }, label = { Text("Name") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
                )
                TimeButton(time) { time = it }
                if (block.id != 0L) TextButton({
                    Db.get(context).deleteBlock(block)
                    refresh(context)
                    onClose()
                }) { Text("Delete block, keep its tasks", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton({
                val id = Db.get(context).save(block.copy(name = name.trim(), time = time))
                refresh(context)
                onSaved(id)
            }, enabled = name.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@Composable
private fun TimeButton(time: LocalTime, onPick: (LocalTime) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton({ open = true }) { Text("Notify from $time") }
    if (open) {
        val state = rememberTimePickerState(time.hour, time.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { open = false },
            text = { TimePicker(state) },
            confirmButton = {
                TextButton({
                    onPick(LocalTime.of(state.hour, state.minute))
                    open = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton({ open = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DateButton(label: String, date: LocalDate, onPick: (LocalDate) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton({ open = true }) { Text("$label ${date.format(dateYearFormat)}") }
    if (open) {
        // The picker works in UTC midnights.
        val state = rememberDatePickerState(date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton({
                    state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    open = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton({ open = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

@Composable
fun EditScreen(original: Task?, close: () -> Unit) {
    BackHandler(onBack = close)
    val context = LocalContext.current
    val db = Db.get(context)
    val blocks = remember(version) { db.blocks() }
    val history = remember(version) { original?.let { db.history(it.id) }.orEmpty() }
    var task by remember {
        mutableStateOf(
            original ?: Task(name = "", time = LocalTime.of(minOf(LocalTime.now().hour + 1, 23), 0), start = LocalDate.now())
        )
    }
    var number by remember { mutableStateOf(if (task.repeat == Repeat.WEEKDAYS) "1" else "${task.every}") }
    var days by remember { mutableIntStateOf(if (task.repeat == Repeat.WEEKDAYS) task.every else 0) }
    var newBlock by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    val every = when (task.repeat) {
        Repeat.ONCE -> 1
        Repeat.WEEKDAYS -> days
        else -> number.toIntOrNull() ?: 0
    }

    Scaffold(
        topBar = {
            TopAppBar(
                { Text(if (original == null) "New task" else "Edit task") },
                navigationIcon = { TextButton(close) { Text("Cancel") } },
                actions = {
                    TextButton({
                        db.save(task.copy(name = task.name.trim(), every = every))
                        refresh(context)
                        close()
                    }, enabled = task.name.isNotBlank() && every > 0) { Text("Save") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                task.name, { task = task.copy(name = it) }, Modifier.fillMaxWidth(), label = { Text("Task") },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
            )

            Text("Block", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(task.blockId == null, { task = task.copy(blockId = null) }, { Text("None") })
                blocks.forEach { b -> FilterChip(task.blockId == b.id, { task = task.copy(blockId = b.id) }, { Text(b.name) }) }
                AssistChip({ newBlock = true }, { Text("New block") })
            }
            val block = blocks.find { it.id == task.blockId }
            if (block == null) TimeButton(task.time) { task = task.copy(time = it) }
            else Text("Notifies from ${block.time}, set by the block.")

            Text("Repeat", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val names = mapOf(
                    Repeat.ONCE to "Once", Repeat.DAYS to "Every N days", Repeat.WEEKDAYS to "Days of week", Repeat.MONTHS to "Every N months",
                )
                names.forEach { (r, label) -> FilterChip(task.repeat == r, { task = task.copy(repeat = r) }, { Text(label) }) }
            }
            when (task.repeat) {
                Repeat.ONCE -> {}
                Repeat.WEEKDAYS -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DayOfWeek.entries.forEach { d ->
                        FilterChip(days shr d.ordinal and 1 == 1, { days = days xor (1 shl d.ordinal) }, { Text(d.short()) })
                    }
                }
                else -> OutlinedTextField(
                    number, { number = it.filter(Char::isDigit).take(3) }, singleLine = true,
                    label = { Text(if (task.repeat == Repeat.DAYS) "Every how many days" else "Every how many months") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
            DateButton(if (task.repeat == Repeat.ONCE) "On" else "Starting", task.start) { task = task.copy(start = it) }

            if (history.isNotEmpty()) {
                Text("History", style = MaterialTheme.typography.titleSmall)
                history.take(100).forEach { log ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${log.date.format(dateYearFormat)}: ${if (log.skipped) "skipped" else "done"}")
                            if (log.comment.isNotEmpty()) Text(log.comment, style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton({
                            db.deleteLogs(listOf(log.taskId to log.date))
                            refresh(context)
                        }) { Text("Undo") }
                    }
                }
            }
            if (original != null) TextButton({ deleting = true }) { Text("Delete task", color = MaterialTheme.colorScheme.error) }
        }
    }

    if (newBlock) BlockDialog(Block(name = "", time = task.time), { newBlock = false }) {
        task = task.copy(blockId = it)
        newBlock = false
    }
    if (deleting && original != null) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete this task?") },
        text = { Text("Its history and comments are deleted too.") },
        confirmButton = {
            TextButton({
                db.deleteTask(original.id)
                refresh(context)
                close()
            }) { Text("Delete") }
        },
        dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } },
    )
}
