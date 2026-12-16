# Relatório — Fase 2: estrutura Android

Data: 15/12/2026

## Ambiente

- Projeto Android: `C:\Users\Daniel\Documents\vna-acessivel-android`
- JDK 17 (Temurin 17.0.21.1): `C:\Users\Daniel\AndroidDev\jdk17`
- Android SDK (platform-tools, platforms;android-34, build-tools;34.0.0): `C:\Users\Daniel\AndroidDev\sdk`
- Gradle 8.7, Android Gradle Plugin 8.5.2, Kotlin 1.9.24
- Aparelho: POCO F2 Pro (`lmi`), Android 12 (API 31), MIUI V140
- Depuração: ADB sem fio em `192.168.1.157:5555` (e USB em `854ba217`)

## Configuração necessária no aparelho (MIUI)

- Opções do desenvolvedor: **Instalar via USB** ativado.
- Opções do desenvolvedor: **Depuração USB (configurações de segurança)** ativado.

Sem esses itens, o MIUI bloqueia a instalação por ADB com
`INSTALL_FAILED_USER_RESTRICTED`.

Para usar o NanoVNA na porta USB, o ADB deve ficar por Wi-Fi:
`adb tcpip 5555` e `adb connect 192.168.1.157:5555`.

## Projeto criado

- `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `local.properties`
- `app/build.gradle.kts` — `applicationId` `br.org.vnaacessivel`, minSdk 26, targetSdk 34, versão 0.1.0
- `app/src/main/AndroidManifest.xml` — declara `android.hardware.usb.host` como opcional
- `MainActivity.kt` — tela inicial com as 8 áreas
- `SectionActivity.kt` — tela de cada área (conteúdo provisório)
- `res/layout/activity_main.xml`, `res/layout/activity_section.xml`
- `res/values/strings.xml`, `res/values/themes.xml`
- `res/drawable/ic_arrow_back.xml`

## Resultado

- APK de depuração gerado e instalado no POCO F2 Pro.
- Caminho do APK: `app\build\outputs\apk\debug\app-debug.apk`
- Verificação com UIAutomator no aparelho:
  - 8 botões na ordem: Conexão, Varredura, Calibração, Medições, Marcadores, Histórico, Ferramentas, Configurações.
  - Cada botão tem descrição acessível ("Abrir área ...") e alvo de 64 dp de altura.
  - A tela de cada área abre e a barra superior tem botão "Voltar" com descrição acessível.
  - O botão Voltar retorna à tela inicial.

## Não verificado ainda

- Fala real do TalkBack (requer teste prático com o usuário).
- Teste em emulador (não usado).
- Comunicação USB com o NanoVNA (Fase 3).

## Pendências para a Fase 3

- Transporte USB OTG (CDC ACM), detecção, permissão, desconexão e reconexão.
- Simulador separado e identificado.
- No aparelho: instalar o app, conectar o NanoVNA por adaptador OTG e validar
  com o aparelho físico.
