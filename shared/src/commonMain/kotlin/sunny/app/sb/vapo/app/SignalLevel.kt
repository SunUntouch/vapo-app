package sunny.app.sb.vapo.app

/** Signal strength of a found device in words (concept C9 of inbox/vapo-app#39), instead of raw dBm. */
enum class SignalLevel { Good, Medium, Weak }

/** The level of an advertisement's [rssi] in dBm: from −65 good, from −80 medium, below that weak. */
@Suppress("MagicNumber") // the function names the thresholds (dBm)
fun signalLevel(rssi: Int): SignalLevel = when {
    rssi >= -65 -> SignalLevel.Good
    rssi >= -80 -> SignalLevel.Medium
    else -> SignalLevel.Weak
}
