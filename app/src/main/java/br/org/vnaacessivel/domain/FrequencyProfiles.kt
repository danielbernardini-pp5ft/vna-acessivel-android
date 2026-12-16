package br.org.vnaacessivel.domain

const val CHANNEL_FIRST = 141
const val CHANNEL_LAST = 300
const val CHANNEL_STEP_HZ = 200_000L
const val CHANNEL_BASE_HZ = 76_100_000L

data class FrequencyBand(
    val name: String,
    val startHz: Long,
    val stopHz: Long,
    val description: String,
)

data class SweepProfile(
    val name: String,
    val startHz: Long,
    val stopHz: Long,
    val description: String,
)

data class FMChannel(
    val number: Int,
    val frequencyHz: Long,
    val category: String,
)

data class ReferenceFrequency(
    val band: String,
    val frequencyHz: Long,
    val description: String,
)

val FM_EXTENDED = FrequencyBand(
    "FM estendida", 76_000_000, 87_400_000, "Subfaixa estendida de radiodifusão FM."
)
val FM_RADCOM = FrequencyBand(
    "Radiodifusão Comunitária",
    87_400_000,
    88_000_000,
    "Subfaixa destinada à Radiodifusão Comunitária."
)
val FM_CONVENTIONAL = FrequencyBand(
    "FM convencional", 88_000_000, 108_000_000, "Faixa convencional de FM."
)
val FM_FULL = FrequencyBand(
    "FM completa", 76_000_000, 108_000_000, "Faixa completa de 76 a 108 MHz."
)
val FM_BANDS = listOf(FM_EXTENDED, FM_RADCOM, FM_CONVENTIONAL, FM_FULL)

const val CATEGORY_EXTENDED = "FM estendida"
const val CATEGORY_RADCOM = "RadCom"
const val CATEGORY_CONVENTIONAL = "FM convencional"

val RESERVED_RADCOM_CHANNELS = setOf(198, 199, 200)

fun fmChannelFrequencyHz(number: Int): Long {
    if (number < CHANNEL_FIRST || number > CHANNEL_LAST) {
        throw IllegalArgumentException(
            "O canal deve estar entre $CHANNEL_FIRST e $CHANNEL_LAST."
        )
    }
    return CHANNEL_BASE_HZ + CHANNEL_STEP_HZ * (number - CHANNEL_FIRST)
}

fun fmChannelCategory(number: Int): String {
    if (number in RESERVED_RADCOM_CHANNELS) return CATEGORY_RADCOM
    if (number < CHANNEL_FIRST || number > CHANNEL_LAST) {
        throw IllegalArgumentException("Número de canal FM fora da faixa de 141 a 300.")
    }
    if (fmChannelFrequencyHz(number) < FM_RADCOM.startHz) return CATEGORY_EXTENDED
    return CATEGORY_CONVENTIONAL
}

fun fmChannels(): List<FMChannel> =
    (CHANNEL_FIRST..CHANNEL_LAST).map {
        FMChannel(it, fmChannelFrequencyHz(it), fmChannelCategory(it))
    }

fun channelForFrequency(frequencyHz: Long): Int? {
    val offset = frequencyHz - CHANNEL_BASE_HZ
    if (offset < 0 || offset % CHANNEL_STEP_HZ != 0L) return null
    val number = CHANNEL_FIRST + (offset / CHANNEL_STEP_HZ).toInt()
    return if (number in CHANNEL_FIRST..CHANNEL_LAST) number else null
}

val HAM_REFERENCES = listOf(
    ReferenceFrequency("160 metros", 1_900_000, "Referência de conveniência."),
    ReferenceFrequency("80 metros", 3_750_000, "Referência de conveniência."),
    ReferenceFrequency("40 metros", 7_100_000, "Referência de conveniência."),
    ReferenceFrequency("30 metros", 10_125_000, "Referência de conveniência."),
    ReferenceFrequency("20 metros", 14_200_000, "Referência de conveniência."),
    ReferenceFrequency("17 metros", 18_100_000, "Referência de conveniência."),
    ReferenceFrequency("15 metros", 21_200_000, "Referência de conveniência."),
    ReferenceFrequency("12 metros", 24_950_000, "Referência de conveniência."),
    ReferenceFrequency("10 metros", 28_500_000, "Referência de conveniência."),
    ReferenceFrequency("6 metros", 50_000_000, "Referência de conveniência."),
    ReferenceFrequency("2 metros", 146_000_000, "Referência de conveniência."),
    ReferenceFrequency("70 centímetros", 435_000_000, "Referência de conveniência."),
)

fun fmProfiles(): List<SweepProfile> =
    FM_BANDS.map { SweepProfile(it.name, it.startHz, it.stopHz, it.description) }

fun hamProfiles(): List<SweepProfile> =
    HAM_REFERENCES.map {
        SweepProfile(
            "${it.band} (referência)",
            it.frequencyHz - 500_000,
            it.frequencyHz + 500_000,
            "Faixa de conveniência de 1 MHz ao redor da referência.",
        )
    }

fun allProfiles(): List<SweepProfile> = fmProfiles() + hamProfiles()
