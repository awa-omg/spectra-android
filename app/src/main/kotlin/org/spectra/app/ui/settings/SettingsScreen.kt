package org.spectra.app.ui.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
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
import org.spectra.app.BuildConfig
import org.spectra.app.R
import org.spectra.app.core.Node
import org.spectra.app.core.Settings
import org.spectra.app.core.Status
import org.spectra.app.core.args
import org.spectra.app.ui.BackButton
import org.spectra.app.ui.CenteredProgress
import org.spectra.app.ui.LinkStatus
import org.spectra.app.ui.SpectraLogo
import org.spectra.app.ui.SwitchRow
import org.spectra.app.ui.theme.Accent
import org.spectra.app.ui.theme.Appearance
import org.spectra.app.ui.theme.ThemeMode

data class SettingsState(
    val settings: Settings? = null,
    val error: String? = null,
    val saved: Boolean = false,
)

class SettingsViewModel : ViewModel() {
    private val current = MutableStateFlow(SettingsState())
    val state: StateFlow<SettingsState> = current.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            try {
                val settings = Node.settings()
                current.update { it.copy(settings = settings, error = null) }
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun change(vararg pairs: Pair<String, Any?>) {
        viewModelScope.launch {
            try {
                val settings = Node.saveSettings(args(*pairs))
                current.update { it.copy(settings = settings, error = null, saved = true) }
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "", saved = false) }
            }
        }
    }

    fun lock(onDone: () -> Unit) {
        viewModelScope.launch {
            try {
                Node.lock()
                onDone()
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun protect(passphrase: String, onDone: () -> Unit) {
        viewModelScope.launch {
            try {
                Node.protect(passphrase)
                load()
                onDone()
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }

    fun changePassphrase(old: String, passphrase: String, onDone: () -> Unit) {
        viewModelScope.launch {
            try {
                Node.changePassphrase(old, passphrase)
                load()
                onDone()
            } catch (e: Exception) {
                current.update { it.copy(error = e.message ?: "") }
            }
        }
    }
}

private enum class Section { APPEARANCE, CONNECTION, PRIVACY, DISCOVERY, NOTIFICATIONS, KEYS, ABOUT, LICENSES }

private const val MIN_PASSPHRASE = 10

private val HOPS = listOf(3 to "3", 2 to "2", 1 to "1")
private val TIMESTAMPS = listOf(
    "hour" to R.string.timestamp_hour,
    "day" to R.string.timestamp_day,
    "exact" to R.string.timestamp_exact,
)
private val NSFW_MODES = listOf(
    "blur" to R.string.nsfw_blur,
    "hide" to R.string.nsfw_hide,
    "show" to R.string.nsfw_show,
)

@Composable
fun SettingsScreen(status: Status, onChanged: () -> Unit) {
    val vm: SettingsViewModel = viewModel(
        key = "settings",
        factory = viewModelFactory { initializer { SettingsViewModel() } },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val settings = state.settings
    var section by rememberSaveable { mutableStateOf<Section?>(null) }
    BackHandler(enabled = section != null) { section = if (section == Section.LICENSES) Section.ABOUT else null }
    if (settings == null) {
        val error = state.error
        if (error != null) {
            Text(error, modifier = Modifier.padding(20.dp), color = MaterialTheme.colorScheme.error)
        } else {
            CenteredProgress()
        }
        return
    }
    val back: () -> Unit = { section = null }
    when (section) {
        null -> SettingsHome(status = status, settings = settings, onOpen = { section = it })
        Section.APPEARANCE -> AppearancePage(onBack = back)
        Section.CONNECTION -> ConnectionPage(status = status, settings = settings, vm = vm, onBack = back)
        Section.PRIVACY -> PrivacyPage(settings = settings, vm = vm, onBack = back)
        Section.DISCOVERY -> DiscoveryPage(settings = settings, vm = vm, onBack = back)
        Section.NOTIFICATIONS -> NotificationsPage(onBack = back)
        Section.KEYS -> KeysPage(settings = settings, vm = vm, onLock = { vm.lock(onChanged) }, onBack = back)
        Section.ABOUT -> AboutPage(onBack = back, onLicenses = { section = Section.LICENSES })
        Section.LICENSES -> LicensesPage(onBack = { section = Section.ABOUT })
    }
}

@Composable
private fun SettingsHome(status: Status, settings: Settings, onOpen: (Section) -> Unit) {
    val mode by Appearance.themeMode.collectAsState()
    val accent by Appearance.accentColor.collectAsState()
    val dynamic by Appearance.dynamicColor.collectAsState()
    val dynamicOn = dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val appearance = if (dynamicOn) {
        stringResource(R.string.appearance_dynamic_value)
    } else {
        stringResource(R.string.appearance_value, stringResource(themeLabel(mode)), stringResource(accentLabel(accent)))
    }
    val strip = stringResource(if (settings.stripMetadata) R.string.privacy_strip_on else R.string.privacy_strip_off)
    val timestamp = stringResource(timestampLabel(settings.timestampPrecision))
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { SettingsHeader(status) }
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(vertical = 6.dp),
            ) {
                SectionRow(
                    icon = Icons.Outlined.Palette,
                    title = R.string.section_appearance,
                    value = appearance,
                    onClick = { onOpen(Section.APPEARANCE) },
                )
                SectionRow(
                    icon = Icons.Outlined.Public,
                    title = R.string.section_i2p,
                    value = stringResource(
                        R.string.conn_value,
                        settings.samAddress,
                        pluralStringResource(R.plurals.hop_count, settings.tunnelHops, settings.tunnelHops),
                    ),
                    onClick = { onOpen(Section.CONNECTION) },
                )
                SectionRow(
                    icon = Icons.Outlined.Shield,
                    title = R.string.section_privacy,
                    value = stringResource(R.string.privacy_value, strip, timestamp),
                    onClick = { onOpen(Section.PRIVACY) },
                )
                SectionRow(
                    icon = Icons.Outlined.Explore,
                    title = R.string.section_discovery,
                    value = stringResource(R.string.discovery_value, stringResource(nsfwLabel(settings.nsfwMode))),
                    onClick = { onOpen(Section.DISCOVERY) },
                )
                SectionRow(
                    icon = Icons.Outlined.Notifications,
                    title = R.string.section_notifications,
                    value = stringResource(R.string.notif_value),
                    onClick = { onOpen(Section.NOTIFICATIONS) },
                )
                SectionRow(
                    icon = Icons.Outlined.VpnKey,
                    title = R.string.section_keys,
                    value = stringResource(if (settings.protectedKeys) R.string.keys_protected else R.string.keys_unprotected),
                    onClick = { onOpen(Section.KEYS) },
                )
                SectionRow(
                    icon = Icons.Outlined.Info,
                    title = R.string.section_about,
                    value = stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                    onClick = { onOpen(Section.ABOUT) },
                )
            }
        }
    }
}

@Composable
private fun SettingsHeader(status: Status) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        LinkStatus(status)
    }
}

