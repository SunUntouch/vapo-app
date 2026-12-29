package sunny.app.sb.vapo.util

/**
 * QR code of [text] as rows of dark (true) / light modules, with a quiet zone; null if the text
 * is too long. Platform side: ZXing core (Apache 2.0).
 */
expect fun qrMatrix(text: String): List<BooleanArray>?
