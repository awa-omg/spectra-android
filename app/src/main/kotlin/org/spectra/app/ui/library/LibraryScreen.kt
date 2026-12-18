package org.spectra.app.ui.library

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil3.compose.AsyncImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
import org.spectra.app.ui.EmptyState
import org.spectra.app.ui.PinCard
import org.spectra.app.ui.TextInputDialog

data class LibraryState(
    val tab: Int = 0,
    val query: String = "",
    val images: List<Image> = emptyList(),
    val more: Boolean = false,
    val page: Int = 0,
    val boards: List<Board> = emptyList(),
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val error: String? = null,
)

class LibraryViewModel : ViewModel() {
    private val current = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = current.asStateFlow()
    private var job: Job? = null

    init {
        reload()
        loadBoards()
    }

    fun setTab(tab: Int) {
        current.update { it.copy(tab = tab) }
        if (tab == 1) loadBoards()
    }

    fun setQuery(query: String) {
        current.update { it.copy(query = query) }
        job?.cancel()
        job = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            load(page = 0, append = false)
        }
    }

    fun reload() {
        job?.cancel()
        job = viewModelScope.launch { load(page = 0, append = false) }
    }

    fun loadMore() {
        val s = current.value
        if (!s.more || s.loadingMore || s.loading) return
        viewModelScope.launch { load(page = s.page + 1, append = true) }
    }

    fun loadBoards() {
        viewModelScope.launch {
            try {
                val list = Node.boards().boards
                current.update { it.copy(boards = list) }
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun createBoard(title: String, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val id = Node.createBoard(title, "").id
                loadBoards()
                onCreated(id)
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    private suspend fun load(page: Int, append: Boolean) {
        val s = current.value
        current.update { it.copy(loading = !append && it.images.isEmpty(), loadingMore = append, error = null) }
        try {
            val result = Node.library(s.query.trim(), page)
            current.update {
                it.copy(
                    images = if (append) it.images + result.images else result.images,
                    more = result.more,
                    page = page,
                    loading = false,
                    loadingMore = false,
                )
            }
        } catch (e: Exception) {
            current.update { it.copy(loading = false, loadingMore = false, error = e.message ?: "") }
        }
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 350L
    }
}

private val MIN_TILE = 170.dp
private const val LOAD_AHEAD = 12

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(onOpenImage: (String) -> Unit, onOpenBoard: (String) -> Unit) {
    val vm: LibraryViewModel = viewModel(
        key = "library",
        factory = viewModelFactory { initializer { LibraryViewModel() } },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.reload()
        vm.loadBoards()
    }
    var newBoardOpen by rememberSaveable { mutableStateOf(false) }
    val gridState = rememberLazyStaggeredGridState()
    val nearEnd by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= gridState.layoutInfo.totalItemsCount - LOAD_AHEAD
        }
    }
    LaunchedEffect(nearEnd, state.more, state.tab) {
        if (state.tab == 0 && nearEnd && state.more) vm.loadMore()
    }
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(MIN_TILE),
        state = gridState,
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 16.dp),
        verticalItemSpacing = 14.dp,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = StaggeredGridItemSpan.FullLine) {
            LibraryHeader(
                tab = state.tab,
                query = state.query,
                onTab = vm::setTab,
                onQuery = vm::setQuery,
                onNewBoard = { newBoardOpen = true },
            )
        }
        if (state.tab == 0) {
            items(state.images, key = { it.hash }) { image ->
                LibraryTile(image = image, onClick = { onOpenImage(image.hash) })
            }
            if (!state.loading && state.images.isEmpty()) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    EmptyState(stringResource(R.string.library_empty_title), stringResource(R.string.library_empty_body))
                }
            }
        } else {
            items(state.boards, key = { it.id }) { board ->
                BoardTile(board = board, onClick = { onOpenBoard(board.id) })
            }
            if (state.boards.isEmpty()) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    EmptyState(stringResource(R.string.boards_empty_title), stringResource(R.string.boards_empty_body))
                }
            }
        }
        if (state.loadingMore) {
            item(span = StaggeredGridItemSpan.FullLine) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
    if (newBoardOpen) {
        TextInputDialog(
            title = stringResource(R.string.new_board),
            label = stringResource(R.string.board_title_label),
            initial = "",
            confirmText = stringResource(R.string.create),
            onConfirm = { title ->
                if (title.isNotEmpty()) {
                    newBoardOpen = false
                    vm.createBoard(title) { id -> onOpenBoard(id) }
                }
            },
            onDismiss = { newBoardOpen = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryHeader(
    tab: Int,
    query: String,
    onTab: (Int) -> Unit,
    onQuery: (String) -> Unit,
    onNewBoard: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(top = 8.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.library_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = tab == 0,
                onClick = { onTab(0) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            ) {
                Text(stringResource(R.string.pins_tab))
            }
            SegmentedButton(
                selected = tab == 1,
                onClick = { onTab(1) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            ) {
                Text(stringResource(R.string.boards_tab))
            }
        }
        if (tab == 0) {
            OutlinedTextField(
                value = query,
                onValueChange = onQuery,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = CircleShape,
                placeholder = { Text(stringResource(R.string.search_library)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            )
        } else {
            TextButton(onClick = onNewBoard) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.new_board))
            }
        }
    }
}

@Composable
private fun LibraryTile(image: Image, onClick: () -> Unit) {
    PinCard(
        ref = SpectraRef("preview", "", image.preview),
        placeholder = image.placeholder.takeIf { it.isNotEmpty() }?.let { SpectraRef("placeholder", "", it) },
        width = image.width,
        height = image.height,
        title = image.title,
        caption = image.tags.joinToString(" · "),
        blurred = image.nsfw,
        onClick = onClick,
    )
}

@Composable
private fun BoardTile(board: Board, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            val covers = board.covers
            if (covers.isEmpty()) {
                Icon(
                    Icons.Outlined.Folder,
                    contentDescription = null,
                    modifier = Modifier.align(Alignment.Center).size(40.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (covers.size == 1) {
                AsyncImage(
                    model = SpectraRef("preview", "", covers[0]),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    AsyncImage(
                        model = SpectraRef("preview", "", covers[0]),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(2f).fillMaxHeight(),
                    )
                    Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        for (i in 1..2) {
                            val cover = covers.getOrNull(i)
                            if (cover != null) {
                                AsyncImage(
                                    model = SpectraRef("preview", "", cover),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                )
                            } else {
                                Box(modifier = Modifier.weight(1f).fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
        Text(
            board.title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            pluralStringResource(R.plurals.board_items, board.itemCount, board.itemCount),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
