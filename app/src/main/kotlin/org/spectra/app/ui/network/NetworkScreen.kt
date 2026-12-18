package org.spectra.app.ui.network

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.spectra.app.R
import org.spectra.app.core.Discovery
import org.spectra.app.core.Node
import org.spectra.app.core.Peer
import org.spectra.app.core.PeersPage
import org.spectra.app.core.SpectraErrors
import org.spectra.app.ui.CenteredProgress
import org.spectra.app.ui.EmptyState
import org.spectra.app.ui.SectionTitle
import org.spectra.app.ui.SurfaceCard
import org.spectra.app.ui.TextInputDialog
import org.spectra.app.ui.shareText
import org.spectra.app.ui.relativeTime

data class NetworkState(
    val page: PeersPage? = null,
    val error: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
)

class NetworkViewModel : ViewModel() {
    private val current = MutableStateFlow(NetworkState())
    val state: StateFlow<NetworkState> = current.asStateFlow()

    init {
        load()
        viewModelScope.launch {
            while (true) {
                delay(POLL_MS)
                if (current.value.page?.discovery?.running == true) load()
            }
        }
    }

    fun load() {
        viewModelScope.launch {
            try {
                val page = Node.peers()
                current.update { it.copy(page = page, error = null) }
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun discoverNow() = act({ Node.discoverNow() })

    fun addPeer(address: String, nickname: String, friend: Boolean, onDone: () -> Unit) =
        act({ Node.addPeer(address, nickname, friend) }, onDone)

    fun setTrust(persona: String, trust: String) = act({ Node.peerTrust(persona, trust) })

    fun rename(persona: String, name: String, onDone: () -> Unit) =
        act({ Node.peerRename(persona, name) }, onDone)

    fun follow(persona: String, on: Boolean) = act({ Node.peerFollow(persona, on) })

    fun remove(persona: String) = act({ Node.peerDelete(persona) })

    private fun act(block: suspend () -> Unit, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            current.update { it.copy(busy = true, message = null) }
            try {
                block()
                current.update { it.copy(busy = false) }
                onDone()
                load()
            } catch (e: Exception) {
                current.update { it.copy(busy = false, message = e.message ?: "") }
            }
        }
    }

    private companion object {
        const val POLL_MS = 3_000L
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkScreen() {
    val vm: NetworkViewModel = viewModel(
        key = "network",
        factory = viewModelFactory { initializer { NetworkViewModel() } },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    val page = state.page
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                stringResource(R.string.network_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.statusBarsPadding().padding(top = 8.dp),
            )
        }
        item { MyAddressCard(page?.myAddress) }
        item {
            DiscoveryCard(
                discovery = page?.discovery,
                reachable = page?.reachable == true,
                busy = state.busy,
                onDiscover = vm::discoverNow,
            )
        }
        item {
            Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.PersonAdd, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.add_person))
            }
        }
        val message = state.message
        if (message != null) {
            item { Text(message, color = MaterialTheme.colorScheme.error) }
        }
        item { SectionTitle(stringResource(R.string.people_title)) }
        if (page == null) {
            item { CenteredProgress() }
        } else if (page.peers.isEmpty()) {
            item {
                EmptyState(stringResource(R.string.people_empty_title), stringResource(R.string.people_empty_body))
            }
        }
        page?.peers.orEmpty().forEach { peer ->
            item(key = peer.persona) {
                PeerRow(
                    peer = peer,
                    busy = state.busy,
                    onFollow = { on -> vm.follow(peer.persona, on) },
                    onTrust = { trust -> vm.setTrust(peer.persona, trust) },
                    onRename = { renaming = peer.persona },
                    onRemove = { vm.remove(peer.persona) },
                )
            }
        }
    }
    if (adding) {
        AddPeerDialog(
            busy = state.busy,
            error = state.message,
            onAdd = { address, nickname, friend ->
                vm.addPeer(address, nickname, friend) { adding = false }
            },
            onDismiss = { adding = false },
        )
    }
    val renamingPersona = renaming
    if (renamingPersona != null) {
        val current = page?.peers?.firstOrNull { it.persona == renamingPersona }
        TextInputDialog(
            title = stringResource(R.string.rename),
            label = stringResource(R.string.nickname_label),
            initial = current?.nickname.orEmpty(),
            confirmText = stringResource(R.string.save_button),
            onConfirm = { name ->
                renaming = null
                vm.rename(renamingPersona, name) { }
            },
            onDismiss = { renaming = null },
        )
    }
}

