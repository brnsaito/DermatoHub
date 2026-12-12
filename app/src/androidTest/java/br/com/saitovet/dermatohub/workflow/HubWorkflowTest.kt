package br.com.saitovet.dermatohub.workflow

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.saitovet.dermatohub.data.*
import br.com.saitovet.dermatohub.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HubWorkflowTest {
    @Test fun recoversInterruptedWorkAndPreservesPartialTextAndAudio() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val audio = AudioFiles(context)
        val item = Consultation("test-recovery", "", "Consulta simulada", System.currentTimeMillis(),
            "teste.wav", "audio/wav", 1_000, Stage.TRANSCRIBING)
        val original = audio.recordingFile(item.id).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val database = Room.inMemoryDatabaseBuilder(context, HubDatabase::class.java).build()
        try {
            database.store().add(item)
            database.store().add(TranscriptionRun("test-run", item.id, item.createdAt, "fake", "test",
                Stage.TRANSCRIBING, partial = "Trecho simulado."))
            val hub = withContext(Dispatchers.Main) { HubWorkflow(context, database, audio, FakeProvider()) }
            val record = withTimeout(10_000) { hub.consultations.first { it.singleOrNull()?.stage == Stage.INTERRUPTED } }
            assertEquals(Stage.INTERRUPTED, record.single().stage)
            val attempt = hub.runs.first().single()
            assertEquals(Stage.INTERRUPTED, attempt.stage)
            assertEquals("Trecho simulado.", attempt.partial)
            assertNull(attempt.raw)
            assertArrayEquals(byteArrayOf(1, 2, 3), original.readBytes())
        } finally {
            database.close()
            original.delete()
        }
    }

    @Test fun commitsRawSegmentAndSeparateEdit() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val audio = AudioFiles(context)
        val item = Consultation("test-complete", "", "Consulta simulada", System.currentTimeMillis(),
            "teste.wav", "audio/wav", 1_000, Stage.READY)
        val original = audio.recordingFile(item.id).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val database = Room.inMemoryDatabaseBuilder(context, HubDatabase::class.java).build()
        try {
            database.store().add(item)
            val provider = FakeProvider()
            val hub = withContext(Dispatchers.Main) { HubWorkflow(context, database, audio, provider) }
            withContext(Dispatchers.Main) {
                hub.enqueue(item.id, provider.engine)
                provider.listener.ready(ProviderCapabilities(5, "fake", "1", true))
                provider.listener.progress("Áudio")
                provider.listener.segment(Segment(0, 1_000, RAW))
                provider.listener.result(RAW)
            }
            val run = withTimeout(10_000) { hub.runs.first { it.singleOrNull()?.stage == Stage.COMPLETE }.single() }
            assertEquals(RAW, run.raw)
            assertEquals(5, run.contractVersion)
            assertEquals("fake", run.engine)
            assertEquals(true, run.modelReady)
            assertTrue(checkNotNull(run.processingMs) >= 0)
            assertEquals(RAW, hub.segments.first().single().text)
            hub.edit(run.id, "Edição explícita.")
            val edited = hub.runs.first().single()
            assertEquals("Edição explícita.", edited.edited)
            assertEquals(RAW, edited.raw)
        } finally {
            database.close()
            original.delete()
        }
    }

    private class FakeProvider : TranscriptionProvider {
        val engine = Transcriber("fake", "Fake", "test", "test")
        lateinit var listener: TranscriptListener
        override fun discover() = listOf(engine)
        override suspend fun inspect(provider: Transcriber) = ProviderCapabilities(5, "fake", "1", true)
        override fun start(provider: Transcriber, audio: AudioInput, idleTimeoutMillis: Long, listener: TranscriptListener): Cancellation {
            this.listener = listener
            return Cancellation {}
        }
    }

    private companion object { const val RAW = "  Áudio simulado.\n" }
}
