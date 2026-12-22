package eu.kanade.tachiyomi.data.backup

import android.content.Context
import android.net.Uri
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.storage.FirebaseStorage
import eu.kanade.tachiyomi.util.system.withIOContext
import kotlinx.coroutines.suspendCancellableCoroutine
import timber.log.Timber
import java.io.File
import java.io.IOException

class CloudBackupSync(
    private val context: Context,
) {
    private val auth = FirebaseAuth.getInstance()
    private val storage = FirebaseStorage.getInstance()

    suspend fun createAccount(
        email: String,
        password: String,
    ) {
        auth.createUserWithEmailAndPassword(email, password).awaitResult()
    }

    suspend fun signIn(
        email: String,
        password: String,
    ) {
        auth.signInWithEmailAndPassword(email, password).awaitResult()
    }

    suspend fun upload(password: String) =
        withIOContext {
            val user = auth.currentUser ?: error("Sign in to Crayon before syncing")
            val directory = cloudSyncDirectory()
            val backup = File.createTempFile("backup-", ".tachibackup", directory)
            val encrypted = File.createTempFile("upload-", ".crayon", directory)

            try {
                BackupCreator(context).createBackup(
                    Uri.fromFile(backup),
                    BackupConst.BACKUP_ALL or BackupConst.BACKUP_PRIVATE_PREFS,
                    isAutoBackup = false,
                )
                CloudBackupEncryption.encrypt(backup, encrypted, password)
                storage.reference
                    .child("users/${user.uid}/backup.crayon")
                    .putFile(Uri.fromFile(encrypted))
                    .awaitResult()
            } finally {
                backup.deleteIfPresent()
                encrypted.deleteIfPresent()
            }
        }

    suspend fun download(password: String): Uri =
        withIOContext {
            val user = auth.currentUser ?: error("Sign in to Crayon before syncing")
            val directory = cloudSyncDirectory()
            val encrypted = File.createTempFile("download-", ".crayon", directory)
            val backup = File.createTempFile("restore-", ".tachibackup", directory)

            try {
                storage.reference
                    .child("users/${user.uid}/backup.crayon")
                    .getFile(encrypted)
                    .awaitResult()
                CloudBackupEncryption.decrypt(encrypted, backup, password)
                BackupFileValidator().validate(context, Uri.fromFile(backup))
                Uri.fromFile(backup)
            } catch (e: Exception) {
                backup.deleteIfPresent()
                throw e
            } finally {
                encrypted.deleteIfPresent()
            }
        }

    private fun cloudSyncDirectory(): File =
        File(context.cacheDir, "cloud-sync").also {
            if (!it.exists() && !it.mkdirs()) {
                throw IOException("Could not create temporary cloud sync directory")
            }
        }
}

private fun File.deleteIfPresent() {
    if (exists() && !delete()) {
        Timber.w("Failed to remove temporary cloud sync file")
    }
}

private suspend fun <T> Task<T>.awaitResult(): T =
    suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { continuation.resumeWith(Result.success(it)) }
        addOnFailureListener { continuation.resumeWith(Result.failure(it)) }
        addOnCanceledListener { continuation.cancel() }
    }
