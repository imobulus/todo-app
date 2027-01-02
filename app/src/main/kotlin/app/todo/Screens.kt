@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.todo

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate as rotated
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Month
import java.time.MonthDay
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val OPTIONS_MILLIS = 5000L
private const val ACTIONS_MILLIS = 2000L

/** Where the title of a new block is typed, as opposed to that of a new task in a block. */
private const val NEW_BLOCK = -1L

/** The buttons that float over the ends of rows. All fade together, some time after the last touch. */
class FloatingButtons {
    /** The row that was tapped, which shows its actions. */
    var row by mutableStateOf<Any?>(null)
        private set

    /** What was ticked and shows "Skipped" and "Add comment". Each set is one tick: a single task or a block. */
    var ticks by mutableStateOf(emptyList<Set<Long>>())
        private set
    var touches by mutableIntStateOf(0)
        private set

    fun touch() {
        touches++
    }

    /** The actions of a row take the place of what shows for a tick of its [ids]. */
    fun show(of: Any?, ids: Set<Long> = emptySet()) {
        row = of
        ticks = ticks.filterNot(ids::containsAll)
        touch()
    }

    /** A row [of] tasks that shows its actions keeps them. */
    fun tick(of: Any?, ids: Set<Long>) {
        if (of == null || of != row) ticks = ticks + listOf(ids)
        touch()
    }

    fun untick(ids: Set<Long>) {
        ticks = ticks.map { it - ids }.filter { it.isNotEmpty() }
        touch()
    }

    fun clear() {
        row = null
        ticks = emptyList()
    }
}

/** While [held] they do not fade. */
@Composable
private fun rememberFloatingButtons(held: Boolean = false): FloatingButtons {
    val buttons = remember { FloatingButtons() }
    val millis = readableMillis(if (buttons.ticks.isEmpty()) ACTIONS_MILLIS else OPTIONS_MILLIS)
    LaunchedEffect(buttons.touches, held) {
        if (!held) {
            delay(millis)
            buttons.clear()
        }
    }
    return buttons
}

/** [millis], or longer if the user asked Android for more time to act. */
@Composable
private fun readableMillis(millis: Long) =
    LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(millis, containsControls = true) ?: millis

/** Adds a task to a block, on the block's schedule. */
private fun addThread(db: Db, context: Context, name: String, block: Block): Item? {
    val now = LocalDateTime.now()
    val id = db.save(TaskThread(name = name, blockId = block.id, schedule = FullSchedule(block.schedule.forThread(now.toLocalDate()), linked = true)), now)
    taskLists.added += id
    refresh(context)
    return db.items(now).find { it.thread?.id == id }
}

private enum class Drawer(val icon: Int, val label: Int) {
    FINISHED(R.drawable.ic_flag, R.string.completed_today), UPCOMING(R.drawable.ic_clock, R.string.upcoming)
}

@Composable
fun CurrentScreen(cross: () -> Float, loadedAt: LocalDateTime, notificationsOn: Boolean, openSettings: () -> Unit, reload: () -> Unit, go: (Screen) -> Unit) {
    val context = LocalContext.current
    val db = Db.get(context)
    // Coming here from another screen loads as well.
    val shownAt = remember(loadedAt) { LocalDateTime.now() }
    val blocks = remember(version) { db.blocks() }
    val items = remember(version, shownAt) { db.items(LocalDateTime.now(), recentSince(shownAt)) }
    val lists = remember(items, blocks, shownAt) { taskLists.arrange(items, blocks.map { it.id }, shownAt, LocalDateTime.now()) }
    val current = lists.getValue(Place.CURRENT)
    val drag = remember { BlockDrag(db) { refresh(context) } }.apply { order = blocks.map { it.id } }
    var commenting by remember { mutableStateOf<Set<Long>?>(null) }
    val buttons = rememberFloatingButtons(held = commenting != null)
    var adding by remember { mutableStateOf<Long?>(null) }
    var drawer by remember { mutableStateOf<Drawer?>(null) }

    var viewing by remember { mutableStateOf<Task?>(null) }

    fun open(item: Item) {
        if (item.thread != null) go(Screen.EditThread(item.thread, item.task, Screen.Current)) else viewing = item.task
    }

    fun tick(list: List<Item>, row: Any? = null) {
        val keys = list.filter { !it.ticked }.map { it.task.id }.toSet()
        db.setState(keys, State.DONE, LocalDateTime.now())
        buttons.tick(row, keys)
        refresh(context)
    }

    fun untick(keys: Set<Long>) {
        db.setState(keys, State.ACTIVE, LocalDateTime.now())
        buttons.untick(keys)
        refresh(context)
    }

    fun setSkipped(keys: Set<Long>, skipped: Boolean) {
        db.setState(keys, if (skipped) State.SKIPPED else State.DONE, LocalDateTime.now())
        buttons.touch()
        refresh(context)
    }

    @Composable
    fun Options(keys: Set<Long>) {
        val tasks = items.map { it.task }.filter { it.id in keys }
        val skipped = tasks.isNotEmpty() && tasks.all { it.state == State.SKIPPED }
        GreyToggle(R.drawable.ic_skip, stringResource(R.string.state_skipped), skipped) { setSkipped(keys, it) }
        GreyButton(R.drawable.ic_edit, if (tasks.any { it.comment.isNotEmpty() }) stringResource(R.string.edit_comment) else stringResource(R.string.add_comment)) { commenting = keys }
    }

    /** What floats over the end of a row: actions after a tap, or else options after a tick. So neither changes the row's height. */
    @Composable
    fun RowEnd(optionKeys: Set<Long>?, showActions: Boolean, deleting: Boolean, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit) = Row(modifier) {
        // The options that show, or null for the actions. Stays while they fade out.
        var options by remember { mutableStateOf<Set<Long>?>(null) }
        if (showActions) options = null else if (optionKeys != null) options = optionKeys
        FadingButtons((showActions || optionKeys != null) && !deleting, if (deleting) ExitTransition.None else SLOW_FADE) {
            options?.let { Options(it) } ?: actions()
        }
    }

    @Composable
    fun ItemRow(item: Item, inBlock: Boolean = false, time: Boolean = false, inFinished: Boolean = false) = Deletable({
        item.thread?.let { db.deleteThread(it.id, LocalDateTime.now()) }
        afterDelete(context)
    }) { deleting, delete ->
        Box(
            Modifier.dragRow(drag, item.thread?.let { Dragged(it.id, isBlock = false, item.task.id) }, item.task.name).fillMaxWidth().padding(horizontal = 8.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            val row = "task ${item.task.id}"
            val box = @Composable {
                Checkbox(
                    item.ticked, { if (it) tick(listOf(item), row) else untick(setOf(item.task.id)) },
                    Modifier.semantics { contentDescription = item.task.name },
                    enabled = !item.ticked || item.thread != null, // without a thread there is no going back to active
                )
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                if (leftHanded) box()
                val start = if (leftHanded) 0.dp else if (inBlock) FOLD_WIDTH + TASK_INDENT - 8.dp else FOLD_WIDTH - 8.dp // the row has 8 dp
                Column(Modifier.weight(1f).showsActions { buttons.show(row, setOf(item.task.id)) }.padding(start = start, top = 8.dp, bottom = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f, fill = false)) { TickText(item.task.name, item.ticked) }
                        if (!item.ticked && item.due < dayStart(shownAt)) Icon(
                            painterResource(R.drawable.ic_clock), stringResource(R.string.overdue),
                            Modifier.padding(start = 6.dp).size(16.dp), tint = MaterialTheme.colorScheme.error,
                        )
                    }
                    val snoozed = item.task.snoozedUntil?.takeIf { time && !item.ticked && it > shownAt }
                    if (snoozed != null) IconText(R.drawable.ic_snooze, stringResource(R.string.snooze), snoozed.short(dayStart(shownAt).toLocalDate()))
                    val note = listOf(if (time && snoozed == null) "${item.task.time}" else "", item.task.comment).filter { it.isNotEmpty() }.joinToString("  ")
                    // The list of finished tasks also says how they ended.
                    if (inFinished) StateText(item.task.state, item.task.note("", items.map { it.task })) else if (note.isNotEmpty()) SmallGreyText(note)
                }
                if (!leftHanded) box()
            }
            RowEnd(buttons.ticks.find { it == setOf(item.task.id) }, buttons.row == row, deleting, Modifier.padding(end = if (leftHanded) 0.dp else 48.dp)) {
                if (item.thread != null) GreyButton(R.drawable.ic_trash, stringResource(R.string.delete), onClick = delete)
                GreyButton(R.drawable.ic_change, stringResource(R.string.edit)) { open(item) }
            }
        }
    }

    fun add(name: String, block: Block) {
        adding = null
        if (name.isEmpty()) return
        val item = addThread(db, context, name, block)
        // Show where the task went if it is not in the list yet.
        if (item == null) {
            val next = block.schedule.nextAfter(LocalDate.now())?.format(dateFormat)
            Toast.makeText(context, "→ ${next ?: "–"}", Toast.LENGTH_SHORT).show()
        } else if (item.due > LocalDateTime.now()) drawer = Drawer.UPCOMING
    }

    Scaffold(
        topBar = {
            Header({ Text(shownAt.format(dateFormat).capitalized()) }) { SettingsButton { go(Screen.Settings(Screen.Current)) } }
        },
        floatingActionButton = {
            MainButtons(cross, stringResource(R.string.all_tasks), { go(Screen.All) }) {
                go(Screen.EditThread(TaskThread(name = "", schedule = FullSchedule(onceAt(LocalDateTime.now()))), null, Screen.Current))
            }
        },
        floatingActionButtonPosition = if (leftHanded) FabPosition.Start else FabPosition.End,
    ) { padding ->
        DragList(drag, padding, reload) {
            if (!notificationsOn) item {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.notifications_off), Modifier.weight(1f), MaterialTheme.colorScheme.error)
                    IconButton(openSettings) { Icon(painterResource(R.drawable.ic_bell), stringResource(R.string.turn_on_notifications)) }
                }
            }
            item(key = NO_BLOCK) {
                Column(Modifier.fillMaxWidth().heightIn(min = 24.dp).dropTarget(drag, NO_BLOCK)) {
                    if (current.isEmpty()) Text(stringResource(R.string.nothing_left), Modifier.padding(16.dp))
                    current.filter { it.block == null }.forEach { key(it.task.id) { ItemRow(it) } }
                }
            }
            val shown = blocks.filter { it.id in taskLists.shownBlocks }
            items(shown, key = { it.id }) { block ->
                val group = current.filter { it.block?.id == block.id }
                val keys = group.map { it.task.id }.toSet()
                val done = group.isNotEmpty() && group.all { it.ticked }
                Column(Modifier.dropTarget(drag, block.id).padding(vertical = 4.dp)) {
                    BlockHeader(block, Modifier.dragRow(drag, Dragged(block.id, isBlock = true), block.name)) { deleting, delete ->
                        BlockTitle(block, done, dim = group.isEmpty(), foldedToday) { buttons.show(block.id, keys) }
                        RowEnd(buttons.ticks.find { it.size > 1 && keys.containsAll(it) }, buttons.row == block.id, deleting) {
                            // Edit is next to where a tap folds, as hitting it by mistake does no harm.
                            GreyButton(R.drawable.ic_change, stringResource(R.string.edit_block), NARROW) { go(Screen.EditBlock(block, Screen.Current)) }
                            GreyButton(R.drawable.ic_trash, stringResource(R.string.delete_block), NARROW, delete)
                            if (group.isNotEmpty()) GreyToggle(R.drawable.ic_check, stringResource(R.string.block_done), done, NARROW) {
                                buttons.show(null) // makes room for skipping and commenting the whole block
                                if (it) tick(group) else untick(keys)
                            }
                            GreyButton(R.drawable.ic_add, stringResource(R.string.add_task_to, block.name), NARROW) {
                                foldedToday -= block.id
                                adding = block.id
                            }
                        }
                    }
                    Column(if (leftHanded) Modifier else Modifier.sectionLine()) {
                        AnimatedVisibility(block.id !in foldedToday) {
                            Column { group.forEach { key(it.task.id) { ItemRow(it, inBlock = true) } } }
                        }
                        if (adding == block.id) TaskNameField({ adding = null }) { add(it, block) }
                    }
                }
            }
            if (adding == NEW_BLOCK) item(key = "new block") {
                NewBlockField { adding = null }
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
                            Icon(painterResource(each.icon), stringResource(each.label), Modifier.padding(horizontal = 12.dp).size(20.dp), tint = color)
                            HorizontalDivider(Modifier.weight(1f), color = color)
                        }
                    }
                    AddBlockButton { adding = NEW_BLOCK }
                }
            }
            if (drawer == Drawer.UPCOMING) items(lists.getValue(Place.UPCOMING), key = { "upcoming ${it.task.id}" }) { ItemRow(it, time = true) }
            if (drawer == Drawer.FINISHED) items(lists.getValue(Place.FINISHED), key = { "finished ${it.task.id}" }) { ItemRow(it, inFinished = true) }
            item { Spacer(Modifier.height(88.dp)) } // keeps the last row clear of the button
        }
    }

    commenting?.let { keys ->
        val commented = items.filter { it.task.id in keys }
        TextDialog(
            commented.singleOrNull()?.task?.name ?: commented.firstOrNull()?.block?.name.orEmpty(),
            commented.map { it.task.comment }.distinct().singleOrNull().orEmpty(), stringResource(R.string.comment), { commenting = null },
        ) {
            db.setComment(keys, it)
            buttons.touch()
            refresh(context)
            commenting = null
        }
    }
    viewing?.let { TaskDialog(it) { viewing = null } }
}

