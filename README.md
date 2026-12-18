# VNA Acessível

Aplicativo Android nativo, com suporte a TalkBack, para operar o NanoVNA e modelos compatíveis com comandos de texto (USB CDC ACM).

## Recursos

- Conexão USB com NanoVNA e modelos compatíveis, além de simulador sem hardware.
- Varredura, medições, marcadores interpolados, S21 acessível (dB, módulo, fase e atraso de grupo), ressonância, largura de banda automática, fator Q, bateria do NanoVNA (tensão via comando vbat), histórico e exportação JSON/CSV/TXT/Touchstone.
- Calibração OPEN/SHORT/LOAD/THRU/ISOLN, DONE, CAL ON/OFF e slots 0 a 4.
- Assistente de calibração guiado passo a passo: OSL de 1 porta ou OSL + THRU + ISOLN de 2 portas, com conferência por varredura com carga LOAD de 50 Ω e salvamento em slot.
- Registro local das calibrações salvas: nome, faixa, pontos e data, exibido na tela de Calibração.
- Atualização automática via manifesto JSON publicado nas releases do GitHub.

## Requisitos de build

- JDK 17.
- Android SDK com plataforma 34 (`ANDROID_HOME`).
- Gradle Wrapper incluído no projeto.

```bash
export JAVA_HOME="C:\Users\Daniel\AndroidDev\jdk17"
export ANDROID_HOME="C:\Users\Daniel\AndroidDev\sdk"
./gradlew.bat testDebugUnitTest assembleDebug --no-daemon
```

O APK de depuração fica em `app/build/outputs/apk/debug/app-debug.apk`.

## Atualizações

O endereço padrão do manifesto é:

`https://github.com/danielbernardini-pp5ft/vna-acessivel-android/releases/latest/download/update.json`

O manifesto pode ser trocado no build com `-PvnaUpdateUrl=...`. O APK publicado e o APK instalado precisam usar a mesma chave de assinatura. Veja os detalhes em [docs/ATUALIZACOES.md](docs/ATUALIZACOES.md).

## Uso com outros NanoVNA

O aplicativo aceita dispositivos USB CDC ACM e prioriza nomes que contenham "NanoVNA". Modelos que usam protocolo binário próprio, como o NanoVNA V2, exigem driver específico.
