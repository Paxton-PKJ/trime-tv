package com.osfans.trime.ime.tv.ui

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class PairingQrTest : StringSpec({
    "QR decodes to exact actual origin and fragment including changed port and token" {
        for (url in listOf(
            "http://192.168.5.7:18765/#pair=${"a".repeat(32)}",
            "http://192.168.100.200:54321/#pair=${"Z_9-".repeat(8)}",
        )) {
            val matrix = PairingQr.encode(url)
            val size = matrix.width * 6
            val pixels = IntArray(size * size) { i ->
                if (matrix[(i % size) / 6, (i / size) / 6]) 0xff000000.toInt() else 0xffffffff.toInt()
            }
            val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(size, size, pixels)))
            QRCodeReader().decode(bitmap).text shouldBe url
        }
    }
})