/** The top bar, on a light background that sets it off from the list. */
@Composable
fun Header(title: @Composable () -> Unit = {}, navigationIcon: @Composable () -> Unit = {}, actions: @Composable RowScope.() -> Unit = {}) =
    TopAppBar(
        title, navigationIcon = navigationIcon, actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    )

@Composable
private fun GreyButton(icon: Int, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    IconButton(onClick, modifier, colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.outline)) {
        Icon(painterResource(icon), label)
    }

/** Refreshes, and the first time ever says how to undo. */
private fun afterDelete(context: Context) {
    refresh(context)
    val prefs = context.getSharedPreferences("hints", Context.MODE_PRIVATE)
    if (prefs.getBoolean("deleted", false)) return
    prefs.edit { putBoolean("deleted", true) }
    Toast.makeText(context, R.string.removals_hint, Toast.LENGTH_LONG).show()
}

/** For the icons of a block, which are up to four and should cover little of its title. */
private val NARROW = Modifier.size(36.dp, 48.dp)

/** Turns red and shrinks away before [onDelete] runs, to show what was deleted. It does not ask, as the history can restore it. */
@Composable
private fun Deletable(onDelete: () -> Unit, content: @Composable (deleting: Boolean, delete: () -> Unit) -> Unit) {
    var deleting by remember { mutableStateOf(false) }
    val delete by rememberUpdatedState(onDelete)
    if (deleting) LaunchedEffect(Unit) {
        delay(700)
        deleting = false // or leaving would delete it once more
        delete()
    }
    DisposableEffect(Unit) { onDispose { if (deleting) delete() } }
    // From a transparent red, as Color.Transparent is black and would flash grey.
    val color by animateColorAsState(MaterialTheme.colorScheme.errorContainer.copy(alpha = if (deleting) 1f else 0f), tween(150))
    AnimatedVisibility(!deleting, exit = shrinkVertically(tween(350, 350)) + fadeOut(tween(350, 350))) {
        Box(Modifier.background(color)) { content(deleting) { deleting = true } }
    }
}

/** The title of a block with what lies over its end. */
@Composable
private fun BlockHeader(block: Block, modifier: Modifier, content: @Composable (deleting: Boolean, delete: () -> Unit) -> Unit) {
    val context = LocalContext.current
    Deletable({
        Db.get(context).deleteBlock(block.id, LocalDateTime.now())
        afterDelete(context)
    }) { deleting, delete ->
        Box(modifier.fillMaxWidth().padding(end = 8.dp), contentAlignment = Alignment.CenterEnd) { content(deleting, delete) }
    }
}

/** A plain grey icon that gets a light circle while [on]. */
@Composable
private fun GreyToggle(icon: Int, label: String, on: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    val grey = MaterialTheme.colorScheme.outline
    IconToggleButton(
        on, onChange, modifier,
        colors = IconButtonDefaults.iconToggleButtonColors(
            contentColor = grey, checkedContentColor = grey, checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) { Icon(painterResource(icon), label) }
}

private val SLOW_FADE = fadeOut(tween(600))

/** Appears at once and fades slowly; the buttons still work while they fade. */
@Composable
private fun FadingButtons(visible: Boolean, exit: ExitTransition = SLOW_FADE, content: @Composable RowScope.() -> Unit) =
    AnimatedVisibility(visible, enter = fadeIn(tween(100)), exit = exit) {
        Row(Modifier.background(MaterialTheme.colorScheme.background), verticalAlignment = Alignment.CenterVertically, content = content)
    }

/** Without a ripple: the icons that appear are the feedback, and would cut it off. */
@Composable
private fun Modifier.showsActions(onClick: () -> Unit) =
    clickable(interactionSource = null, indication = null, onClickLabel = stringResource(R.string.show_actions), onClick = onClick)

/** A tap folds the block, except on the right quarter, where it shows the actions. */
@Composable
private fun BlockTitle(
    block: Block, done: Boolean, dim: Boolean, folded: MutableSet<Long>, subtitle: (@Composable () -> Unit)? = null, onActions: () -> Unit,
) = Box {
    val actionsLabel = stringResource(R.string.actions_for, block.name)
    // Behind the texts, which let taps through, because screen readers skip what is covered.
    Row(Modifier.matchParentSize()) {
        Box(Modifier.weight(3f).fillMaxHeight().folds(block.id, stringResource(R.string.tasks_in, block.name), folded))
        Box(Modifier.weight(1f).fillMaxHeight().showsActions(onActions).semantics { contentDescription = actionsLabel })
    }
    Row(verticalAlignment = if (subtitle == null) Alignment.CenterVertically else Alignment.Top) {
        FoldIcon(block.id !in folded)
        Column(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides if (dim) MaterialTheme.colorScheme.outline else LocalContentColor.current) {
                TickText(block.name, done, bold = !dim)
            }
            subtitle?.invoke()
        }
    }
}

/** Back on the left, checkmark on the right, and a trash can between them if there is something to delete. */
@Composable
private fun DialogButtons(onBack: () -> Unit, onSave: () -> Unit, onDelete: (() -> Unit)? = null) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
        if (onDelete != null) TrashButton(stringResource(R.string.delete), onDelete)
        SaveButton(onSave)
    }

@Composable
private fun SaveButton(onClick: () -> Unit) = IconButton(
    onClick, colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary),
) { Icon(painterResource(R.drawable.ic_check), stringResource(R.string.save)) }

@Composable
private fun TrashButton(label: String, onClick: () -> Unit) = IconButton(onClick) {
    Icon(painterResource(R.drawable.ic_trash), label, tint = MaterialTheme.colorScheme.error)
}

/** A text field whose [hint] is much fainter than real text and goes away once there is some. */
@Composable
private fun HintField(text: String, onText: (String) -> Unit, hint: String, icon: Int? = null, iconLabel: String? = null, placeholder: String = hint) = OutlinedTextField(
    text, onText, Modifier.fillMaxWidth().semantics { contentDescription = hint },
    placeholder = { Text(placeholder, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)) },
    trailingIcon = icon?.let { { Icon(painterResource(it), iconLabel, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.outline) } },
    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
)

/** A titled text field with back and checkmark buttons. */
@Composable
private fun TextDialog(title: String, initial: String, hint: String, onClose: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            HintField(text, { text = it }, hint)
        },
        confirmButton = { DialogButtons(onClose, { onSave(text.trim()) }) },
    )
}

