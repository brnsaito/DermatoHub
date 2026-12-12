package br.com.saitovet.dermatohub.transcription

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import br.com.saitovet.dermatohub.domain.*
import java.security.MessageDigest
import android.os.Handler
import android.os.Looper
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import org.opentranscribe.api.TranscriberCapabilities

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

    private fun resolve(provider: Transcriber) =
        providers().firstOrNull { it.first.id == provider.id && it.first.identity == provider.identity }?.second
            ?: error("O provedor mudou ou foi removido. Selecione-o novamente.")

    override suspend fun inspect(provider: Transcriber): ProviderCapabilities = suspendCancellableCoroutine { result ->
        val selected = resolve(provider)
        val client = OpenTranscribeClient(context, 15_000, object : OpenTranscribeClient.Listener {
            override fun onReady(capabilities: TranscriberCapabilities) = result.resume(capabilities.toDomain())
            override fun onProgress(text: String) = Unit
            override fun onSegment(startMs: Long, endMs: Long, text: String) = Unit
            override fun onResult(text: String) = Unit
            override fun onFailure(message: String) = result.resumeWithException(IllegalStateException(message))
        })
        result.invokeOnCancellation { Handler(Looper.getMainLooper()).post { client.cancel() } }
        if (result.isActive) client.inspect(selected)
    }

    private fun TranscriberCapabilities.toDomain() =
        ProviderCapabilities(contractVersion, engineId, engineVersion, modelReady)

    override fun start(
        provider: Transcriber, audio: AudioInput, idleTimeoutMillis: Long, listener: TranscriptListener
    ): Cancellation {
        val selected = resolve(provider)
        val client = OpenTranscribeClient(context, idleTimeoutMillis, object : OpenTranscribeClient.Listener {
            override fun onReady(capabilities: TranscriberCapabilities) = listener.ready(capabilities.toDomain())
            override fun onProgress(text: String) = listener.progress(text)
            override fun onSegment(startMs: Long, endMs: Long, text: String) =
                listener.segment(Segment(startMs, endMs, text))
            override fun onResult(text: String) = listener.result(text)
            override fun onFailure(message: String) = listener.failure(message)
        })
        client.start(selected, Uri.fromFile(audio.file), audio.name, audio.mime, "pt")
        return Cancellation(client::cancel)
    }
}
