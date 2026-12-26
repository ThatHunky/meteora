package dev.thathunky.meteora.ui.pairing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.thathunky.meteora.R
import dev.thathunky.meteora.data.PcKind
import dev.thathunky.meteora.ui.components.MSurface
import dev.thathunky.meteora.ui.shell.SettingsPage

/** What to set up on the PC, in order. The firewall step is there because nothing on the phone can tell it is the cause. */
@Composable
fun PcGuideScreen(onBack: () -> Unit, bottomPadding: Dp) =
    SettingsPage(R.string.guide_title, onBack, bottomPadding) {
        Step(1, R.string.guide_server) {
            Text(stringResource(R.string.pc_kind_pear), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.guide_server_pear))
            Text(stringResource(R.string.pc_kind_ytmd), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            Text(stringResource(R.string.guide_server_ytmd))
        }
        Step(2, R.string.guide_network) { Text(stringResource(R.string.guide_network_body)) }
        Step(3, R.string.guide_firewall) {
            Text(stringResource(R.string.guide_firewall_body))
            Text(
                stringResource(R.string.guide_firewall_ports, PcKind.Pear.port.toString(), PcKind.Ytmd.port.toString()),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Step(4, R.string.guide_allow) { Text(stringResource(R.string.guide_allow_body)) }
        Step(null, R.string.guide_stuck) { Text(stringResource(R.string.guide_stuck_body)) }
    }

@Composable
private fun Step(number: Int?, title: Int, body: @Composable () -> Unit) {
    MSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                listOfNotNull(number?.let { "$it." }, stringResource(title)).joinToString(" "),
                style = MaterialTheme.typography.titleMediumEmphasized,
                modifier = Modifier.semantics { heading() },
            )
            body()
        }
    }
}
