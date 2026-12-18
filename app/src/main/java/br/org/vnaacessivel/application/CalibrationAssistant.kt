package br.org.vnaacessivel.application

import br.org.vnaacessivel.domain.SweepConfig
import java.util.Locale

enum class CalibrationAssistantType(val label: String) {
    OSL("OSL (1 porta)"),
    FULL_2PORT("OSL + THRU + ISOLN (2 portas)"),
}

enum class CalibrationStepKind(val label: String) {
    PREPARE("Preparar"),
    OPEN("OPEN"),
    SHORT("SHORT"),
    LOAD("LOAD"),
    THRU("THRU"),
    ISOLN("ISOLN"),
    DONE("Finalizar"),
    VERIFY("Conferir"),
    SAVE("Salvar"),
}

data class CalibrationAssistantStep(
    val kind: CalibrationStepKind,
    val title: String,
    val instruction: String,
    val actionLabel: String,
)

/**
 * Plano e validações do assistente de calibração. Os passos seguem o
 * protocolo do firmware 1.2.44 e usam os nomes Porta 1 e Porta 2.
 */
object CalibrationAssistant {

    const val MAX_LOAD_SWR = 1.5

    private val KNOWN_FLAGS = setOf(
        "load", "open", "short", "thru", "isoln", "es", "er", "et", "caled",
    )

    fun steps(type: CalibrationAssistantType): List<CalibrationStepKind> = when (type) {
        CalibrationAssistantType.OSL -> listOf(
            CalibrationStepKind.PREPARE,
            CalibrationStepKind.OPEN,
            CalibrationStepKind.SHORT,
            CalibrationStepKind.LOAD,
            CalibrationStepKind.DONE,
            CalibrationStepKind.VERIFY,
            CalibrationStepKind.SAVE,
        )
        CalibrationAssistantType.FULL_2PORT -> listOf(
            CalibrationStepKind.PREPARE,
            CalibrationStepKind.OPEN,
            CalibrationStepKind.SHORT,
            CalibrationStepKind.LOAD,
            CalibrationStepKind.THRU,
            CalibrationStepKind.ISOLN,
            CalibrationStepKind.DONE,
            CalibrationStepKind.VERIFY,
            CalibrationStepKind.SAVE,
        )
    }

    /** Normaliza a resposta do comando `cal`: minúsculas, sem apóstrofo, só flags conhecidas. */
    fun parseFlags(raw: String): Set<String> {
        val cleaned = raw.lowercase(Locale.US)
            .replace("'", "")
            .replace("\u2019", "")
        return cleaned.split(Regex("\\s+"))
            .map { it.trim() }
            .filter { it in KNOWN_FLAGS }
            .toSet()
    }

    fun requiredFlags(step: CalibrationStepKind, type: CalibrationAssistantType): Set<String> =
        when (step) {
            CalibrationStepKind.PREPARE -> emptySet()
            CalibrationStepKind.OPEN -> setOf("open")
            CalibrationStepKind.SHORT -> setOf("open", "short")
            CalibrationStepKind.LOAD -> setOf("open", "short", "load")
            CalibrationStepKind.THRU -> setOf("open", "short", "load", "thru")
            CalibrationStepKind.ISOLN -> setOf("open", "short", "load", "thru", "isoln")
            CalibrationStepKind.DONE -> {
                if (type == CalibrationAssistantType.FULL_2PORT) {
                    setOf("load", "es", "er", "et", "caled")
                } else {
                    setOf("load", "es", "er", "caled")
                }
            }
            CalibrationStepKind.VERIFY, CalibrationStepKind.SAVE -> emptySet()
        }

    /**
     * Confere a resposta de `cal` depois de cada comando.
     * Devolve null quando o estado é o esperado; caso contrário, a mensagem de erro.
     */
    fun validateStatus(
        step: CalibrationStepKind,
        type: CalibrationAssistantType,
        raw: String,
    ): String? {
        val trimmed = raw.trim()
        val lower = trimmed.lowercase(Locale.US)
        if (lower.contains("not recognised") || lower.contains("not recognized") ||
            lower.contains("unknown command") || lower.contains("error") ||
            lower.startsWith("usage")
        ) {
            return "O equipamento não aceitou a consulta do estado da calibração. " +
                "Resposta: $trimmed"
        }
        val flags = parseFlags(trimmed)
        if (step == CalibrationStepKind.PREPARE) {
            if (flags.isEmpty()) return null
            return "A calibração anterior ainda está ativa no equipamento. " +
                "Não foi possível iniciar uma calibração nova."
        }
        val required = requiredFlags(step, type)
        if (required.isEmpty()) return null
        val missing = required - flags
        if (missing.isEmpty()) return null
        val names = missing.map { flagName(it) }.joinToString(", ")
        return "O equipamento não confirmou o passo ${step.label}. " +
            "Estado incompleto: falta $names. Resposta do equipamento: " +
            (if (trimmed.isEmpty()) "vazia" else trimmed)
    }

