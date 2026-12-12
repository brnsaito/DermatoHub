Primeiro pré-lançamento para validação física no Galaxy S25 Ultra. Use apenas gravações e dados simulados.

## Instalação

1. No Galaxy, baixe **DermatoHub-v0.1.0-alpha.1-debug.apk** nos arquivos desta release. Abra-o pelo gerenciador de arquivos e permita **Instalar apps desconhecidos** para o aplicativo usado, caso o Android solicite.
2. Instale e abra o [Scrib oficial](https://f-droid.org/packages/org.scrib.transcriber/). Selecione e baixe um modelo compatível com português.
3. Abra o Dermato Hub. Em **Ajustes → Diagnosticar provedor**, confira se o Scrib foi detectado e se o modelo aparece como pronto. Depois ative o modo avião, importe ou grave um áudio simulado e selecione o Scrib para transcrever.
4. Abra o atendimento e toque em **Ver diagnóstico** na tentativa para consultar os tempos, os dados anunciados pelo Scrib e eventuais erros.

O APK tem assinatura de debug. Se o Android recusar a atualização de uma instalação anterior assinada com outra chave, a desinstalação da versão anterior apaga os dados locais dela. Exporte qualquer material de teste que precisar preservar antes de desinstalar.

## Changelog

- Gravação, pausa, retomada, importação e reprodução de áudio. Histórico e fila locais que preservam tentativas e exportam o texto bruto em UTF-8.
- Integração com provedores Open Transcribe por AIDL e solicitação em português.
- Diagnóstico local do provedor em Ajustes, com versão do contrato, motor e prontidão do modelo quando reportados. A consulta não envia áudio.
- Diagnóstico por tentativa com duração do áudio, tempo decorrido entre o início do processamento e o encerramento, incluindo conexão ao provedor, e resultado ou erro. O tempo exclui a espera na fila.
- CI com build e testes unitários e instrumentados no Android 15.

## Limitações conhecidas

- A transcrição com o Scrib real e a gravação prolongada no Galaxy ainda aguardam validação física. Os testes automatizados de IPC usam um provedor simulado.
- O armazenamento é privado ao app. A criptografia adicional com Android Keystore ainda está pendente para uso clínico.
- Tentativas anteriores a esta atualização e tentativas interrompidas pelo encerramento do processo podem exibir dados de diagnóstico indisponíveis.
- A transcrição usa um arquivo por solicitação. O reconhecimento, a configuração e o download de modelos são responsabilidade do Scrib. A consulta exibe apenas os metadados informados pelo serviço.
- O fluxo de transcrição permanece local e sem APIs pagas. A integração com assistentes GPT fica para depois da validação física.

## Checklist físico

- [ ] Instalar o APK e confirmar a versão `0.1.0-alpha.1`.
- [ ] Testar Scrib ausente, instalado com modelo indisponível e instalado com modelo pronto. Registrar o pacote, a versão AIDL e o motor exibidos.
- [ ] Em modo avião e com o modelo pronto, transcrever uma gravação simulada em português. Conferir o tempo de processamento, a duração e o TXT bruto, incluindo acentos e quebras de linha.
- [ ] Gravar por cinco minutos, pausar, retomar e finalizar. Importar M4A, MP3 e WAV por seletor e compartilhamento. Reproduzir após reabrir o app.
- [ ] Cancelar e repetir uma tentativa, interromper o Scrib e reiniciar o Dermato Hub durante outro teste. Verificar estados, erros, histórico e preservação do áudio.
- [ ] Gravar por 30 e 60 minutos com tela bloqueada. Verificar permissões negadas, conflito de microfone e espaço insuficiente.
- [ ] Anotar versão do Android/One UI, versão e motor do Scrib, latência, variação aproximada de bateria, temperatura observada e erros de reconhecimento. Usar apenas dados simulados.
