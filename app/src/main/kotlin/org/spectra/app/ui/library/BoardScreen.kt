package org.spectra.app.ui.library

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.spectra.app.R
import org.spectra.app.core.Board
import org.spectra.app.core.Image
import org.spectra.app.core.Node
import org.spectra.app.core.SpectraRef
import org.spectra.app.ui.BackButton
import org.spectra.app.ui.CenteredProgress
import org.spectra.app.ui.ConfirmDialog
import org.spectra.app.ui.EmptyState
import org.spectra.app.ui.PinCard
import org.spectra.app.ui.SectionTitle
import org.spectra.app.ui.ShareChoice
import org.spectra.app.ui.SurfaceCard

data class BoardState(
    val board: Board? = null,
    val images: List<Image> = emptyList(),
    val error: String? = null,
    val deleted: Boolean = false,
)

class BoardViewModel(private val id: String) : ViewModel() {
    private val current = MutableStateFlow(BoardState())
    val state: StateFlow<BoardState> = current.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            try {
                val page = Node.board(id)
                current.update { it.copy(board = page.board, images = page.images, error = null) }
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun update(title: String, description: String) {
        viewModelScope.launch {
            try {
                Node.updateBoard(id, title, description)
                load()
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun setShare(share: String) {
        viewModelScope.launch {
            try {
                Node.shareBoard(id, share)
                load()
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun delete() {
        viewModelScope.launch {
            try {
                Node.deleteBoard(id)
                current.update { it.copy(deleted = true) }
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }
}

private val MIN_TILE = 170.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardScreen(
    id: String,
    onBack: () -> Unit,
    onOpenImage: (String) -> Unit,
    onUpload: (String) -> Unit,
    onDeleted: () -> Unit,
) {
    val vm: BoardViewModel = viewModel(
        key = "board-$id",
        factory = viewModelFactory { initializer { BoardViewModel(id) } },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.load() }
    var editing by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.deleted) {
        if (state.deleted) onDeleted()
    }
    val board = state.board
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(board?.title.orEmpty(), maxLines = 1) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (board != null) {
                        TextButton(onClick = { editing = true }) { Text(stringResource(R.string.edit_board)) }
                    }
                },
            )
        },
    ) { padding ->
        if (board == null) {
            val error = state.error
            if (error != null) {
                Text(error, modifier = Modifier.padding(padding).padding(20.dp), color = MaterialTheme.colorScheme.error)
            } else {
                CenteredProgress(Modifier.padding(padding))
            }
        } else {
            LazyVerticalStaggeredGrid(
                columns = StaggeredGridCells.Adaptive(MIN_TILE),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 24.dp),
                verticalItemSpacing = 14.dp,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(padding).fillMaxSize(),
            ) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(board.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        if (board.description.isNotBlank()) {
                            Text(board.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            pluralStringResource(R.plurals.board_items, board.itemCount, board.itemCount),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        SurfaceCard {
                            SectionTitle(stringResource(R.string.share_label))
                            ShareChoice(current = board.share, onChange = vm::setShare)
                        }
                        Button(onClick = { onUpload(board.id) }) {
                            Text(stringResource(R.string.upload_here))
                        }
                    }
                }
                if (state.images.isEmpty()) {
                    item(span = StaggeredGridItemSpan.FullLine) {
                        EmptyState(stringResource(R.string.board_empty_title), stringResource(R.string.board_empty_body))
                    }
                }
                items(state.images, key = { it.hash }) { image ->
                    PinCard(
                        ref = SpectraRef("preview", "", image.preview),
                        placeholder = image.placeholder.takeIf { it.isNotEmpty() }?.let { SpectraRef("placeholder", "", it) },
                        width = image.width,
                        height = image.height,
                        title = image.title,
                        caption = image.tags.joinToString(" · "),
                        blurred = image.nsfw,
                        onClick = { onOpenImage(image.hash) },
                    )
                }
                item(span = StaggeredGridItemSpan.FullLine) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text(stringResource(R.string.delete_board), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    if (editing && board != null) {
        BoardEditDialog(
            title = board.title,
            description = board.description,
            onConfirm = { title, description ->
                editing = false
                vm.update(title, description)
            },
            onDismiss = { editing = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.delete_board),
            body = stringResource(R.string.delete_board_body),
            confirmText = stringResource(R.string.delete),
            onConfirm = {
                confirmDelete = false
                vm.delete()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun BoardEditDialog(
    title: String,
    description: String,
    onConfirm: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(title) }
    var text by rememberSaveable { mutableStateOf(description) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_board)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.board_title_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.board_description_label)) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.trim(), text.trim()) },
                enabled = name.isNotBlank(),
            ) {
                Text(stringResource(R.string.save_button))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
