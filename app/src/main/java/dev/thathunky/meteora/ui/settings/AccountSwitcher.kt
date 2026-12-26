package dev.thathunky.meteora.ui.settings

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.thathunky.meteora.R
import dev.thathunky.meteora.ui.browse.Load
import dev.thathunky.meteora.ui.browse.loading
import dev.thathunky.meteora.ui.components.ArtKind
import dev.thathunky.meteora.ui.components.ArtworkFrame
import dev.thathunky.meteora.ui.components.MLoading
import dev.thathunky.meteora.ui.components.MRow
import dev.thathunky.meteora.ytm.YtmAccount
import dev.thathunky.meteora.ytm.YtmAuthStore
import dev.thathunky.meteora.ytm.YtmClient
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class AccountsViewModel @Inject constructor(private val ytm: YtmClient, private val auth: YtmAuthStore) : ViewModel() {
    private val _accounts = MutableStateFlow<Load<List<YtmAccount>>>(Load.Loading)
    val accounts: StateFlow<Load<List<YtmAccount>>> = _accounts.asStateFlow()

    fun load() {
        viewModelScope.launch { _accounts.value = loading { ytm.accounts() } }
    }

    fun choose(a: YtmAccount) {
        val now = (_accounts.value as? Load.Ready)?.value ?: return
        _accounts.value = Load.Ready(now.map { it.copy(selected = it.pageId == a.pageId) })
        viewModelScope.launch { auth.actAs(a.pageId) }
    }
}

/** Settings → Account: the account and its channels, when there is more than one to act as. */
@Composable
fun AccountSwitcher(vm: AccountsViewModel = hiltViewModel()) {
    LaunchedEffect(vm) { vm.load() }
    when (val a = vm.accounts.collectAsStateWithLifecycle().value) {
        Load.Loading -> MLoading()
        is Load.Failed -> SettingsNote(stringResource(R.string.accounts_failed))
        is Load.Ready -> {
            if (a.value.isEmpty()) return
            SettingsGroupTitle(stringResource(R.string.accounts_title))
            a.value.forEach { acc ->
                MRow(
                    headline = acc.name,
                    supporting = acc.handle,
                    leading = { ArtworkFrame(acc.photo, ArtKind.Artist, Modifier.size(40.dp)) },
                    trailing = { if (a.value.size > 1) RadioButton(selected = acc.selected, onClick = null) },
                    modifier = if (a.value.size > 1) Modifier.selectable(acc.selected, role = Role.RadioButton) { vm.choose(acc) } else Modifier,
                )
            }
            SettingsNote(stringResource(R.string.accounts_note))
        }
    }
}