@Composable
private fun SectionRow(icon: ImageVector, title: Int, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(
                value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
        )
    }
}

@Composable
internal fun SettingsPage(title: Int, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    SettingsPage(stringResource(title), onBack, content)
}

@Composable
internal fun SettingsPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackButton(onBack)
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            content = content,
        )
    }
}

@Composable
internal fun SettingsGroup(
    title: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
        if (footer != null) {
            Text(
                footer,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun <T> SegmentedChoice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = selected == value,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearancePage(onBack: () -> Unit) {
    val mode by Appearance.themeMode.collectAsState()
    val accent by Appearance.accentColor.collectAsState()
    val dynamic by Appearance.dynamicColor.collectAsState()
    SettingsPage(R.string.section_appearance, onBack) {
        SettingsGroup(title = stringResource(R.string.theme_title)) {
            SegmentedChoice(
                options = ThemeMode.entries.map { it to stringResource(themeLabel(it)) },
                selected = mode,
                onSelect = { Appearance.setMode(it) },
            )
        }
        SettingsGroup(title = stringResource(R.string.accent_title)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SwitchRow(
                    label = stringResource(R.string.dynamic_switch),
                    checked = dynamic,
                    onChange = { Appearance.setDynamic(it) },
                    help = stringResource(R.string.dynamic_help),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Accent.entries.forEach { option ->
                    AccentSwatch(
                        color = option.seed,
                        label = stringResource(accentLabel(option)),
                        selected = !dynamic && option == accent,
                        enabled = !dynamic,
                        onClick = { Appearance.setAccent(option) },
                    )
                }
            }
        }
        SettingsGroup(title = stringResource(R.string.preview_title)) {
            Text(stringResource(R.string.preview_body), style = MaterialTheme.typography.bodyMedium)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = {}) { Text(stringResource(R.string.preview_button)) }
                FilterChip(
                    selected = true,
                    onClick = {},
                    label = { Text(stringResource(R.string.preview_chip)) },
                )
            }
        }
    }
}

@Composable
private fun AccentSwatch(color: Color, label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(72.dp)
            .clickable(enabled = enabled, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .alpha(if (enabled) 1f else 0.4f)
                .clip(CircleShape)
                .background(color)
                .border(if (selected) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(Icons.Outlined.Check, contentDescription = null, tint = Color.White)
            }
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ConnectionPage(status: Status, settings: Settings, vm: SettingsViewModel, onBack: () -> Unit) {
    var sam by rememberSaveable(settings.samAddress) { mutableStateOf(settings.samAddress) }
    SettingsPage(R.string.section_i2p, onBack) {
        SettingsGroup(title = stringResource(R.string.section_status)) {
            LinkStatus(status)
            Text(
                stringResource(R.string.sam_status, settings.samAddress),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SettingsGroup(footer = stringResource(R.string.sam_help)) {
            OutlinedTextField(
                value = sam,
                onValueChange = { sam = it },
                label = { Text(stringResource(R.string.sam_label)) },
                singleLine = true,
                enabled = !settings.samPinned,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { vm.change("samAddress" to sam.trim()) },
                enabled = !settings.samPinned && sam.isNotBlank() && sam.trim() != settings.samAddress,
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(stringResource(R.string.save_button))
            }
        }
        SettingsGroup(title = stringResource(R.string.hops_label), footer = stringResource(R.string.hops_help)) {
            SegmentedChoice(
                options = HOPS,
                selected = settings.tunnelHops,
                onSelect = { vm.change("tunnelHops" to it) },
            )
        }
    }
}

@Composable
private fun PrivacyPage(settings: Settings, vm: SettingsViewModel, onBack: () -> Unit) {
    var name by rememberSaveable(settings.displayName) { mutableStateOf(settings.displayName) }
    SettingsPage(R.string.section_privacy, onBack) {
        SettingsGroup {
            SwitchRow(
                label = stringResource(R.string.strip_switch),
                checked = settings.stripMetadata,
                onChange = { vm.change("stripMetadata" to it) },
                help = stringResource(R.string.strip_help),
            )
        }
        SettingsGroup(title = stringResource(R.string.timestamps_label), footer = stringResource(R.string.timestamps_help)) {
            SegmentedChoice(
                options = TIMESTAMPS.map { it.first to stringResource(it.second) },
                selected = settings.timestampPrecision,
                onSelect = { vm.change("timestampPrecision" to it) },
            )
        }
        SettingsGroup(title = stringResource(R.string.section_introductions)) {
            SwitchRow(
                label = stringResource(R.string.announce_switch),
                checked = settings.announceMe,
                onChange = { vm.change("announceMe" to it) },
                help = stringResource(R.string.announce_help),
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.display_name_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { vm.change("displayName" to name.trim()) },
                enabled = name.trim() != settings.displayName,
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(stringResource(R.string.save_button))
            }
        }
    }
}

@Composable
private fun DiscoveryPage(settings: Settings, vm: SettingsViewModel, onBack: () -> Unit) {
    var tags by rememberSaveable(settings.nsfwTags) { mutableStateOf(settings.nsfwTags) }
    SettingsPage(R.string.section_discovery, onBack) {
        SettingsGroup(footer = stringResource(R.string.discover_auto_help)) {
            SwitchRow(
                label = stringResource(R.string.discover_auto_switch),
                checked = settings.discoverAuto,
                onChange = { vm.change("discoverAuto" to it) },
            )
        }
        SettingsGroup(title = stringResource(R.string.nsfw_mode_label), footer = stringResource(R.string.nsfw_mode_help)) {
            SegmentedChoice(
                options = NSFW_MODES.map { it.first to stringResource(it.second) },
                selected = settings.nsfwMode,
                onSelect = { vm.change("nsfwMode" to it) },
            )
            OutlinedTextField(
                value = tags,
                onValueChange = { tags = it },
                label = { Text(stringResource(R.string.nsfw_tags_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { vm.change("nsfwTags" to tags) },
                enabled = tags != settings.nsfwTags,
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(stringResource(R.string.save_button))
            }
        }
        SettingsGroup(footer = stringResource(R.string.share_nsfw_help)) {
            SwitchRow(
                label = stringResource(R.string.share_nsfw_switch),
                checked = settings.shareNsfwList,
                onChange = { vm.change("shareNsfwList" to it) },
            )
        }
    }
}

@Composable
private fun NotificationsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    SettingsPage(R.string.section_notifications, onBack) {
        SettingsGroup(footer = stringResource(R.string.notif_body)) {
            Button(
                onClick = {
                    val intent = Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName)
                    context.startActivity(intent)
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.notif_open))
            }
        }
    }
}

@Composable
private fun KeysPage(settings: Settings, vm: SettingsViewModel, onLock: () -> Unit, onBack: () -> Unit) {
    var passDialog by rememberSaveable { mutableStateOf<String?>(null) }
    SettingsPage(R.string.section_keys, onBack) {
        SettingsGroup(footer = stringResource(if (settings.protectedKeys) R.string.keys_protected else R.string.keys_unprotected)) {
            if (settings.protectedKeys) {
                Button(onClick = onLock, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.lock_now))
                }
                OutlinedButton(onClick = { passDialog = "change" }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.change_passphrase))
                }
            } else {
                Button(onClick = { passDialog = "protect" }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.protect_keys))
                }
            }
        }
    }
    when (passDialog) {
        "protect" -> PassphraseDialog(
            title = stringResource(R.string.protect_keys),
            askOld = false,
            confirmText = stringResource(R.string.protect_keys),
            onConfirm = { _, pass ->
                passDialog = null
                vm.protect(pass) { }
            },
            onDismiss = { passDialog = null },
        )
        "change" -> PassphraseDialog(
            title = stringResource(R.string.change_passphrase),
            askOld = true,
            confirmText = stringResource(R.string.change_passphrase),
            onConfirm = { old, pass ->
                passDialog = null
                vm.changePassphrase(old, pass) { }
            },
            onDismiss = { passDialog = null },
        )
    }
}

