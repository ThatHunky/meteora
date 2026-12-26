package dev.thathunky.meteora.ui.report

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.thathunky.meteora.R
import dev.thathunky.meteora.report.Reports
import dev.thathunky.meteora.ui.components.ButtonKind
import dev.thathunky.meteora.ui.components.MButton
import dev.thathunky.meteora.ui.settings.SettingsGroupTitle
import dev.thathunky.meteora.ui.settings.SettingsNote
import dev.thathunky.meteora.ui.settings.SettingsSwitchRow
import javax.inject.Inject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@HiltViewModel
class ReportViewModel @Inject constructor(val reports: Reports) : ViewModel()

/** Asked once, on the third opening. Leaving it any other way than Yes means no. */
@Composable
fun ReportQuestion(vm: ReportViewModel = hiltViewModel()) {
    val ask by vm.reports.ask.collectAsStateWithLifecycle()
    if (!ask) return
    AlertDialog(
        onDismissRequest = vm.reports::answered,
        title = { Text(stringResource(R.string.reports_ask_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.reports_ask_body))
                Text(stringResource(R.string.reports_never))
                Text(stringResource(R.string.reports_ask_where))
            }
        },
        confirmButton = {
            TextButton({ vm.reports.setCrashes(true); vm.reports.setUsage(true) }) { Text(stringResource(R.string.reports_ask_yes)) }
        },
        dismissButton = { TextButton(vm.reports::answered) { Text(stringResource(R.string.reports_ask_no)) } },
    )
}

/** Settings → About: the two switches, and the report itself to read. */
@Composable
fun ReportSettingsSection(vm: ReportViewModel = hiltViewModel()) {
    val crashes by vm.reports.crashes.collectAsStateWithLifecycle()
    val usage by vm.reports.usage.collectAsStateWithLifecycle()
    var shown by remember { mutableStateOf<JsonObject?>(null) }
    SettingsGroupTitle(stringResource(R.string.reports_title))
    SettingsSwitchRow(stringResource(R.string.reports_crashes), crashes, vm.reports::setCrashes, supporting = stringResource(R.string.reports_crashes_note))
    SettingsSwitchRow(stringResource(R.string.reports_usage), usage, vm.reports::setUsage, supporting = stringResource(R.string.reports_usage_note))
    SettingsNote(stringResource(R.string.reports_never))
    if (usage) MButton(stringResource(R.string.reports_show), { shown = vm.reports.preview() }, kind = ButtonKind.Outlined)
    shown?.let { report ->
        AlertDialog(
            onDismissRequest = { shown = null },
            title = { Text(stringResource(R.string.reports_show_title)) },
            text = {
                Text(
                    PRETTY.encodeToString(JsonObject.serializer(), report),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = { TextButton({ shown = null }) { Text(stringResource(R.string.update_close)) } },
        )
    }
}

private val PRETTY = Json { prettyPrint = true }
