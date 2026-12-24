@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.todo

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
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

private val momentFormat = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH)

@Composable
fun CurrentScreen(cross: () -> Float, openedAt: LocalDateTime, notificationsOn: Boolean, openSettings: () -> Unit, go: (Screen) -> Unit) {
    val context = LocalContext.current
    val db = Db.get(context)
    val items = remember(version) { db.items(LocalDateTime.now()) }
    var showCompleted by remember { mutableStateOf(false) }

    // Ticks whose "Skipped" and "Add comment" are showing, until OPTIONS_MILLIS after the last tap.
    // Each set is one tick: a single task or a block.
    var options by remember { mutableStateOf(listOf<Set<Long>>()) }
    var taps by remember { mutableIntStateOf(0) }
    var commenting by remember { mutableStateOf<Set<Long>?>(null) }
    LaunchedEffect(taps, commenting) {
        if (commenting == null) {
            delay(OPTIONS_MILLIS)
            options = emptyList()
        }
    }

    // Ticked tasks keep their place until the app is opened again, so nothing moves under a finger.
    val visible = items.filter {
        !it.done || it.thread != null && it.task.state != State.MISSED && it.task.changedAt >= openedAt
    }
    var viewing by remember { mutableStateOf<Task?>(null) }

    fun open(item: Item) {
        if (item.thread != null) go(Screen.Edit(item.thread, item.task, Screen.Current)) else viewing = item.task
    }

    fun tick(list: List<Item>) {
        val keys = list.filter { !it.done }.map { it.task.id }.toSet()
        db.setState(keys, State.DONE, LocalDateTime.now())
        options = options + listOf(keys)
        taps++
        refresh(context)
    }

    fun untick(keys: Set<Long>) {
        db.setState(keys, State.ACTIVE, LocalDateTime.now())
        options = options.map { it - keys }.filter { it.isNotEmpty() }
        taps++
        refresh(context)
    }

    fun setSkipped(keys: Set<Long>, skipped: Boolean) {
        db.setState(keys, if (skipped) State.SKIPPED else State.DONE, LocalDateTime.now())
        taps++
        refresh(context)
    }

    @Composable
    fun Options(keys: Set<Long>) {
        val tasks = items.map { it.task }.filter { it.id in keys }
        val skipped = tasks.isNotEmpty() && tasks.all { it.state == State.SKIPPED }
        val grey = MaterialTheme.colorScheme.outline
        IconToggleButton(
            skipped, { setSkipped(keys, it) },
            colors = IconButtonDefaults.iconToggleButtonColors(
                contentColor = grey, checkedContentColor = grey, checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            ),
        ) { Icon(painterResource(R.drawable.ic_skip), "Skipped") }
        IconButton({ commenting = keys }, colors = IconButtonDefaults.iconButtonColors(contentColor = grey)) {
            Icon(painterResource(R.drawable.ic_edit), if (tasks.any { it.comment.isNotEmpty() }) "Edit comment" else "Add comment")
        }
    }

    /** The options lie over the end of the row, so showing them never changes its height. */
    @Composable
    fun TickRow(
        text: String, label: String, done: Boolean, onTick: (Boolean) -> Unit, optionKeys: Set<Long>?,
        modifier: Modifier = Modifier, bold: Boolean = false, comment: String = "", onClick: (() -> Unit)? = null,
    ) = Box(modifier.fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.CenterEnd) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(done, onTick, Modifier.semantics { contentDescription = label })
            Column(Modifier.weight(1f).clickable(enabled = onClick != null) { onClick?.invoke() }.padding(vertical = 8.dp)) {
                TickText(text, done, bold)
                if (comment.isNotEmpty()) SmallGreyText(comment)
            }
        }
        // Keeps the buttons filled in while they fade out.
        var lastKeys by remember { mutableStateOf(emptySet<Long>()) }
        if (optionKeys != null) lastKeys = optionKeys
        AnimatedVisibility(optionKeys != null, enter = fadeIn(), exit = fadeOut()) {
            Row(Modifier.background(MaterialTheme.colorScheme.background), verticalAlignment = Alignment.CenterVertically) {
                Options(lastKeys)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar({}, actions = { MenuButton(cross, "All tasks") { go(Screen.All) } })
        },
        floatingActionButton = { AddButton { go(Screen.Edit(null, null, Screen.Current)) } },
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
                        val keys = group.map { it.task.id }.toSet()
                        val done = group.all { it.done }
                        TickRow(
                            block.name, "Whole block ${block.name}", done, { if (it) tick(group) else untick(keys) },
                            options.find { it.size > 1 && keys.containsAll(it) }, bold = true,
                        )
                    }
                    group.forEach { item ->
                        TickRow(
                            item.task.name, item.task.name, item.done,
                            { if (it) tick(listOf(item)) else untick(setOf(item.task.id)) },
                            options.find { it == setOf(item.task.id) },
                            Modifier.padding(start = if (block != null) 24.dp else 0.dp),
                            comment = item.task.comment,
                            onClick = { open(item) },
                        )
                    }
                }
            }
            val finished = items.filter { it.task.state in setOf(State.DONE, State.SKIPPED) && it !in visible }
                .sortedByDescending { it.task.changedAt }
            if (finished.isNotEmpty()) item {
                Text(
                    "${if (showCompleted) "▾" else "▸"} Completed today (${finished.size})",
                    Modifier.fillMaxWidth()
                        .clickable(onClickLabel = if (showCompleted) "Collapse" else "Expand") { showCompleted = !showCompleted }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            if (showCompleted) items(finished) { item ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Without a thread there is no going back to active.
                    Checkbox(
                        true, { untick(setOf(item.task.id)) }, Modifier.semantics { contentDescription = item.task.name },
                        enabled = item.thread != null,
                    )
                    Column(Modifier.weight(1f).clickable { open(item) }.padding(vertical = 8.dp)) {
                        TickText(item.task.name, done = true)
                        SmallGreyText(item.task.outcome())
                    }
                }
            }
            item { Spacer(Modifier.height(88.dp)) } // keeps the last row clear of the button
        }
    }

    commenting?.let { keys ->
        val commented = items.filter { it.task.id in keys }
        var text by remember { mutableStateOf(commented.firstOrNull()?.task?.comment.orEmpty()) }
        AlertDialog(
            onDismissRequest = { commenting = null },
            title = { Text(commented.singleOrNull()?.task?.name ?: commented.firstOrNull()?.block?.name.orEmpty()) },
            text = {
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text("Add comment") },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
                )
            },
            confirmButton = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    IconButton({ commenting = null }) { Icon(painterResource(R.drawable.ic_back), "Back") }
                    IconButton({
                        db.setComment(keys, text.trim())
                        taps++
                        refresh(context)
                        commenting = null
                    }) { Icon(painterResource(R.drawable.ic_check), "Save", tint = MaterialTheme.colorScheme.primary) }
                }
            },
        )
    }
    viewing?.let { TaskDialog(it) { viewing = null } }
}