/** Where the title of a new block or task will be: type it right there. */
@Composable
private fun NameField(label: String, bold: Boolean, onCancel: () -> Unit, modifier: Modifier = Modifier, onSave: (String) -> Unit) {
    BackHandler(onBack = onCancel)
    val name = remember { TextFieldState() } // not rememberTextFieldState, the list would restore the previous name
    val save = { onSave(name.text.trim().toString()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            name, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = label },
            textStyle = LocalTextStyle.current.copy(
                color = MaterialTheme.colorScheme.onBackground, fontWeight = if (bold) FontWeight.Bold else null,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            onKeyboardAction = { save() },
        )
        SaveButton(save)
    }
}

/** Adds the block that is typed into it. */
@Composable
private fun NewBlockField(onClose: () -> Unit) {
    val context = LocalContext.current
    NameField(stringResource(R.string.block_name), bold = true, onClose, Modifier.padding(start = FOLD_WIDTH)) {
        if (it.isNotEmpty()) Db.get(context).save(Block(name = it, schedule = onceAt(LocalDateTime.now())), LocalDateTime.now())
        onClose()
        refresh(context)
    }
}

@Composable
private fun AddBlockButton(onClick: () -> Unit) = IconButton(onClick) {
    Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add_block), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
}

/** A task being named, where its name will be. */
@Composable
private fun TaskNameField(onCancel: () -> Unit, onSave: (String) -> Unit) =
    if (leftHanded) Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(false, null, Modifier.size(48.dp), enabled = false)
        NameField(stringResource(R.string.task_name), bold = false, onCancel, onSave = onSave)
    } else NameField(stringResource(R.string.task_name), bold = false, onCancel, Modifier.padding(start = FOLD_WIDTH + TASK_INDENT), onSave)

@Composable
private fun State.label() = stringResource(
    when (this) {
        State.ACTIVE -> R.string.state_active
        State.DONE -> R.string.state_done
        State.SKIPPED -> R.string.state_skipped
        State.MISSED -> R.string.state_missed
    }
)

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

/** The date is left out if it is [today]. */
private fun LocalDateTime.short(today: LocalDate) = if (toLocalDate() == today) "${toLocalTime()}" else "${format(dateFormat)} ${toLocalTime()}"

/** [day], the comment, and the time if [among] has another task of that name and day. */
private fun Task.note(day: String, among: List<Task>): String {
    val several = among.any { it.id != id && it.name == name && it.date == date }
    return listOf(day, if (several) "$time" else "", comment).filter { it.isNotEmpty() }.joinToString("  ")
}

private fun Task.saveChanges(db: Db, state: State, comment: String) {
    if (state != this.state) db.setState(listOf(id), state, LocalDateTime.now())
    if (comment.trim() != this.comment) db.setComment(listOf(id), comment.trim())
}

/** State and comment of one task. "Active" is offered only while the task has its thread. */
@Composable
private fun TaskFields(
    task: Task, hasThread: Boolean, state: State, onState: (State) -> Unit, comment: String, synced: Boolean, onComment: (String) -> Unit,
    /** Of the thread. A task without a comment gets it. */
    sharedComment: String = "",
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
    HintField(
        comment, onComment, stringResource(R.string.comment),
        R.drawable.ic_link.takeIf { if (comment.isBlank()) sharedComment.isNotEmpty() else synced }, stringResource(R.string.comment_synced),
        placeholder = sharedComment.ifEmpty { stringResource(R.string.comment) },
    )
    IconText(R.drawable.ic_add, stringResource(R.string.created), task.createdAt.format(momentFormat))
    task.finalAt?.let { IconText(R.drawable.ic_history, stringResource(R.string.ended), it.format(momentFormat)) }
}

/** Hides a task until it is due again at [until], which null ends. */
@Composable
private fun SnoozeRow(task: Task, until: LocalDateTime?, onSnooze: (LocalDateTime?) -> Unit) = IconRow(R.drawable.ic_snooze, null) {
    val now = LocalDateTime.now()
    var choosing by remember { mutableStateOf(false) }
    var pickingDate by remember { mutableStateOf(false) }
    var pickingTimeOn by remember { mutableStateOf<LocalDate?>(null) }
    Box {
        Row(
            Modifier.clip(MaterialTheme.shapes.small).clickable { choosing = true }.padding(horizontal = 8.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(listOfNotNull(stringResource(R.string.snooze), until?.short(now.toLocalDate())).joinToString("  "))
            Icon(painterResource(R.drawable.ic_dropdown), null, tint = MaterialTheme.colorScheme.outline)
        }
        DropdownMenu(choosing, { choosing = false }) {
            val (hour, tomorrow, saturday) = remember(choosing) { task.snoozes(LocalDateTime.now()) }
            val names = mapOf(
                hour to stringResource(R.string.hours, 1), saturday to saturday.short(now.toLocalDate()),
                tomorrow to "${stringResource(R.string.tomorrow)} ${tomorrow.toLocalTime()}",
            )
            for (moment in listOf(hour, tomorrow, saturday).distinct()) DropdownMenuItem({ Text(names.getValue(moment)) }, {
                onSnooze(moment)
                choosing = false
            })
            DropdownMenuItem({ Text(stringResource(R.string.choose_time)) }, {
                choosing = false
                pickingDate = true
            })
        }
    }
    if (until != null) GreyButton(R.drawable.ic_undo, stringResource(R.string.stop_snoozing)) { onSnooze(null) }
    if (pickingDate) DateDialog((until ?: now).toLocalDate(), { pickingDate = false }) {
        pickingDate = false
        pickingTimeOn = it
    }
    pickingTimeOn?.let { date ->
        TimeDialog((until ?: now.plusHours(1)).toLocalTime(), { pickingTimeOn = null }) {
            onSnooze(date.atTime(it).takeIf { moment -> moment > LocalDateTime.now() })
            pickingTimeOn = null
        }
    }
}

/** The task-only window. Leaving it saves. */
@Composable
private fun TaskDialog(task: Task, onClose: () -> Unit) {
    val context = LocalContext.current
    val db = Db.get(context)
    val hasThread = remember(version) { db.items(LocalDateTime.now()).any { it.task.id == task.id && it.thread != null } }
    var state by remember { mutableStateOf(task.state) }
    var comment by remember { mutableStateOf(task.comment) }
    val save = saveOnLeave {
        task.saveChanges(db, state, comment)
        refresh(context)
    }
    val back = {
        save()
        onClose()
    }
    AlertDialog(
        onDismissRequest = back,
        title = { Text("${task.name}, ${task.date.format(dateFormat)} ${task.time}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TaskFields(task, hasThread, state, { state = it }, comment, task.commentSynced && comment == task.comment, { comment = it })
            }
        },
        confirmButton = {
            Row(Modifier.fillMaxWidth()) { IconButton(back) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) } }
        },
    )
}

/** The two big buttons in the corner of the thumb, "add" outermost. */
@Composable
private fun MainButtons(cross: () -> Float, menuLabel: String, onMenu: () -> Unit, onAdd: () -> Unit) {
    val add = @Composable { FloatingActionButton(onAdd) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add_task)) } }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (leftHanded) add()
        MenuButton(cross, menuLabel, onMenu)
        if (!leftHanded) add()
    }
}

@Composable
private fun SettingsButton(onClick: () -> Unit) = GreyButton(R.drawable.ic_settings, stringResource(R.string.settings), onClick = onClick)

