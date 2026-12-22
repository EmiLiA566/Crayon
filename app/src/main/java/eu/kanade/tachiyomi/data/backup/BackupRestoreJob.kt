package eu.kanade.tachiyomi.data.backup

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.jobIsRunning
import eu.kanade.tachiyomi.util.system.localeContext
import eu.kanade.tachiyomi.util.system.tryToSetForeground
import eu.kanade.tachiyomi.util.system.withIOContext
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.io.File
import java.io.IOException

class BackupRestoreJob(
    val context: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(context, workerParams) {
    private val notifier = BackupNotifier(context.localeContext)
    private val restorer = BackupRestorer(context, notifier)

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notification = notifier.showRestoreProgress(progress = -1).build()
        val id = Notifications.ID_RESTORE_PROGRESS
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id, notification)
        }
    }

    override suspend fun doWork(): Result {
        tryToSetForeground()

        val uriPath = inputData.getString(BackupConst.EXTRA_URI) ?: return Result.failure()
        val flags = inputData.getInt(BACKUP_FLAGS_KEY, BackupConst.RESTORE_ALL)

        val uri = Uri.parse(uriPath) ?: return Result.failure()

        withIOContext {
            try {
                if (!restorer.restoreBackup(uri, flags)) {
                    notifier.showRestoreError(context.getString(R.string.restoring_backup_canceled))
                }
            } catch (exception: Exception) {
                if (exception is CancellationException) {
                    notifier.showRestoreError(context.getString(R.string.restoring_backup_canceled))
                } else {
                    restorer.writeErrorLog()
                    notifier.showRestoreError(exception.message)
                }
            } finally {
                if (inputData.getBoolean(DELETE_TEMP_BACKUP_KEY, false)) {
                    deleteTemporaryCloudBackup(uri)
                }
            }
        }
        return Result.success()
    }

    companion object {
        private const val TAG = "BackupRestorer"

        fun start(
            context: Context,
            uri: Uri,
            flags: Int = BackupConst.RESTORE_ALL,
            deleteTemporaryCloudBackup: Boolean = false,
        ) {
            val request =
                OneTimeWorkRequestBuilder<BackupRestoreJob>()
                    .addTag(TAG)
                    .setInputData(
                        workDataOf(
                            BackupConst.EXTRA_URI to uri.toString(),
                            BACKUP_FLAGS_KEY to flags,
                            DELETE_TEMP_BACKUP_KEY to deleteTemporaryCloudBackup,
                        ),
                    ).setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build()
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork(TAG, ExistingWorkPolicy.REPLACE, request)
        }

        fun stop(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(TAG)
        }

        fun isRunning(context: Context) = WorkManager.getInstance(context).jobIsRunning(TAG)
    }

    private fun deleteTemporaryCloudBackup(uri: Uri) {
        if (uri.scheme != "file") return
        val path = uri.path ?: return
        try {
            val file = File(path).canonicalFile
            val cloudSyncDirectory = File(context.cacheDir, "cloud-sync").canonicalFile
            if (file.parentFile == cloudSyncDirectory && file.name.startsWith("restore-")) {
                if (file.exists() && !file.delete()) {
                    Timber.w("Failed to remove temporary cloud restore backup")
                }
            }
        } catch (e: IOException) {
            Timber.w(e, "Failed to remove temporary cloud backup")
        }
    }
}

private const val BACKUP_FLAGS_KEY = "restore_flags" // Int
private const val DELETE_TEMP_BACKUP_KEY = "delete_temp_backup"
