package com.relicmp.noxora.core.daemon

import android.content.Context
import java.io.File
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class AdbTlsCrypto(context: Context) {

    private val keyDir = File(context.applicationContext.filesDir, "adb_keys").apply { mkdirs() }
    private val privateKeyFile = File(keyDir, "adb_private.pk8")
    private val publicKeyFile = File(keyDir, "adb_public.der")

    @Volatile
    private var cachedKeyPair: KeyPair? = null

    fun ensureKeyPair(): KeyPair {
        cachedKeyPair?.let { return it }
        synchronized(this) {
            cachedKeyPair?.let { return it }
            val loaded = loadKeyPair()
            if (loaded != null) {
                cachedKeyPair = loaded
                return loaded
            }
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(2048, SecureRandom())
            val pair = generator.generateKeyPair()
            privateKeyFile.writeBytes(pair.private.encoded)
            publicKeyFile.writeBytes(pair.public.encoded)
            cachedKeyPair = pair
            return pair
        }
    }

    fun publicKeyFingerprint(): String {
        val pubBytes = ensureKeyPair().public.encoded
        val digest = MessageDigest.getInstance("SHA-256").digest(pubBytes)
        return digest.take(8).joinToString(":") { "%02X".format(it.toInt() and 0xFF) }
    }

    fun createClientSslContext(): SSLContext {
        ensureKeyPair()
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        return SSLContext.getInstance("TLSv1.3").apply {
            init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        }
    }

    fun hasPersistedKeys(): Boolean = privateKeyFile.exists() && publicKeyFile.exists()

    private fun loadKeyPair(): KeyPair? {
        if (!privateKeyFile.exists() || !publicKeyFile.exists()) {
            return null
        }
        return runCatching {
            val kf = KeyFactory.getInstance("RSA")
            val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privateKeyFile.readBytes()))
            val pub = kf.generatePublic(X509EncodedKeySpec(publicKeyFile.readBytes()))
            KeyPair(pub, priv)
        }.getOrNull()
    }
}