    fun flagName(flag: String): String = when (flag) {
        "load" -> "LOAD"
        "open" -> "OPEN"
        "short" -> "SHORT"
        "thru" -> "THRU"
        "isoln" -> "ISOLN"
        "es" -> "Es"
        "er" -> "Er"
        "et" -> "Et"
        "caled" -> "calibração ativa"
        else -> flag
    }

    fun describe(
        kind: CalibrationStepKind,
        type: CalibrationAssistantType,
        config: SweepConfig,
        slot: Int,
        name: String,
    ): CalibrationAssistantStep {
        val start = formatMhz(config.startHz)
        val stop = formatMhz(config.stopHz)
        return when (kind) {
            CalibrationStepKind.PREPARE -> CalibrationAssistantStep(
                kind = kind,
                title = "Preparar faixa e redefinir",
                instruction = "Confira a configuração antes de começar.\n" +
                    "Tipo: ${type.label}.\n" +
                    "Faixa: $start MHz a $stop MHz, com ${config.points} pontos.\n" +
                    "Slot de destino: $slot. Nome: $name.\n" +
                    "Atenção: ao continuar, o app vai aplicar esta faixa e apagar a " +
                    "calibração atual do NanoVNA. Isso é necessário para começar uma " +
                    "calibração nova.\n" +
                    "Toque em Aplicar faixa e redefinir quando estiver pronto.",
                actionLabel = "Aplicar faixa e redefinir",
            )
            CalibrationStepKind.OPEN -> CalibrationAssistantStep(
                kind = kind,
                title = "Coletar OPEN",
                instruction = "Conecte o padrão OPEN na Porta 1.\n" +
                    "O OPEN é o conector sem pino central.\n" +
                    "Confira a conexão e toque em Coletar OPEN.",
                actionLabel = "Coletar OPEN",
            )
            CalibrationStepKind.SHORT -> CalibrationAssistantStep(
                kind = kind,
                title = "Coletar SHORT",
                instruction = "Retire o OPEN e conecte o padrão SHORT na Porta 1.\n" +
                    "O SHORT é o conector com o pino central ligado à malha.\n" +
                    "Confira a conexão e toque em Coletar SHORT.",
                actionLabel = "Coletar SHORT",
            )
            CalibrationStepKind.LOAD -> CalibrationAssistantStep(
                kind = kind,
                title = "Coletar LOAD",
                instruction = "Retire o SHORT e conecte a carga LOAD de 50 Ω na Porta 1.\n" +
                    "Confira a conexão e toque em Coletar LOAD.",
                actionLabel = "Coletar LOAD",
            )
            CalibrationStepKind.THRU -> CalibrationAssistantStep(
                kind = kind,
                title = "Coletar THRU",
                instruction = "Conecte um cabo coaxial entre a Porta 1 e a Porta 2.\n" +
                    "Confira as duas conexões e toque em Coletar THRU.",
                actionLabel = "Coletar THRU",
            )
            CalibrationStepKind.ISOLN -> CalibrationAssistantStep(
                kind = kind,
                title = "Coletar ISOLN",
                instruction = "Conecte a carga LOAD de 50 Ω na Porta 2.\n" +
                    "Deixe a Porta 1 aberta, sem conector.\n" +
                    "Confira e toque em Coletar ISOLN.",
                actionLabel = "Coletar ISOLN",
            )
            CalibrationStepKind.DONE -> CalibrationAssistantStep(
                kind = kind,
                title = "Finalizar calibração",
                instruction = "Confira se todos os padrões foram coletados.\n" +
                    "Ao tocar em Finalizar calibração, o NanoVNA calcula os fatores " +
                    "de correção e ativa a calibração.",
                actionLabel = "Finalizar calibração",
            )
            CalibrationStepKind.VERIFY -> CalibrationAssistantStep(
                kind = kind,
                title = "Conferir com LOAD",
                instruction = "Coloque a carga LOAD de 50 Ω na Porta 1.\n" +
                    "O app vai fazer uma varredura de conferência na faixa calibrada.\n" +
                    "A ROE máxima deve ficar até ${formatSwrLimit(MAX_LOAD_SWR)}.\n" +
                    "Toque em Verificar calibração.",
                actionLabel = "Verificar calibração",
            )
            CalibrationStepKind.SAVE -> CalibrationAssistantStep(
                kind = kind,
                title = "Salvar no slot $slot",
                instruction = "A etapa de conferência foi concluída.\n" +
                    "A calibração será salva no slot $slot com o nome \"$name\".\n" +
                    "Ao salvar, ela substitui o que houver nesse slot.\n" +
                    "Toque em Salvar no slot $slot.",
                actionLabel = "Salvar no slot $slot",
            )
        }
    }

    private fun formatSwrLimit(value: Double): String =
        String.format(Locale.US, "%.2f:1", value)

    private fun formatMhz(hz: Long): String =
        if (hz % 1_000_000L == 0L) (hz / 1_000_000L).toString()
        else String.format(Locale.US, "%.6f", hz / 1_000_000.0)
}
