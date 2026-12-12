package br.com.saitovet.dermatohub.domain

interface TranscriptionProvider {
    fun discover(): List<Transcriber>
    suspend fun inspect(provider: Transcriber): ProviderCapabilities
    fun start(provider: Transcriber, audio: AudioInput, idleTimeoutMillis: Long, listener: TranscriptListener): Cancellation
}

data class Transcriber(val id: String, val label: String, val identity: String, val packageName: String)
data class ProviderCapabilities(val contractVersion: Int, val engine: String?, val engineVersion: String?, val modelReady: Boolean)
data class AudioInput(val file: java.io.File, val name: String, val mime: String?)
data class Segment(val startMs: Long, val endMs: Long, val text: String)

interface TranscriptListener {
    fun ready(capabilities: ProviderCapabilities)
    fun progress(text: String)
    fun segment(segment: Segment)
    fun result(text: String)
    fun failure(message: String)
}

fun interface Cancellation { fun cancel() }

interface ClinicalProcessor {
    suspend fun process(request: ClinicalRequest): ClinicalArtifact
}

data class ClinicalRequest(val consultationId: String, val runId: String, val transcript: String)
data class ClinicalArtifact(val consultationId: String, val runId: String, val content: String)

interface ExternalPanelGateway {
    suspend fun deliver(artifact: ClinicalArtifact)
}
