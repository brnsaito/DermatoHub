package br.com.saitovet.dermatohub.workflow

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.room.withTransaction
import br.com.saitovet.dermatohub.data.*
import br.com.saitovet.dermatohub.domain.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class HubWorkflow(
    context: Context, private val database: HubDatabase, val audio: AudioFiles,
    val provider: TranscriptionProvider
) {
    private val store = database.store()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Mutex()
    val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val consultations = store.consultations()
    val runs = store.runs()
    val segments = store.segments()
    val progress = MutableStateFlow<String?>(null)
    private var active: Active? = null

    private val recovered = scope.async {
        database.withTransaction {
            store.recoverRuns(System.currentTimeMillis())
            store.recoverConsultations()
        }
    }
    init {
        scope.launch {
            recovered.await()
            val days = settings.getInt("retentionDays", 0)
            if (days > 0) runCatching { prune(days) }
        }
    }

    private class Active(var run: TranscriptionRun, val consultation: Consultation) {
        var cancellation: Cancellation? = null
        val startedElapsed = SystemClock.elapsedRealtime()
        var segmentPosition = 0
    }

    suspend fun import(uri: Uri, mime: String?, patient: String, kind: String): String {
        recovered.await()
        val id = UUID.randomUUID().toString()
        try {
            val imported = audio.import(id, uri, mime)
            withContext(NonCancellable) { store.add(Consultation(id, patient, kind, System.currentTimeMillis(),
                imported.name, imported.mime, imported.durationMs, Stage.READY)) }
        } catch (error: Exception) {
            withContext(NonCancellable + Dispatchers.IO) {
                if (store.consultation(id) == null) audio.file(id).delete()
            }
            throw error
        }
        return id
    }

    suspend fun createRecording(id: String, patient: String, kind: String) {
        recovered.await()
        store.add(Consultation(id, patient, kind, System.currentTimeMillis(),
            "Gravação.m4a", "audio/mp4", null, Stage.RECORDING))
    }

    suspend fun endRecording(id: String, duration: Long?, failure: String?) {
        recovered.await()
        val item = store.consultation(id) ?: return
        if (item.stage != Stage.RECORDING) return
        store.update(item.copy(durationMs = duration,
            stage = if (failure == null && duration != null) Stage.READY else Stage.FAILED, error = failure))
    }

    suspend fun enqueue(id: String, selected: Transcriber) {
        recovered.await()
        lock.withLock {
            val item = store.consultation(id) ?: return
            require(item.stage !in busyStages) { "Já existe uma tarefa para este atendimento." }
            require(withContext(Dispatchers.IO) { audio.file(id).length() > 0 }) { "Áudio indisponível." }
            val run = TranscriptionRun(UUID.randomUUID().toString(), id, System.currentTimeMillis(),
                selected.id, selected.identity, Stage.WAITING)
            database.withTransaction {
                store.add(run)
                store.update(item.copy(stage = Stage.WAITING, error = null))
            }
            advance()
        }
    }

    suspend fun cancel(run: TranscriptionRun) {
        recovered.await()
        lock.withLock {
            val current = active
            if (current?.run?.id == run.id) {
                current.cancellation?.cancel()
                settle(current, Stage.CANCELLED, null, null)
            } else if (run.stage == Stage.WAITING) {
                val item = store.consultation(run.consultationId) ?: return
                if (item.stage == Stage.WAITING && store.waiting(run.id)) {
                    database.withTransaction {
                        store.update(run.copy(stage = Stage.CANCELLED, finishedAt = System.currentTimeMillis()))
                        store.update(item.copy(stage = Stage.CANCELLED))
                    }
                }
            }
        }
    }

    private suspend fun advance() {
        if (active != null) return
        val run = store.next() ?: return
        val item = checkNotNull(store.consultation(run.consultationId))
        val current = Active(run.copy(stage = Stage.TRANSCRIBING, startedAt = System.currentTimeMillis()), item)
        database.withTransaction {
            store.update(current.run)
            store.update(item.copy(stage = Stage.TRANSCRIBING))
        }
        active = current
        progress.value = null
        try {
            val approved = provider.discover().firstOrNull { it.id == run.provider && it.identity == run.providerIdentity }
                ?: error("O provedor mudou ou foi removido. Selecione-o novamente.")
            current.cancellation = provider.start(approved, AudioInput(audio.file(item.id), item.fileName, item.mime),
                settings.getInt("idleMinutes", 15).toLong() * 60_000, callbacks(current))
        } catch (error: Exception) {
            settle(current, Stage.FAILED, null, error.message)
        }
    }

    private fun callbacks(current: Active) = object : TranscriptListener {
        override fun ready(capabilities: ProviderCapabilities) = onActive(current) {
            current.run = current.run.copy(engine = capabilities.engine, engineVersion = capabilities.engineVersion,
                contractVersion = capabilities.contractVersion, modelReady = capabilities.modelReady)
            store.update(current.run)
        }
        override fun progress(text: String) = onActive(current) {
            current.run = current.run.copy(partial = text)
            store.update(current.run)
            progress.value = text
        }
        override fun segment(segment: Segment) = onActive(current) {
            store.add(TranscriptSegment(current.run.id, current.segmentPosition++, segment.startMs,
                segment.endMs, segment.text))
        }
        override fun result(text: String) = onActive(current) { settle(current, Stage.COMPLETE, text, null) }
        override fun failure(message: String) = onActive(current) { settle(current, Stage.FAILED, null, message) }
    }

    private fun onActive(current: Active, action: suspend () -> Unit) {
        scope.launch { lock.withLock { if (active === current) action() } }
    }

    private suspend fun settle(current: Active, stage: Stage, text: String?, error: String?) {
        database.withTransaction {
            store.update(current.run.copy(stage = stage, raw = text, error = error,
                finishedAt = System.currentTimeMillis(),
                processingMs = SystemClock.elapsedRealtime() - current.startedElapsed))
            store.update(current.consultation.copy(stage = stage, error = error))
        }
        active = null
        progress.value = null
        advance()
    }

    suspend fun raw(run: String): String? = store.raw(run)

    suspend fun edit(run: String, text: String) = store.edit(run, text)

    suspend fun delete(id: String) {
        recovered.await()
        lock.withLock {
            val item = store.consultation(id) ?: return
            require(item.stage !in busyStages) { "Encerre a tarefa antes de excluir." }
            remove(item)
        }
    }

    suspend fun setRetention(days: Int) {
        recovered.await()
        settings.edit().putInt("retentionDays", days).apply()
        if (days > 0) prune(days)
    }

    private suspend fun prune(days: Int) = lock.withLock {
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        store.consultations().first().filter { it.createdAt < cutoff && it.stage !in busyStages }
            .forEach { remove(it) }
    }

    private suspend fun remove(item: Consultation) {
        withContext(Dispatchers.IO) {
            val file = audio.file(item.id)
            check(!file.exists() || file.delete()) { "Não foi possível excluir o áudio." }
        }
        store.delete(item.id)
    }

    private companion object {
        val busyStages = setOf(Stage.RECORDING, Stage.WAITING, Stage.TRANSCRIBING)
    }
}
