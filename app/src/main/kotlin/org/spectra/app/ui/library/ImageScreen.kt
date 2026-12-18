package org.spectra.app.ui.library

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil3.compose.AsyncImage
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.spectra.app.R
import org.spectra.app.core.BoardRef
import org.spectra.app.core.Image
import org.spectra.app.core.Node
import org.spectra.app.core.SpectraRef
import org.spectra.app.ui.BackButton
import org.spectra.app.ui.CenteredProgress
import org.spectra.app.ui.ConfirmDialog
import org.spectra.app.ui.SectionTitle
import org.spectra.app.ui.ShareChoice
import org.spectra.app.ui.SurfaceCard
import org.spectra.app.ui.SwitchRow
import org.spectra.app.ui.shareImage
import org.spectra.app.ui.splitTags

class ImageViewModel(private val hash: String) : ViewModel() {
    data class UiState(
        val image: Image? = null,
        val boards: List<BoardRef> = emptyList(),
        val title: String = "",
        val note: String = "",
        val tags: String = "",
        val newBoard: String = "",
        val saved: Boolean = false,
        val error: String? = null,
        val deleted: Boolean = false,
    )

    private val current = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = current.asStateFlow()

    init {
        load()
    }

    private fun edit(block: (UiState) -> UiState) {
        current.update { block(it).copy(saved = false) }
    }

    fun setTitle(value: String) = edit { it.copy(title = value) }

    fun setNote(value: String) = edit { it.copy(note = value) }

    fun setTags(value: String) = edit { it.copy(tags = value) }

    fun setNewBoard(value: String) = edit { it.copy(newBoard = value) }

    fun load() {
        viewModelScope.launch {
            try {
                val detail = Node.image(hash)
                current.update {
                    it.copy(
                        image = detail.image,
                        boards = detail.boards,
                        title = detail.image.title,
                        note = detail.image.note,
                        tags = detail.image.tags.joinToString(", "),
                        error = null,
                    )
                }
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun save() {
        val s = current.value
        viewModelScope.launch {
            try {
                Node.updateImage(hash, s.title.trim(), s.note.trim(), s.tags)
                load()
                current.update { it.copy(saved = true, error = null) }
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun setShare(share: String) {
        viewModelScope.launch {
            try {
                Node.shareImage(hash, share)
                load()
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun toggleBoard(board: BoardRef) {
        viewModelScope.launch {
            try {
                Node.imageBoard(hash, board.id, "", board.pinned)
                load()
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun addBoard() {
        val name = current.value.newBoard.trim()
        if (name.isEmpty()) return
        viewModelScope.launch {
            try {
                Node.imageBoard(hash, "", name, false)
                current.update { it.copy(newBoard = "") }
                load()
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun setNsfw(on: Boolean) {
        viewModelScope.launch {
            try {
                Node.setNsfw(hash, on)
                load()
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun delete() {
        viewModelScope.launch {
            try {
                Node.deleteImage(hash)
                current.update { it.copy(deleted = true) }
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageScreen(hash: String, onBack: () -> Unit, onDeleted: () -> Unit) {
    val vm: ImageViewModel = viewModel(
        key = "image-$hash",
        factory = viewModelFactory { initializer { ImageViewModel(hash) } },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.deleted) {
        if (state.deleted) onDeleted()
    }
    val image = state.image
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (image != null) {
                        IconButton(onClick = {
                            scope.launch {
                                val bytes = withContext(Dispatchers.IO) { Node.blob("blob", "", image.hash) }
                                if (bytes != null) {
                                    shareImage(context, bytes, image.title.ifBlank { image.originalName })
                                } else {
                                    Toast.makeText(context, R.string.share_nothing, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) {
                            Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.share))
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (image == null) {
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
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item { ImageBlock(image) }
                item {
                    SurfaceCard(modifier = Modifier.padding(horizontal = 16.dp)) {
                        OutlinedTextField(
                            value = state.title,
                            onValueChange = vm::setTitle,
                            label = { Text(stringResource(R.string.field_title)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = state.note,
                            onValueChange = vm::setNote,
                            label = { Text(stringResource(R.string.note_label)) },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = state.tags,
                            onValueChange = vm::setTags,
                            label = { Text(stringResource(R.string.field_tags)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(onClick = vm::save, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.save_button))
                        }
                        if (state.saved) {
                            Text(
                                stringResource(R.string.saved_ok),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }
                }
                item {
                    BoardsCard(
                        boards = state.boards,
                        newBoard = state.newBoard,
                        onToggle = vm::toggleBoard,
                        onNewBoard = vm::setNewBoard,
                        onAdd = vm::addBoard,
                    )
                }
                item {
                    SurfaceCard(modifier = Modifier.padding(horizontal = 16.dp)) {
                        SectionTitle(stringResource(R.string.share_label))
                        ShareChoice(current = image.share, onChange = vm::setShare)
                        SwitchRow(
                            label = stringResource(R.string.nsfw_switch),
                            checked = image.nsfw,
                            onChange = vm::setNsfw,
                        )
                    }
                }
                item { DetailsCard(image) }
                item {
                    TextButton(onClick = { confirmDelete = true }, modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text(stringResource(R.string.delete_image), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.delete_image),
            body = stringResource(R.string.delete_image_body),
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
private fun ImageBlock(image: Image) {
    val ratio = if (image.width > 0 && image.height > 0) image.width.toFloat() / image.height.toFloat() else 0.8f
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(ratio.coerceIn(0.5f, 2f))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        AsyncImage(
            model = SpectraRef("blob", "", image.hash),
            contentDescription = image.title,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoardsCard(
    boards: List<BoardRef>,
    newBoard: String,
    onToggle: (BoardRef) -> Unit,
    onNewBoard: (String) -> Unit,
    onAdd: () -> Unit,
) {
    SurfaceCard(modifier = Modifier.padding(horizontal = 16.dp)) {
        SectionTitle(stringResource(R.string.boards_section))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            boards.forEach { board ->
                FilterChip(
                    selected = board.pinned,
                    onClick = { onToggle(board) },
                    label = { Text(board.title) },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = newBoard,
                onValueChange = onNewBoard,
                label = { Text(stringResource(R.string.new_board_name)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onAdd, enabled = newBoard.isNotBlank()) {
                Text(stringResource(R.string.add))
            }
        }
    }
}

@Composable
private fun DetailsCard(image: Image) {
    val context = LocalContext.current
    val added = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(image.addedAt * 1000L))
    SurfaceCard(modifier = Modifier.padding(horizontal = 16.dp)) {
        SectionTitle(stringResource(R.string.details_title))
        Text(
            stringResource(R.string.dimensions_format, image.width, image.height),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(R.string.detail_size, Formatter.formatShortFileSize(context, image.size)),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(R.string.added_on, added),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(if (image.stripped) R.string.metadata_removed else R.string.metadata_kept),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
