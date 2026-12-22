package eu.kanade.tachiyomi.ui.setting

import android.content.Context
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.view.setPadding
import androidx.preference.PreferenceScreen
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.backup.BackupConst
import eu.kanade.tachiyomi.data.backup.BackupRestoreJob
import eu.kanade.tachiyomi.data.backup.CloudBackupSync
import eu.kanade.tachiyomi.util.system.launchIO
import eu.kanade.tachiyomi.util.system.materialAlertDialog
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.system.withUIContext
import kotlinx.coroutines.CancellationException

class SettingsCloudSyncController : SettingsController() {
    override fun setupPreferenceScreen(screen: PreferenceScreen) =
        screen.apply {
            titleRes = R.string.cloud_sync
            infoPreference(R.string.cloud_sync_privacy_notice)

            if (FirebaseApp.getApps(context).isEmpty()) {
                infoPreference(R.string.cloud_sync_firebase_not_configured)
                return@apply
            }

            val user = FirebaseAuth.getInstance().currentUser
            if (user == null) {
                preference {
                    titleRes = R.string.cloud_sync_create_account
                    onClick { showAccountDialog(createAccount = true) }
                }
                preference {
                    titleRes = R.string.cloud_sync_sign_in
                    onClick { showAccountDialog(createAccount = false) }
                }
            } else {
                preference {
                    titleRes = R.string.cloud_sync_signed_in_as
                    summary = user.email.orEmpty()
                    isSelectable = false
                }
                preference {
                    titleRes = R.string.cloud_sync_upload
                    onClick { showEncryptionPasswordDialog(restore = false) }
                }
                preference {
                    titleRes = R.string.cloud_sync_restore
                    onClick { showEncryptionPasswordDialog(restore = true) }
                }
                preference {
                    titleRes = R.string.cloud_sync_sign_out
                    onClick {
                        FirebaseAuth.getInstance().signOut()
                        refreshScreen()
                        context.toast(R.string.cloud_sync_signed_out)
                    }
                }
            }
        }

    private fun showAccountDialog(createAccount: Boolean) {
        val host = activity ?: return
        val container = dialogContainer(host)
        val email = editText(host, R.string.cloud_sync_email, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val password = editText(host, R.string.cloud_sync_password, InputType.TYPE_TEXT_VARIATION_PASSWORD)
        container.addView(email)
        container.addView(password)

        host.materialAlertDialog()
            .setTitle(if (createAccount) R.string.cloud_sync_create_account else R.string.cloud_sync_sign_in)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(
                if (createAccount) R.string.cloud_sync_create_account else R.string.cloud_sync_sign_in,
                null,
            )
            .create()
            .also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        if (email.text.isNullOrBlank()) {
                            email.error = host.getString(R.string.cloud_sync_email)
                            return@setOnClickListener
                        }
                        if (password.text.isNullOrBlank()) {
                            password.error = host.getString(R.string.cloud_sync_password_required)
                            return@setOnClickListener
                        }
                        dialog.dismiss()
                        runCloudAction(
                            successMessage =
                                if (createAccount) {
                                    R.string.cloud_sync_account_created
                                } else {
                                    R.string.cloud_sync_sign_in_complete
                                },
                            refreshOnSuccess = true,
                        ) {
                            if (createAccount) {
                                this.createAccount(email.text.toString().trim(), password.text.toString())
                            } else {
                                this.signIn(email.text.toString().trim(), password.text.toString())
                            }
                        }
                    }
                }
                dialog.show()
            }
    }
    private fun showEncryptionPasswordDialog(restore: Boolean) {
        val host = activity ?: return
        val container = dialogContainer(host)
        val password = editText(host, R.string.cloud_sync_encryption_password, InputType.TYPE_TEXT_VARIATION_PASSWORD)
        container.addView(password)

        val confirmation =
            if (restore) {
                null
            } else {
                editText(host, R.string.cloud_sync_confirm_password, InputType.TYPE_TEXT_VARIATION_PASSWORD)
                    .also(container::addView)
            }

        host.materialAlertDialog()
            .setTitle(if (restore) R.string.cloud_sync_restore else R.string.cloud_sync_upload)
            .setMessage(if (restore) R.string.cloud_sync_restore_warning else R.string.cloud_sync_privacy_notice)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(if (restore) R.string.cloud_sync_restore else R.string.cloud_sync_upload, null)
            .create()
            .also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val value = password.text?.toString().orEmpty()
                        if (value.isEmpty()) {
                            password.error = host.getString(R.string.cloud_sync_password_required)
                            return@setOnClickListener
                        }
                        if (!restore && value.length < 10) {
                            password.error = host.getString(R.string.cloud_sync_password_min_length)
                            return@setOnClickListener
                        }
                        if (confirmation != null && confirmation.text.toString() != value) {
                            confirmation.error = host.getString(R.string.cloud_sync_password_mismatch)
                            return@setOnClickListener
                        }
                        dialog.dismiss()
                        if (restore) {
                            restoreBackup(value)
                        } else {
                            uploadBackup(value)
                        }
                    }
                }
                dialog.show()
            }
    }

    private fun uploadBackup(password: String) {
        runCloudAction(R.string.cloud_sync_upload_complete, R.string.cloud_sync_uploading) {
            upload(password)
        }
    }

    private fun restoreBackup(password: String) {
        val appContext = activity?.applicationContext ?: return
        runCloudAction(
            successMessage = R.string.cloud_sync_restore_started,
            progressMessage = R.string.cloud_sync_downloading,
        ) {
            if (BackupRestoreJob.isRunning(appContext)) {
                throw IllegalStateException(appContext.getString(R.string.restore_in_progress))
            }
            val uri = download(password)
            withUIContext {
                BackupRestoreJob.start(
                    appContext,
                    uri,
                    BackupConst.RESTORE_ALL,
                    deleteTemporaryCloudBackup = true,
                )
            }
        }
    }

    private fun runCloudAction(
        successMessage: Int,
        progressMessage: Int? = null,
        refreshOnSuccess: Boolean = false,
        action: suspend CloudBackupSync.() -> Unit,
    ) {
        val host = activity ?: return
        val appContext = host.applicationContext
        viewScope.launchIO {
            try {
                if (progressMessage != null) {
                    withUIContext { host.toast(progressMessage) }
                }
                CloudBackupSync(appContext).action()
                withUIContext {
                    if (refreshOnSuccess) refreshScreen()
                    host.toast(successMessage)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withUIContext {
                    host.toast(host.getString(R.string.cloud_sync_error, e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    private fun refreshScreen() {
        preferenceScreen?.apply {
            removeAll()
            setupPreferenceScreen(this)
        }
    }

    private fun dialogContainer(context: Context) =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * resources.displayMetrics.density).toInt())
        }

    private fun editText(
        context: Context,
        hintRes: Int,
        inputType: Int,
    ) = EditText(context).apply {
        hint = context.getString(hintRes)
        this.inputType = InputType.TYPE_CLASS_TEXT or inputType
        layoutParams =
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
    }

}
