package br.com.saitovet.dermatohub.export

import android.content.ContentResolver
import android.net.Uri
import java.io.IOException

object TranscriptExport {
    fun bytes(raw: String): ByteArray = raw.toByteArray(Charsets.UTF_8)

    fun write(resolver: ContentResolver, destination: Uri, raw: String) {
        val stream = resolver.openOutputStream(destination, "wt") ?: throw IOException("Destino indisponível.")
        stream.use { it.write(bytes(raw)) }
    }
}
