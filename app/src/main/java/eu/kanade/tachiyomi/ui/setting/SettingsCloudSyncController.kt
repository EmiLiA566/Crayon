package eu.kanade.tachiyomi.ui.setting

import android.content.Context
import android.text.InputType
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.view.setPadding
import androidx.preference.PreferenceScreen
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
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
                preferenceCategory {
                    titleRes = R.string.cloud_sync_account
                    preference {
                        titleRes = R.string.cloud_sync_create_account
                        summaryRes = R.string.cloud_sync_create_account_summary
                        iconRes = R.drawable.ic_cloud_24dp
                        onClick { showAccountDialog(createAccount = true) }
                    }
                    preference {
                        titleRes = R.string.cloud_sync_sign_in
                        summaryRes = R.string.cloud_sync_sign_in_summary
                        iconRes = R.drawable.ic_security_24dp
                        onClick { showAccountDialog(createAccount = false) }
                    }
                }
            } else {
                preferenceCategory {
                    titleRes = R.string.cloud_sync_account
                    preference {
                        titleRes = R.string.cloud_sync_signed_in_as
                        summary = user.email.orEmpty()
                        iconRes = R.drawable.ic_security_24dp
                        isSelectable = false
                    }
                    preference {
                        titleRes = R.string.cloud_sync_sign_out
                        iconRes = R.drawable.ic_security_24dp
                        onClick {
                            FirebaseAuth.getInstance().signOut()
                            refreshScreen()
                            context.toast(R.string.cloud_sync_signed_out)
                        }
                    }
                }
                preferenceCategory {
                    titleRes = R.string.cloud_sync_backup
                    preference {
                        titleRes = R.string.cloud_sync_upload
                        summaryRes = R.string.cloud_sync_upload_summary
                        iconRes = R.drawable.ic_backup_restore_24dp
                        onClick { showEncryptionPasswordDialog(restore = false) }
                    }
                    preference {
                        titleRes = R.string.cloud_sync_restore
                        summaryRes = R.string.cloud_sync_restore_summary
                        iconRes = R.drawable.ic_file_download_24dp
                        onClick { showEncryptionPasswordDialog(restore = true) }
                    }
                }
            }
        }

    private fun showAccountDialog(createAccount: Boolean) {
        val host = activity ?: return
        val container = dialogContainer(host)
        val emailLayout = editText(host, R.string.cloud_sync_email, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val passwordLayout =
            editText(host, R.string.cloud_sync_password, InputType.TYPE_TEXT_VARIATION_PASSWORD).apply {
                endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
            }
        val email = emailLayout.editText as TextInputEditText
        val password = passwordLayout.editText as TextInputEditText
        container.addView(emailLayout)
        container.addView(passwordLayout)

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
                        if (createAccount && password.text!!.length < 6) {
                            password.error = host.getString(R.string.cloud_sync_account_password_min_length)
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
        val passwordLayout =
            editText(host, R.string.cloud_sync_encryption_password, InputType.TYPE_TEXT_VARIATION_PASSWORD).apply {
                endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
            }
        val password = passwordLayout.editText as TextInputEditText
        container.addView(passwordLayout)

        val confirmationLayout =
            if (restore) {
                null
            } else {
                editText(host, R.string.cloud_sync_confirm_password, InputType.TYPE_TEXT_VARIATION_PASSWORD).apply {
                    endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
                    container.addView(this)
                }
            }
        val confirmation = confirmationLayout?.editText as? TextInputEditText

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
            } catch (e: FirebaseAuthException) {
                withUIContext {
                    if (
                        e.errorCode == "ERROR_OPERATION_NOT_ALLOWED" ||
                            e.message?.contains("operation is not allowed", ignoreCase = true) == true
                    ) {
                        showAuthProviderDisabledDialog()
                    } else {
                        host.toast(host.getString(R.string.cloud_sync_error, cloudAuthErrorMessage(host, e)))
                    }
                }
            } catch (e: Exception) {
                withUIContext {
                    host.toast(host.getString(R.string.cloud_sync_error, e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    private fun showAuthProviderDisabledDialog() {
        val host = activity ?: return
        host.materialAlertDialog()
            .setTitle(R.string.cloud_sync_auth_provider_disabled_title)
            .setMessage(R.string.cloud_sync_auth_provider_disabled)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun cloudAuthErrorMessage(context: Context, e: FirebaseAuthException): String =
        when (e.errorCode) {
            "ERROR_INVALID_EMAIL" -> context.getString(R.string.cloud_sync_invalid_email)
            "ERROR_WEAK_PASSWORD" -> context.getString(R.string.cloud_sync_weak_password)
            "ERROR_EMAIL_ALREADY_IN_USE" -> context.getString(R.string.cloud_sync_email_in_use)
            "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL" ->
                context.getString(R.string.cloud_sync_invalid_credentials)
            "ERROR_USER_DISABLED" -> context.getString(R.string.cloud_sync_user_disabled)
            else -> e.message ?: context.getString(R.string.cloud_sync_error_unknown)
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
    ) = TextInputLayout(context).apply {
        boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_FILLED
        isHintEnabled = true
        hint = context.getString(hintRes)
        layoutParams =
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = (12 * resources.displayMetrics.density).toInt()
            }
        addView(
            TextInputEditText(context).apply {
                this.inputType = InputType.TYPE_CLASS_TEXT or inputType
            },
        )
    }

}
