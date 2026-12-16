package br.org.vnaacessivel.application

import br.org.vnaacessivel.domain.Complex
import br.org.vnaacessivel.domain.Measurement
import br.org.vnaacessivel.domain.SweepPoint
import br.org.vnaacessivel.domain.SwrRegion
import br.org.vnaacessivel.domain.formatFrequencyHz
import br.org.vnaacessivel.domain.formatImpedance
import br.org.vnaacessivel.domain.formatSwr
import br.org.vnaacessivel.domain.impedanceFromGamma
import br.org.vnaacessivel.domain.minSwrPoint
import br.org.vnaacessivel.domain.nearestPoint
import br.org.vnaacessivel.domain.swrFromGamma
import br.org.vnaacessivel.domain.swrRegions
import java.util.Locale

data class AnalysisResult(
    val minSwr: Double,
    val minFrequencyHz: Long,
    val minPoint: SweepPoint,
    val minImpedance: Complex?,
    val z0: Double,
    val swrLimit: Double,
    val regions: List<SwrRegion>,
    val targetFrequencyHz: Long? = null,
    val targetPoint: SweepPoint? = null,
    val targetSwr: Double? = null,
    val targetDistanceHz: Long? = null,
)

data class ComparisonResult(
    val first: AnalysisResult,
    val second: AnalysisResult,
    val minSwrDelta: Double,
    val minFrequencyDeltaHz: Long,
    val targetSwrDelta: Double?,
    val firstBandwidthHz: Long,
    val secondBandwidthHz: Long,
    val bandwidthDeltaHz: Long,
)

fun analyze(
    measurement: Measurement,
    targetFrequencyHz: Long? = null,
    swrLimit: Double = 2.0,
): AnalysisResult {
    if (measurement.points.isEmpty()) {
        throw IllegalArgumentException("A medição não possui pontos para análise.")
    }
    if (swrLimit <= 1.0) {
        throw IllegalArgumentException("O limite de ROE deve ser maior que 1:1.")
    }
    val best = minSwrPoint(measurement.points)
        ?: throw IllegalArgumentException("A medição não possui pontos para análise.")
    val regions = swrRegions(measurement.points, swrLimit)
    var targetPoint: SweepPoint? = null
    var targetSwr: Double? = null
    var targetDistance: Long? = null
    if (targetFrequencyHz != null) {
        targetPoint = nearestPoint(measurement.points, targetFrequencyHz)
        if (targetPoint != null) {
            targetSwr = swrFromGamma(targetPoint.s11)
            targetDistance = kotlin.math.abs(targetPoint.frequencyHz - targetFrequencyHz)
        }
    }
    return AnalysisResult(
        minSwr = best.second,
        minFrequencyHz = best.first.frequencyHz,
        minPoint = best.first,
        minImpedance = impedanceFromGamma(best.first.s11, measurement.z0),
        z0 = measurement.z0,
        swrLimit = swrLimit,
        regions = regions,
        targetFrequencyHz = targetFrequencyHz,
        targetPoint = targetPoint,
        targetSwr = targetSwr,
        targetDistanceHz = targetDistance,
    )
}

fun compare(
    first: Measurement,
    second: Measurement,
    targetFrequencyHz: Long? = null,
    swrLimit: Double = 2.0,
): ComparisonResult {
    val firstResult = analyze(first, targetFrequencyHz, swrLimit)
    val secondResult = analyze(second, targetFrequencyHz, swrLimit)
    val targetDelta = if (firstResult.targetSwr != null && secondResult.targetSwr != null) {
        secondResult.targetSwr - firstResult.targetSwr
    } else {
        null
    }
    val firstBandwidth = bandwidthNearMin(firstResult)
    val secondBandwidth = bandwidthNearMin(secondResult)
    return ComparisonResult(
        first = firstResult,
        second = secondResult,
        minSwrDelta = secondResult.minSwr - firstResult.minSwr,
        minFrequencyDeltaHz = secondResult.minFrequencyHz - firstResult.minFrequencyHz,
        targetSwrDelta = targetDelta,
        firstBandwidthHz = firstBandwidth,
        secondBandwidthHz = secondBandwidth,
        bandwidthDeltaHz = secondBandwidth - firstBandwidth,
    )
}

