package app.todo

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

/** Puts the checkboxes and the big buttons on the left. */
var leftHanded by mutableStateOf(false)
    private set

private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

/** Call before anything is shown. */
fun loadSettings(context: Context) {
    leftHanded = prefs(context).getBoolean("leftHanded", false)
}

@Composable
fun SettingsScreen(close: () -> Unit) {
    BackHandler(onBack = close)
    val context = LocalContext.current
    Scaffold(
        topBar = {
            Header({ Text("Settings") }, navigationIcon = { IconButton(close) { Icon(painterResource(R.drawable.ic_back), "Back") } })
        },
    ) { padding ->
        Row(
            Modifier.padding(padding).fillMaxWidth().heightIn(min = 56.dp).toggleable(leftHanded, role = Role.Switch) {
                leftHanded = it
                prefs(context).edit { putBoolean("leftHanded", it) }
            }.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Left-handed", Modifier.weight(1f))
            Switch(leftHanded, null)
        }
    }
}
