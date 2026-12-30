# VNA Acessível

Aplicativo Android nativo, com suporte a TalkBack, para operar o NanoVNA e modelos compatíveis com comandos de texto (USB CDC ACM).

## Recursos

- Conexão USB com NanoVNA e modelos compatíveis, além de simulador sem hardware.
- Varredura, medições, marcadores interpolados, S21 acessível (dB, módulo, fase e atraso de grupo), ressonância, largura de banda automática, fator Q, bateria do NanoVNA (tensão via comando vbat), histórico e exportação JSON/CSV/TXT/Touchstone.
- Calibração OPEN/SHORT/LOAD/THRU/ISOLN, DONE, CAL ON/OFF e slots 0 a 4.
- Assistente de calibração guiado passo a passo: OSL de 1 porta ou OSL + THRU + ISOLN de 2 portas, com conferência por varredura com carga LOAD de 50 Ω e salvamento em slot.
- Registro local das calibrações salvas: nome, faixa, pontos e data, exibido na tela de Calibração.
- Cartão microSD do NanoVNA: lista, download para o armazenamento do celular/tablet e exclusão de arquivos pelos comandos `sd_list`, `sd_read` e `sd_delete` do firmware. O aplicativo não grava nem carrega calibrações `.cal` no cartão pelo USB; para isso, use o menu SD CARD do NanoVNA.
- Telas adaptáveis a celulares e tablets: conteúdo centralizado com largura máxima e margens maiores em telas grandes, com rolagem em retrato e paisagem.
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

## Relatórios automáticos de erro (diagnóstico)

O aplicativo envia relatórios de erro automaticamente para o GitHub, igual ao AntennaLab/Nanolab. Quando ocorre um erro, o relatório é enviado na hora, sem precisar abrir nenhuma tela. A opção **Enviar relatórios de erro automaticamente** já vem **ligada** por padrão e pode ser desligada em **Configurações**.

- Cada relatório inclui versão, aparelho, sistema, conexão USB, últimas trocas de protocolo com o NanoVNA, eventos recentes e pilha de erro. Tokens, senhas, e-mails e caminhos pessoais são removidos antes do envio.
- Os relatórios são guardados em `filesDir/diagnostics` no celular. Se não houver conexão, ficam pendentes e são reenviados depois (JobService imediato e periódico a cada 6 horas).
- O Worker `vna-acessivel-diagnostics` recebe os relatórios e cria uma issue com o rótulo `diagnostics` em `danielbernardini-pp5ft/vna-acessivel-android`.
- A tela **Ferramentas > Diagnóstico e relatórios de erro** é opcional: serve só para ver os relatórios, gerar um relatório manual com prévia, enviar pendentes ou apagar relatórios locais. Você não precisa abrir essa tela para enviar erros.
- Para baixar e analisar as issues: `cd tools/diagnostics && npm install && npm run fetch` (ou `node fetch-reports.mjs`).
- O endereço do serviço pode ser trocado no build com `-PvnaDiagnosticsUrl=...` ou `VNA_DIAGNOSTICS_URL`.

## Cartão microSD

O slot microSD do NanoVNA serve para guardar calibrações (`.cal`), medições Touchstone (`.s1p`, `.s2p`), capturas de tela (BMP/TIF), despejo do firmware (`.bin`) e scripts (`.cmd`). O firmware 1.2.44 expõe pelo console USB apenas `sd_list`, `sd_read` e `sd_delete`. Por isso, o aplicativo permite listar, baixar e excluir arquivos, mas não salvar, renomear ou carregar `.cal` no cartão. O download usa o seletor de documentos do Android (SAF) para escolher onde salvar. Nomes de arquivo com espaços ou aspas são recusados, pois o console do NanoVNA separa argumentos por espaço.

No simulador, o cartão vem com arquivos fictícios (`cal_fm.cal` e `medicao_fm.s2p`) e pode ser testado sem hardware. No hardware real, a disponibilidade depende de o cartão estar inserido e do firmware oferecer os comandos SD.

## Uso com outros NanoVNA

O aplicativo aceita dispositivos USB CDC ACM e prioriza nomes que contenham "NanoVNA". Compatibilidade dos modelos com console de texto:

| Modelo | Suporte | Observações |
| --- | --- | --- |
| NanoVNA-H e NanoVNA-H4 | Sim, validado em hardware real no H4 | Usa `scan` quando disponível; `sweep`, `frequencies`, `data 0/1` como alternativa. |
| NanoVNA-F original | Sim, protocolo implementado em simulador fiel; há relato real do firmware 1.0.2 by BH5HNU (flyoob) | **Console antigo:** sem `info`, `version`, `scan`, `vbat` e cartão SD; `help` lista comandos (`pause`, `resume`, `sweep`, `data`, `cal`, sem `scan`); usa **101 pontos fixos**, `sweep início fim` sem pontos, imprime `usage:` ao aplicar faixa e responde `Command not recognised.` em `info`/`version`/`SN`; firmware aparece como `original (sem comando version)`. **Firmware 1.0.2:** `info` responde `NanoVNA Shell`; `version` informa `NanoVNA-F ... Firmware 1.0.2`; `help` tem `scan`, `pause`, `resume`, `sweep`; `sweep` aceita início, fim e pontos. O app lê modelo e firmware do `version`, limita o F original a **101 pontos** e pausa a varredura contínua antes de cada coleta/consulta `cal`, com tempo maior, para a calibração não expirar. Calibração por `cal`, `save` e `recall`. |
| NanoVNA-F V2 e F V3 | Sim, protocolo de texto; não validado em hardware real | Usa `info`/`help`; se `scan` não retornar dados, o app usa `sweep` + `frequencies` + `data 0/1`. |
| NanoVNA-H antigo / clones de console textual | Parcial, não validado | Se o console não informar pontos, o app tenta `sweep` com 3 argumentos e depois com 2 argumentos. |
| NanoVNA V2, V2 Plus/Plus4, S-A-A-2, LiteVNA, VNA6000 | Não suportado | Usam protocolo binário próprio e exigem driver específico. |

No NanoVNA-F original, a faixa típica é 50 kHz a 1 GHz ou 1,5 GHz conforme o firmware, mas o firmware não informa os limites; o app não bloqueia frequências e mostra uma observação na tela de conexão. Use 101 pontos nas varreduras e no assistente de calibração. O teste físico com NanoVNA-F ainda depende de conectar o equipamento ao celular por USB OTG; o suporte atual foi verificado com transporte simulado fiel ao protocolo do firmware.