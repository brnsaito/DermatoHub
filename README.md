# Dermato Hub 0.1

Aplicativo Android local para gravar ou importar áudio, solicitar uma transcrição a um aplicativo Open Transcribe e revisar e exportar o resultado. Use somente dados simulados nesta versão de teste. O áudio e o banco ficam na área privada do Android com backup desabilitado. A proteção adicional com Android Keystore ainda precisa ser implementada antes do uso clínico.

## Compilar

O build na nuvem usa Linux x86-64, JDK completo 21, Android SDK 35, Build Tools 35.0.0 e Gradle Wrapper 8.11.1. A aplicação usa AGP 8.9.3, Kotlin 2.1.20 e Room 2.7.1. O código é compilado para Java 17. O Android mínimo é 9 (API 28), com alvo 35. Use a versão completa do JDK, com `javac`.

```sh
sdkmanager "platforms;android-35" "build-tools;35.0.0" "platform-tools"
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :test-provider:assembleDebug
```

No Windows, use `gradlew.bat`. Configure `ANDROID_HOME` ou aponte `sdk.dir` em `local.properties` para o SDK. Em ambientes com proxy corporativo, configure o proxy e a cadeia de confiança na JVM, mantendo a verificação TLS. O APK de debug sai em `app/build/outputs/apk/debug/app-debug.apk`. Com Android disponível por ADB, execute `./gradlew :app:connectedDebugAndroidTest`. Faça a validação com o Scrib em uma rodada separada, depois de remover o provedor fake com `adb uninstall br.com.saitovet.dermatohub.testprovider`.

## Instalar no Galaxy S25 Ultra

1. Instale o Scrib pela distribuição oficial e abra o aplicativo. Escolha um modelo que ofereça português e aguarde o download. Use Whisper multilíngue ou Parakeet TDT 0.6B V3 se o build instalado oferecer esse modelo. A seleção de modelo ocorre no Scrib. [Scrib no F-Droid](https://f-droid.org/packages/org.scrib.transcriber/)
2. Conecte o aparelho com depuração USB autorizada e execute `adb install -r app/build/outputs/apk/debug/app-debug.apk`. Também é possível transferir o APK e abri-lo no aparelho, autorizando a origem da instalação quando solicitado. Este build usa assinatura de debug.
3. Em **Hoje**, confirme o uso de dados simulados. Para gravar, confirme também consentimento e conceda microfone e notificações. Ou importe um M4A, MP3 ou WAV via seletor do Android.
4. Abra o atendimento, toque em **Escolher transcritor** e selecione explicitamente o Scrib. A solicitação usa português. Para testar o fluxo local, ative modo avião após preparar o modelo.
5. Abra a tentativa concluída para reproduzir o áudio e exportar o texto bruto em UTF-8. **Editar cópia** salva outro texto na mesma tentativa. Copiar e compartilhar exigem confirmação. Em **Ajustes**, configure os endereços dos Projetos ChatGPT se quiser abri-los manualmente.

## Organização

- `domain` define o contrato de transcrição, artefatos e interfaces futuras para processamento clínico e Painel SaitoVet.
- `data` salva atendimentos, áudio privado, tentativas e segmentos. `workflow` coordena a fila e recupera interrupções.
- `recording` controla a captura AAC/M4A por serviço de primeiro plano. `transcription` encapsula o Binder e o contrato Open Transcribe.
- `ui` apresenta Hoje, Histórico e Ajustes com Compose. `export` grava o texto do serviço em UTF-8, preservando espaços e quebras de linha.

Veja as decisões, limitações e o roteiro físico em [docs/STATUS.md](docs/STATUS.md). Consulte a revisão e licença das declarações AIDL em [third-party/README.md](third-party/README.md).

## Pré-lançamento para validação física

Veja a [release v0.1.0-alpha.1](https://github.com/brnsaito/DermatoHub/releases/tag/v0.1.0-alpha.1) e o [roteiro de instalação e testes](docs/RELEASE-v0.1.0-alpha.1.md). Em **Ajustes**, use **Diagnosticar provedor**. No histórico de cada atendimento, use **Ver diagnóstico** na tentativa.
