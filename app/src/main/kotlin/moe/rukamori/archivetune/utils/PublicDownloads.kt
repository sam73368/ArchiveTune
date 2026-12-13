/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.utils

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

object PublicDownloads {
    const val LEGACY_PERMISSION = Manifest.permission.WRITE_EXTERNAL_STORAGE

    fun needsPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, LEGACY_PERMISSION) != PackageManager.PERMISSION_GRANTED

    suspend fun saveText(
        context: Context,
        fileName: String,
        text: String,
    ): String =
        withContext(Dispatchers.IO) {
            val bytes = text.toByteArray(Charsets.UTF_8)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveWithMediaStore(context, fileName, bytes)
            } else {
                saveAsFile(context, fileName, bytes)
            }
        }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveWithMediaStore(
        context: Context,
        fileName: String,
        bytes: ByteArray,
    ): String {
        val resolver = context.contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        val uri =
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Unable to create $fileName in Downloads")
        try {
            val stream = resolver.openOutputStream(uri) ?: throw IOException("Unable to open $fileName")
            stream.use { it.write(bytes) }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
        return "${Environment.DIRECTORY_DOWNLOADS}/$fileName"
    }

    @Suppress("DEPRECATION")
    private fun saveAsFile(
        context: Context,
        fileName: String,
        bytes: ByteArray,
    ): String {
        val publicDirectory =
            Environment
                .getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                .takeIf { !needsPermission(context) }
        val written =
            publicDirectory?.let { directory -> runCatching { writeInto(directory, fileName, bytes) }.getOrNull() }
                ?: writeInto(
                    context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                        ?: File(context.filesDir, Environment.DIRECTORY_DOWNLOADS),
                    fileName,
                    bytes,
                )
        runCatching { MediaScannerConnection.scanFile(context, arrayOf(written.absolutePath), arrayOf("text/plain"), null) }
        return written.absolutePath
    }

    private fun writeInto(
        directory: File,
        fileName: String,
        bytes: ByteArray,
    ): File {
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Unable to create ${directory.absolutePath}")
        val file = File(directory, fileName)
        file.writeBytes(bytes)
        return file
    }
}