@Composable
private fun AboutPage(onBack: () -> Unit, onLicenses: () -> Unit) {
    SettingsPage(R.string.section_about, onBack) {
        SettingsGroup {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                SpectraLogo(56.dp)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(vertical = 6.dp),
        ) {
            SectionRow(
                icon = Icons.Outlined.Description,
                title = R.string.section_licenses,
                value = stringResource(R.string.licenses_row_value),
                onClick = onLicenses,
            )
        }
        Text(
            stringResource(R.string.about_license),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun PassphraseDialog(
    title: String,
    askOld: Boolean,
    confirmText: String,
    onConfirm: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var old by rememberSaveable { mutableStateOf("") }
    var pass by rememberSaveable { mutableStateOf("") }
    var again by rememberSaveable { mutableStateOf("") }
    val problem = when {
        pass.isNotEmpty() && pass.length < MIN_PASSPHRASE -> stringResource(R.string.passphrase_short)
        pass.isNotEmpty() && pass != again -> stringResource(R.string.passphrase_mismatch)
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (askOld) {
                    OutlinedTextField(
                        value = old,
                        onValueChange = { old = it },
                        label = { Text(stringResource(R.string.old_passphrase)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text(stringResource(R.string.passphrase_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = again,
                    onValueChange = { again = it },
                    label = { Text(stringResource(R.string.passphrase_again)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    stringResource(R.string.passphrase_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (problem != null) {
                    Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(old, pass) },
                enabled = problem == null && pass.isNotEmpty() && (!askOld || old.isNotEmpty()),
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

private fun themeLabel(mode: ThemeMode): Int = when (mode) {
    ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
}

private fun accentLabel(accent: Accent): Int = when (accent) {
    Accent.SLATE -> R.string.accent_slate
    Accent.FOREST -> R.string.accent_forest
    Accent.CLAY -> R.string.accent_clay
    Accent.SKY -> R.string.accent_sky
    Accent.PLUM -> R.string.accent_plum
    Accent.ROSE -> R.string.accent_rose
}

private fun timestampLabel(value: String): Int = when (value) {
    "day" -> R.string.timestamp_day
    "exact" -> R.string.timestamp_exact
    else -> R.string.timestamp_hour
}

private fun nsfwLabel(value: String): Int = when (value) {
    "hide" -> R.string.nsfw_hide
    "show" -> R.string.nsfw_show
    else -> R.string.nsfw_blur
}
