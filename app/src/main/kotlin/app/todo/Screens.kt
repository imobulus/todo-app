@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.todo

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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

/** Lines up block titles that have no checkbox with the checkboxes of the others. */
private val TITLE_START = 22.dp

private val dateFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val dateYearFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

private val momentFormat = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH)

private enum class Drawer(val icon: Int, val label: String) {
    FINISHED(R.drawable.ic_flag, "Completed today"), UPCOMING(R.drawable.ic_clock, "Upcoming")
}

@Composable
fun CurrentScreen(cross: () -> Float, openedAt: LocalDateTime, notificationsOn: Boolean, openSettings: () -> Unit, go: (Screen) -> Unit) {
    val context = LocalContext.current
    val db = Db.get(context)
    val now = remember(version) { LocalDateTime.now() }
    val items = remember(version) { db.items(now).sortedBy { it.due } }
    val blocks = remember(version) { db.blocks() }
    val drag = remember { BlockDrag(db) { refresh(context) } }.apply { order = blocks.map { it.id } }
    var editing by remember { mutableStateOf<Block?>(null) }
    var naming by remember { mutableStateOf(false) }
    var drawer by remember { mutableStateOf<Drawer?>(null) }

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
    val inPlace = items.filter {
        !it.done || it.thread != null && it.task.state != State.MISSED && it.task.changedAt >= openedAt
    }
    // A task ticked before its time was upcoming then, and stays there.
    val (upcoming, current) = inPlace.partition { it.due > if (it.done) it.task.changedAt else now }
    val finished = items.filter { it.task.state in setOf(State.DONE, State.SKIPPED) && it !in inPlace }
        .sortedByDescending { it.task.changedAt }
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

    @Composable
    fun ItemRow(item: Item, modifier: Modifier = Modifier, time: Boolean = false) = TickRow(
        item.task.name, item.task.name, item.done,
        { if (it) tick(listOf(item)) else untick(setOf(item.task.id)) },
        options.find { it == setOf(item.task.id) },
        modifier.dragRow(drag, item.thread?.let { Dragged(it.id, isBlock = false) }, item.task.name),
        comment = listOf(if (time) "${item.time}" else "", item.task.comment).filter { it.isNotEmpty() }.joinToString("  "),
        onClick = { open(item) },
    )

    Scaffold(
        topBar = {
            TopAppBar({}, actions = { MenuButton(cross, "All tasks") { go(Screen.All) } })
        },
        floatingActionButton = { AddButton { go(Screen.Edit(null, null, Screen.Current)) } },
    ) { padding ->
        DragList(drag, padding) {
            if (!notificationsOn) item {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Notifications are off, so you won't be reminded.", Modifier.weight(1f), MaterialTheme.colorScheme.error)
                    IconButton(openSettings) { Icon(painterResource(R.drawable.ic_bell), "Turn on notifications") }
                }
            }
            item(key = NO_BLOCK) {
                Column(Modifier.fillMaxWidth().heightIn(min = 24.dp).dropTarget(drag, NO_BLOCK)) {
                    if (current.isEmpty()) Text("Nothing left to do.", Modifier.padding(16.dp))
                    current.filter { it.block == null }.forEach { ItemRow(it) }
                }
            }
            items(blocks, key = { it.id }) { block ->
                val group = current.filter { it.block?.id == block.id }
                val handle = Modifier.dragRow(drag, Dragged(block.id, isBlock = true), block.name)
                Column(Modifier.dropTarget(drag, block.id).padding(vertical = 4.dp)) {
                    if (group.isEmpty()) {
                        Text(
                            block.name,
                            handle.fillMaxWidth().clickable { editing = block }.padding(start = TITLE_START, top = 14.dp, bottom = 14.dp),
                            color = MaterialTheme.colorScheme.outline,
                        )
                    } else {
                        val keys = group.map { it.task.id }.toSet()
                        TickRow(
                            block.name, "Whole block ${block.name}", group.all { it.done }, { if (it) tick(group) else untick(keys) },
                            options.find { it.size > 1 && keys.containsAll(it) }, handle, bold = true, onClick = { editing = block },
                        )
                    }
                    group.forEach { ItemRow(it, Modifier.padding(start = 24.dp)) }
                }
            }
            if (naming) item(key = "new block") {
                BlockNameField({ naming = false }) {
                    if (it.isNotEmpty()) db.save(Block(name = it))
                    refresh(context)
                    naming = false
                }
            }
            item(key = "drawers") {
                Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (each in Drawer.entries) {
                        val color by animateColorAsState(
                            if (drawer == each) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        )
                        Row(
                            Modifier.weight(1f).heightIn(min = 48.dp).selectable(drawer == each) { drawer = each.takeIf { it != drawer } },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(painterResource(each.icon), each.label, Modifier.padding(horizontal = 12.dp).size(20.dp), tint = color)
                            HorizontalDivider(Modifier.weight(1f), color = color)
                        }
                    }
                    IconButton({ naming = true }) {
                        Icon(painterResource(R.drawable.ic_add), "Add block", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
                    }
                }
            }
            if (drawer == Drawer.UPCOMING) items(upcoming, key = { "upcoming ${it.task.id}" }) { ItemRow(it, time = true) }
            if (drawer == Drawer.FINISHED) items(finished, key = { "finished ${it.task.id}" }) { item ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Without a thread there is no going back to active.
                    Checkbox(
                        true, { untick(setOf(item.task.id)) }, Modifier.semantics { contentDescription = item.task.name },
                        enabled = item.thread != null,
                    )
                    Column(Modifier.weight(1f).clickable { open(item) }.padding(vertical = 8.dp)) {
                        TickText(item.task.name, done = true)
                        StateText(item.task.state, item.task.comment)
                    }
                }
            }
            item { Spacer(Modifier.height(88.dp)) } // keeps the last row clear of the button
        }
    }

    commenting?.let { keys ->
        val commented = items.filter { it.task.id in keys }
        TextDialog(
            commented.singleOrNull()?.task?.name ?: commented.firstOrNull()?.block?.name.orEmpty(),
            commented.firstOrNull()?.task?.comment.orEmpty(), "Add comment", { commenting = null },
        ) {
            db.setComment(keys, it)
            taps++
            refresh(context)
            commenting = null
        }
    }
    viewing?.let { TaskDialog(it) { viewing = null } }
    editing?.let { BlockDialog(it) { editing = null } }
}

