package sunny.app.sb.vapo.util

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

actual fun qrMatrix(text: String): List<BooleanArray>? = runCatching {
    // Size 0: ZXing picks the smallest version that fits; low error correction leaves the most room
    val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 2)
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
    List(m.height) { y -> BooleanArray(m.width) { x -> m.get(x, y) } }
}.getOrNull()