/** Three vertical lines when [cross] is 0, a cross when it is 1. */
@Composable
private fun MenuButton(cross: () -> Float, label: String, onClick: () -> Unit) =
    FloatingActionButton(onClick, Modifier.semantics { contentDescription = label }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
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

/** One line of icons: when it notifies and on which days, leaving out what is the same in [block], then how the [finished] task ended. */
@Composable
private fun ScheduleLine(schedule: Schedule, block: Schedule? = null, finished: Task? = null, offset: Long = 0) {
    val showDays = block == null || !schedule.sameDays(block, LocalDate.now())
    if (schedule.parts.isNotEmpty()) {
        Column {
            if (showDays) for (part in schedule.parts) ScheduleLine(part, offset = part.offsetFrom(schedule.start))
            if (finished != null) StateText(finished.state, "", Modifier.padding(top = 2.dp))
        }
        return
    }
    val showTimes = schedule.repeat != Repeat.DATES &&
        (schedule.times != block?.times || block.repeat == Repeat.DATES || block.parts.isNotEmpty())
    if (showTimes || showDays || finished != null) FlowRow(
        Modifier.padding(top = 2.dp), Arrangement.spacedBy(14.dp), Arrangement.spacedBy(2.dp),
    ) {
        if (showTimes) IconText(R.drawable.ic_bell, stringResource(R.string.notify_at), schedule.times.joinToString("  "))
        if (showDays) when (schedule.repeat) {
            Repeat.ONCE -> IconText(R.drawable.ic_calendar, stringResource(R.string.once_on), schedule.start.format(dateYearFormat))
            Repeat.DATES -> {
                val left = schedule.dates.filterKeys { it >= LocalDate.now() }.ifEmpty { schedule.dates.filterKeys { it == schedule.dates.keys.max() } }
                for ((date, times) in left.entries.take(3)) {
                    IconText(R.drawable.ic_calendar, stringResource(R.string.on_date), "${date.format(dateFormat)}  ${times.joinToString("  ")}")
                }
                if (left.size > 3) SmallGreyText("+${left.size - 3}")
            }
            Repeat.DAYS, Repeat.WEEKDAYS -> IconText(R.drawable.ic_repeat, stringResource(R.string.repeat), schedule.daysText(offset))
            Repeat.MONTHDAYS -> {
                IconText(R.drawable.ic_repeat, stringResource(R.string.repeat), stringResource(R.string.monthly))
                IconText(R.drawable.ic_calendar, stringResource(R.string.on_days), schedule.daysText())
            }
            Repeat.MONTHS -> {
                IconText(R.drawable.ic_repeat, stringResource(R.string.repeat), schedule.daysText())
                IconText(R.drawable.ic_calendar, stringResource(R.string.on_days), monthDaysText(schedule.daysOfMonth))
            }
            Repeat.YEARDAYS -> {
                IconText(R.drawable.ic_repeat, stringResource(R.string.repeat), stringResource(R.string.yearly))
                IconText(R.drawable.ic_calendar, stringResource(R.string.on_days), schedule.daysText())
            }
        }
        if (finished != null) StateText(finished.state, "")
    }
}

/** In days. Only an interval of days has one. */
private fun Schedule.offsetFrom(first: LocalDate) = if (repeat == Repeat.DAYS) ChronoUnit.DAYS.between(first, start) else 0

/** The interval or the picked days of a simple schedule. */
@Composable
private fun Schedule.daysText(offset: Long = 0): String = when (repeat) {
    Repeat.ONCE, Repeat.DATES -> ""
    Repeat.DAYS -> (if (every == 1L) stringResource(R.string.daily) else pluralStringResource(R.plurals.days, every.toInt(), every)) +
        if (offset > 0) "  +$offset" else ""
    Repeat.WEEKDAYS -> DayOfWeek.entries.filter { every.hasBit(it.ordinal) }.joinToString(" ") { it.short() }
    Repeat.MONTHDAYS -> monthDaysText(every)
    Repeat.MONTHS -> if (every == 1L) stringResource(R.string.monthly) else pluralStringResource(R.plurals.months, every.toInt(), every)
    Repeat.YEARDAYS -> yearDays.sorted().let { days ->
        days.take(5).joinToString("  ") { it.format(monthDayFormat) } + if (days.size > 5) "  +${days.size - 5}" else ""
    }
}

@Composable
private fun monthDaysText(days: Long): String {
    val last = stringResource(R.string.last_day)
    return (MONTH_DAYS + MONTH_END).filter(days::hasBit).joinToString("  ") { monthDay(it, last) }
}

/** The bits of a MONTHDAYS schedule, in the order of the calendar. */
private val MONTH_DAYS = 0..30
private val MONTH_END = (LAST_DAY_BIT + 6 downTo LAST_DAY_BIT).toList()

private fun monthDay(bit: Int, last: String) = when {
    bit < LAST_DAY_BIT -> "${bit + 1}"
    bit == LAST_DAY_BIT -> last
    else -> "−${bit - LAST_DAY_BIT + 1}"
}

private fun DayOfWeek.short() = getDisplayName(TextStyle.SHORT, textLocale)

/** Where the titles of blocks start, after the triangles. */
private val FOLD_WIDTH = 36.dp

/** How much further in than blocks their tasks start. ListItem brings 16 dp of its own. */
private val TASK_INDENT = 12.dp

private const val PAST_TASKS = -2L

/** The history in the window of a thread. */
private const val HISTORY = -3L

/** What is folded in "All tasks" and the windows opened from it: blocks and the constants above. Out here so that it outlasts a visit to another screen. */
private val folded = mutableStateSetOf(PAST_TASKS, HISTORY)

/** Out here for the same reason. */
private val taskLists = TaskLists()

/** Blocks that are folded in the current tasks. */
private val foldedToday = mutableStateSetOf<Long>()

/** A tap folds or unfolds [section]. */
private fun Modifier.folds(section: Long, label: String, folded: MutableSet<Long>) =
    toggleable(section !in folded, interactionSource = null, indication = null) { if (it) folded -= section else folded += section }
        .semantics { contentDescription = label }

@Composable
private fun FoldIcon(open: Boolean, modifier: Modifier = Modifier) {
    val turn by animateFloatAsState(if (open) 0f else -90f)
    Box(modifier.size(FOLD_WIDTH, 40.dp).padding(start = 4.dp), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_dropdown), null, Modifier.rotated(turn), tint = MaterialTheme.colorScheme.outline)
    }
}

/** The triangle of a section without a title. A tap folds it in the same area as in a [BlockTitle]. */
@Composable
private fun FoldTriangle(section: Long, label: String) =
    Box(Modifier.fillMaxWidth(0.75f).height(48.dp).folds(section, label, folded), contentAlignment = Alignment.CenterStart) {
        FoldIcon(section !in folded)
    }

/** Folds and unfolds the finished tasks below it. */
@Composable
private fun HistoryLine(section: Long, label: String, modifier: Modifier = Modifier) =
    Row(modifier.fillMaxWidth().folds(section, label, folded), verticalAlignment = Alignment.CenterVertically) {
        FoldIcon(section !in folded)
        Icon(painterResource(R.drawable.ic_history), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.outline)
        HorizontalDivider(Modifier.weight(1f).padding(start = 12.dp), color = MaterialTheme.colorScheme.outline)
    }

/** A thin line down from the triangle, along the tasks of its section. */
@Composable
private fun Modifier.sectionLine(): Modifier {
    val color = MaterialTheme.colorScheme.outlineVariant
    return drawBehind {
        val x = (FOLD_WIDTH + 4.dp).toPx() / 2
        drawLine(color, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
    }
}

/** [Task]s and [Deletion]s by the day they were finished, latest first. Missed tasks are under the day they were for. */
private fun loadHistory(db: Db, since: LocalDateTime): Map<LocalDate, List<Any>> {
    val tasks = db.history(since).map { (if (it.state == State.MISSED) maxOf(it.date.atTime(it.time), it.date.atTime(DAY_START)) else it.finalAt!!) to it }
    val deletions = db.deletions().filter { it.at >= since }.map { it.at to it }
    return (tasks + deletions).sortedByDescending { it.first }.groupBy({ dayStart(it.first).toLocalDate() }, { it.second })
}

/** The days of a history start at [start], their entries a bit further in. */
private fun LazyListScope.historyItems(history: Map<LocalDate, List<Any>>, start: Dp, line: Boolean, onView: (Task) -> Unit) {
    for ((day, entries) in history) {
        item(key = "day $day") {
            Text(
                day.format(if (day.year == LocalDate.now().year) dateFormat else dateYearFormat).capitalized(),
                (if (line) Modifier.sectionLine() else Modifier).fillMaxWidth().padding(start = start, top = 16.dp, bottom = 4.dp),
                color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.titleSmall,
            )
        }
        items(entries) { HistoryRow(it, entries, if (line) Modifier.sectionLine() else Modifier, start + TASK_INDENT, onView) }
    }
}

/** An entry of a [day] in the history, with its text starting at [start]. */
@Composable
private fun HistoryRow(entry: Any, day: List<Any>, modifier: Modifier, start: Dp, onView: (Task) -> Unit) {
    val context = LocalContext.current
    val indent = Modifier.padding(start = start - 16.dp) // ListItem brings 16 dp of its own
    when (entry) {
        is Task -> ListItem(
            supportingContent = { StateText(entry.state, entry.note("", day.filterIsInstance<Task>())) },
            modifier = modifier.clickable { onView(entry) }.then(indent),
        ) { Text(entry.name) }
        is Deletion -> ListItem(
            supportingContent = { IconText(R.drawable.ic_trash, stringResource(R.string.deleted), "") },
            trailingContent = {
                GreyButton(R.drawable.ic_undo, stringResource(R.string.restore, entry.name)) {
                    Db.get(context).restore(entry)
                    refresh(context)
                }
            },
            modifier = modifier.then(indent),
        ) { Text(entry.name, fontWeight = if (entry.isBlock) FontWeight.Bold else null) }
    }
}

@Composable
fun HistoryScreen(close: () -> Unit) {
    BackHandler(onBack = close)
    val db = Db.get(LocalContext.current)
    val today = remember { dayStart(LocalDateTime.now()).toLocalDate() }
    var from by remember { mutableStateOf(today.minusMonths(1)) }
    var to by remember { mutableStateOf(today) }
    val history = remember(version, from, to) { loadHistory(db, from.atTime(DAY_START)).filterKeys { it in from..to } }
    var viewing by remember { mutableStateOf<Task?>(null) }
    Scaffold(
        topBar = {
            Header({ Text(stringResource(R.string.history)) }, navigationIcon = { IconButton(close) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) } })
        },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            Box(Modifier.padding(horizontal = 16.dp)) {
                IconRow(R.drawable.ic_calendar, stringResource(R.string.on_days)) {
                    DatePick(from, {
                        from = it
                        to = maxOf(to, it)
                    }) { text, open -> ValueText(text, open) }
                    Text("–")
                    DatePick(to, {
                        to = it
                        from = minOf(from, it)
                    }) { text, open -> ValueText(text, open) }
                }
            }
            HorizontalDivider()
            LazyColumn(Modifier.fillMaxSize()) { historyItems(history, 16.dp, line = false) { viewing = it } }
        }
    }
    viewing?.let { TaskDialog(it) { viewing = null } }
}