/** Back on the left, checkmark on the right, and a trash can between them if there is something to delete. */
@Composable
private fun DialogButtons(
    onBack: () -> Unit, onSave: () -> Unit, enabled: Boolean = true, onDelete: (() -> Unit)? = null, deleteLabel: String = "",
) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), "Back") }
    if (onDelete != null) TrashButton(deleteLabel, onDelete)
    SaveButton(enabled, onSave)
}

@Composable
private fun SaveButton(enabled: Boolean, onClick: () -> Unit) = IconButton(
    onClick, enabled = enabled, colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary),
) { Icon(painterResource(R.drawable.ic_check), "Save") }

@Composable
private fun TrashButton(label: String, onClick: () -> Unit) = IconButton(onClick) {
    Icon(painterResource(R.drawable.ic_trash), label, tint = MaterialTheme.colorScheme.error)
}

/** A titled text field with back and checkmark buttons. */
@Composable
private fun TextDialog(
    title: String, initial: String, placeholder: String, onClose: () -> Unit, required: Boolean = false,
    onDelete: (() -> Unit)? = null, deleteLabel: String = "", onSave: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text(placeholder) },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
            )
        },
        confirmButton = {
            DialogButtons(onClose, { onSave(text.trim()) }, !required || text.isNotBlank(), onDelete, deleteLabel)
        },
    )
}

/** Where the title of a new block will be: type its name right there. */
@Composable
private fun BlockNameField(onCancel: () -> Unit, onSave: (String) -> Unit) {
    BackHandler(onBack = onCancel)
    val name = remember { TextFieldState() } // not rememberTextFieldState, the list would restore the previous name
    val save = { onSave(name.text.trim().toString()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(Modifier.fillMaxWidth().padding(start = TITLE_START, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            name, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "Block name" },
            textStyle = LocalTextStyle.current.copy(color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.Bold),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            onKeyboardAction = { save() },
        )
        SaveButton(enabled = true, save)
    }
}

@Composable
private fun BlockDialog(block: Block, onClose: () -> Unit) {
    val context = LocalContext.current
    val db = Db.get(context)
    val delete = {
        db.deleteBlock(block)
        refresh(context)
        onClose()
    }
    TextDialog(
        "Rename block", block.name, "Name", onClose, required = true,
        onDelete = delete, deleteLabel = "Delete block, keep its tasks",
    ) {
        db.save(block.copy(name = it))
        refresh(context)
        onClose()
    }
}

private fun State.label() = name.lowercase().replaceFirstChar(Char::uppercase)

private val State.icon
    get() = when (this) {
        State.ACTIVE -> R.drawable.ic_circle
        State.DONE -> R.drawable.ic_check
        State.SKIPPED -> R.drawable.ic_skip
        State.MISSED -> R.drawable.ic_missed
    }

/** Small grey text led by an icon that stands for [label]. */
@Composable
private fun IconText(icon: Int, label: String, text: String, modifier: Modifier = Modifier) =
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), label, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
        if (text.isNotEmpty()) {
            Spacer(Modifier.width(6.dp))
            SmallGreyText(text)
        }
    }