private fun State.label() = name.lowercase().replaceFirstChar(Char::uppercase)

private fun Task.outcome() = listOf(state.label(), comment).filter { it.isNotEmpty() }.joinToString(": ")

private fun Task.saveChanges(db: Db, state: State, comment: String) {
    if (state != this.state) db.setState(listOf(id), state, LocalDateTime.now())
    if (comment.trim() != this.comment) db.setComment(listOf(id), comment.trim())
}

/** State and comment of one task. "Active" is offered only while the task has its thread. */
@Composable
private fun TaskFields(
    task: Task, hasThread: Boolean, state: State, onState: (State) -> Unit, comment: String, onComment: (String) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        State.entries.filter { it != State.ACTIVE || hasThread || task.state == State.ACTIVE }
            .forEach { FilterChip(state == it, { onState(it) }, { Text(it.label()) }) }
    }
    OutlinedTextField(
        comment, onComment, Modifier.fillMaxWidth(), label = { Text("Comment") },
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
    )
    Text(
        "Created ${task.createdAt.format(momentFormat)}\nState changed ${task.changedAt.format(momentFormat)}",
        style = MaterialTheme.typography.bodySmall,
    )
}

/** The task-only window. */
@Composable
private fun TaskDialog(task: Task, onClose: () -> Unit) {
    val context = LocalContext.current
    val db = Db.get(context)
    val hasThread = remember(version) { db.items(LocalDateTime.now()).any { it.task.id == task.id && it.thread != null } }
    var state by remember { mutableStateOf(task.state) }
    var comment by remember { mutableStateOf(task.comment) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("${task.name}, ${task.date.format(dateFormat)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TaskFields(task, hasThread, state, { state = it }, comment, { comment = it })
            }
        },
        confirmButton = {
            TextButton({
                task.saveChanges(db, state, comment)
                refresh(context)
                onClose()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@Composable
private fun AddButton(onClick: () -> Unit) = FloatingActionButton(onClick) { Icon(painterResource(R.drawable.ic_add), "Add task") }

/** Three vertical lines when [cross] is 0, a cross when it is 1. */
@Composable
private fun MenuButton(cross: () -> Float, label: String, onClick: () -> Unit) =
    IconButton(onClick, Modifier.semantics { contentDescription = label }) {
        val color = LocalContentColor.current
        Canvas(Modifier.size(24.dp)) {
            val half = 8.dp.toPx()
            for (side in -1..1) rotate(45f * side * cross()) {
                val x = center.x + side * 6.dp.toPx() * (1 - cross())
                drawLine(
                    color, Offset(x, center.y - half), Offset(x, center.y + half), 2.dp.toPx(), StrokeCap.Round,
                    alpha = if (side == 0) 1 - cross() else 1f,
                )
            }
        }
    }

@Composable
private fun SmallGreyText(text: String) = Text(
    text, color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.bodySmall,
    maxLines = 2, overflow = TextOverflow.Ellipsis,
)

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

private fun TaskThread.summary(): String = when (repeat) {
    Repeat.ONCE -> "Once, ${start.format(dateYearFormat)}"
    Repeat.DAYS -> if (every == 1) "Every day" else "Every $every days"
    Repeat.WEEKDAYS -> DayOfWeek.entries.filter { every shr it.ordinal and 1 == 1 }.joinToString { it.short() }
    Repeat.MONTHS -> (if (every == 1) "Every month" else "Every $every months") + " on day ${start.dayOfMonth}"
}

private fun DayOfWeek.short() = getDisplayName(TextStyle.SHORT, Locale.ENGLISH)

@Composable
fun AllScreen(cross: () -> Float, go: (Screen) -> Unit) {
    BackHandler { go(Screen.Current) }
    val db = Db.get(LocalContext.current)
    val blocks = remember(version) { db.blocks() }
    val threads = remember(version) { db.threads() }
    val newest = remember(version) { db.newestByThread() }
    val past = remember(version) { db.pastTasks() }
    var viewing by remember { mutableStateOf<Task?>(null) }
    var editing by remember { mutableStateOf<Block?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                { Text("All tasks") },
                actions = {
                    TextButton({ editing = Block(name = "", time = LocalTime.of(9, 0)) }) { Text("New block") }
                    MenuButton(cross, "Back to current tasks") { go(Screen.Current) }
                },
            )
        },
        floatingActionButton = { AddButton { go(Screen.Edit(null, null, Screen.All)) } },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            fun section(title: String, content: List<TaskThread>, showTime: Boolean, onEdit: (() -> Unit)? = null) {
                item { SectionTitle(title, onEdit) }
                items(content) { thread ->
                    ListItem(
                        supportingContent = {
                            Column {
                                Text(thread.summary() + if (showTime) " at ${thread.time}" else "")
                                newest[thread.id]?.takeIf { it.state != State.ACTIVE }?.let {
                                    val next = thread.nextAfter(it.date)?.let { date -> ", next on ${date.format(dateFormat)}" }.orEmpty()
                                    Text(it.state.label() + next, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        },
                        modifier = Modifier.clickable { go(Screen.Edit(thread, null, Screen.All)) },
                    ) { Text(thread.name) }
                }
            }
            for (block in blocks) {
                section("${block.name}, ${block.time}", threads.filter { it.blockId == block.id }, false) { editing = block }
            }
            section("No block", threads.filter { it.blockId == null }, true)
            if (past.isNotEmpty()) item { SectionTitle("Past tasks") }
            items(past) { task ->
                ListItem(
                    supportingContent = { Text("${task.date.format(dateYearFormat)}, ${task.outcome()}") },
                    modifier = Modifier.clickable { viewing = task },
                ) { Text(task.name) }
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }
    editing?.let { BlockDialog(it, { editing = null }) { editing = null } }
    viewing?.let { TaskDialog(it) { viewing = null } }
}

@Composable
private fun SectionTitle(title: String, onEdit: (() -> Unit)? = null) =
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (onEdit != null) TextButton(onEdit) { Text("Edit block") }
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

/** The schedule window; with [task] it also edits that task. */
@Composable
fun EditScreen(original: TaskThread?, task: Task?, close: () -> Unit) {
    BackHandler(onBack = close)
    val context = LocalContext.current
    val db = Db.get(context)
    val blocks = remember(version) { db.blocks() }
    val history = remember(version) { original?.let { db.tasksOf(it.id) }.orEmpty().filter { it.id != task?.id } }
    var thread by remember {
        mutableStateOf(
            original ?: TaskThread(name = "", time = LocalTime.of(minOf(LocalTime.now().hour + 1, 23), 0), start = LocalDate.now())
        )
    }
    var number by remember { mutableStateOf(if (thread.repeat == Repeat.WEEKDAYS) "1" else "${thread.every}") }
    var days by remember { mutableIntStateOf(if (thread.repeat == Repeat.WEEKDAYS) thread.every else 0) }
    var state by remember { mutableStateOf(task?.state ?: State.ACTIVE) }
    var comment by remember { mutableStateOf(task?.comment.orEmpty()) }
    var viewing by remember { mutableStateOf<Task?>(null) }
    var newBlock by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    val every = when (thread.repeat) {
        Repeat.ONCE -> 1
        Repeat.WEEKDAYS -> days
        else -> number.toIntOrNull() ?: 0
    }

    Scaffold(
        topBar = {
            TopAppBar(
                { Text(if (original == null) "New task" else if (task == null) "Edit schedule" else "Edit task") },
                navigationIcon = { TextButton(close) { Text("Cancel") } },
                actions = {
                    TextButton({
                        task?.saveChanges(db, state, comment)
                        db.save(thread.copy(name = thread.name.trim(), every = every), LocalDateTime.now())
                        refresh(context)
                        close()
                    }, enabled = thread.name.isNotBlank() && every > 0) { Text("Save") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                thread.name, { thread = thread.copy(name = it) }, Modifier.fillMaxWidth(), label = { Text("Task") },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
            )

            if (task != null) {
                Text("This task, ${task.date.format(dateFormat)}", style = MaterialTheme.typography.titleMedium)
                TaskFields(task, hasThread = true, state, { state = it }, comment, { comment = it })
                HorizontalDivider()
                Text("Schedule", style = MaterialTheme.typography.titleMedium)
            }

            Text("Block", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(thread.blockId == null, { thread = thread.copy(blockId = null) }, { Text("None") })
                blocks.forEach { b -> FilterChip(thread.blockId == b.id, { thread = thread.copy(blockId = b.id) }, { Text(b.name) }) }
                AssistChip({ newBlock = true }, { Text("New block") })
            }
            val block = blocks.find { it.id == thread.blockId }
            if (block == null) TimeButton(thread.time) { thread = thread.copy(time = it) }
            else Text("Notifies from ${block.time}, set by the block.")

            Text("Repeat", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val names = mapOf(
                    Repeat.ONCE to "Once", Repeat.DAYS to "Every N days", Repeat.WEEKDAYS to "Days of week", Repeat.MONTHS to "Every N months",
                )
                names.forEach { (r, label) -> FilterChip(thread.repeat == r, { thread = thread.copy(repeat = r) }, { Text(label) }) }
            }
            when (thread.repeat) {
                Repeat.ONCE -> {}
                Repeat.WEEKDAYS -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DayOfWeek.entries.forEach { d ->
                        FilterChip(days shr d.ordinal and 1 == 1, { days = days xor (1 shl d.ordinal) }, { Text(d.short()) })
                    }
                }
                else -> OutlinedTextField(
                    number, { number = it.filter(Char::isDigit).take(3) }, singleLine = true,
                    label = { Text(if (thread.repeat == Repeat.DAYS) "Every how many days" else "Every how many months") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
            DateButton(if (thread.repeat == Repeat.ONCE) "On" else "Starting", thread.start) { thread = thread.copy(start = it) }

            if (history.isNotEmpty()) {
                Text("History", style = MaterialTheme.typography.titleSmall)
                history.take(100).forEach {
                    Text(
                        "${it.date.format(dateYearFormat)}: ${it.outcome()}",
                        Modifier.fillMaxWidth().clickable { viewing = it }.padding(vertical = 12.dp),
                    )
                }
            }
            if (original != null) TextButton({ deleting = true }) { Text("Delete schedule", color = MaterialTheme.colorScheme.error) }
        }
    }

    viewing?.let { TaskDialog(it) { viewing = null } }
    if (newBlock) BlockDialog(Block(name = "", time = thread.time), { newBlock = false }) {
        thread = thread.copy(blockId = it)
        newBlock = false
    }
    if (deleting && original != null) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete this schedule?") },
        text = { Text("Its active task is removed too. Finished and missed tasks stay under Past tasks.") },
        confirmButton = {
            TextButton({
                db.deleteThread(original.id)
                refresh(context)
                close()
            }) { Text("Delete") }
        },
        dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } },
    )
}
