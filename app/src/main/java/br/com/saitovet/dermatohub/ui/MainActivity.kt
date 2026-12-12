package br.com.saitovet.dermatohub.ui

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.saitovet.dermatohub.HubApp
import br.com.saitovet.dermatohub.data.*
import br.com.saitovet.dermatohub.domain.ProviderCapabilities
import br.com.saitovet.dermatohub.domain.Transcriber
import br.com.saitovet.dermatohub.export.TranscriptExport
import br.com.saitovet.dermatohub.recording.RecordingService
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val hub get() = (application as HubApp).hub
    private val feedback = MutableStateFlow<String?>(null)
    private val sharedAudio = MutableStateFlow<SharedAudio?>(null)
    private val importing = MutableStateFlow(false)
    private val opened = MutableStateFlow<String?>(null)
    private val playing = MutableStateFlow<String?>(null)
    private var player: MediaPlayer? = null
    private var importFields = Fields()
    private var recordFields = Fields()
    private var exportRun: String? = null
    private val importPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importAudio(uri, null, importFields)
    }
    private val exportPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val runId = exportRun
        exportRun = null
        if (uri != null && runId != null) attempt("Falha ao salvar o TXT.") {
            val raw = hub.raw(runId) ?: error("O resultado foi excluído.")
            withContext(Dispatchers.IO) { TranscriptExport.write(contentResolver, uri, raw) }
            feedback.value = "TXT salvo."
        }
    }
    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) checkNotificationPermission() else feedback.value = "Permissão de microfone negada."
    }
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording()
        else feedback.value = "Permita notificações para controlar a gravação com a tela bloqueada."
    }

    private data class Fields(val patient: String = "", val kind: String = "Consulta")
    private data class SharedAudio(val uri: Uri, val mime: String?)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString("opened")?.let { opened.value = it }
        importFields = Fields(savedInstanceState?.getString("importPatient").orEmpty(),
            savedInstanceState?.getString("importKind") ?: "Consulta")
        recordFields = Fields(savedInstanceState?.getString("recordPatient").orEmpty(),
            savedInstanceState?.getString("recordKind") ?: "Consulta")
        exportRun = savedInstanceState?.getString("exportRun")
        val incoming = savedInstanceState?.getString("inboundUri")
        if (savedInstanceState == null) readShared(intent)
        else if (incoming != null) sharedAudio.value = SharedAudio(Uri.parse(incoming), savedInstanceState.getString("inboundMime"))
        setContent { Theme { Screen() } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("opened", opened.value)
        outState.putString("exportRun", exportRun)
        outState.putString("inboundUri", sharedAudio.value?.uri?.toString())
        outState.putString("inboundMime", sharedAudio.value?.mime)
        outState.putString("importPatient", importFields.patient)
        outState.putString("importKind", importFields.kind)
        outState.putString("recordPatient", recordFields.patient)
        outState.putString("recordKind", recordFields.kind)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readShared(intent)
    }

    private fun readShared(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        val mime = intent.type
        @Suppress("DEPRECATION")
        val uri = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        val file = uri ?: intent.clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.uri
        if (file?.scheme == "content" && (mime?.startsWith("audio/") == true || mime == "video/mp4")) {
            sharedAudio.value = SharedAudio(file, mime)
        } else {
            feedback.value = "Compartilhe um único arquivo de áudio com acesso de leitura."
        }
    }

    private fun attempt(fallback: String, task: suspend () -> Unit) {
        lifecycleScope.launch {
            try {
                task()
            } catch (error: CancellationException) {
                throw error
            } catch (_: SecurityException) {
                feedback.value = "O Android recusou o acesso solicitado."
            } catch (error: IllegalArgumentException) {
                feedback.value = error.message ?: fallback
            } catch (_: Exception) {
                feedback.value = fallback
            }
        }
    }

    private fun importAudio(uri: Uri, mime: String?, fields: Fields) {
        if (importing.value) return
        importing.value = true
        attempt("Não foi possível importar. Verifique o formato, o acesso e o espaço disponível.") {
            try {
                opened.value = hub.import(uri, mime, fields.patient, fields.kind)
            } finally {
                importing.value = false
            }
        }
    }

    private fun requestRecording(fields: Fields) {
        recordFields = fields
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            checkNotificationPermission()
        } else {
            microphone.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun checkNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startRecording()
        }
    }

    private fun startRecording() {
        val command = Intent(this, RecordingService::class.java).setAction(RecordingService.START)
            .putExtra("patient", recordFields.patient).putExtra("kind", recordFields.kind)
        attempt("Mantenha a tela do app aberta ao iniciar a gravação.") {
            RecordingService.issue.value = null
            startForegroundService(command)
        }
    }

    private fun recordingCommand(action: String) {
        startService(Intent(this, RecordingService::class.java).setAction(action))
    }

    private fun toggleAudio(item: Consultation) {
        if (playing.value == item.id) { stopAudio(); return }
        stopAudio()
        val media = MediaPlayer()
        player = media
        try {
            media.setDataSource(hub.audio.file(item.id).absolutePath)
            media.setOnPreparedListener { if (player === it) it.start() }
            media.setOnCompletionListener { if (player === it) stopAudio() }
            media.setOnErrorListener { _, _, _ ->
                stopAudio()
                feedback.value = "Não foi possível reproduzir o áudio."
                true
            }
            playing.value = item.id
            media.prepareAsync()
        } catch (_: Exception) {
            stopAudio()
            feedback.value = "Não foi possível reproduzir o áudio."
        }
    }

    private fun stopAudio() {
        player?.release()
        player = null
        playing.value = null
    }

    override fun onStop() {
        stopAudio()
        super.onStop()
    }

    private fun openLink(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            feedback.value = "Nenhum aplicativo pode abrir esse endereço."
        }
    }

    @Composable
    private fun Screen() {
        val items by hub.consultations.collectAsStateWithLifecycle(emptyList())
        val runs by hub.runs.collectAsStateWithLifecycle(emptyList())
        val segments by hub.segments.collectAsStateWithLifecycle(emptyList())
        val rawProgress by hub.progress.collectAsStateWithLifecycle()
        val recording by RecordingService.state.collectAsStateWithLifecycle()
        val recordingIssue by RecordingService.issue.collectAsStateWithLifecycle()
        val message by feedback.collectAsStateWithLifecycle()
        val inbound by sharedAudio.collectAsStateWithLifecycle()
        val busy by importing.collectAsStateWithLifecycle()
        val selectedId by opened.collectAsStateWithLifecycle()
        val audioPlaying by playing.collectAsStateWithLifecycle()
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var patient by rememberSaveable { mutableStateOf("") }
        var kind by rememberSaveable { mutableStateOf("Consulta") }
        var consent by rememberSaveable { mutableStateOf(false) }
        var demo by rememberSaveable { mutableStateOf(false) }

        val fields = Fields(patient.trim(), kind.trim().ifBlank { "Consulta" })
        val selected = items.firstOrNull { it.id == selectedId }
        Scaffold(bottomBar = {
            NavigationBar {
                listOf("Hoje", "Histórico", "Ajustes").forEachIndexed { index, name ->
                    NavigationBarItem(selected = tab == index, onClick = {
                        tab = index
                        opened.value = null
                    }, icon = {}, label = { Text(name) }, alwaysShowLabel = true)
                }
            }
        }) { padding ->
            key(tab, selected?.id) {
                Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Dermato Hub", style = MaterialTheme.typography.headlineMedium)
                    Text("Versão de teste. Use apenas áudio e dados simulados.",
                        color = MaterialTheme.colorScheme.error)
                    if (message != null || recordingIssue != null) {
                        Text(message ?: recordingIssue.orEmpty(), color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { feedback.value = null; RecordingService.issue.value = null }) {
                            Text("Dispensar mensagem")
                        }
                    }
                    if (recording != null) {
                        RecordingControls(checkNotNull(recording))
                    }
                    if (selected != null) {
                        Button(onClick = { opened.value = null; stopAudio() }) { Text("Voltar à lista") }
                        Detail(selected, runs.filter { it.consultationId == selected.id }, segments,
                            rawProgress, audioPlaying == selected.id)
                    } else when (tab) {
                        0 -> {
                            Text("Novo atendimento", style = MaterialTheme.typography.titleLarge)
                            OutlinedTextField(patient, { patient = it }, label = { Text("Nome ou código opcional") },
                                modifier = Modifier.fillMaxWidth(), singleLine = true)
                            OutlinedTextField(kind, { kind = it }, label = { Text("Tipo de atendimento") },
                                modifier = Modifier.fillMaxWidth(), singleLine = true)
                            Toggle("Confirmo que usarei somente dados simulados", demo) { demo = it }
                            Toggle("Tenho consentimento para gravar", consent) { consent = it }
                            Button(enabled = demo && consent && recording == null, onClick = { requestRecording(fields) }) {
                                Text("Iniciar gravação")
                            }
                            OutlinedButton(enabled = demo && !busy, onClick = {
                                importFields = fields
                                importPicker.launch(arrayOf("audio/*", "video/mp4"))
                            }) { Text(if (busy) "Importando…" else "Importar áudio") }
                            Text("Fila", style = MaterialTheme.typography.titleLarge)
                            val queue = items.filter { it.stage != Stage.COMPLETE }
                            if (queue.isEmpty()) Text("Nenhum atendimento na fila.")
                            queue.forEach { ConsultationCard(it) }
                        }
                        1 -> {
                            Text("Histórico", style = MaterialTheme.typography.titleLarge)
                            if (items.isEmpty()) Text("Nenhum atendimento salvo.")
                            items.forEach { ConsultationCard(it) }
                        }
                        2 -> Settings()
                    }
                }
            }
        }

        inbound?.let { incoming ->
            AlertDialog(onDismissRequest = { sharedAudio.value = null },
                title = { Text("Importar áudio compartilhado?") },
                text = { Text("Confirme que o arquivo contém apenas dados simulados.") },
                confirmButton = { TextButton(enabled = !busy, onClick = {
                    sharedAudio.value = null
                    importAudio(incoming.uri, incoming.mime, fields)
                }) { Text("Importar áudio de teste") } },
                dismissButton = { TextButton(onClick = { sharedAudio.value = null }) { Text("Cancelar") } })
        }
    }

    @Composable
    private fun RecordingControls(state: RecordingService.State) {
        var time by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(state) {
            while (true) {
                time = SystemClock.elapsedRealtime()
                delay(1000)
            }
        }
        Text(if (state.paused) "Gravação pausada" else "Microfone ativo", style = MaterialTheme.typography.titleLarge)
        Text(formatDuration(state.duration(maxOf(time, state.startedAt ?: 0))))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { recordingCommand(if (state.paused) RecordingService.RESUME else RecordingService.PAUSE) }) {
                Text(if (state.paused) "Retomar" else "Pausar")
            }
            Button(onClick = { recordingCommand(RecordingService.STOP) }) { Text("Finalizar") }
        }
    }

    @Composable
    private fun ConsultationCard(item: Consultation) {
        OutlinedCard(onClick = { opened.value = item.id }, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(item.patient.ifBlank { item.kind }, style = MaterialTheme.typography.titleMedium)
                Text(date(item.createdAt) + " · " + item.stage.title)
            }
        }
    }

    @Composable
    private fun Detail(item: Consultation, runs: List<TranscriptionRun>, segments: List<TranscriptSegment>,
                       progress: String?, isPlaying: Boolean) {
        var providers by remember { mutableStateOf<List<Transcriber>?>(null) }
        var delete by remember { mutableStateOf(false) }
        var send by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
        val active = runs.firstOrNull { it.stage == Stage.WAITING || it.stage == Stage.TRANSCRIBING }
        val blocked = active != null || item.stage == Stage.RECORDING
        Text(item.patient.ifBlank { item.kind }, style = MaterialTheme.typography.headlineSmall)
        Text(listOfNotNull(item.kind, date(item.createdAt), item.durationMs?.let(::formatDuration), item.stage.title)
            .joinToString(" · "))
        item.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (item.stage != Stage.RECORDING) {
            OutlinedButton(onClick = { toggleAudio(item) }) {
                Text(if (isPlaying) "Parar reprodução" else "Reproduzir áudio")
            }
        }
        if (active == null && !blocked) {
            Button(onClick = { providers = hub.provider.discover() }) {
                Text(if (runs.isEmpty()) "Escolher transcritor" else "Nova tentativa")
            }
        }
        if (active != null) {
            OutlinedButton(onClick = { attempt("Falha ao cancelar.") { hub.cancel(active) } }) {
                Text("Cancelar tentativa")
            }
            if (active.stage == Stage.TRANSCRIBING) {
                Text("Transcrição em andamento")
                if (progress != null) SelectionContainer { Text(progress) }
            }
        }
        runs.forEach { run ->
            key(run.id) {
                Text(date(run.createdAt) + " · " + run.stage.title, style = MaterialTheme.typography.titleMedium)
                var diagnostics by remember { mutableStateOf(false) }
                TextButton(onClick = { diagnostics = !diagnostics }) {
                    Text(if (diagnostics) "Ocultar diagnóstico" else "Ver diagnóstico")
                }
                if (diagnostics) {
                    Text("Provedor: ${run.provider.substringBefore('/')}")
                    CapabilityDetails(run.contractVersion, run.engine, run.engineVersion, run.modelReady)
                    Text("Duração do áudio: ${item.durationMs?.let(::formatDuration) ?: "indisponível"}")
                    val duration = run.processingMs?.let { "%.3f s".format(Locale.forLanguageTag("pt-BR"), it / 1000.0) }
                    Text("Tempo de processamento: ${duration ?: "indisponível"}")
                    Text(run.error?.let { "Erro: $it" } ?: "Sem erro registrado")
                } else {
                    run.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                val raw = run.raw
                if (raw != null) {
                    Text("Texto bruto", style = MaterialTheme.typography.labelLarge)
                    SelectionContainer { Text(raw.ifEmpty { "O transcritor retornou texto vazio." }) }
                    OutlinedButton(onClick = {
                        exportRun = run.id
                        exportPicker.launch("transcricao-${run.id}.txt")
                    }) { Text("Exportar TXT bruto") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { send = raw to false }) { Text("Copiar bruto") }
                        OutlinedButton(onClick = { send = raw to true }) { Text("Compartilhar") }
                    }
                    var edit by remember { mutableStateOf(false) }
                    var draft by remember(run.edited) { mutableStateOf(run.edited ?: raw) }
                    run.edited?.let {
                        Text("Versão editada", style = MaterialTheme.typography.labelLarge)
                        SelectionContainer { Text(it) }
                        TextButton(onClick = { send = it to false }) { Text("Copiar edição") }
                    }
                    TextButton(onClick = { edit = !edit }) { Text(if (edit) "Fechar edição" else "Editar cópia") }
                    if (edit) {
                        OutlinedTextField(draft, { draft = it }, modifier = Modifier.fillMaxWidth(),
                            label = { Text("Versão editada") })
                        Button(onClick = {
                            attempt("Falha ao salvar a edição.") { hub.edit(run.id, draft); edit = false }
                        }) { Text("Salvar edição") }
                    }
                } else if (run.stage != Stage.TRANSCRIBING) {
                    run.partial?.let {
                        Text("Texto parcial")
                        SelectionContainer { Text(it) }
                    }
                }
                val timed = segments.filter { it.runId == run.id }
                if (timed.isNotEmpty()) {
                    Text("Segmentos enviados pelo transcritor", style = MaterialTheme.typography.labelLarge)
                    timed.forEach {
                        Text("${formatDuration(it.startMs)}–${formatDuration(it.endMs)}  ${it.text}")
                    }
                }
                HorizontalDivider()
            }
        }
        TextButton(enabled = !blocked, onClick = { delete = true }) { Text("Excluir atendimento") }

        providers?.let { choices ->
            AlertDialog(onDismissRequest = { providers = null }, title = { Text("Escolher transcritor") },
                text = {
                    Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                        if (choices.isEmpty()) {
                            Text("Instale o Scrib, abra o aplicativo e baixe um modelo com suporte a português.")
                            TextButton(onClick = { openLink(Uri.parse(SCRIB_DOWNLOAD)) }) { Text("Abrir F-Droid") }
                        } else {
                            Text("O aplicativo escolhido receberá acesso de leitura a este áudio.")
                            choices.forEach { provider ->
                                OutlinedButton(onClick = {
                                    providers = null
                                    attempt("Não foi possível iniciar a tentativa.") { hub.enqueue(item.id, provider) }
                                }) { Text(provider.label) }
                            }
                        }
                    }
                }, confirmButton = { TextButton(onClick = { providers = null }) { Text("Fechar") } })
        }
        if (delete) {
            AlertDialog(onDismissRequest = { delete = false }, title = { Text("Excluir atendimento?") },
                text = { Text("O áudio, as tentativas e suas versões de texto serão removidos deste aparelho.") },
                confirmButton = { TextButton(onClick = {
                    delete = false
                    stopAudio()
                    attempt("Não foi possível excluir o atendimento.") { hub.delete(item.id); opened.value = null }
                }) { Text("Excluir") } },
                dismissButton = { TextButton(onClick = { delete = false }) { Text("Cancelar") } })
        }
        send?.let { (text, share) ->
            AlertDialog(onDismissRequest = { send = null },
                title = { Text(if (share) "Compartilhar texto?" else "Copiar texto?") },
                text = { Text(if (share) "O aplicativo escolhido poderá armazenar ou enviar o texto."
                    else "O texto será colocado na área de transferência do Android.") },
                confirmButton = { TextButton(onClick = {
                    send = null
                    if (share) {
                        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                        startActivity(Intent.createChooser(intent, "Compartilhar transcrição"))
                    } else {
                        val clip = ClipData.newPlainText("Transcrição", text)
                        if (Build.VERSION.SDK_INT >= 33) {
                            clip.description.extras = android.os.PersistableBundle().apply {
                                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                            }
                        }
                        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                        feedback.value = "Texto copiado."
                    }
                }) { Text(if (share) "Escolher destino" else "Copiar") } },
                dismissButton = { TextButton(onClick = { send = null }) { Text("Cancelar") } })
        }
    }

    @Composable
    private fun CapabilityDetails(contract: Int?, engine: String?, engineVersion: String?, modelReady: Boolean?) {
        Text("Contrato AIDL: ${contract ?: "não informado"}")
        Text("Motor informado: ${listOfNotNull(engine, engineVersion).joinToString(" · ").ifBlank { "não informado" }}")
        val model = when (modelReady) {
            true -> "pronto"
            false -> "indisponível"
            null -> "não informado"
        }
        Text("Modelo: $model")
    }

    @Composable
    private fun Settings() {
        val preferences = hub.settings
        var providers by remember { mutableStateOf(hub.provider.discover()) }
        var inspection by remember { mutableStateOf<Transcriber?>(null) }
        var inspectionResult by remember { mutableStateOf<ProviderCapabilities?>(null) }
        var inspectionError by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(inspection) {
            inspectionResult = null
            inspectionError = null
            val selected = inspection ?: return@LaunchedEffect
            try {
                inspectionResult = hub.provider.inspect(selected)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                inspectionError = error.message ?: "Falha ao consultar o transcritor."
            }
        }
        var retention by rememberSaveable { mutableStateOf(preferences.getInt("retentionDays", 0).toString()) }
        var timeout by rememberSaveable { mutableStateOf(preferences.getInt("idleMinutes", 15).toString()) }
        var confirmRetention by remember { mutableStateOf<Int?>(null) }
        Text("Transcritores instalados", style = MaterialTheme.typography.titleLarge)
        if (providers.isEmpty()) Text("Nenhum provedor Open Transcribe encontrado.")
        providers.forEach { provider ->
            Text(provider.label)
            TextButton(onClick = { inspection = provider }) { Text("Diagnosticar provedor") }
            TextButton(onClick = {
                val launch = packageManager.getLaunchIntentForPackage(provider.packageName)
                if (launch == null) feedback.value = "Abra o aplicativo pela tela inicial do Android."
                else startActivity(launch)
            }) { Text("Abrir para configurar") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { providers = hub.provider.discover() }) { Text("Atualizar lista") }
            TextButton(onClick = { openLink(Uri.parse(SCRIB_DOWNLOAD)) }) { Text("Instalar Scrib") }
        }
        inspection?.let { selected ->
            AlertDialog(onDismissRequest = { inspection = null },
                title = { Text("Diagnóstico do transcritor") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(selected.label)
                        val result = inspectionResult
                        val failure = inspectionError
                        when {
                            result != null -> CapabilityDetails(result.contractVersion, result.engine,
                                result.engineVersion, result.modelReady)
                            failure != null -> Text(failure, color = MaterialTheme.colorScheme.error)
                            else -> Text("Consultando capacidades locais…")
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { inspection = null }) { Text("Fechar") } })
        }
        Text("Selecione e baixe no Scrib um modelo para português, como Whisper multilíngue ou Parakeet TDT 0.6B V3 quando disponível.")
        OutlinedTextField(timeout, { timeout = it }, label = { Text("Minutos sem resposta (1 a 120)") },
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        TextButton(enabled = timeout.toIntOrNull() in 1..120, onClick = {
            preferences.edit().putInt("idleMinutes", timeout.toInt()).apply()
            feedback.value = "Tempo de espera salvo."
        }) { Text("Salvar tempo de espera") }

        Text("Retenção local", style = MaterialTheme.typography.titleLarge)
        Text("A retenção é aplicada ao abrir o processo e ao salvar esta configuração. Use 0 para exclusão manual.")
        OutlinedTextField(retention, { retention = it }, label = { Text("Dias de retenção (0 a 3650)") },
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        TextButton(enabled = retention.toIntOrNull() in 0..3650, onClick = { confirmRetention = retention.toInt() }) {
            Text("Salvar retenção")
        }
        confirmRetention?.let { days ->
            AlertDialog(onDismissRequest = { confirmRetention = null }, title = { Text("Aplicar retenção?") },
                text = { Text(if (days == 0) "Os atendimentos serão excluídos apenas manualmente."
                    else "Os atendimentos elegíveis com mais de $days dias serão excluídos deste aparelho.") },
                confirmButton = { TextButton(onClick = {
                    confirmRetention = null
                    attempt("Não foi possível aplicar a retenção.") { hub.setRetention(days); feedback.value = "Retenção salva." }
                }) { Text("Aplicar") } },
                dismissButton = { TextButton(onClick = { confirmRetention = null }) { Text("Cancelar") } })
        }

        Text("Projetos ChatGPT", style = MaterialTheme.typography.titleLarge)
        listOf("Escriba Clínica", "Montador de Laudos", "Consultor Sênior").forEachIndexed { index, title ->
            key(index) {
                val key = "project_$index"
                var saved by rememberSaveable { mutableStateOf(preferences.getString(key, "").orEmpty()) }
                var url by rememberSaveable { mutableStateOf(saved) }
                val uri = Uri.parse(url.trim())
                val valid = uri.scheme == "https" && !uri.host.isNullOrBlank()
                OutlinedTextField(url, { url = it }, label = { Text(title) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = url.isBlank() || valid, onClick = {
                        saved = url.trim()
                        preferences.edit().putString(key, saved).apply()
                    }) { Text("Salvar endereço") }
                    TextButton(enabled = saved.isNotEmpty(), onClick = { openLink(Uri.parse(saved)) }) { Text("Abrir") }
                }
            }
        }
    }

    @Composable
    private fun Toggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = change)
            Text(label)
        }
    }

    private fun date(value: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(value))

    private fun formatDuration(value: Long): String {
        val seconds = value / 1000
        return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    }

    private companion object {
        const val SCRIB_DOWNLOAD = "https://f-droid.org/packages/org.scrib.transcriber/"
    }
}

@Composable
private fun Theme(content: @Composable () -> Unit) {
    val palette = if (isSystemInDarkTheme()) darkColorScheme(
        primary = Color(0xFFB8C99E), onPrimary = Color(0xFF273419),
        background = Color(0xFF1C1612), surface = Color(0xFF241C16),
        onBackground = Color(0xFFF2E4CC), onSurface = Color(0xFFF2E4CC),
        secondary = Color(0xFFE0BA80)
    ) else lightColorScheme(
        primary = Color(0xFF5B6B45), onPrimary = Color.White,
        background = Color(0xFFFFFAF0), surface = Color(0xFFFFFAF0),
        onBackground = Color(0xFF3D2B1F), onSurface = Color(0xFF3D2B1F),
        secondary = Color(0xFF745629), secondaryContainer = Color(0xFFE4D2A8),
        error = Color(0xFFA5502E)
    )
    MaterialTheme(colorScheme = palette, content = content)
}
