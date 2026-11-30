package com.relicmp.noxora.domain.qr

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

object ProfileQrCodec {
    private const val PREFIX = "relic://profile/"

    fun encodeShareString(json: String): String {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(json.toByteArray(Charsets.UTF_8)) }
        val b64 = Base64.encodeToString(bos.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP)
        return PREFIX + b64
    }

    fun decodeShareString(token: String): String? = runCatching {
        val raw = token.trim()
        if (!raw.startsWith(PREFIX)) return null
        val payload = Base64.decode(raw.removePrefix(PREFIX), Base64.URL_SAFE or Base64.NO_WRAP)
        GZIPInputStream(ByteArrayInputStream(payload)).use { it.readBytes().toString(Charsets.UTF_8) }
    }.getOrNull()

    fun renderQrMatrixBitmap(data: String, sizePx: Int = 240): Bitmap {
        val grid = 25
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val cell = (sizePx / grid).coerceAtLeast(1)
        val digest = MessageDigest.getInstance("SHA-256").digest(data.toByteArray(Charsets.UTF_8))
        val bytes = data.toByteArray(Charsets.UTF_8)

        fun isFinder(r: Int, c: Int): Boolean {
            val inTL = r < 7 && c < 7
            val inTR = r < 7 && c >= grid - 7
            val inBL = r >= grid - 7 && c < 7
            if (!inTL && !inTR && !inBL) return false
            val lr = if (r >= grid - 7) r - (grid - 7) else r
            val lc = if (c >= grid - 7) c - (grid - 7) else c
            return lr == 0 || lr == 6 || lc == 0 || lc == 6 || (lr in 2..4 && lc in 2..4)
        }

        val pixels = IntArray(sizePx * sizePx) { Color.WHITE }
        for (r in 0 until grid) {
            for (c in 0 until grid) {
                val idx = r * grid + c
                val dark = if (r < 7 && c < 7 || r < 7 && c >= grid - 7 || r >= grid - 7 && c < 7) {
                    isFinder(r, c)
                } else {
                    val b = if (bytes.isNotEmpty()) bytes[idx % bytes.size].toInt() else 0
                    val d = digest[idx % digest.size].toInt()
                    ((b xor d) and 1) == 1
                }
                if (dark) {
                    val startY = r * cell
                    val startX = c * cell
                    for (dy in 0 until cell) {
                        val py = startY + dy
                        if (py >= sizePx) break
                        for (dx in 0 until cell) {
                            val px = startX + dx
                            if (px >= sizePx) break
                            pixels[py * sizePx + px] = Color.BLACK
                        }
                    }
                }
            }
        }
        bmp.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
        return bmp
    }
}

