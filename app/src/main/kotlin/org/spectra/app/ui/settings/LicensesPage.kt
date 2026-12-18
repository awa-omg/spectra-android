package org.spectra.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.spectra.app.R
import org.spectra.app.core.Credit
import org.spectra.app.core.Licenses
import org.spectra.app.ui.CenteredProgress

@Composable
internal fun LicensesPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val credits by produceState<List<Credit>?>(null, context) {
        value = withContext(Dispatchers.IO) { Licenses.load(context) }
    }
    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    val open = credits?.firstOrNull { it.key == openKey }
    BackHandler(enabled = open != null) { openKey = null }
    if (open != null) {
        LicenseDetail(open, onBack = { openKey = null })
    } else {
        SettingsPage(R.string.section_licenses, onBack) {
            Text(stringResource(R.string.licenses_intro), style = MaterialTheme.typography.bodyMedium)
            val list = credits
            if (list == null) {
                CenteredProgress()
            } else {
                SettingsGroup {
                    list.forEach { credit ->
                        CreditRow(credit, onClick = { openKey = credit.key })
                    }
                }
            }
        }
    }
}

@Composable
private fun CreditRow(credit: Credit, onClick: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Text(
            credit.name,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            listOf(credit.version, credit.license).filter { it.isNotBlank() }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LicenseDetail(credit: Credit, onBack: () -> Unit) {
    SettingsPage(credit.name, onBack) {
        SettingsGroup {
            Text(
                listOf(credit.version, credit.license).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (credit.website.isNotBlank()) {
                Text(
                    stringResource(R.string.licenses_project, credit.website),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        SettingsGroup(title = stringResource(R.string.licenses_text_title)) {
            Text(
                credit.text.ifBlank { stringResource(R.string.licenses_no_text) },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
