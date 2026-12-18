package org.spectra.app.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import org.spectra.app.R

fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, context.getString(R.string.share_chooser)))
}

fun shareImage(context: Context, bytes: ByteArray, caption: String) {
    val (mime, ext) = sniffImage(bytes)
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    val file = File(dir, "spectra-${System.currentTimeMillis()}.$ext")
    file.writeBytes(bytes)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TEXT, caption)
        clipData = ClipData.newRawUri("", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, context.getString(R.string.share_chooser)))
}

fun sniffImage(bytes: ByteArray): Pair<String, String> {
    fun at(index: Int): Int = if (index < bytes.size) bytes[index].toInt() and 0xFF else -1
    return when {
        at(0) == 0x89 && at(1) == 'P'.code -> "image/png" to "png"
        at(0) == 0xFF && at(1) == 0xD8 -> "image/jpeg" to "jpg"
        at(0) == 'G'.code && at(1) == 'I'.code -> "image/gif" to "gif"
        at(0) == 'R'.code && at(8) == 'W'.code -> "image/webp" to "webp"
        else -> "image/*" to "img"
    }
}
