package br.com.saitovet.dermatohub.transcription

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import br.com.saitovet.dermatohub.domain.*
import java.security.MessageDigest

class ScribGateway(private val context: Context) : TranscriptionProvider {
    private fun providers() = OpenTranscribeClient.discover(context).mapNotNull { provider ->
        val component = provider.component()
        val info = try {
            context.packageManager.getPackageInfo(component.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } catch (_: PackageManager.NameNotFoundException) {
            return@mapNotNull null
        }
        val signatures = info.signingInfo?.apkContentsSigners ?: return@mapNotNull null
        val digests = signatures.map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }.sorted()
        val identity = (listOf(info.longVersionCode.toString()) + digests).joinToString(":")
        val service = Transcriber(component.flattenToString(), provider.label(), identity, component.packageName)
        service to provider
    }

    override fun discover() = providers().map { it.first }

    override fun start(
        provider: Transcriber, audio: AudioInput, idleTimeoutMillis: Long, listener: TranscriptListener
    ): Cancellation {
        val selected = providers().firstOrNull { it.first.id == provider.id && it.first.identity == provider.identity }
            ?: throw IllegalStateException("O provedor mudou ou foi removido. Selecione-o novamente.")
        val client = OpenTranscribeClient(context, idleTimeoutMillis, object : OpenTranscribeClient.Listener {
            override fun onReady(engine: String?, version: String?) = listener.ready(engine, version)
            override fun onProgress(text: String) = listener.progress(text)
            override fun onSegment(startMs: Long, endMs: Long, text: String) =
                listener.segment(Segment(startMs, endMs, text))
            override fun onResult(text: String) = listener.result(text)
            override fun onFailure(message: String) = listener.failure(message)
        })
        client.start(selected.second, Uri.fromFile(audio.file), audio.name, audio.mime, "pt")
        return Cancellation(client::cancel)
    }
}