@Composable
fun AllScreen(cross: () -> Float, reload: () -> Unit, go: (Screen) -> Unit) {
    BackHandler { go(Screen.Current) }
    val context = LocalContext.current
    val db = Db.get(context)
    val blocks = remember(version) { db.blocks() }
    val threads = remember(version) { db.threads() }
    val finished = remember(version) { db.finishedByThread() }
    val history = remember(version) { loadHistory(db, recentSince(LocalDateTime.now())) }
    val drag = remember { BlockDrag(db) { refresh(context) } }.apply { order = blocks.map { it.id } }
    var viewing by remember { mutableStateOf<Task?>(null) }
    val buttons = rememberFloatingButtons()
    var adding by remember { mutableStateOf<Long?>(null) }

    fun add(name: String, block: Block) {
        adding = null
        if (name.isNotEmpty()) addThread(db, context, name, block)
    }

    /** A tap opens it, except on the right quarter, where it shows the actions like on a block. */
    @Composable
    fun ThreadRow(thread: TaskThread, block: Block? = null) = key(thread.id) {
        val edit = { go(Screen.EditThread(thread, null, Screen.All)) }
        val row = "thread ${thread.id}"
        Deletable({
            db.deleteThread(thread.id, LocalDateTime.now())
            afterDelete(context)
        }) { deleting, delete ->
            Box(Modifier.dragRow(drag, Dragged(thread.id, isBlock = false), thread.name), contentAlignment = Alignment.CenterEnd) {
                ListItem(
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            val task = finished[thread.id]
                            if (block == null || !thread.schedule.linked) ScheduleLine(thread.schedule.base, block?.schedule, task) else if (task != null) StateText(task.state, "")
                            thread.schedule.pauseEnd?.let { IconText(R.drawable.ic_pause, stringResource(R.string.paused_until, ""), it.format(dateFormat)) }
                            if (thread.comment.isNotEmpty()) SmallGreyText(thread.comment)
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent), // lets the drop highlight show
                    modifier = Modifier.clickable(onClick = edit).padding(start = FOLD_WIDTH + TASK_INDENT - 16.dp),
                ) { Text(thread.name) }
                val actionsLabel = stringResource(R.string.actions_for, thread.name)
                Row(Modifier.matchParentSize()) {
                    Spacer(Modifier.weight(3f))
                    Box(Modifier.weight(1f).fillMaxHeight().showsActions { buttons.show(row) }.semantics { contentDescription = actionsLabel })
                }
                Box(Modifier.padding(end = 8.dp)) {
                    FadingButtons(buttons.row == row && !deleting, if (deleting) ExitTransition.None else SLOW_FADE) {
                        GreyButton(R.drawable.ic_change, stringResource(R.string.edit), NARROW, edit)
                        GreyButton(R.drawable.ic_trash, stringResource(R.string.delete), NARROW, delete)
                    }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            Header({ Text(stringResource(R.string.all_tasks)) }) { SettingsButton { go(Screen.Settings(Screen.All)) } }
        },
        floatingActionButton = {
            MainButtons(cross, stringResource(R.string.current_tasks), { go(Screen.Current) }) {
                go(Screen.EditThread(TaskThread(name = "", schedule = FullSchedule(onceAt(LocalDateTime.now()))), null, Screen.All))
            }
        },
        floatingActionButtonPosition = if (leftHanded) FabPosition.Start else FabPosition.End,
    ) { padding ->
        DragList(drag, padding, reload) {
            item(key = NO_BLOCK) {
                Column(Modifier.fillMaxWidth().heightIn(min = 24.dp).dropTarget(drag, NO_BLOCK)) {
                    val group = threads.filter { it.blockId == null }
                    if (group.isNotEmpty()) FoldTriangle(NO_BLOCK, stringResource(R.string.no_block))
                    AnimatedVisibility(NO_BLOCK !in folded) { Column(Modifier.sectionLine()) { group.forEach { ThreadRow(it) } } }
                }
            }
            items(blocks, key = { it.id }) { block ->
                Column(Modifier.dropTarget(drag, block.id)) {
                    BlockHeader(block, Modifier.dragRow(drag, Dragged(block.id, isBlock = true), block.name)) { deleting, delete ->
                        BlockTitle(block, done = false, dim = false, folded, { ScheduleLine(block.schedule) }) { buttons.show(block.id) }
                        FadingButtons(buttons.row == block.id && !deleting, if (deleting) ExitTransition.None else SLOW_FADE) {
                            GreyButton(R.drawable.ic_change, stringResource(R.string.edit_block), NARROW) { go(Screen.EditBlock(block, Screen.All)) }
                            GreyButton(R.drawable.ic_trash, stringResource(R.string.delete_block), NARROW, delete)
                            GreyButton(R.drawable.ic_add, stringResource(R.string.add_task_to, block.name), NARROW) {
                                folded -= block.id
                                adding = block.id
                            }
                        }
                    }
                    AnimatedVisibility(block.id !in folded) {
                        Column(Modifier.sectionLine()) {
                            threads.filter { it.blockId == block.id }.forEach { ThreadRow(it, block) }
                            if (adding == block.id) NameField(
                                stringResource(R.string.task_name), bold = false, { adding = null }, Modifier.padding(start = FOLD_WIDTH + TASK_INDENT),
                            ) { add(it, block) }
                        }
                    }
                }
            }
            if (adding == NEW_BLOCK) item(key = "new block") { NewBlockField { adding = null } }
            item(key = "past") {
                Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    HistoryLine(PAST_TASKS, stringResource(R.string.past_tasks), Modifier.weight(1f))
                    AddBlockButton { adding = NEW_BLOCK }
                }
            }
            if (PAST_TASKS !in folded) {
                historyItems(history, FOLD_WIDTH, line = true) { viewing = it }
                item(key = "full history") {
                    Text(
                        stringResource(R.string.show_full),
                        Modifier.fillMaxWidth().sectionLine().clickable { go(Screen.History) }
                            .padding(start = FOLD_WIDTH + TASK_INDENT, top = 14.dp, bottom = 14.dp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }
    viewing?.let { TaskDialog(it) { viewing = null } }
}

/** A grey icon with what it stands for next to it. */
@Composable
private fun IconRow(icon: Int, label: String?, content: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), label, tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.width(8.dp))
        content()
    }

/** Looks like the number field that other choices have in its place. */
@Composable
private fun BoxedText(text: String, action: String, onClick: () -> Unit) {
    val shape = OutlinedTextFieldDefaults.shape
    Box(
        Modifier.padding(start = 8.dp).height(OutlinedTextFieldDefaults.MinHeight).clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape).clickable(onClickLabel = action, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, maxLines = 1, softWrap = false) }
}

/** Plain text that opens something to change it. */
@Composable
private fun ValueText(text: String, onClick: () -> Unit) =
    Text(text, Modifier.clip(MaterialTheme.shapes.small).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 12.dp))

/** With [comments], those of single tasks, a time is changed together with its comment. The others have the [sharedComment]. */
@Composable
private fun Times(
    times: List<LocalTime>, comments: Map<LocalTime, String>? = null, sharedComment: String = "",
    onComments: (Map<LocalTime, String>) -> Unit = {}, onChange: (List<LocalTime>) -> Unit,
) {
    var editing by remember { mutableStateOf<LocalTime?>(null) }
    var adding by remember { mutableStateOf(false) }
    FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
        times.forEach {
            ValueText("$it") { editing = it }
            comments?.get(it)?.let { comment -> SmallGreyText(comment) }
        }
        GreyButton(R.drawable.ic_add, stringResource(R.string.add_time)) { adding = true }
    }

    @Composable
    fun Dialog(old: LocalTime?, initial: LocalTime, onClose: () -> Unit, onDelete: (() -> Unit)? = null) {
        fun save(time: LocalTime) = onChange((times - listOfNotNull(old).toSet() + time).distinct().sorted())
        if (comments == null) TimeDialog(initial, onClose, onDelete) {
            save(it)
            onClose()
        } else TimeAndCommentDialog(initial, comments[old] ?: sharedComment, old !in comments, onClose, onDelete) { time, comment ->
            save(time)
            val others = comments - listOfNotNull(old).toSet()
            onComments(if (comment == sharedComment || comment.isEmpty()) others else others + (time to comment))
            onClose()
        }
    }

    editing?.let { old ->
        val delete = {
            onChange(times - old)
            onComments(comments.orEmpty() - old)
            editing = null
        }
        Dialog(old, old, { editing = null }, delete.takeIf { times.size > 1 })
    }
    if (adding) Dialog(null, times.last(), { adding = false })
}

@Composable
private fun TimeDialog(initial: LocalTime, onClose: () -> Unit, onDelete: (() -> Unit)? = null, onPick: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = onClose,
        text = { TimePicker(state) },
        confirmButton = { DialogButtons(onClose, { onPick(LocalTime.of(state.hour, state.minute)) }, onDelete) },
    )
}

/** [button] shows the date and opens the picker. */
@Composable
private fun DatePick(date: LocalDate, onPick: (LocalDate) -> Unit, button: @Composable (text: String, open: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    button(date.format(dateYearFormat)) { open = true }
    if (open) DateDialog(date, { open = false }) {
        onPick(it)
        open = false
    }
}

@Composable
private fun DateDialog(
    initial: LocalDate, onClose: () -> Unit, onDelete: (() -> Unit)? = null, title: String? = null,
    /** Earlier days cannot be picked. */
    first: LocalDate = LocalDate.MIN,
    onPick: (LocalDate) -> Unit,
) {
    // The picker works in UTC midnights.
    val state = rememberDatePickerState(
        initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate() >= first
        },
    )
    DatePickerDialog(
        onDismissRequest = onClose,
        confirmButton = {
            val pick = { onPick(state.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() } ?: initial) }
            DialogButtons(onClose, pick, onDelete)
        },
    ) {
        if (title == null) DatePicker(state)
        else DatePicker(state, title = { Text(title, Modifier.padding(start = 24.dp, top = 16.dp, end = 12.dp), style = MaterialTheme.typography.labelLarge) })
    }
}

/** Below lines that start with an icon, in line with those. */
@Composable
private fun AddLineButton(label: String, onClick: () -> Unit) = GreyButton(R.drawable.ic_add, label, Modifier.offset(x = (-12).dp), onClick)

/** For flexible timing: a line for each part with its times, and one to add a part. */
@Composable
private fun PartsField(parts: List<Schedule>, onChange: (List<Schedule>) -> Unit) {
    var editing by remember { mutableStateOf<Int?>(null) }
    val first = parts.first()
    fun with(i: Int, part: Schedule) = onChange(parts.take(i) + part + parts.drop(i + 1))
    parts.forEachIndexed { i, part ->
        IconRow(R.drawable.ic_calendar, stringResource(R.string.repeat)) {
            FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                val more = if (part.repeat != Repeat.MONTHS) "" else "  " + monthDaysText(part.daysOfMonth) +
                    if (part.every > 1 || part.start > LocalDate.now()) "  " + part.start.format(monthFormat) else ""
                ValueText(part.daysText(part.offsetFrom(first.start)) + more) { editing = i }
                Times(part.times) { with(i, part.copy(times = it)) }
            }
        }
    }
    AddLineButton(stringResource(R.string.add_repeat)) { editing = parts.size }
    editing?.let { i ->
        val delete = {
            onChange(parts - parts[i])
            editing = null
        }
        PartDialog(parts.getOrNull(i) ?: parts.last().next(parts), first.start.takeIf { i > 0 }, { editing = null }, delete.takeIf { i < parts.size && parts.size > 1 }) {
            with(i, it)
            editing = null
        }
    }
}

