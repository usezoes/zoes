package app.zoes.android

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.zoes.client.CredentialVault
import app.zoes.client.Credentials
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Every paired machine's token in one file, sealed with an AES-GCM key that never leaves the Android Keystore. The
 * file is out of backups: its key doesn't travel to another phone, and a token must not either.
 */
class KeystoreVault(private val file: File) : CredentialVault {
    private var held: List<Credentials>? = null

    override fun all(): List<Credentials> = held ?: read().also { held = it }

    override fun save(credentials: Credentials) = write(all().filter { it.deviceId != credentials.deviceId } + credentials)

    override fun remove(deviceId: String) = write(all().filter { it.deviceId != deviceId })

    /** A file that no longer opens (its key is gone, or it was cut short) holds nothing: the machines are paired again. */
    private fun read(): List<Credentials> {
        if (!file.exists()) return emptyList()
        return try {
            val sealed = file.readBytes()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
            Json.decodeFromString(serializer, cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES).decodeToString())
        } catch (_: GeneralSecurityException) {
            emptyList()
        } catch (_: SerializationException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    private fun write(all: List<Credentials>) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val fresh = File(file.parentFile, file.name + ".new")
        fresh.writeBytes(cipher.iv + cipher.doFinal(Json.encodeToString(serializer, all).encodeToByteArray()))
        check(fresh.renameTo(file)) { "couldn't replace ${file.name}" }
        held = all
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "zoes.machines"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        val serializer = ListSerializer(Credentials.serializer())
    }
}