@Composable
private fun StateText(state: State, text: String, modifier: Modifier = Modifier) = IconText(state.icon, state.label(), text, modifier)

/** The day of a task and its comment. */
private fun Task.dayAndComment() = listOf(date.format(dateYearFormat), comment).filter { it.isNotEmpty() }.joinToString("  ")

private fun Task.saveChanges(db: Db, state: State, comment: String) {
    if (state != this.state) db.setState(listOf(id), state, LocalDateTime.now())
    if (comment.trim() != this.comment) db.setComment(listOf(id), comment.trim())
}

/** State and comment of one task. "Active" is offered only while the task has its thread. */
@Composable
private fun TaskFields(
    task: Task, hasThread: Boolean, state: State, onState: (State) -> Unit, comment: String, onComment: (String) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        State.entries.filter { it != State.ACTIVE || hasThread || task.state == State.ACTIVE }.forEach {
            IconToggleButton(
                state == it, { _ -> onState(it) },
                colors = IconButtonDefaults.iconToggleButtonColors(
                    contentColor = MaterialTheme.colorScheme.outline, checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                ),
            ) { Icon(painterResource(it.icon), it.label()) }
        }
        Text(state.label(), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
    OutlinedTextField(
        comment, onComment, Modifier.fillMaxWidth(), placeholder = { Text("Add comment") },
        leadingIcon = { Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(20.dp)) },
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
    )
    IconText(R.drawable.ic_add, "Created", task.createdAt.format(momentFormat))
    IconText(R.drawable.ic_history, "State changed", task.changedAt.format(momentFormat))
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
            DialogButtons(onClose, {
                task.saveChanges(db, state, comment)
                refresh(context)
                onClose()
            })
        },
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

/** One line of icons: when it notifies, how it repeats and, once [finished] for now, the outcome and the next date. */
@Composable
private fun ScheduleLine(thread: TaskThread, finished: Task?) =
    FlowRow(Modifier.padding(top = 2.dp), Arrangement.spacedBy(14.dp), Arrangement.spacedBy(2.dp)) {
        IconText(R.drawable.ic_bell, "Notify from", "${thread.time}")
        val n = thread.every
        when (thread.repeat) {
            Repeat.ONCE -> IconText(R.drawable.ic_calendar, "Once on", thread.start.format(dateYearFormat))
            Repeat.DAYS -> IconText(R.drawable.ic_repeat, "Every", if (n == 1) "day" else "$n days")
            Repeat.WEEKDAYS -> IconText(
                R.drawable.ic_repeat, "Every", DayOfWeek.entries.filter { n shr it.ordinal and 1 == 1 }.joinToString(" ") { it.short() },
            )
            Repeat.MONTHS -> {
                IconText(R.drawable.ic_repeat, "Every", if (n == 1) "month" else "$n months")
                IconText(R.drawable.ic_calendar, "On day", "${thread.start.dayOfMonth}")
            }
        }
        if (finished != null) {
            StateText(finished.state, "")
            thread.nextAfter(finished.date)?.let { IconText(R.drawable.ic_next, "Next on", it.format(dateFormat)) }
        }
    }

private fun DayOfWeek.short() = getDisplayName(TextStyle.SHORT, Locale.ENGLISH)

@Composable
fun AllScreen(cross: () -> Float, go: (Screen) -> Unit) {
    BackHandler { go(Screen.Current) }
    val context = LocalContext.current
    val db = Db.get(context)
    val blocks = remember(version) { db.blocks() }
    val threads = remember(version) { db.threads() }
    val newest = remember(version) { db.newestByThread() }
    val past = remember(version) { db.pastTasks() }
    val drag = remember { BlockDrag(db) { refresh(context) } }.apply { order = blocks.map { it.id } }
    var viewing by remember { mutableStateOf<Task?>(null) }
    var editing by remember { mutableStateOf<Block?>(null) }

    @Composable
    fun ThreadRow(thread: TaskThread) = ListItem(
        supportingContent = { ScheduleLine(thread, newest[thread.id]?.takeIf { it.state != State.ACTIVE }) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent), // lets the drop highlight show
        modifier = Modifier.dragRow(drag, Dragged(thread.id, isBlock = false), thread.name).clickable { go(Screen.Edit(thread, null, Screen.All)) },
    ) { Text(thread.name) }

    Scaffold(
        topBar = {
            TopAppBar({ Text("All tasks") }, actions = { MenuButton(cross, "Back to current tasks") { go(Screen.Current) } })
        },
        floatingActionButton = { AddButton { go(Screen.Edit(null, null, Screen.All)) } },
    ) { padding ->
        DragList(drag, padding) {
            item(key = NO_BLOCK) {
                Column(Modifier.fillMaxWidth().heightIn(min = 24.dp).dropTarget(drag, NO_BLOCK)) {
                    threads.filter { it.blockId == null }.forEach { ThreadRow(it) }
                }
            }
            items(blocks, key = { it.id }) { block ->
                val handle = Modifier.dragRow(drag, Dragged(block.id, isBlock = true), block.name)
                Column(Modifier.dropTarget(drag, block.id)) {
                    SectionTitle(block.name, handle.clickable { editing = block })
                    threads.filter { it.blockId == block.id }.forEach { ThreadRow(it) }
                }
            }
            if (past.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_history), "Past tasks", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.outline)
                    HorizontalDivider(Modifier.padding(start = 12.dp), color = MaterialTheme.colorScheme.outline)
                }
            }
            items(past) { task ->
                ListItem(
                    supportingContent = { StateText(task.state, task.dayAndComment()) },
                    modifier = Modifier.clickable { viewing = task },
                ) { Text(task.name) }
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }
    viewing?.let { TaskDialog(it) { viewing = null } }
    editing?.let { BlockDialog(it) { editing = null } }
}