@Suppress("DEPRECATION")
@Composable
private fun MyAddressCard(address: String?) {
    val context = LocalContext.current
    SurfaceCard {
        SectionTitle(stringResource(R.string.my_address))
        if (address != null) {
            Text(
                address,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                stringResource(R.string.my_address_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = {
                    val manager = context.getSystemService(ClipboardManager::class.java)
                    manager?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.my_address), address))
                }) {
                    Text(stringResource(R.string.copy))
                }
                TextButton(onClick = { shareText(context, address) }) {
                    Icon(Icons.Outlined.Share, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.share))
                }
            }
        } else {
            Text(
                stringResource(R.string.address_waiting),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DiscoveryCard(discovery: Discovery?, reachable: Boolean, busy: Boolean, onDiscover: () -> Unit) {
    val running = discovery?.running == true
    SurfaceCard {
        SectionTitle(stringResource(R.string.finding_people))
        Text(
            stringResource(if (running) R.string.discovery_running else R.string.discovery_idle),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (discovery != null) {
            Text(
                stringResource(R.string.discovery_counts, discovery.asked, discovery.answered, discovery.found),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            discovery.failed.take(5).forEach { failed ->
                Text(
                    stringResource(R.string.failed_node, failed.label, SpectraErrors.localize(failed.error)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Button(
            onClick = onDiscover,
            enabled = reachable && !running && !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.find_now))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeerRow(
    peer: Peer,
    busy: Boolean,
    onFollow: (Boolean) -> Unit,
    onTrust: (String) -> Unit,
    onRename: () -> Unit,
    onRemove: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(peer.label.take(1).uppercase(), style = MaterialTheme.typography.titleMedium)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(peer.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                peerStatus(peer),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (peer.error.isNotBlank()) {
                Text(
                    SpectraErrors.localize(peer.error),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = { onFollow(!peer.followed) }, enabled = !busy) {
            Icon(
                if (peer.followed) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = stringResource(if (peer.followed) R.string.following else R.string.follow),
            )
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = null)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.trust_friend)) },
                    onClick = { menuOpen = false; onTrust("friend") },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.trust_known)) },
                    onClick = { menuOpen = false; onTrust("known") },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.trust_stranger)) },
                    onClick = { menuOpen = false; onTrust("stranger") },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.rename)) },
                    onClick = { menuOpen = false; onRename() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.delete_peer), color = MaterialTheme.colorScheme.error) },
                    onClick = { menuOpen = false; onRemove() },
                )
            }
        }
    }
}

@Composable
private fun peerStatus(peer: Peer): String {
    val seen = peer.lastSeen
    return when {
        peer.online -> stringResource(R.string.peer_online)
        seen != null -> stringResource(R.string.last_seen, relativeTime(seen))
        else -> stringResource(R.string.never_reached)
    }
}

@Composable
private fun AddPeerDialog(
    busy: Boolean,
    error: String?,
    onAdd: (String, String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var address by rememberSaveable { mutableStateOf("") }
    var nickname by rememberSaveable { mutableStateOf("") }
    var friend by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_person_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text(stringResource(R.string.address_or_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = nickname,
                    onValueChange = { nickname = it },
                    label = { Text(stringResource(R.string.nickname_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.friend_switch), modifier = Modifier.weight(1f))
                    Switch(checked = friend, onCheckedChange = { friend = it })
                }
                if (error != null) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAdd(address.trim(), nickname.trim(), friend) },
                enabled = address.isNotBlank() && !busy,
            ) {
                Text(stringResource(R.string.add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
