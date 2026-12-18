package org.spectra.app.ui.pin

import android.graphics.BitmapFactory
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.spectra.app.R
import org.spectra.app.core.Board
import org.spectra.app.core.Node
import org.spectra.app.core.PinDetail
import org.spectra.app.core.SpectraErrors
import org.spectra.app.core.SpectraRef
import org.spectra.app.ui.BackButton
import org.spectra.app.ui.CenteredProgress
import org.spectra.app.ui.SectionTitle
import org.spectra.app.ui.SurfaceCard
import org.spectra.app.ui.shareImage
import org.spectra.app.ui.splitTags

class PinViewModel(private val persona: String, private val hash: String) : ViewModel() {
    data class UiState(
        val detail: PinDetail? = null,
        val error: String? = null,
        val title: String = "",
        val tags: String = "",
        val boardId: String = "",
        val newBoard: String = "",
        val saving: Boolean = false,
        val pending: Boolean = false,
        val savedHash: String? = null,
        val message: String? = null,
        val followed: Boolean = false,
    )

    private val current = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = current.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            try {
                val detail = Node.pin(persona, hash)
                current.update {
                    it.copy(
                        detail = detail,
                        error = null,
                        title = detail.card.title,
                        tags = detail.card.tags.joinToString(", "),
                        followed = detail.followed,
                        savedHash = if (detail.card.saved) hash else it.savedHash,
                    )
                }
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun setTitle(value: String) {
        current.update { it.copy(title = value) }
    }

    fun setTags(value: String) {
        current.update { it.copy(tags = value) }
    }

    fun setBoard(id: String) {
        current.update { it.copy(boardId = id, newBoard = "") }
    }

    fun setNewBoard(value: String) {
        current.update { it.copy(newBoard = value, boardId = "") }
    }

    fun save() {
        val s = current.value
        if (s.saving) return
        current.update { it.copy(saving = true, message = null, pending = false) }
        viewModelScope.launch {
            try {
                val result = Node.savePin(
                    persona,
                    hash,
                    s.title.trim(),
                    splitTags(s.tags),
                    s.boardId,
                    s.newBoard.trim(),
                )
                current.update {
                    it.copy(
                        saving = false,
                        pending = result.pending,
                        savedHash = if (result.saved) result.hash else it.savedHash,
                        message = if (result.saved || result.pending) null else SpectraErrors.localize(result.error),
                    )
                }
            } catch (e: Exception) {
                current.update { it.copy(saving = false, message = e.message ?: "") }
            }
        }
    }

    fun toggleFollow() {
        val target = !current.value.followed
        viewModelScope.launch {
            try {
                Node.peerFollow(persona, target)
                current.update { it.copy(followed = target) }
            } catch (e: Exception) {
                current.update { it.copy(message = e.message ?: "") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PinScreen(persona: String, hash: String, onBack: () -> Unit, onOpenImage: (String) -> Unit) {
    val vm: PinViewModel = viewModel(
        key = "pin-$persona-$hash",
        factory = viewModelFactory { initializer { PinViewModel(persona, hash) } },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val detail = state.detail
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (detail != null) {
                        IconButton(onClick = {
                            scope.launch {
                                val bytes = withContext(Dispatchers.IO) {
                                    Node.blob("remote_full", persona, hash)
                                        ?: Node.blob("remote_preview", persona, detail.card.preview)
                                }
                                if (bytes != null) {
                                    shareImage(context, bytes, detail.card.title)
                                } else {
                                    Toast.makeText(context, R.string.share_nothing, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) {
                            Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.share))
                        }
                        TextButton(onClick = vm::toggleFollow) {
                            Text(stringResource(if (state.followed) R.string.following else R.string.follow))
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (detail == null) {
            val error = state.error
            if (error != null) {
                Text(error, modifier = Modifier.padding(padding).padding(20.dp), color = MaterialTheme.colorScheme.error)
            } else {
                CenteredProgress(Modifier.padding(padding))
            }
        } else {
            LazyColumn(
                modifier = Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item { PinImage(persona, hash, detail) }
                item { PinHeader(detail) }
                item {
                    SaveSection(
                        state = state,
                        boards = detail.boards,
                        onTitle = vm::setTitle,
                        onTags = vm::setTags,
                        onBoard = vm::setBoard,
                        onNewBoard = vm::setNewBoard,
                        onSave = vm::save,
                        onOpenCopy = { onOpenImage(hash) },
                    )
                }
                item { PinDetails(detail) }
            }
        }
    }
}

@Composable
private fun PinImage(persona: String, hash: String, detail: PinDetail) {
    val card = detail.card
    var full by rememberSaveable(persona, hash) { mutableStateOf(false) }
    var revealed by rememberSaveable(persona, hash) { mutableStateOf(false) }
    val ratio = if (card.width > 0 && card.height > 0) card.width.toFloat() / card.height.toFloat() else 0.8f
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(ratio.coerceIn(0.5f, 2f))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (card.nsfw && !revealed) {
                TextButton(onClick = { revealed = true }) {
                    Text(stringResource(R.string.sensitive_tap))
                }
            } else if (full) {
                FullSizeImage(persona, hash, card.title)
            } else {
                AsyncImage(
                    model = SpectraRef("remote_preview", persona, card.preview),
                    contentDescription = card.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        TextButton(onClick = { full = !full }, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(stringResource(if (full) R.string.show_preview else R.string.view_full))
        }
    }
}

private sealed interface FullState {
    data object Loading : FullState
    class Ready(val bitmap: ImageBitmap) : FullState
    data object Failed : FullState
}

@Composable
private fun BoxScope.FullSizeImage(persona: String, hash: String, title: String) {
    var attempt by remember(persona, hash) { mutableIntStateOf(0) }
    val state by produceState<FullState>(FullState.Loading, persona, hash, attempt) {
        value = FullState.Loading
        value = withContext(Dispatchers.IO) {
            val bytes = Node.blob("remote_full", persona, hash)
            val bitmap = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            if (bitmap != null) FullState.Ready(bitmap.asImageBitmap()) else FullState.Failed
        }
    }
    when (val current = state) {
        is FullState.Ready -> Image(
            bitmap = current.bitmap,
            contentDescription = title,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        FullState.Loading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        FullState.Failed -> Column(
            modifier = Modifier.align(Alignment.Center).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.full_size_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            TextButton(onClick = { attempt++ }) {
                Text(stringResource(R.string.retry))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PinHeader(detail: PinDetail) {
    val card = detail.card
    Column(modifier = Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            card.title.ifBlank { stringResource(R.string.untitled) },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        val from = stringResource(R.string.pin_from, card.author)
        Text(
            if (card.board.isNotBlank()) "$from · ${card.board}" else from,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (card.tags.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                card.tags.forEach { tag ->
                    AssistChip(onClick = {}, label = { Text("#$tag") })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SaveSection(
    state: PinViewModel.UiState,
    boards: List<Board>,
    onTitle: (String) -> Unit,
    onTags: (String) -> Unit,
    onBoard: (String) -> Unit,
    onNewBoard: (String) -> Unit,
    onSave: () -> Unit,
    onOpenCopy: () -> Unit,
) {
    SurfaceCard(modifier = Modifier.padding(horizontal = 16.dp)) {
        if (state.savedHash != null) {
            Text(
                stringResource(R.string.in_library),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.tertiary,
            )
            Button(onClick = onOpenCopy) { Text(stringResource(R.string.open_copy)) }
        } else {
            Text(stringResource(R.string.save_to_library), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = state.title,
                onValueChange = onTitle,
                label = { Text(stringResource(R.string.field_title)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.tags,
                onValueChange = onTags,
                label = { Text(stringResource(R.string.field_tags)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            SectionTitle(stringResource(R.string.board_label))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = state.boardId.isEmpty() && state.newBoard.isEmpty(),
                    onClick = { onBoard("") },
                    label = { Text(stringResource(R.string.no_board)) },
                )
                boards.forEach { board ->
                    FilterChip(
                        selected = state.boardId == board.id,
                        onClick = { onBoard(board.id) },
                        label = { Text(board.title) },
                    )
                }
            }
            OutlinedTextField(
                value = state.newBoard,
                onValueChange = onNewBoard,
                label = { Text(stringResource(R.string.new_board_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = onSave, enabled = !state.saving, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (state.saving) R.string.saving else R.string.save_button))
            }
            if (state.pending) {
                Text(stringResource(R.string.still_downloading), style = MaterialTheme.typography.bodySmall)
            }
            val message = state.message
            if (message != null) {
                Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun PinDetails(detail: PinDetail) {
    val context = LocalContext.current
    SurfaceCard(modifier = Modifier.padding(horizontal = 16.dp)) {
        SectionTitle(stringResource(R.string.details_title))
        Text(
            stringResource(R.string.detail_size, Formatter.formatShortFileSize(context, detail.size)),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(R.string.detail_fingerprint, detail.fingerprint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
