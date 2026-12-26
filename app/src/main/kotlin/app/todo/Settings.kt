package app.todo

import android.content.Context
import android.content.res.Configuration
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Puts the checkboxes and the big buttons on the left. */
var leftHanded by mutableStateOf(false)
    private set

/** Whether the notification stays until its tasks are finished. If not, it can be swiped away until another task becomes due. */
var persistentNotification by mutableStateOf(true)
    private set

/** The languages of the texts in res. */
private val LANGUAGES = listOf("de", "en", "es", "fr", "it", "pl", "pt", "uk", "ru", "zh", "ja")

/** One of [LANGUAGES], or empty to follow the phone. */
private var language = ""

/** The language of the texts that are shown, which is English if the phone has one that is not in [LANGUAGES]. */
lateinit var textLocale: Locale
    private set
lateinit var dateFormat: DateTimeFormatter
    private set
lateinit var dateYearFormat: DateTimeFormatter
    private set
lateinit var monthDayFormat: DateTimeFormatter
    private set
lateinit var monthFormat: DateTimeFormatter
    private set
lateinit var momentFormat: DateTimeFormatter
    private set

fun String.capitalized() = replaceFirstChar { it.titlecase(textLocale) }

/** What differs from the phone's configuration, or null. */
fun languageConfiguration() =
    if (language.isEmpty()) null else Configuration().apply { setLocale(Locale.forLanguageTag(language)) }

/** For texts outside of the activity, which has the right language itself. */
fun Context.localized(): Context = languageConfiguration()?.let(::createConfigurationContext) ?: this

private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

/** Call before anything is shown, notifications included. */
fun loadSettings(context: Context) {
    leftHanded = prefs(context).getBoolean("leftHanded", false)
    persistentNotification = prefs(context).getBoolean("persistentNotification", true)
    language = prefs(context).getString("language", "").orEmpty()
    val texts = context.localized()
    textLocale = Locale.forLanguageTag(texts.getString(R.string.language_tag))
    val year = texts.getString(R.string.date_year)
    dateFormat = DateTimeFormatter.ofPattern(texts.getString(R.string.date_day), textLocale)
    dateYearFormat = DateTimeFormatter.ofPattern(year, textLocale)
    monthDayFormat = DateTimeFormatter.ofPattern(texts.getString(R.string.date_month_day), textLocale)
    monthFormat = DateTimeFormatter.ofPattern(texts.getString(R.string.date_month), textLocale)
    momentFormat = DateTimeFormatter.ofPattern("$year, HH:mm", textLocale)
}

@Composable
fun SettingsScreen(close: () -> Unit) {
    BackHandler(onBack = close)
    val context = LocalContext.current
    val activity = LocalActivity.current
    Scaffold(
        topBar = {
            Header({ Text(stringResource(R.string.settings)) }, navigationIcon = { IconButton(close) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) } })
        },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            SwitchRow(stringResource(R.string.left_handed), leftHanded) {
                leftHanded = it
                prefs(context).edit { putBoolean("leftHanded", it) }
            }
            SwitchRow(stringResource(R.string.persistent_notification), persistentNotification) {
                persistentNotification = it
                prefs(context).edit { putBoolean("persistentNotification", it) }
                unsnooze(context)
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_language), null, tint = MaterialTheme.colorScheme.outline)
                Text(stringResource(R.string.language), Modifier.weight(1f).padding(start = 12.dp))
                val names = LANGUAGES.associateWith { tag -> Locale.forLanguageTag(tag).let { it.getDisplayLanguage(it).capitalized() } }
                Dropdown(mapOf("" to stringResource(R.string.phone_language)) + names, language) {
                    prefs(context).edit { putString("language", it) }
                    activity?.recreate() // reads it
                }
            }
        }
    }
}

@Composable
fun SwitchRow(label: String, on: Boolean, indent: Dp = 16.dp, onChange: (Boolean) -> Unit) =
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Switch, onValueChange = onChange).padding(horizontal = indent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(on, null)
    }