private fun bandwidthNearMin(result: AnalysisResult): Long {
    for (region in result.regions) {
        if (result.minFrequencyHz in region.startHz..region.endHz) return region.widthHz
    }
    return 0L
}

fun formatAnalysis(result: AnalysisResult, decimals: Int = 3): String {
    val lines = mutableListOf(
        "Análise de antena",
        "Limite de ROE adotado: ${formatSwr(result.swrLimit)}",
        "Menor ROE na varredura: ${formatSwr(result.minSwr)} em " +
            formatFrequencyHz(result.minFrequencyHz),
        "Impedância no menor ROE: ${formatImpedance(result.minImpedance, decimals)}",
    )
    if (result.targetFrequencyHz != null && result.targetPoint != null) {
        lines.add("Frequência-alvo: ${formatFrequencyHz(result.targetFrequencyHz)}")
        lines.add(
            "Ponto medido mais próximo: ${formatFrequencyHz(result.targetPoint.frequencyHz)}" +
                " (distância ${formatFrequencyHz(result.targetDistanceHz ?: 0L)})"
        )
        lines.add(
            if (result.targetSwr != null) {
                "ROE no ponto mais próximo: ${formatSwr(result.targetSwr)}"
            } else {
                "ROE no ponto mais próximo: não disponível"
            }
        )
        lines.add(
            "Impedância no ponto mais próximo: " +
                formatImpedance(
                    result.targetPoint.let { impedanceFromGamma(it.s11, result.z0) },
                    decimals,
                )
        )
    }
    if (result.regions.isNotEmpty()) {
        lines.add(
            "Regiões contínuas com ROE menor ou igual a " +
                "${formatSwr(result.swrLimit)}: ${result.regions.size}"
        )
        result.regions.forEachIndexed { index, region ->
            lines.add(
                "Região ${index + 1}: de ${formatFrequencyHz(region.startHz)} a " +
                    "${formatFrequencyHz(region.endHz)}; largura " +
                    "${formatFrequencyHz(region.widthHz)}; menor ROE " +
                    "${formatSwr(region.minSwr)} em ${formatFrequencyHz(region.minFrequencyHz)}."
            )
        }
    } else {
        lines.add("Nenhuma região contínua atendeu ao limite de ROE adotado na varredura.")
    }
    lines.add(
        "Observação: o menor ROE é um mínimo dentro da varredura realizada, não " +
            "necessariamente a ressonância física global da antena."
    )
    return lines.joinToString("\n")
}

fun formatComparison(result: ComparisonResult, decimals: Int = 3): String {
    val lines = mutableListOf(
        "Comparação de medições",
        "Menor ROE da primeira medição: ${formatSwr(result.first.minSwr)} em " +
            formatFrequencyHz(result.first.minFrequencyHz),
        "Menor ROE da segunda medição: ${formatSwr(result.second.minSwr)} em " +
            formatFrequencyHz(result.second.minFrequencyHz),
        "Variação do menor ROE (segunda menos primeira): " +
            String.format(Locale.US, "%+.3f", result.minSwrDelta),
        "Variação da frequência de menor ROE (segunda menos primeira): " +
            String.format(Locale.US, "%+.6f MHz", result.minFrequencyDeltaHz / 1_000_000.0),
    )
    if (result.targetSwrDelta != null) {
        lines.add(
            "Variação do ROE na frequência-alvo: " +
                String.format(Locale.US, "%+.3f", result.targetSwrDelta)
        )
    }
    val bandwidthDelta = result.bandwidthDeltaHz
    val bandwidthDeltaText = (if (bandwidthDelta >= 0) "+" else "-") +
        formatFrequencyHz(kotlin.math.abs(bandwidthDelta))
    lines.add(
        "Largura de banda na região do menor ROE: " +
            "primeira ${formatFrequencyHz(result.firstBandwidthHz)}; " +
            "segunda ${formatFrequencyHz(result.secondBandwidthHz)}; " +
            "variação $bandwidthDeltaText."
    )
    lines.add(
        "As diferenças dependem de calibração, cabos, conectores, montagem e ambiente."
    )
    return lines.joinToString("\n")
}