/** What a part added after this one begins with: the first day that no other has, or no offset. */
private fun Schedule.next(parts: List<Schedule>): Schedule {
    if (repeat == Repeat.YEARDAYS) return copy(yearDays = setOf(MonthDay.from(yearDays.max().atYear(LEAP_YEAR).plusDays(1))))
    if (!picksDays) return copy(start = parts.first().start)
    val used = parts.fold(0L) { mask, part -> mask or part.every }
    return copy(every = 1L shl ((if (repeat == Repeat.WEEKDAYS) 0..6 else MONTH_DAYS).firstOrNull { !used.hasBit(it) } ?: 0))
}

/** Changes on which days [part] is. Its offset in days is from [first], which is null for the first part itself. */
@Composable
private fun PartDialog(part: Schedule, first: LocalDate?, onClose: () -> Unit, onDelete: (() -> Unit)?, onPick: (Schedule) -> Unit) {
    if (part.repeat == Repeat.YEARDAYS) return YearDaysDialog(part.yearDays, onClose, onDelete) { onPick(part.copy(yearDays = it)) }
    var days by remember { mutableLongStateOf(if (part.repeat == Repeat.MONTHS) part.daysOfMonth else part.every) }
    var number by remember { mutableStateOf("${part.every}") }
    var offset by remember { mutableStateOf("${part.offsetFrom(first ?: part.start)}") }
    var start by remember { mutableStateOf(part.start) }
    AlertDialog(
        onDismissRequest = onClose,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (part.repeat) {
                    Repeat.WEEKDAYS -> WeekdaysField(days) { days = it }
                    Repeat.MONTHDAYS -> MonthDaysField(days, 38.dp) { days = it }
                    Repeat.DAYS -> {
                        NumberField(number, Modifier.fillMaxWidth(), stringResource(R.string.every_n_days)) { number = it }
                        if (first != null) NumberField(offset, Modifier.fillMaxWidth(), stringResource(R.string.offset_days)) { offset = it }
                    }
                    else -> {
                        NumberField(number, Modifier.fillMaxWidth(), stringResource(R.string.every_n_months)) { number = it }
                        MonthDaysField(days, 38.dp) { days = it }
                        StartMonthRow(start) { start = it }
                    }
                }
            }
        },
        confirmButton = {
            DialogButtons(onClose, {
                onPick(
                    part.copy(
                        every = if (part.picksDays) days else number.toInterval(),
                        monthDays = if (part.repeat == Repeat.MONTHS) days else 0,
                        start = if (part.repeat == Repeat.DAYS && first != null) first.plusDays(offset.toLongOrNull() ?: 0) else start,
                    )
                )
            }, onDelete)
        },
    )
}

/** Chooses the first month of MONTHS. Its days that are already over do not count. */
@Composable
private fun StartMonthRow(start: LocalDate, onPick: (LocalDate) -> Unit) = IconRow(R.drawable.ic_calendar, stringResource(R.string.starting)) {
    val today = LocalDate.now()
    val months = (listOf(YearMonth.from(start)) + (0L..23L).map(YearMonth.from(today)::plusMonths)).distinct().sorted()
    Dropdown(months.associateWith { it.format(monthFormat).capitalized() }, YearMonth.from(start)) {
        onPick(if (it == YearMonth.from(start)) start else if (it == YearMonth.from(today)) today else it.atDay(1))
    }
}

private const val LEAP_YEAR = 2000

/** A list of months in weeks, with a [day] for each number, which is 38 dp wide. */
@Composable
private fun CalendarMonths(months: List<YearMonth>, first: Int, length: (YearMonth) -> Int, day: @Composable (YearMonth, Int) -> Unit) = Column {
    Row {
        for (d in DayOfWeek.entries) Text(
            d.short(), Modifier.width(38.dp), MaterialTheme.colorScheme.outline,
            textAlign = TextAlign.Center, maxLines = 1, style = MaterialTheme.typography.bodySmall,
        )
    }
    LazyColumn(state = rememberLazyListState(first)) {
        items(months) { month ->
            Text(
                month.format(monthFormat).capitalized(), Modifier.padding(top = 16.dp, bottom = 4.dp),
                style = MaterialTheme.typography.titleSmall,
            )
            val blanks = month.atDay(1).dayOfWeek.ordinal
            for (week in (List(blanks) { null } + (1..length(month))).chunked(7)) Row {
                for (n in week) if (n == null) Spacer(Modifier.width(38.dp)) else day(month, n)
            }
        }
    }
}

/** A calendar of this year to choose days from. It always has February 29. */
@Composable
private fun YearDaysDialog(initial: Set<MonthDay>, onClose: () -> Unit, onDelete: (() -> Unit)? = null, onPick: (Set<MonthDay>) -> Unit) {
    var days by remember { mutableStateOf(initial) }
    val year = LocalDate.now().year
    AlertDialog(
        onDismissRequest = onClose,
        text = {
            CalendarMonths(Month.entries.map { YearMonth.of(year, it) }, initial.min().monthValue - 1, { it.month.maxLength() }) { month, n ->
                val day = MonthDay.of(month.month, n)
                IconToggleButton(
                    day in days, { days = if (it) days + day else (days - day).ifEmpty { days } },
                    Modifier.size(38.dp, 40.dp).semantics { contentDescription = day.format(monthDayFormat) },
                    colors = IconButtonDefaults.iconToggleButtonColors(checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer),
                ) { Text("$n", style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = { DialogButtons(onClose, { onPick(days) }, onDelete) },
    )
}

/** The tasks that the schedule gives [thread] on [date], as a start for an exception. [existing] are all of its tasks so far. */
private fun scheduledTasks(thread: TaskThread, original: TaskThread, existing: List<Task>, date: LocalDate): List<Task> {
    val now = LocalDateTime.now()
    // Unless they are those of an exception that is being ended.
    val there = existing.filter { it.date == date && (it.state != State.ACTIVE || date !in original.schedule.exceptions) }.sortedBy { it.time }
    if (there.isNotEmpty() && date !in original.schedule.exceptions) return there
    val times = if (thread.schedule.base.lastOn(date) == date) thread.schedule.base.timesOn(date).notReplaced(date, now) else emptyList()
    return (there + (times - there.map { it.time }.toSet()).map { newTask(date, it, now) }).sortedBy { it.time }
}

/** The line that lists the exceptions of [thread] and opens their calendar. A day changed to null is back to the schedule. */
@Composable
private fun ExceptionsField(thread: TaskThread, original: TaskThread, existing: List<Task>, onChange: (LocalDate, List<Task>?) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<LocalDate?>(null) }
    val today = LocalDate.now()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { choosing = true },
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_exception), null, tint = MaterialTheme.colorScheme.outline)
        Text(stringResource(R.string.exceptions))
        val days = thread.schedule.exceptions.keys.filter { it >= today }.sorted()
        SmallGreyText(days.take(4).joinToString("  ") { it.format(monthDayFormat) } + if (days.size > 4) "  +${days.size - 4}" else "")
    }
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text(stringResource(R.string.exceptions)) },
        text = {
            CalendarMonths((0L..23L).map(YearMonth.from(today)::plusMonths), 0, YearMonth::lengthOfMonth) { month, n ->
                val date = month.atDay(n)
                val exception = thread.schedule.exceptions[date]
                val times = if (date >= today && thread.schedule.lastOn(date) == date) thread.schedule.timesOn(date) else emptyList()
                // Filled if there is something to do, with a ring if that is an exception.
                val past = date < today
                val paused = thread.schedule.pausedUntil.let { it != null && date < it }
                Box(
                    Modifier.size(38.dp, 40.dp).clip(CircleShape).clickable(!past, role = Role.Button) { editing = date }.padding(2.dp)
                        .background(if (times.isEmpty()) Color.Transparent else MaterialTheme.colorScheme.secondaryContainer, CircleShape)
                        .then(if (exception != null && !past) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
                        .semantics { contentDescription = "${date.format(dateFormat)} ${times.joinToString(" ")}" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("$n", color = LocalContentColor.current.copy(alpha = if (past || paused) 0.38f else 1f), style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            Row(Modifier.fillMaxWidth()) { IconButton({ choosing = false }) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) } }
        },
    )
    editing?.let { date ->
        val scheduled = scheduledTasks(thread, original, existing, date)
        DayDialog(thread, date, thread.schedule.exceptions[date] ?: scheduled, isException = date in thread.schedule.exceptions, { editing = null }) { tasks ->
            fun List<Task>.content() = map { it.time to if (it.commentSynced) null else it.comment }
            onChange(date, tasks?.takeIf { it.content() != scheduled.content() })
            editing = null
        }
    }
}

/** When the pause ends, if there is one now. */
private val FullSchedule.pauseEnd get() = pausedUntil?.takeIf { it > dayStart(LocalDateTime.now()).toLocalDate() }

/** The line that starts a pause, by asking for its end, and ends it. */
@Composable
private fun PauseField(until: LocalDate?, onChange: (LocalDate?) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    val tomorrow = dayStart(LocalDateTime.now()).toLocalDate().plusDays(1)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { choosing = true },
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_pause), null, tint = if (until == null) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary)
        Text(if (until == null) stringResource(R.string.pause_until) else stringResource(R.string.paused_until, until.format(dateFormat)), Modifier.weight(1f))
        if (until != null) GreyButton(R.drawable.ic_play, stringResource(R.string.resume)) { onChange(null) }
    }
    if (choosing) DateDialog(until ?: tomorrow.plusDays(6), { choosing = false }, title = stringResource(R.string.pause_until), first = tomorrow) {
        onChange(maxOf(it, tomorrow))
        choosing = false
    }
}

