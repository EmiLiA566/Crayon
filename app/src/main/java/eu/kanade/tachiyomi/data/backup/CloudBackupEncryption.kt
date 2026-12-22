package eu.kanade.tachiyomi.data.backup

import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object CloudBackupEncryption {
    private val magic = "CRAYON01".encodeToByteArray()
    private const val SALT_SIZE = 16
    private const val NONCE_SIZE = 12
    private const val KEY_SIZE = 256
    private const val TAG_SIZE = 128
    private const val ITERATIONS = 310_000

    fun encrypt(
        source: File,
        destination: File,
        password: String,
    ) {
        require(password.isNotEmpty())
        val salt = ByteArray(SALT_SIZE).also(SecureRandom()::nextBytes)
        val nonce = ByteArray(NONCE_SIZE).also(SecureRandom()::nextBytes)
        val cipher = cipher(Cipher.ENCRYPT_MODE, password, salt, nonce)

        FileOutputStream(destination).use { output ->
            output.write(magic)
            output.write(salt)
            output.write(nonce)
            CipherOutputStream(output, cipher).use { encrypted ->
                FileInputStream(source).use { it.copyTo(encrypted) }
            }
        }
    }

    fun decrypt(
        source: File,
        destination: File,
        password: String,
    ) {
        require(password.isNotEmpty())
        try {
            FileInputStream(source).use { fileInput ->
                val input = DataInputStream(fileInput)
                val header = ByteArray(magic.size)
                input.readFully(header)
                require(header.contentEquals(magic)) { "Unsupported cloud backup format" }

                val salt = ByteArray(SALT_SIZE)
                val nonce = ByteArray(NONCE_SIZE)
                input.readFully(salt)
                input.readFully(nonce)

                val cipher = cipher(Cipher.DECRYPT_MODE, password, salt, nonce)
                CipherInputStream(input, cipher).use { decrypted ->
                    FileOutputStream(destination).use { decrypted.copyTo(it) }
                }
            }
        } catch (e: Exception) {
            destination.delete()
            throw e
        }
    }

    private fun cipher(
        mode: Int,
        password: String,
        salt: ByteArray,
        nonce: ByteArray,
    ): Cipher {
        val passwordSpec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_SIZE)
        val key =
            try {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(passwordSpec)
                    .encoded
            } finally {
                passwordSpec.clearPassword()
            }

        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_SIZE, nonce))
            }
        } finally {
            key.fill(0)
        }
    }
}
