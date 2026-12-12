package br.com.saitovet.dermatohub.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AudioFiles(private val context: Context) {
    private val directory = File(context.filesDir, "audio")
    fun file(id: String) = File(directory, id)

    fun recordingFile(id: String): File {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Pasta de áudio indisponível.")
        return file(id)
    }

    suspend fun import(id: String, uri: Uri, suppliedMime: String?): Imported = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { "Selecione um arquivo pelo Android." }
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: suppliedMime
        require(mime == null || mime.startsWith("audio/") || mime == "application/octet-stream" ||
            mime == "video/mp4") { "Selecione um arquivo de áudio." }
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "Áudio importado"
        val destination = recordingFile(id)
        try {
            val source = resolver.openInputStream(uri) ?: throw IOException("O arquivo não pôde ser aberto.")
            source.use { input -> destination.outputStream().use { output -> input.copyTo(output) } }
            if (destination.length() == 0L) throw IOException("O arquivo está vazio.")
            val duration = duration(destination)
            if (duration == null) throw IOException("O Android não reconheceu a duração do áudio.")
            Imported(name, mime, duration)
        } catch (error: Exception) {
            destination.delete()
            throw error
        }
    }

    fun duration(file: File): Long? = runCatching {
        val metadata = MediaMetadataRetriever()
        try {
            metadata.setDataSource(file.absolutePath)
            metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } finally {
            metadata.release()
        }
    }.getOrNull()

    data class Imported(val name: String, val mime: String?, val durationMs: Long)
}
