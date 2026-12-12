# Dermato Hub 0.1

## Decisões

- O app usa Kotlin com Compose/Material 3, corrotinas e Room. O adaptador Binder fica em Java para implementar diretamente a interface gerada pelo compilador AIDL e lidar com a diferença de transação das versões antigas. O restante da aplicação depende da interface de transcrição do domínio.

- Open Transcribe v5, a partir do Scrib em `a323a16b19c407a3d5f628c7cdf466c7cf634b1d`. A implementação de produção descobre serviços pela ação oficial. O usuário escolhe em cada tentativa, vendo o pacote. O gateway usa componente explícito, verifica assinatura e versão na execução e pede nova escolha se a identidade mudar. Consultamos o contrato, as declarações AIDL e a classe de serviço do Scrib antes de implementar. [Contrato oficial](https://github.com/23rd/Scrib/blob/a323a16b19c407a3d5f628c7cdf466c7cf634b1d/CONTRACT.md) · [Serviço upstream](https://github.com/23rd/Scrib/blob/a323a16b19c407a3d5f628c7cdf466c7cf634b1d/app/src/main/kotlin/org/scrib/transcriber/TranscriptionService.kt)
- O Binder recebe o descritor de leitura de um arquivo privado. A solicitação de arquivo usa `pt`; capacidades e modelo são consultados antes do envio. O gateway trata progresso acumulado, segmentos, callbacks terminais, desconexão e cancelamento. Para v1 e v2 o adaptador reconhece o código Binder original de erro, que mudou com a inclusão de segmentos na v3. A espera de conexão é de 15 segundos e a espera por callback é configurável, com 15 minutos por padrão.
- O arquivo original tem nome interno por UUID. Os metadados são registrados no atendimento, com um áudio por atendimento no MVP. Cada tentativa preserva preferências do provedor, horários, motor informado, texto bruto, texto parcial e edição quando presentes. Os segmentos são persistidos como chegam. Uma transcrição roda por vez. Ao reiniciar o processo, entradas pendentes ou ativas passam a interrompidas, com reenvio explícito pelo usuário.
- O serviço de microfone utiliza MediaRecorder com notificação e ações de pausa, retomada e finalização. Registra falta de espaço inicial, limite do arquivo, falhas da API e silenciamento informado pelo Android. A gravação iniciada em tela visível pode continuar quando a interface é fechada ou bloqueada.
- A retenção por idade é aplicada na abertura do processo e ao alterar a configuração. O padrão é remoção manual. Arquivos exportados e cópias feitas em outros aplicativos são geridos no destino.
- Os atalhos abrem endereços HTTPS informados pelo usuário. O transporte clínico fica a cargo de cópia ou compartilhamento explícito. Nenhum provedor pago, backend ou integração com o Painel SaitoVet foi introduzido.
- O app tem armazenamento privado, backup em nuvem e transferência entre dispositivos excluídos pelas regras do app e nenhum SDK de telemetria. O código não inclui permissão INTERNET. O usuário deve avaliar o aplicativo escolhido para transcrever e o destino de arquivos exportados. O módulo `test-provider` gera um APK separado e usa um processo distinto para exercitar o Binder e retorna frases fixas.

## Validação executada

- `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest :test-provider:assembleDebug` passou. Os dois testes unitários confirmaram os bytes do TXT em UTF-8, incluindo acentuação, espaços, quebras de linha e resultado vazio.
- `./gradlew :app:connectedDebugAndroidTest` passou no emulador Android 15 (API 35), com cinco testes e zero falhas. Três exercitaram Binder em outro aplicativo com descritor de arquivo, pedido em português, progresso, segmento, resultado, erro e compatibilidade do callback legado. Os outros dois verificaram Room, recuperação de interrupção e persistência independente do texto bruto, segmento e edição manual.
- A assinatura de debug e a ausência da permissão INTERNET foram conferidas no APK final. O APK foi instalado separadamente no emulador e a tela inicial exibiu as três abas. O provedor fake só é instalado para os testes e não integra o APK entregue.
- O emulador na nuvem não dispõe de aceleração KVM. A inicialização em software foi lenta. A primeira instrumentação sofreu um ANR durante a estabilização do Android. A segunda execução terminou com a suíte inteira aprovada.

## Limitações e pendências

- **Uso clínico bloqueado.** Esta versão usa arquivos e Room sem criptografia adicional com Android Keystore. Complete um desenho auditável para áudio e banco, com política de chaves e acesso por descritor, antes de usar dados reais. Avalie LGPD separadamente e revise qualquer uso no prontuário.
- A transcrição do Scrib, a gravação com bloqueio no Samsung, a qualidade e as métricas de desempenho exigem teste físico. O Android pode restringir atividades de fundo. Uma interrupção abrupta pode deixar um contêiner M4A incompleto e sem reprodução.
- O fluxo local cobre solicitação de arquivo. Captura para transcrição ao vivo e comparação automatizada de motores ficam para versões posteriores.
- Em disco, arquivo e banco operam em recursos distintos. Uma interrupção exata entre gravação/exclusão do arquivo e persistência do banco pode deixar arquivo órfão ou registro sem áudio. Associação de vários áudios por atendimento e limpeza automática de órfãos ainda estão pendentes.
- Antes de distribuir, revise as condições de licenciamento das declarações upstream e a assinatura para publicação. O APK atual usa assinatura de debug.

## Checklist físico no S25 Ultra

- [ ] Instalar o APK e preparar modelo no Scrib. Testar também Scrib ausente, modelo ausente e troca de provedor.
- [ ] Gravar cinco minutos de áudio simulado, pausar, retomar e finalizar. Importar M4A, MP3 e WAV pelo seletor e por compartilhamento. Reproduzir e reabrir após encerrar a interface.
- [ ] Transcrever fala sintética em português em modo avião. Comparar o TXT exportado com o retorno bruto, inclusive acentuação, espaços e quebras de linha.
- [ ] Cancelar, repetir, fechar o Scrib no meio de uma tentativa e reiniciar o Dermato Hub. Conferir estados, tentativas anteriores, segmentos e presença do áudio original.
- [ ] Gravar por 30 e 60 minutos com tela bloqueada. Testar permissão negada, armazenamento insuficiente e interrupção por outro uso do microfone.
- [ ] Comparar Parakeet e Whisper usando transcrição humana de referência. Registrar inserções, omissões, substituições e erros críticos em doses, negativas e termos dermatológicos. Registrar duração do áudio, latência, carga aproximada, temperatura observada e erros.
- [ ] Verificar permissões, logs, backup e tráfego no fluxo local. Validar exclusão em banco e arquivos, com confirmação, e retenção automática.
