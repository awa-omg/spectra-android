package org.spectra.app.core

import android.content.Context
import com.mikepenz.aboutlibraries.Libs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.spectra.app.R

data class Credit(
    val key: String,
    val name: String,
    val version: String,
    val license: String,
    val website: String,
    val text: String,
)

@Serializable
private class NativeCatalog(
    val texts: List<String> = emptyList(),
    val crates: List<NativeCrate> = emptyList(),
)

@Serializable
private class NativeCrate(
    val name: String,
    val version: String,
    val license: String = "",
    val repository: String = "",
    val text: Int = -1,
)

object Licenses {
    fun load(context: Context): List<Credit> {
        val gradle = context.resources.openRawResource(R.raw.aboutlibraries).bufferedReader().use { it.readText() }
        val android = Libs.Builder().withJson(gradle).build().libraries.map { lib ->
            Credit(
                key = "${lib.uniqueId}:${lib.artifactVersion.orEmpty()}",
                name = lib.name,
                version = lib.artifactVersion.orEmpty(),
                license = lib.licenses.joinToString(" · ") { it.name },
                website = lib.website ?: lib.scm?.url ?: "",
                text = lib.licenses.mapNotNull { it.licenseContent?.takeIf { text -> text.isNotBlank() } }.joinToString("\n\n"),
            )
        }
        val native = context.resources.openRawResource(R.raw.native_licenses).bufferedReader().use { it.readText() }
            .let { Json { ignoreUnknownKeys = true }.decodeFromString<NativeCatalog>(it) }
            .let { catalog ->
                catalog.crates.map { crate ->
                    Credit(
                        key = "crate:${crate.name}:${crate.version}",
                        name = crate.name,
                        version = crate.version,
                        license = crate.license,
                        website = crate.repository,
                        text = catalog.texts.getOrNull(crate.text).orEmpty(),
                    )
                }
            }
        return (android + native).sortedBy { it.name.lowercase() }
    }
}
