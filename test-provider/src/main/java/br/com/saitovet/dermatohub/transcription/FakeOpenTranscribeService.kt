package br.com.saitovet.dermatohub.transcription

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import org.opentranscribe.api.*

/** Test APK only. This service validates IPC and does not run speech recognition. */
open class FakeOpenTranscribeService : Service() {
    override fun onBind(intent: Intent?) = binder
    protected open val version = 5

    private val binder = object : ITranscriptionService.Stub() {
        override fun getCapabilities() = TranscriberCapabilities().apply {
            contractVersion = version
            modelReady = true
            engineId = "fake-instrumentation"
            cancellable = true
        }

        override fun transcribe(
            audio: ParcelFileDescriptor, request: TranscriptionRequest, callback: ITranscriptionCallback
        ): ITranscriptionSession {
            val input = ParcelFileDescriptor.AutoCloseInputStream(audio).use { it.readBytes() }
            if (request.languageHint == "pt" && input.contentEquals(byteArrayOf(1, 2, 3))) {
                if (request.fileName != "cancel") {
                    callback.onTranscriptionProgress("Olá")
                    callback.onTranscriptionSegment(0, 1000, "Olá, teste.")
                    callback.onTranscriptionResult("Olá, teste.")
                }
            } else {
                val error = TranscriptionError().apply { type = ErrorType.DECODE_FAILED }
                if (version < 3) {
                    val data = Parcel.obtain()
                    try {
                        data.writeInterfaceToken("org.opentranscribe.api.ITranscriptionCallback")
                        data.writeTypedObject(error, 0)
                        callback.asBinder().transact(IBinder.FIRST_CALL_TRANSACTION + 2, data, null, IBinder.FLAG_ONEWAY)
                    } finally {
                        data.recycle()
                    }
                } else {
                    callback.onTranscriptionError(error)
                }
            }
            return object : ITranscriptionSession.Stub() {
                override fun cancel() {
                    if (request.fileName == "cancel") {
                        callback.onTranscriptionError(TranscriptionError().apply { type = ErrorType.CANCELLED })
                    }
                }
            }
        }

        override fun openStream(request: StreamRequest?, callback: ITranscriptionCallback?): ITranscriptionStream? = null
    }
}

class LegacyFakeOpenTranscribeService : FakeOpenTranscribeService() {
    override val version = 2
}
