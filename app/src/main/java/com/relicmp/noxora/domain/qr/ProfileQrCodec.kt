package com.relicmp.noxora.domain.qr

import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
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
}

