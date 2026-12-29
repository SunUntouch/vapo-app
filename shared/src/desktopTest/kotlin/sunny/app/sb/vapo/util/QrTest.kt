package sunny.app.sb.vapo.util

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowExchange
import sunny.app.sb.vapo.workflow.WorkflowStep

/** The QR code of a shared workflow can be read back to the same workflow. */
class QrTest {

    /** Draws [matrix] as an image ([scale] pixels per module) and decodes it with ZXing. */
    private fun decode(matrix: List<BooleanArray>, scale: Int = 4): String {
        val size = matrix.size * scale
        val pixels = IntArray(size * size) { i ->
            val x = (i % size) / scale
            val y = (i / size) / scale
            if (matrix[y][x]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(size, size, pixels)))
        return QRCodeReader().decode(bitmap).text
    }

    @Test
    fun workflowSurvivesTheQrCode() {
        val workflow = Workflow(
            id = "x",
            name = "Ballon-Session äöü",
            steps = listOf(
                WorkflowStep.SetTarget(185.0),
                WorkflowStep.Pump(30),
                WorkflowStep.WaitForTap("Ballon wechseln"),
                WorkflowStep.Repeat(steps = 2, times = 3),
            ),
        )
        val text = WorkflowExchange.toCompact(listOf(workflow))
        val matrix = assertNotNull(qrMatrix(text))
        val read = decode(matrix)
        assertEquals(text, read)
        val back = assertNotNull(WorkflowExchange.parse(read)).single()
        assertEquals(workflow.name, back.name)
        assertEquals(workflow.steps, back.steps)
    }

    @Test
    fun longestAllowedTextStillFits() {
        assertNotNull(qrMatrix("a".repeat(WorkflowExchange.QR_MAX_CHARS)))
    }
}