@Composable
private fun SectionTitle(title: String, modifier: Modifier = Modifier) =
    Text(title, modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.titleMedium)

@Composable
private fun PickerButton(icon: Int, label: String, text: String, onClick: () -> Unit) = OutlinedButton(onClick) {
    Icon(painterResource(icon), label, Modifier.size(18.dp))
    Text(text, Modifier.padding(start = 8.dp))
}

@Composable
private fun TimeButton(time: LocalTime, onPick: (LocalTime) -> Unit) {
    var open by remember { mutableStateOf(false) }
    PickerButton(R.drawable.ic_bell, "Notify from", "$time") { open = true }
    if (open) {
        val state = rememberTimePickerState(time.hour, time.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { open = false },
            text = { TimePicker(state) },
            confirmButton = {
                DialogButtons({ open = false }, {
                    onPick(LocalTime.of(state.hour, state.minute))
                    open = false
                })
            },
        )
    }
}

@Composable
private fun DateButton(label: String, date: LocalDate, onPick: (LocalDate) -> Unit) {
    var open by remember { mutableStateOf(false) }
    PickerButton(R.drawable.ic_calendar, label, date.format(dateYearFormat)) { open = true }
    if (open) {
        // The picker works in UTC midnights.
        val state = rememberDatePickerState(date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                DialogButtons({ open = false }, {
                    state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    open = false
                })
            },
        ) { DatePicker(state) }
    }
}

/** The schedule window; with [task] it also edits that task. */
@Composable
fun EditScreen(original: TaskThread?, task: Task?, close: () -> Unit) {
    BackHandler(onBack = close)
    val context = LocalContext.current
    val db = Db.get(context)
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
    var deleting by remember { mutableStateOf(false) }

    val every = when (thread.repeat) {
        Repeat.ONCE -> 1
        Repeat.WEEKDAYS -> days
        else -> number.toIntOrNull() ?: 0
    }

    Scaffold(
        topBar = {
            TopAppBar(
                {},
                navigationIcon = { IconButton(close) { Icon(painterResource(R.drawable.ic_back), "Back") } },
                actions = {
                    if (original != null) TrashButton("Delete schedule") { deleting = true }
                    SaveButton(thread.name.isNotBlank() && every > 0) {
                        task?.saveChanges(db, state, comment)
                        db.save(thread.copy(name = thread.name.trim(), every = every), LocalDateTime.now())
                        refresh(context)
                        close()
                    }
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
                Text(task.date.format(dateFormat), style = MaterialTheme.typography.titleMedium)
                TaskFields(task, hasThread = true, state, { state = it }, comment, { comment = it })
                HorizontalDivider()
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimeButton(thread.time) { thread = thread.copy(time = it) }
                DateButton(if (thread.repeat == Repeat.ONCE) "On" else "Starting", thread.start) { thread = thread.copy(start = it) }
            }

            Icon(painterResource(R.drawable.ic_repeat), "Repeat", tint = MaterialTheme.colorScheme.outline)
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
            if (history.isNotEmpty()) {
                Icon(painterResource(R.drawable.ic_history), "History", tint = MaterialTheme.colorScheme.outline)
                history.take(100).forEach {
                    StateText(it.state, it.dayAndComment(), Modifier.fillMaxWidth().clickable { viewing = it }.padding(vertical = 12.dp))
                }
            }
        }
    }

    viewing?.let { TaskDialog(it) { viewing = null } }
    if (deleting && original != null) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete this schedule?") },
        text = { Text("Its active task is removed too. Its finished and missed tasks are kept.") },
        confirmButton = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton({ deleting = false }) { Icon(painterResource(R.drawable.ic_back), "Back") }
                TrashButton("Delete") {
                    db.deleteThread(original.id)
                    refresh(context)
                    close()
                }
            }
        },
    )
}
