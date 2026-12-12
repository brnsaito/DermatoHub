package br.com.saitovet.dermatohub.recording

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.os.StatFs
import br.com.saitovet.dermatohub.HubApp
import br.com.saitovet.dermatohub.ui.MainActivity
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

class RecordingService : Service() {
    data class State(val id: String, val paused: Boolean, val elapsedMs: Long, val startedAt: Long?) {
        fun duration(now: Long) = elapsedMs + (startedAt?.let { now - it } ?: 0)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val hub get() = (application as HubApp).hub
    private var recorder: MediaRecorder? = null
    private var id: String? = null
    private var stopping = false

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> if (id == null && !stopping) begin(intent)
            PAUSE -> control(true)
            RESUME -> control(false)
            STOP -> finish()
        }
        return START_NOT_STICKY
    }

    private fun begin(intent: Intent) {
        val key = UUID.randomUUID().toString()
        id = key
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Gravação de áudio", NotificationManager.IMPORTANCE_LOW))
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(NOTIFICATION, notification(false), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION, notification(false))
            }
        } catch (error: Exception) {
            state.value = null
            issue.value = "Não foi possível iniciar o serviço de microfone."
            stopSelf()
            return
        }
        scope.launch {
            try {
                hub.createRecording(key, intent.getStringExtra("patient").orEmpty(), intent.getStringExtra("kind").orEmpty())
                if (stopping) return@launch
                val target = hub.audio.recordingFile(key)
                val available = StatFs(target.parent!!).availableBytes
                check(available >= MIN_FREE_BYTES) { "Espaço insuficiente para iniciar a gravação." }
                @Suppress("DEPRECATION")
                val media = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this@RecordingService) else MediaRecorder()
                recorder = media
                media.setOnErrorListener { _, _, _ -> finish("A gravação foi interrompida pelo Android.") }
                media.setOnInfoListener { _, what, _ ->
                    if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) {
                        finish("A gravação alcançou o limite de espaço reservado.")
                    }
                }
                media.setAudioSource(MediaRecorder.AudioSource.MIC)
                media.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                media.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                media.setAudioSamplingRate(44_100)
                media.setAudioEncodingBitRate(96_000)
                media.setMaxFileSize(available - RESERVED_BYTES)
                media.setOutputFile(target.absolutePath)
                media.prepare()
                if (Build.VERSION.SDK_INT >= 29) {
                    media.registerAudioRecordingCallback(mainExecutor, object : AudioManager.AudioRecordingCallback() {
                        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                            if (state.value?.paused == false && media.activeRecordingConfiguration?.isClientSilenced == true) {
                                finish("O Android silenciou o microfone durante a gravação.")
                            }
                        }
                    })
                }
                media.start()
                state.value = State(key, false, 0, SystemClock.elapsedRealtime())
            } catch (error: Exception) {
                finish(error.message ?: "Não foi possível gravar.")
            }
        }
    }

    private fun control(pause: Boolean) {
        val current = state.value ?: return
        val media = recorder ?: return
        if (current.paused == pause || stopping) return
        try {
            val now = SystemClock.elapsedRealtime()
            if (pause) media.pause() else media.resume()
            state.value = State(current.id, pause, current.duration(now), if (pause) null else now)
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(pause))
        } catch (_: RuntimeException) {
            finish("O Android não conseguiu alterar o estado da gravação.")
        }
    }

    private fun finish(initialError: String? = null) {
        val key = id ?: return
        if (stopping) return
        stopping = true
        val media = recorder
        var failure = initialError
        try {
            media?.stop()
        } catch (_: RuntimeException) {
            failure = failure ?: "O arquivo não pôde ser finalizado. Grave por alguns segundos antes de encerrar."
        } finally {
            media?.release()
            recorder = null
        }
        state.value = null
        scope.launch {
            try {
                val duration = withContext(Dispatchers.IO) { hub.audio.duration(hub.audio.file(key)) }
                val error = failure ?: if (duration == null) "O Android não reconheceu o áudio gravado." else null
                hub.endRecording(key, duration, error)
                issue.value = error
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun notification(paused: Boolean): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        fun controlPending(action: String, code: Int) = PendingIntent.getService(this, code,
            Intent(this, RecordingService::class.java).setAction(action), flags)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(if (paused) "Gravação pausada" else "Gravação ativa")
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null,
                if (paused) "Retomar" else "Pausar", controlPending(if (paused) RESUME else PAUSE, 1)).build())
            .addAction(Notification.Action.Builder(null, "Finalizar", controlPending(STOP, 2)).build())
            .build()
    }

    override fun onDestroy() {
        recorder?.release()
        state.value = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val START = "recording.start"
        const val PAUSE = "recording.pause"
        const val RESUME = "recording.resume"
        const val STOP = "recording.stop"
        private const val CHANNEL = "recording"
        private const val NOTIFICATION = 41
        private const val MIN_FREE_BYTES = 16 * 1024 * 1024L
        private const val RESERVED_BYTES = 8 * 1024 * 1024L
        val state = MutableStateFlow<State?>(null)
        val issue = MutableStateFlow<String?>(null)
    }
}
