# Atualização automática do VNA Acessível

## Como funciona

- Ao abrir o aplicativo, ele consulta o manifesto JSON de atualizações e agenda uma verificação imediata.
- Uma verificação periódica roda a cada 6 horas em segundo plano (JobScheduler, mantida após reinício do aparelho).
- Se o `versionCode` do manifesto for maior que o instalado, o aplicativo baixa o APK para a pasta interna `updates`, confere o SHA-256 (quando informado) e guarda o aviso.
- Quando há uma versão pronta, o aplicativo mostra um aviso ao abrir (diálogo "Atualização disponível") e publica uma notificação, se a permissão de notificações estiver concedida.
- A tela **Ferramentas > Atualização do aplicativo** mostra a versão instalada, o estado, as notas da versão e os botões **Verificar atualizações agora** e **Instalar atualização**.
- O Android não permite instalação silenciosa para aplicativos comuns. O aplicativo abre o instalador do sistema e o usuário confirma a instalação. Na primeira vez o Android também pede para permitir a instalação de fontes desconhecidas para o VNA Acessível.

## Endereço padrão (GitHub Releases)

O build já vem configurado para consultar:

`https://github.com/danielbernardini-pp5ft/vna-acessivel-android/releases/latest/download/update.json`

O manifesto e o APK ficam como arquivos da release mais recente do repositório. O aplicativo segue o redirecionamento HTTPS do GitHub.

Para trocar o endereço no build, use `gradle.properties`:

```properties
vnaUpdateUrl=https://seu-endereco.example/vna-acessivel/update.json
```

Ou passe na linha de comando:

```bash
./gradlew.bat assembleDebug -PvnaUpdateUrl=https://seu-endereco.example/vna-acessivel/update.json
```

## Publicar uma nova versão no GitHub

1. Atualize os valores padrão `versionCode` e `versionName` em `app/build.gradle.kts` (ou passe `-PvnaVersionCode` e `-PvnaVersionName`).
2. Gere e teste o APK:

```bash
./gradlew.bat testDebugUnitTest assembleDebug --no-daemon
cp app/build/outputs/apk/debug/app-debug.apk vna-acessivel-0.5.0.apk
```

3. Gere o `update.json` com o SHA-256 do APK:

```bash
python tools/release/make_update_manifest.py \
  --version-code 4 \
  --version-name 0.5.0 \
  --apk-url https://github.com/danielbernardini-pp5ft/vna-acessivel-android/releases/download/v0.5.0/vna-acessivel-0.5.0.apk \
  --apk vna-acessivel-0.5.0.apk \
  --notes "Descrição das mudanças." \
  --output update.json
```

4. Publique a release com os dois arquivos:

```bash
gh release create v0.5.0 vna-acessivel-0.5.0.apk update.json \
  --title "VNA Acessível 0.5.0" \
  --notes "Descrição das mudanças."
```

O APK publicado e o APK instalado precisam ter a mesma assinatura. As versões publicadas até agora usam a chave de depuração da máquina de desenvolvimento; para atualizar sem desinstalar, compile na mesma máquina. Para produção, configure uma chave de release fixa no build.

Builds de depuração aceitam HTTP para testes locais; o build de release deve usar HTTPS.

## Formato do manifesto (`update.json`)

```json
{
  "versionCode": 4,
  "versionName": "0.5.0",
  "apkUrl": "https://github.com/danielbernardini-pp5ft/vna-acessivel-android/releases/download/v0.5.0/vna-acessivel-0.5.0.apk",
  "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
  "releaseNotes": "Correções e melhorias."
}
```

- `versionCode`: inteiro maior que o da versão instalada.
- `versionName`: texto exibido ao usuário.
- `apkUrl`: URL HTTPS do APK.
- `sha256`: opcional, mas recomendado; se presente, o aplicativo recusa o APK com hash diferente.
- `releaseNotes`: opcional; texto lido pelo TalkBack e exibido na tela de atualização.

## Registro local das calibrações

Na tela **Calibração**, o campo **Nome da calibração** e o botão **Salvar calibração** gravam também um registro local com nome, faixa de frequência, quantidade de pontos e data/hora. O registro aparece na seção **Registro local das calibrações salvas** para os slots 0 a 4. Salvar novamente no mesmo slot atualiza o registro correspondente. O firmware do NanoVNA não informa os metadados dos slots, por isso o registro é mantido no aparelho.
