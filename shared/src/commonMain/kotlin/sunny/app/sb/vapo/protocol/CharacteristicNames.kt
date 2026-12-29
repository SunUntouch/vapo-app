package sunny.app.sb.vapo.protocol

/** Readable names of the known characteristics for the debug log (English, technical tool). */
object CharacteristicNames {
    private val names: Map<String, String> = mapOf(
        VolcanoProtocol.FIRMWARE to "Firmware",
        VolcanoProtocol.FIRMWARE_BLE to "BLE firmware",
        VolcanoProtocol.SERIAL to "Serial no.",
        VolcanoProtocol.REGISTER1 to "Register 1",
        VolcanoProtocol.REGISTER2 to "Register 2",
        VolcanoProtocol.REGISTER3 to "Register 3",
        VolcanoProtocol.CURRENT_TEMP to "Current temp",
        VolcanoProtocol.TARGET_TEMP to "Target temp",
        VolcanoProtocol.BRIGHTNESS to "Brightness",
        VolcanoProtocol.AUTO_OFF_REMAINING to "Auto-off remaining",
        VolcanoProtocol.AUTO_OFF_TIME to "Auto-off time",
        VolcanoProtocol.HEATER_ON to "Heater ON",
        VolcanoProtocol.HEATER_OFF to "Heater OFF",
        VolcanoProtocol.PUMP_ON to "Pump ON",
        VolcanoProtocol.PUMP_OFF to "Pump OFF",
        VolcanoProtocol.HEATING_HOURS to "Operating hours",
        VolcanoProtocol.HEATING_MINUTES to "Operating minutes",
        VolcanoProtocol.UNKNOWN_TEMP2 to "10110017 (2nd temp?)",
        VentyProtocol.CONTROL to "Venty",
    )

    /** Name or, if unknown, the first 8 characters of the UUID. */
    fun label(uuid: String): String = names[uuid.lowercase()] ?: uuid.take(8)
}
