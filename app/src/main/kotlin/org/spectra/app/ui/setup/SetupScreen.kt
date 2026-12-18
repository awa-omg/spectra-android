package org.spectra.app.ui.setup

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
import org.spectra.app.R
import org.spectra.app.core.Node
import org.spectra.app.ui.SectionTitle
import org.spectra.app.ui.SpectraLogo
import org.spectra.app.ui.SurfaceCard
import org.spectra.app.ui.SwitchRow

private const val MIN_PASSPHRASE = 10

class SetupViewModel : ViewModel() {
    data class UiState(val busy: Boolean = false, val error: String? = null)

    private val current = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = current.asStateFlow()

    fun finish(
        passphrase: String,
        name: String,
        strip: Boolean,
        announce: Boolean,
        books: Boolean,
        onDone: () -> Unit,
    ) {
        viewModelScope.launch {
            current.update { it.copy(busy = true, error = null) }
            try {
                Node.setup(passphrase, name.trim(), strip, announce, books)
                current.update { it.copy(busy = false) }
                onDone()
            } catch (e: Exception) {
                current.update { it.copy(busy = false, error = e.message ?: "") }
            }
        }
    }
}

class UnlockViewModel : ViewModel() {
    data class UiState(val busy: Boolean = false, val error: String? = null)

    private val current = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = current.asStateFlow()

    fun unlock(passphrase: String, onDone: () -> Unit) {
        viewModelScope.launch {
            current.update { it.copy(busy = true, error = null) }
            try {
                Node.unlock(passphrase)
                current.update { it.copy(busy = false) }
                onDone()
            } catch (e: Exception) {
                current.update { it.copy(busy = false, error = e.message ?: "") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(onDone: () -> Unit) {
    val vm: SetupViewModel = viewModel(
        key = "setup",
        factory = viewModelFactory { initializer { SetupViewModel() } },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    var pass by rememberSaveable { mutableStateOf("") }
    var again by rememberSaveable { mutableStateOf("") }
    var later by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var strip by rememberSaveable { mutableStateOf(true) }
    var announce by rememberSaveable { mutableStateOf(true) }
    var books by rememberSaveable { mutableStateOf(true) }
    val problem = when {
        pass.isNotEmpty() && pass.length < MIN_PASSPHRASE -> stringResource(R.string.passphrase_short)
        pass.isNotEmpty() && pass != again -> stringResource(R.string.passphrase_mismatch)
        pass.isEmpty() && !later -> stringResource(R.string.setup_choose_passphrase)
        else -> null
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SpectraLogo(56.dp)
        Text(
            stringResource(R.string.setup_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        Text(
            stringResource(R.string.setup_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SurfaceCard {
            SectionTitle(stringResource(R.string.setup_passphrase_section))
            Text(
                stringResource(R.string.setup_passphrase_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
            SwitchRow(
                label = stringResource(R.string.setup_later),
                checked = later,
                onChange = { later = it },
                help = stringResource(R.string.setup_later_help),
            )
        }
        SurfaceCard {
            SectionTitle(stringResource(R.string.setup_privacy_section))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.display_name_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            SwitchRow(
                label = stringResource(R.string.strip_switch),
                checked = strip,
                onChange = { strip = it },
                help = stringResource(R.string.strip_help),
            )
            SwitchRow(
                label = stringResource(R.string.announce_switch),
                checked = announce,
                onChange = { announce = it },
                help = stringResource(R.string.announce_help),
            )
            SwitchRow(
                label = stringResource(R.string.setup_address_books),
                checked = books,
                onChange = { books = it },
            )
        }
        if (problem != null) {
            Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        val error = state.error
        if (error != null) {
            Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        Button(
            onClick = { vm.finish(pass, name, strip, announce, books, onDone) },
            enabled = problem == null && !state.busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.setup_start))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnlockScreen(onUnlocked: () -> Unit) {
    val vm: UnlockViewModel = viewModel(
        key = "unlock",
        factory = viewModelFactory { initializer { UnlockViewModel() } },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    var pass by rememberSaveable { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        SpectraLogo(64.dp)
        Spacer(Modifier.height(20.dp))
        Text(stringResource(R.string.unlock_title), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.unlock_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = pass,
            onValueChange = { pass = it },
            label = { Text(stringResource(R.string.passphrase_label)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        val error = state.error
        if (error != null) {
            Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(8.dp))
        }
        Button(
            onClick = { vm.unlock(pass, onUnlocked) },
            enabled = pass.isNotEmpty() && !state.busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.unlock_button))
        }
    }
}
