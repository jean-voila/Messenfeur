package fr.messenfeur.core

import android.content.Context
import android.content.pm.PackageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The 256-bit key of the local database.
 *
 * It is random, created once, and stored only encrypted by an AES-GCM key that never leaves
 * the Android Keystore (StrongBox when the phone has one). The encrypted file lives in the
 * no-backup directory, and the app opts out of backups, so the key cannot be restored on
 * another device.
 */
internal object DatabaseKey {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "fr.messenfeur.database-key"
    private const val FILE_NAME = "database.key"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun load(context: Context): ByteArray {
        val file = File(context.noBackupFilesDir, FILE_NAME)
        val wrapping = wrappingKey(context)
        if (file.exists()) {
            val stored = file.readBytes()
            return try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, wrapping, GCMParameterSpec(TAG_BITS, stored, 0, IV_BYTES))
                cipher.doFinal(stored, IV_BYTES, stored.size - IV_BYTES)
            } catch (error: Exception) {
                throw DatabaseUnreadableException(error)
            }
        }
        val key = ByteArray(32).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrapping)
        val sealed = cipher.iv + cipher.doFinal(key)
        val temporary = File(file.parentFile, "$FILE_NAME.tmp")
        temporary.writeBytes(sealed)
        check(temporary.renameTo(file)) { "Could not store the database key" }
        return key
    }

    /** Forgets the key. The database becomes unreadable and must be deleted with it. */
    fun destroy(context: Context) {
        File(context.noBackupFilesDir, FILE_NAME).delete()
        KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(ALIAS)
    }

    private fun wrappingKey(context: Context): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val strongBox = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        return try {
            generate(strongBox)
        } catch (_: StrongBoxUnavailableException) {
            generate(strongBox = false)
        }
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setIsStrongBoxBacked(strongBox)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(spec)
            generateKey()
        }
    }
}
