package org.spectra.app.ui.discover

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.spectra.app.R
import org.spectra.app.core.Card
import org.spectra.app.core.Node
import org.spectra.app.core.SpectraRef
import org.spectra.app.core.Status
import org.spectra.app.core.Taste
import org.spectra.app.ui.CenteredProgress
import org.spectra.app.ui.EmptyState
import org.spectra.app.ui.LinkStatus
import org.spectra.app.ui.PinCard
import org.spectra.app.ui.SpectraLogo

data class DiscoverState(
    val query: String = "",
    val sort: String = "mixed",
    val pins: List<Card> = emptyList(),
    val suggestions: List<Card> = emptyList(),
    val taste: Taste? = null,
    val seed: Long? = null,
    val page: Int = 0,
    val more: Boolean = false,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val refreshing: Boolean = false,
    val hidden: Int = 0,
    val follows: Int = 0,
    val error: String? = null,
)

class DiscoverViewModel(private val following: Boolean) : ViewModel() {
    private val current = MutableStateFlow(DiscoverState())
    val state: StateFlow<DiscoverState> = current.asStateFlow()
    private var job: Job? = null

    init {
        reload()
    }

    fun setQuery(query: String) {
        current.update { it.copy(query = query) }
        job?.cancel()
        job = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            load(page = 0, append = false)
        }
    }

    fun setSort(sort: String) {
        current.update { it.copy(sort = sort) }
        reload()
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

    fun refresh() {
        viewModelScope.launch {
            current.update { it.copy(refreshing = true) }
            runCatching { Node.feedRefresh() }
            delay(REFRESH_WAIT_MS)
            load(page = 0, append = false)
            current.update { it.copy(refreshing = false) }
        }
    }

    private suspend fun load(page: Int, append: Boolean) {
        val s = current.value
        current.update { it.copy(loading = !append && it.pins.isEmpty(), loadingMore = append, error = null) }
        try {
            val feed = Node.feed(following, s.query.trim(), s.sort, if (append) s.seed else null, page)
            current.update {
                val combined = if (append) it.pins + it.suggestions + feed.items else feed.items
                it.copy(
                    pins = combined.filterNot { card -> card.suggestion },
                    suggestions = combined.filter { card -> card.suggestion },
                    taste = feed.taste,
                    seed = feed.seed,
                    page = feed.page,
                    more = feed.more,
                    hidden = feed.hidden,
                    follows = feed.follows,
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
        const val REFRESH_WAIT_MS = 3_000L
    }
}

private val SORTS = listOf(
    "mixed" to R.string.sort_mixed,
    "newest" to R.string.sort_newest,
    "oldest" to R.string.sort_oldest,
    "relevance" to R.string.sort_relevance,
)

private val MIN_TILE = 170.dp
private const val LOAD_AHEAD = 12

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(status: Status, onOpenPin: (String, String) -> Unit) {
    var following by rememberSaveable { mutableStateOf(false) }
    val vm: DiscoverViewModel = viewModel(
        key = "discover-$following",
        factory = viewModelFactory { initializer { DiscoverViewModel(following) } },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val gridState = rememberLazyStaggeredGridState()
    val nearEnd by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= gridState.layoutInfo.totalItemsCount - LOAD_AHEAD
        }
    }
    LaunchedEffect(nearEnd, state.more) {
        if (nearEnd && state.more) vm.loadMore()
    }
    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = vm::refresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Adaptive(MIN_TILE),
            state = gridState,
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 16.dp),
            verticalItemSpacing = 14.dp,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(span = StaggeredGridItemSpan.FullLine) {
                DiscoverHeader(
                    status = status,
                    following = following,
                    followCount = state.follows,
                    query = state.query,
                    sort = state.sort,
                    taste = state.taste,
                    hidden = state.hidden,
                    onFollowing = { following = it },
                    onQuery = vm::setQuery,
                    onSort = vm::setSort,
                )
            }
            if (state.error != null) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    Text(state.error ?: "", color = MaterialTheme.colorScheme.error)
                }
            }
            items(state.pins, key = { "${it.persona}:${it.hash}" }) { card ->
                DiscoverTile(card = card, onOpen = { onOpenPin(card.persona, card.hash) })
            }
            if (state.suggestions.isNotEmpty()) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    Column(modifier = Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.suggestions_title), style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.suggestions_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(state.suggestions, key = { "s:${it.persona}:${it.hash}" }) { card ->
                    DiscoverTile(card = card, onOpen = { onOpenPin(card.persona, card.hash) })
                }
            }
            if (state.loading && state.pins.isEmpty()) {
                item(span = StaggeredGridItemSpan.FullLine) { CenteredProgress() }
            }
            if (state.loadingMore) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            if (!state.loading && state.pins.isEmpty() && state.suggestions.isEmpty() && state.error == null) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    DiscoverEmpty(following = following, followCount = state.follows, online = status.link == "online")
                }
            }
        }
    }
}

@Composable
private fun DiscoverTile(card: Card, onOpen: () -> Unit) {
    PinCard(
        ref = SpectraRef("remote_preview", card.persona, card.preview),
        placeholder = card.placeholder.takeIf { it.isNotEmpty() }?.let { SpectraRef("placeholder", "", it) },
        width = card.width,
        height = card.height,
        title = card.title,
        caption = card.author,
        blurred = card.nsfw,
        onClick = onOpen,
    )
}

@Composable
private fun DiscoverEmpty(following: Boolean, followCount: Int, online: Boolean) {
    when {
        following && followCount == 0 -> EmptyState(stringResource(R.string.following_empty_title), stringResource(R.string.following_empty_body))
        following -> EmptyState(stringResource(R.string.following_waiting_title), stringResource(R.string.discover_empty_body))
        !online -> EmptyState(stringResource(R.string.discover_offline_title), stringResource(R.string.discover_offline_body))
        else -> EmptyState(stringResource(R.string.discover_empty_title), stringResource(R.string.discover_empty_body))
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun DiscoverHeader(
    status: Status,
    following: Boolean,
    followCount: Int,
    query: String,
    sort: String,
    taste: Taste?,
    hidden: Int,
    onFollowing: (Boolean) -> Unit,
    onQuery: (String) -> Unit,
    onSort: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(top = 8.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SpectraLogo(30.dp)
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.weight(1f))
            LinkStatus(status)
        }
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = CircleShape,
            placeholder = { Text(stringResource(R.string.search_pins)) },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onQuery(query) }),
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = !following,
                onClick = { onFollowing(false) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            ) {
                Text(stringResource(R.string.discover_tab))
            }
            SegmentedButton(
                selected = following,
                onClick = { onFollowing(true) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            ) {
                Text(
                    if (followCount > 0) stringResource(R.string.following_tab_count, followCount)
                    else stringResource(R.string.following_tab),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SORTS.forEach { (key, label) ->
                FilterChip(
                    selected = sort == key,
                    onClick = { onSort(key) },
                    label = { Text(stringResource(label)) },
                )
            }
        }
        if (sort == "relevance" && taste != null && taste.top.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(R.string.taste_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    taste.top.forEach { tag ->
                        AssistChip(onClick = { onQuery(tag) }, label = { Text("#$tag") })
                    }
                }
            }
        }
        if (hidden > 0) {
            Text(
                pluralStringResource(R.plurals.hidden_pins, hidden, hidden),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
