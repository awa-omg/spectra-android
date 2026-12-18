package org.spectra.app.ui.upload

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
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
import org.spectra.app.ui.BackButton
import org.spectra.app.ui.SectionTitle
import org.spectra.app.ui.SurfaceCard

enum class ImportOutcome { ADDED, ALREADY, FAILED }

data class ImportLine(val name: String, val outcome: ImportOutcome, val error: String = "")

data class UploadState(
    val uris: List<Uri> = emptyList(),
    val tags: String = "",
    val boardId: String = "",
    val boards: List<Board> = emptyList(),
    val stripMetadata: Boolean = true,
    val running: Boolean = false,
    val done: Int = 0,
    val results: List<ImportLine> = emptyList(),
    val error: String? = null,
)

class UploadViewModel(initialBoard: String) : ViewModel() {
    private val current = MutableStateFlow(UploadState(boardId = initialBoard))
    val state: StateFlow<UploadState> = current.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val settings = Node.settings()
                val boards = Node.boards().boards
                current.update { it.copy(stripMetadata = settings.stripMetadata, boards = boards) }
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun addUris(uris: List<Uri>) {
        current.update { it.copy(uris = (it.uris + uris).distinct().take(MAX_FILES)) }
    }

    fun removeUri(uri: Uri) {
        current.update { it.copy(uris = it.uris - uri) }
    }

    fun setTags(value: String) {
        current.update { it.copy(tags = value) }
    }

    fun setBoard(id: String) {
        current.update { it.copy(boardId = id) }
    }

    fun start(resolver: ContentResolver) {
        val s = current.value
        if (s.running || s.uris.isEmpty()) return
        current.update { it.copy(running = true, done = 0, results = emptyList(), error = null) }
        viewModelScope.launch {
            for (uri in s.uris) {
                val name = displayName(resolver, uri)
                val line = try {
                    val bytes = withContext(Dispatchers.IO) {
                        resolver.openInputStream(uri)?.use { it.readBytes() }
                    } ?: throw IllegalStateException("unreadable")
                    val result = Node.importImage(name, s.tags, s.boardId, bytes)
                    ImportLine(name, if (result.added) ImportOutcome.ADDED else ImportOutcome.ALREADY)
                } catch (e: Exception) {
                    ImportLine(name, ImportOutcome.FAILED, e.message ?: "")
                }
                current.update { it.copy(done = it.done + 1, results = it.results + line) }
            }
            current.update { it.copy(running = false, uris = emptyList()) }
        }
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: uri.lastPathSegment.orEmpty()

    private companion object {
        const val MAX_FILES = 200
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun UploadScreen(board: String, onBack: () -> Unit) {
    val vm: UploadViewModel = viewModel(
        key = "upload-$board",
        factory = viewModelFactory { initializer { UploadViewModel(board) } },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK),
    ) { uris ->
        if (uris.isNotEmpty()) vm.addUris(uris)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.upload_title)) },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        enabled = !state.running,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.choose_photos))
                    }
                    Text(
                        stringResource(R.string.pick_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state.uris.isNotEmpty()) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.uris.forEach { uri ->
                            item(key = uri.toString()) {
                                Box(
                                    modifier = Modifier
                                        .size(96.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable(enabled = !state.running) { vm.removeUri(uri) },
                                ) {
                                    AsyncImage(
                                        model = uri,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item {
                SurfaceCard {
                    OutlinedTextField(
                        value = state.tags,
                        onValueChange = vm::setTags,
                        label = { Text(stringResource(R.string.field_tags_all)) },
                        singleLine = true,
                        enabled = !state.running,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SectionTitle(stringResource(R.string.board_label))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = state.boardId.isEmpty(),
                            onClick = { vm.setBoard("") },
                            label = { Text(stringResource(R.string.no_board)) },
                        )
                        state.boards.forEach { option ->
                            FilterChip(
                                selected = state.boardId == option.id,
                                onClick = { vm.setBoard(option.id) },
                                label = { Text(option.title) },
                            )
                        }
                    }
                    Text(
                        stringResource(if (state.stripMetadata) R.string.strip_on else R.string.strip_off),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state.uris.isNotEmpty()) {
                item {
                    Button(
                        onClick = { vm.start(context.contentResolver) },
                        enabled = !state.running,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(pluralStringResource(R.plurals.upload_count, state.uris.size, state.uris.size))
                    }
                }
            }
            if (state.running) {
                item {
                    val total = state.uris.size + state.done
                    val fraction = if (total == 0) 0f else state.done.toFloat() / total.toFloat()
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        Text(
                            stringResource(R.string.upload_progress, state.done, total),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            state.results.forEach { line ->
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(line.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        Text(
                            when (line.outcome) {
                                ImportOutcome.ADDED -> stringResource(R.string.upload_added)
                                ImportOutcome.ALREADY -> stringResource(R.string.upload_already)
                                ImportOutcome.FAILED -> stringResource(R.string.upload_failed, line.error)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (line.outcome == ImportOutcome.FAILED) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (!state.running && state.results.isNotEmpty()) {
                item {
                    OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.upload_done))
                    }
                }
            }
            val message = state.error
            if (message != null) {
                item {
                    Text(message, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

private const val MAX_PICK = 50
