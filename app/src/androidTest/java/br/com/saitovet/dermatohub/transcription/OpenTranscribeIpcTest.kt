package br.com.saitovet.dermatohub.transcription

import android.content.ComponentName
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OpenTranscribeIpcTest {
    @Test fun sendsPortugueseAndReadsProgressSegmentAndTerminalResult() = exchange(byteArrayOf(1, 2, 3)) {
        assertEquals(listOf("ready:fake-instrumentation", "progress:Olá", "segment:0:1000:Olá, teste.",
            "result:Olá, teste."), it)
    }

    @Test fun translatesServiceDecodeError() = exchange(byteArrayOf(4)) {
        assertEquals(listOf("ready:fake-instrumentation",
            "error:O transcritor não conseguiu decodificar este áudio."), it)
    }

    @Test fun receivesLegacyErrorAtOriginalBinderTransaction() =
        exchange(byteArrayOf(4), "LegacyFakeOpenTranscribeService") {
            assertEquals(listOf("ready:fake-instrumentation",
                "error:O transcritor não conseguiu decodificar este áudio."), it)
        }

    @Test fun inspectsProviderWithoutSendingAudio() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        withContext(Dispatchers.Main) {
            val gateway = ScribGateway(context)
            val provider = gateway.discover().single { it.packageName == "br.com.saitovet.dermatohub.testprovider" }
            val reported = gateway.inspect(provider)
            assertEquals(5, reported.contractVersion)
            assertEquals("fake-instrumentation", reported.engine)
            assertTrue(reported.modelReady)
        }
    }

    private fun exchange(input: ByteArray, provider: String = "FakeOpenTranscribeService",
                         verify: (List<String>) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val sandbox = File.createTempFile("fake-audio", ".bin", context.cacheDir).apply { writeBytes(input) }
        val done = CountDownLatch(1)
        val events = mutableListOf<String>()
        var client: OpenTranscribeClient? = null
        try {
            instrumentation.runOnMainSync {
                val service = OpenTranscribeClient.Provider(
                    ComponentName("br.com.saitovet.dermatohub.testprovider", "br.com.saitovet.dermatohub.transcription.$provider"),
                    "Fake de instrumentação")
                client = OpenTranscribeClient(context, 10_000, object : OpenTranscribeClient.Listener {
                    override fun onReady(capabilities: org.opentranscribe.api.TranscriberCapabilities) { events += "ready:${capabilities.engineId}" }
                    override fun onProgress(text: String) { events += "progress:$text" }
                    override fun onSegment(startMs: Long, endMs: Long, text: String) {
                        events += "segment:$startMs:$endMs:$text"
                    }
                    override fun onResult(text: String) { events += "result:$text"; done.countDown() }
                    override fun onFailure(message: String) { events += "error:$message"; done.countDown() }
                })
                checkNotNull(client).start(service, Uri.fromFile(sandbox), "teste.bin", "application/octet-stream", "pt")
            }
            assertTrue("O serviço fake não respondeu", done.await(20, TimeUnit.SECONDS))
            verify(events.toList())
        } finally {
            instrumentation.runOnMainSync { client?.cancel() }
            sandbox.delete()
        }
    }
}
