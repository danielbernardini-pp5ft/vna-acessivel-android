package br.org.vnaacessivel.application

import br.org.vnaacessivel.domain.Complex
import br.org.vnaacessivel.domain.Measurement
import br.org.vnaacessivel.domain.SweepPoint
import br.org.vnaacessivel.domain.SwrRegion
import br.org.vnaacessivel.domain.formatDb
import br.org.vnaacessivel.domain.formatFrequencyHz
import br.org.vnaacessivel.domain.formatImpedance
import br.org.vnaacessivel.domain.formatQ
import br.org.vnaacessivel.domain.formatSwr
import br.org.vnaacessivel.domain.impedanceFromGamma
import br.org.vnaacessivel.domain.minSwrPoint
import br.org.vnaacessivel.domain.nearestPoint
import br.org.vnaacessivel.domain.s21Db
import br.org.vnaacessivel.domain.sortPoints
import br.org.vnaacessivel.domain.swrFromGamma
import br.org.vnaacessivel.domain.swrRegions
import br.org.vnaacessivel.domain.zeroReactanceFrequencyHz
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
    val bandwidthHz: Long? = null,
    val bandStartHz: Long? = null,
    val bandEndHz: Long? = null,
    val bandwidthLimitedBySweep: Boolean = false,
    val qFactor: Double? = null,
    val zeroReactanceFrequencyHz: Long? = null,
    val s21PeakFrequencyHz: Long? = null,
    val s21PeakDb: Double? = null,
    val s21Bandwidth3DbHz: Long? = null,
    val s21BandwidthLimitedBySweep: Boolean = false,
    val s21QFactor: Double? = null,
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
    val ordered = sortPoints(measurement.points)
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
    val resonanceFrequencyHz = best.first.frequencyHz
    val resonanceBand = regions.firstOrNull {
        resonanceFrequencyHz in it.startHz..it.endHz
    }
    val bandwidthHz = resonanceBand?.widthHz?.takeIf { it > 0L }
    val bandStartHz = resonanceBand?.startHz
    val bandEndHz = resonanceBand?.endHz
    val bandwidthLimitedBySweep = resonanceBand != null && (
        resonanceBand.startHz <= ordered.first().frequencyHz ||
            resonanceBand.endHz >= ordered.last().frequencyHz
        )
    val qFactor = if (bandwidthHz != null) {
        resonanceFrequencyHz.toDouble() / bandwidthHz.toDouble()
    } else {
        null
    }
    val zeroX = zeroReactanceFrequencyHz(ordered, measurement.z0, resonanceFrequencyHz)

    var s21PeakFrequencyHz: Long? = null
    var s21PeakDb: Double? = null
    var s21Bandwidth3DbHz: Long? = null
    var s21BandwidthLimitedBySweep = false
    var s21QFactor: Double? = null
    val s21Points = ordered.filter { it.s21 != null }
    if (s21Points.isNotEmpty()) {
        val peak = s21Points.maxByOrNull { s21Db(it.s21!!) }!!
        val peakDb = s21Db(peak.s21!!)
        s21PeakFrequencyHz = peak.frequencyHz
        s21PeakDb = peakDb
        val threshold = peakDb - 3.0
        val peakIndex = s21Points.indexOf(peak)
        var left = peakIndex
        while (left > 0 && s21Db(s21Points[left - 1].s21!!) >= threshold) left--
        var right = peakIndex
        while (right < s21Points.size - 1 && s21Db(s21Points[right + 1].s21!!) >= threshold) right++
        val start = s21Points[left].frequencyHz
        val end = s21Points[right].frequencyHz
        val width = end - start
        if (width > 0L) {
            s21Bandwidth3DbHz = width
            s21QFactor = peak.frequencyHz.toDouble() / width.toDouble()
        }
        s21BandwidthLimitedBySweep = start <= s21Points.first().frequencyHz ||
            end >= s21Points.last().frequencyHz
    }

    return AnalysisResult(
        minSwr = best.second,
        minFrequencyHz = resonanceFrequencyHz,
        minPoint = best.first,
        minImpedance = impedanceFromGamma(best.first.s11, measurement.z0),
        z0 = measurement.z0,
        swrLimit = swrLimit,
        regions = regions,
        targetFrequencyHz = targetFrequencyHz,
        targetPoint = targetPoint,
        targetSwr = targetSwr,
        targetDistanceHz = targetDistance,
        bandwidthHz = bandwidthHz,
        bandStartHz = bandStartHz,
        bandEndHz = bandEndHz,
        bandwidthLimitedBySweep = bandwidthLimitedBySweep,
        qFactor = qFactor,
        zeroReactanceFrequencyHz = zeroX,
        s21PeakFrequencyHz = s21PeakFrequencyHz,
        s21PeakDb = s21PeakDb,
        s21Bandwidth3DbHz = s21Bandwidth3DbHz,
        s21BandwidthLimitedBySweep = s21BandwidthLimitedBySweep,
        s21QFactor = s21QFactor,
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

fun formatAnalysis(
    result: AnalysisResult,
    decimals: Int = 3,
    includeAdvanced: Boolean = false,
): String {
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
    if (includeAdvanced) {
        lines.add("")
        lines.add("Métricas automáticas")
        lines.add(
            "Frequência de ressonância (menor ROE): " +
                formatFrequencyHz(result.minFrequencyHz)
        )
        if (result.bandwidthHz != null && result.bandStartHz != null && result.bandEndHz != null) {
            lines.add(
                "Largura de banda automática (ROE <= ${formatSwr(result.swrLimit)}): " +
                    "de ${formatFrequencyHz(result.bandStartHz)} a " +
                    "${formatFrequencyHz(result.bandEndHz)}; largura " +
                    formatFrequencyHz(result.bandwidthHz)
            )
            if (result.bandwidthLimitedBySweep) {
                lines.add(
                    "Observação: a faixa com ROE abaixo do limite atingiu o limite da " +
                        "varredura; a largura real pode ser maior."
                )
            }
        } else {
            lines.add(
                "Largura de banda automática: não disponível; a ROE mínima não " +
                    "atinge o limite ${formatSwr(result.swrLimit)}."
            )
        }
        lines.add(
            "Fator Q estimado da ressonância (frequência / largura de banda): " +
                formatQ(result.qFactor)
        )
        if (result.zeroReactanceFrequencyHz != null) {
            lines.add(
                "Frequência com X = 0 (interpolada): " +
                    formatFrequencyHz(result.zeroReactanceFrequencyHz)
            )
        }
        if (result.s21PeakFrequencyHz != null) {
            lines.add(
                "S21: pico de ganho ${formatDb(result.s21PeakDb ?: 0.0)} em " +
                    formatFrequencyHz(result.s21PeakFrequencyHz)
            )
            if (result.s21Bandwidth3DbHz != null) {
                lines.add(
                    "Largura de banda de -3 dB do S21: " +
                        formatFrequencyHz(result.s21Bandwidth3DbHz) +
                        "; fator Q estimado do S21: ${formatQ(result.s21QFactor)}"
                )
            } else {
                lines.add("Largura de banda de -3 dB do S21: não disponível com os pontos medidos.")
            }
            if (result.s21BandwidthLimitedBySweep) {
                lines.add(
                    "Observação: a largura de banda de -3 dB do S21 atingiu o limite da " +
                        "varredura; o valor real pode ser maior."
                )
            }
            lines.add(
                "Observação: S21, atraso de grupo e largura de banda de -3 dB do S21 " +
                    "só são válidos com calibração de 2 portas (THRU + ISOLN) na faixa medida."
            )
        } else {
            lines.add(
                "S21: não disponível nesta medição. Atraso de grupo, ganho e largura " +
                    "de banda de -3 dB exigem S21."
            )
        }
    }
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