/** The tasks of one day to change, remove and add. Finished ones are only shown. [onSave] gets null for those of the schedule. */
@Composable
private fun DayDialog(thread: TaskThread, date: LocalDate, initial: List<Task>, isException: Boolean, onClose: () -> Unit, onSave: (List<Task>?) -> Unit) {
    var tasks by remember { mutableStateOf(initial) }
    var editing by remember { mutableStateOf<Task?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(date.format(dateFormat).capitalized(), Modifier.weight(1f))
                if (isException) GreyButton(R.drawable.ic_undo, stringResource(R.string.back_to_schedule)) { onSave(null) }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (task in tasks) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${task.time}", style = MaterialTheme.typography.bodyLarge)
                    Box(Modifier.weight(1f).padding(horizontal = 12.dp)) { SmallGreyText(task.commentIn(thread)) }
                    if (task.state == State.ACTIVE) {
                        GreyButton(R.drawable.ic_change, "${stringResource(R.string.edit)} ${task.time}") { editing = task }
                        GreyButton(R.drawable.ic_remove, "${stringResource(R.string.delete)} ${task.time}") { tasks = tasks.filter { it !== task } }
                    } else StateText(task.state, "", Modifier.padding(end = 12.dp))
                }
                AddLineButton(stringResource(R.string.add_time)) { editing = newTask(date, tasks.lastOrNull()?.time ?: thread.schedule.base.times.first()) }
            }
        },
        confirmButton = { DialogButtons(onClose, { onSave(tasks) }) },
    )
    editing?.let { task ->
        val shown = task.commentIn(thread)
        TimeAndCommentDialog(task.time, shown, task.commentSynced, { editing = null }) { time, comment ->
            val synced = task.commentSynced && comment == shown || comment.isEmpty()
            val changed = task.copy(time = time, comment = if (synced) task.comment else comment, commentSynced = synced)
            // Two at the same time become one, which keeps a comment.
            val others = tasks.filter { it !== task }
            val same = others.find { it.time == changed.time && it.state == State.ACTIVE }
            tasks = if (same != null && changed.commentSynced) others else (others.filter { it !== same } + changed).sortedBy { it.time }
            editing = null
        }
    }
}

private fun Task.commentIn(thread: TaskThread) = if (commentSynced && state == State.ACTIVE) thread.comment else comment

/** For a task that is still to come. [synced] tells whether [initialComment] is that of the thread. */
@Composable
private fun TimeAndCommentDialog(
    initial: LocalTime, initialComment: String, synced: Boolean, onClose: () -> Unit, onDelete: (() -> Unit)? = null, onSave: (LocalTime, String) -> Unit,
) {
    val time = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
    var comment by remember { mutableStateOf(initialComment) }
    AlertDialog(
        onDismissRequest = onClose,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TimePicker(time)
                HintField(
                    comment, { comment = it }, stringResource(R.string.comment),
                    R.drawable.ic_link.takeIf { synced && comment.isNotEmpty() && comment == initialComment }, stringResource(R.string.comment_synced),
                )
            }
        },
        confirmButton = { DialogButtons(onClose, { onSave(LocalTime.of(time.hour, time.minute), comment.trim()) }, onDelete) },
    )
}

@Composable
private fun NumberField(text: String, modifier: Modifier, label: String? = null, onText: (String) -> Unit) = OutlinedTextField(
    text, { onText(it.filter(Char::isDigit).take(3)) }, modifier, label = label?.let { { Text(it) } }, singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
)

@Composable
private fun WeekdaysField(days: Long, onChange: (Long) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    for (d in DayOfWeek.entries) FilterChip(days.hasBit(d.ordinal), { onChange(days.toggled(d.ordinal)) }, { Text(d.short()) })
}

/** The dates to choose, or if [withTimes] a line for each with its times. */
@Composable
private fun DatesField(draft: ScheduleDraft, withTimes: Boolean, sharedComment: String?) {
    val dates = draft.dates
    val onChange = { new: Map<LocalDate, List<LocalTime>> -> draft.dates = new }
    var editing by remember { mutableStateOf<LocalDate?>(null) }
    var adding by remember { mutableStateOf(false) }
    if (withTimes) {
        for ((date, times) in dates) key(date) {
            IconRow(R.drawable.ic_calendar, stringResource(R.string.on_date)) {
                ValueText(date.format(dateFormat)) { editing = date }
                Times(
                    times, draft.comments[date].orEmpty().takeIf { sharedComment != null && date >= LocalDate.now() }, sharedComment.orEmpty(),
                    { draft.comments += date to it },
                ) { onChange(dates + (date to it)) }
            }
        }
        AddLineButton(stringResource(R.string.add_date)) { adding = true }
    } else IconRow(R.drawable.ic_calendar, stringResource(R.string.on_date)) {
        FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
            for (date in dates.keys) ValueText(date.format(dateFormat)) { editing = date }
            GreyButton(R.drawable.ic_add, stringResource(R.string.add_date)) { adding = true }
        }
    }

    /** A date that is there already gets the times as well. */
    fun Map<LocalDate, List<LocalTime>>.with(date: LocalDate, times: List<LocalTime>) =
        (this + (date to (this[date].orEmpty() + times).distinct().sorted())).toSortedMap()

    editing?.let { old ->
        val delete = {
            onChange(dates - old)
            draft.comments -= old
            editing = null
        }
        DateDialog(old, { editing = null }, delete.takeIf { dates.size > 1 }) {
            onChange((dates - old).with(it, dates.getValue(old)))
            draft.comments = draft.comments - old + (it to draft.comments[it].orEmpty() + draft.comments[old].orEmpty())
            editing = null
        }
    }
    if (adding) DateDialog(dates.keys.last().plusDays(1), { adding = false }) {
        onChange(if (it in dates) dates else dates.with(it, dates.values.last()))
        adding = false
    }
}

/**
 * For windows without a save button. Runs [save] once: when the returned function is called, or when the window
 * disappears in another way, such as a tap on the notification.
 * shortcut: edits are lost if Android kills the app while the window is open; save in onStop if that ever matters.
 */
@Composable
private fun saveOnLeave(save: () -> Unit): () -> Unit {
    val current by rememberUpdatedState(save)
    val once = remember {
        var saved = false
        {
            if (!saved) {
                saved = true
                current()
            }
        }
    }
    DisposableEffect(Unit) { onDispose(once) }
    return once
}

/**
 * A window with a name to edit, back (a checkmark if [isNew]) and trash at the top, and [content] below. Leaving it saves.
 * With a [taskPage], which the [title] is for, the two are next to each other to swipe between.
 */
@Composable
private fun EditWindow(
    name: String, onName: (String) -> Unit, onSave: () -> Unit,
    onDelete: () -> Unit, close: () -> Unit, isNew: Boolean = false, title: String = "",
    taskPage: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit,
) {
    val pages = rememberPagerState { 2 }
    var deleted by remember { mutableStateOf(false) }
    val save = saveOnLeave { if (!deleted) onSave() }
    val back = {
        save()
        close()
    }
    BackHandler(onBack = back)
    Scaffold(
        topBar = {
            Header(
                { Text(if (pages.currentPage == 0) title else stringResource(R.string.schedule), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (isNew) SaveButton(back) else IconButton(back) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
                },
                actions = {
                    TrashButton(stringResource(R.string.delete)) {
                        deleted = true
                        onDelete()
                        close()
                    }
                },
            )
        },
    ) { padding ->
        if (taskPage == null) Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HintField(name, onName, stringResource(R.string.name))
            content()
        } else Column(Modifier.padding(padding).imePadding()) {
            val scope = rememberCoroutineScope()
            PrimaryTabRow(pages.currentPage, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                listOf(R.drawable.ic_check to R.string.task, R.drawable.ic_repeat to R.string.schedule).forEachIndexed { page, (icon, label) ->
                    Tab(
                        pages.currentPage == page, { scope.launch { pages.animateScrollToPage(page) } },
                        icon = { Icon(painterResource(icon), stringResource(label)) }, unselectedContentColor = MaterialTheme.colorScheme.outline,
                    )
                }
            }
            Box(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp)) { HintField(name, onName, stringResource(R.string.name)) }
            HorizontalPager(pages, Modifier.weight(1f), verticalAlignment = Alignment.Top) { page ->
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) { if (page == 0) taskPage() else content() }
            }
        }
    }
}

/** The last one stays on. */
private fun Long.toggled(bit: Int) = (this xor (1L shl bit)).takeIf { it != 0L } ?: this

