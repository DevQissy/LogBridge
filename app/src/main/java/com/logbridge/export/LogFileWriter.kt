package com.logbridge.export

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.logbridge.log.LogEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Writes a captured log to `Download/LogBridge/`.
 *
 * On Android 10+ the public Downloads folder is written through [MediaStore], which needs no
 * storage permission at all and leaves a proper `text/plain` entry in the Downloads app. On
 * Android 8 and 9 there is no scoped-storage alternative, so the file is written directly and the
 * caller has to hold `WRITE_EXTERNAL_STORAGE`.
 */
/** The legacy Downloads folder is not writable: the storage permission was never granted. */
class StorageUnavailable(cause: Throwable? = null) :
    Exception("Storage permission is required to write to Downloads", cause)

object LogFileWriter {

    private const val FOLDER = "LogBridge"
    private const val DOWNLOAD_LABEL = "Download"
    private const val MIME_TYPE = "text/plain"
    private const val BUFFER_BYTES = 64 * 1024

    /**
     * Writes [entries] with a [header] comment block.
     *
     * @return a human readable location, e.g. `Download/LogBridge/logbridge-2026-12-08_01-05-33.txt`.
     * @throws IllegalStateException when the system refuses to create the file.
     */
    suspend fun write(
        context: Context,
        entries: List<LogEntry>,
        header: List<String>,
    ): String = withContext(Dispatchers.IO) {
        val name = "logbridge-${LocalDateTime.now().format(FILE_STAMP)}.txt"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            writeThroughMediaStore(context, name, header, entries)
        } else {
            writeToPublicFolder(name, header, entries)
        }
        "$DOWNLOAD_LABEL/$FOLDER/$name"
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun writeThroughMediaStore(
        context: Context,
        name: String,
        header: List<String>,
        entries: List<LogEntry>,
    ) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, MIME_TYPE)
            put(MediaStore.Downloads.RELATIVE_PATH, "$DOWNLOAD_LABEL/$FOLDER")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val uri: Uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("the system refused to create $name")

        try {
            resolver.openOutputStream(uri)?.let { stream ->
                writeContent(stream, header, entries)
            } ?: error("cannot open $name for writing")

            // Only now does the file become visible to other apps and to the Downloads app.
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                null,
                null,
            )
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun writeToPublicFolder(name: String, header: List<String>, entries: List<LogEntry>) {
        val folder = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            FOLDER,
        )
        try {
            if (!folder.exists() && !folder.mkdirs()) {
                throw StorageUnavailable()
            }
            File(folder, name).outputStream().use { stream ->
                writeContent(stream, header, entries)
            }
        } catch (e: StorageUnavailable) {
            throw e
        } catch (e: IOException) {
            // EACCES on Android 8/9 without WRITE_EXTERNAL_STORAGE.
            throw StorageUnavailable(e)
        } catch (e: SecurityException) {
            throw StorageUnavailable(e)
        }
    }

    private fun writeContent(stream: OutputStream, header: List<String>, entries: List<LogEntry>) {
        BufferedOutputStream(stream, BUFFER_BYTES).use { buffered ->
            val writer = buffered.writer(Charsets.UTF_8)
            header.forEach { line ->
                writer.write("# $line")
                writer.write("\n")
            }
            writer.write("\n")
            entries.forEach { entry ->
                writer.write(entry.raw)
                writer.write("\n")
            }
            writer.flush()
        }
    }

    private val FILE_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
}