/** Days 1 to 31 in weeks, then the last seven days counted from the end. */
@Composable
private fun MonthDaysField(days: Long, width: Dp = 48.dp, onChange: (Long) -> Unit) = Column {
    for (week in MONTH_DAYS.chunked(7) + listOf(MONTH_END)) {
        if (week == MONTH_END) Spacer(Modifier.height(8.dp))
        Row {
            for (bit in week) IconToggleButton(
                days.hasBit(bit), { onChange(days.toggled(bit)) }, Modifier.size(width, 48.dp),
                colors = IconButtonDefaults.iconToggleButtonColors(checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) { Text(monthDay(bit, stringResource(R.string.last_day)), style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/** The name of what is [selected]; a tap lists all [names] to choose from. */
@Composable
fun <T> Dropdown(names: Map<T, String>, selected: T, onSelect: (T) -> Unit) = Box {
    var choosing by remember { mutableStateOf(false) }
    Row(
        Modifier.clip(MaterialTheme.shapes.small).clickable { choosing = true }.padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(names.getValue(selected))
        Icon(painterResource(R.drawable.ic_dropdown), stringResource(R.string.choose), tint = MaterialTheme.colorScheme.outline)
    }
    DropdownMenu(choosing, { choosing = false }) {
        names.forEach { (value, name) ->
            DropdownMenuItem({ Text(name) }, {
                onSelect(value)
                choosing = false
            })
        }
    }
}

/** With a [sharedComment], that of a thread, single tasks can have their own. */
@Composable
private fun ScheduleFields(draft: ScheduleDraft, sharedComment: String? = null) {
    val schedule = draft.schedule
    val names = mapOf(
        Repeat.ONCE to stringResource(R.string.once), Repeat.DATES to stringResource(R.string.several_times), Repeat.DAYS to stringResource(R.string.every_n_days), Repeat.WEEKDAYS to stringResource(R.string.days_of_week),
        Repeat.MONTHDAYS to stringResource(R.string.days_of_month), Repeat.MONTHS to stringResource(R.string.every_n_months),
        Repeat.YEARDAYS to stringResource(R.string.days_of_year),
    )
    val once = schedule.repeat == Repeat.ONCE
    val flexible = draft.flexible && !once

    // What does not fit next to the name goes below it as a whole.
    FlowRow(verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_repeat), stringResource(R.string.repeat), tint = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.width(8.dp))
            Dropdown(names, schedule.repeat) { draft.schedule = schedule.copy(repeat = it) }
        }
        if (once) FlowRow(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val time = schedule.times.first()
            var pickingTime by remember { mutableStateOf(false) }
            DatePick(schedule.start, draft::startOn) { text, open -> BoxedText(text, stringResource(R.string.change_date), open) }
            BoxedText("$time", stringResource(R.string.change_time)) { pickingTime = true }
            if (pickingTime) TimeDialog(time, { pickingTime = false }) {
                draft.schedule = schedule.copy(times = listOf(it))
                pickingTime = false
            }
        }
        if (!flexible && (schedule.repeat == Repeat.DAYS || schedule.repeat == Repeat.MONTHS))
            NumberField(draft.number, Modifier.padding(start = 8.dp).width(80.dp).semantics { contentDescription = "N" }) { draft.number = it }
    }
    if (once) return
    if (!flexible) IconRow(R.drawable.ic_bell, stringResource(R.string.notify_at)) {
        Times(schedule.times) { draft.schedule = schedule.copy(times = it) }
    }
    when {
        schedule.repeat == Repeat.DATES -> DatesField(draft, withTimes = flexible, sharedComment)
        flexible -> PartsField(draft.parts) { draft.parts = it }
        schedule.repeat == Repeat.WEEKDAYS -> WeekdaysField(draft.weekdays) { draft.weekdays = it }
        schedule.repeat == Repeat.MONTHDAYS || schedule.repeat == Repeat.MONTHS -> MonthDaysField(draft.monthDays) { draft.monthDays = it }
        schedule.repeat == Repeat.YEARDAYS -> IconRow(R.drawable.ic_calendar, stringResource(R.string.on_days)) {
            var picking by remember { mutableStateOf(false) }
            ValueText(draft.result.daysText()) { picking = true }
            if (picking) YearDaysDialog(draft.yearDays, { picking = false }) {
                draft.yearDays = it
                picking = false
            }
        }
    }
    // Once begun, a schedule without an interval no longer depends on its start. Dates and flexible months have theirs in the lines.
    if (schedule.repeat == Repeat.MONTHS) {
        if (!flexible) StartMonthRow(schedule.start, draft::startOn)
    } else if (schedule.repeat != Repeat.DATES) {
        val interval = schedule.repeat == Repeat.DAYS && draft.result.let { listOf(it) + it.parts }.any { it.every != 1L }
        if (schedule.start > LocalDate.now() || interval) DatePick(schedule.start, draft::startOn) { text, open ->
            IconRow(R.drawable.ic_calendar, stringResource(R.string.starting)) { ValueText(text, open) }
        }
    }
    SwitchRow(stringResource(R.string.flexible_timing), draft.flexible, indent = 0.dp, draft::makeFlexible)
}

@Composable
fun EditBlockScreen(original: Block, close: () -> Unit) {
    val context = LocalContext.current
    val db = Db.get(context)
    var name by remember { mutableStateOf(original.name) }
    val draft = remember { ScheduleDraft(original.schedule) }
    EditWindow(
        name, { name = it },
        onSave = {
            val edited = original.copy(name = name.trim().ifEmpty { original.name }, schedule = draft.result)
            if (edited != original) {
                db.save(edited, LocalDateTime.now())
                refresh(context)
            }
        },
        onDelete = {
            db.deleteBlock(original.id, LocalDateTime.now())
            afterDelete(context)
        },
        close,
    ) { ScheduleFields(draft) }
}

/** The schedule window of a thread, which may be a new one; with [task] it also has a page for that task. */
@Composable
fun EditThreadScreen(original: TaskThread, task: Task?, close: () -> Unit) {
    val context = LocalContext.current
    val db = Db.get(context)
    val tasks = remember(version) { db.tasksOf(original.id) }
    val history = tasks.filter { it.id != task?.id && (it.state != State.ACTIVE || it.date <= LocalDate.now()) }
    var name by remember { mutableStateOf(original.name) }
    val ownComments = remember {
        tasks.filter { it.date >= LocalDate.now() && !it.commentSynced }.groupBy { it.date }.mapValues { (_, day) -> day.associate { it.time to it.comment } }
    }
    val block = remember { db.blocks().find { it.id == original.blockId } }
    var draft by remember { mutableStateOf(ScheduleDraft(original.schedule.base, ownComments)) }
    /** The schedule that follows the block. Once it is changed here it no longer does. */
    var linkedTo by remember { mutableStateOf(draft.result.takeIf { original.schedule.linked }) }
    var state by remember { mutableStateOf(task?.state ?: State.ACTIVE) }
    var comment by remember { mutableStateOf(task?.comment.orEmpty()) }
    var synced by remember { mutableStateOf(task?.commentSynced == true) }
    val snoozedBefore = remember { task?.snoozedUntil?.takeIf { it > LocalDateTime.now() } }
    var snoozedUntil by remember { mutableStateOf(snoozedBefore) }
    var threadComment by remember { mutableStateOf(original.comment) }
    var pausedUntil by remember { mutableStateOf(original.schedule.pausedUntil) }
    var viewing by remember { mutableStateOf<Task?>(null) }
    /** Exceptions that were changed here, with null for a day that is back to the schedule. */
    var changedDays by remember { mutableStateOf(emptyMap<LocalDate, List<Task>?>()) }
    fun Map<LocalDate, List<Task>>.changed() = if (draft.schedule.repeat == Repeat.DATES) draft.commentedDates(this) else
        (if (original.schedule.base.repeat == Repeat.DATES) changedDays else this + changedDays).mapNotNull { (date, tasks) -> tasks?.let { date to it } }.toMap()
    fun schedule(exceptions: Map<LocalDate, List<Task>>) = FullSchedule(draft.result, linked = draft.result == linkedTo, exceptions, pausedUntil)

    EditWindow(
        name, { name = it },
        onSave = {
            task?.saveChanges(db, state, if (synced) task.comment else comment) // a synced one follows when the thread is saved
            if (task != null && snoozedUntil != snoozedBefore) db.snooze(task.id, snoozedUntil)
            val exceptions = db.threads().find { it.id == original.id }?.schedule?.exceptions.orEmpty().changed().mapValues { (_, tasks) ->
                // The comment of this task may have been changed above.
                if (task == null || synced || comment.trim() == task.comment) tasks
                else tasks.map { if (it.id == task.id) it.copy(comment = comment.trim(), commentSynced = comment.isBlank()) else it }
            }
            val edited = original.copy(name = name.trim().ifEmpty { original.name }, schedule = schedule(exceptions), comment = threadComment.trim())
            db.saveEdited(original, edited, LocalDateTime.now())
            refresh(context)
            // Today's tasks are not among the commented dates once they are there.
            val today = LocalDate.now()
            val comments = draft.comments[today].orEmpty()
            if (draft.schedule.repeat == Repeat.DATES && draft.flexible && comments != ownComments[today].orEmpty()) {
                for (it in db.tasksOf(original.id)) if (it.date == today) {
                    val comment = comments[it.time]
                    if (comment != null) db.setComment(listOf(it.id), comment) else if (!it.commentSynced) db.followComment(it.id)
                }
                refresh(context)
            }
        },
        onDelete = {
            if (original.id != 0L) {
                db.deleteThread(original.id, LocalDateTime.now())
                afterDelete(context)
            }
        },
        close, isNew = original.id == 0L,
        title = task?.let { stringResource(R.string.task_at, "${it.date.format(dateFormat)} ${it.time}") }.orEmpty(),
        taskPage = task?.let {
            {
                TaskFields(task, hasThread = true, state, { state = it }, comment, synced, {
                    comment = it
                    synced = false
                }, sharedComment = if (draft.schedule.repeat == Repeat.ONCE) "" else threadComment.trim())
                if (state == State.ACTIVE) SnoozeRow(task, snoozedUntil) { snoozedUntil = it }
                if (draft.schedule.repeat != Repeat.ONCE) PauseField(schedule(emptyMap()).pauseEnd) { pausedUntil = it }
            }
        },
    ) {
        // The only task of a one-time thread has its own comment on the other page.
        val once = draft.schedule.repeat == Repeat.ONCE
        if (task == null || !once) HintField(
            threadComment,
            {
                threadComment = it
                if (synced) comment = it
            },
            stringResource(if (once) R.string.comment else R.string.thread_comment), R.drawable.ic_repeat.takeIf { !once },
        )
        if (block != null) SwitchRow(stringResource(R.string.as_block), draft.result == linkedTo, indent = 0.dp) {
            if (it) draft = ScheduleDraft(block.schedule.forThread(LocalDate.now(), since = original.schedule.base.start), ownComments)
            linkedTo = draft.result.takeIf { _ -> it }
        }
        ScheduleFields(draft, threadComment.trim())
        if (!once && draft.schedule.repeat != Repeat.DATES) ExceptionsField(
            original.copy(schedule = schedule(original.schedule.exceptions.changed()), comment = threadComment.trim()), original, tasks,
        ) { date, changed -> changedDays = changedDays + (date to changed) }
        if (!once) PauseField(schedule(emptyMap()).pauseEnd) { pausedUntil = it }
        if (history.isNotEmpty()) {
            HistoryLine(HISTORY, stringResource(R.string.history), Modifier.offset(x = (-8).dp)) // the triangle has 8 dp around it
            if (HISTORY !in folded) history.take(100).forEach {
                StateText(it.state, it.note(it.date.format(dateYearFormat), history), Modifier.fillMaxWidth().clickable { viewing = it }.padding(vertical = 12.dp))
            }
        }
    }
    viewing?.let { TaskDialog(it) { viewing = null } }
}
