package com.moavideo.app

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import java.io.File

sealed interface DeleteResult {
    /** The file is gone (deleted now, or already missing). */
    data object Deleted : DeleteResult

    /** Android needs the user's OK first; launch this, then call [VideoFiles.afterConsent]. */
    data class NeedsConsent(val sender: IntentSender) : DeleteResult
    data class Failed(val message: String) : DeleteResult
}

/** Deletes saved videos from shared storage. Call off the main thread. */
object VideoFiles {
    private const val TAG = "MoaFiles"

    fun delete(context: Context, uriString: String): DeleteResult {
        val uri = Uri.parse(uriString)
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val f = File(uri.path ?: return DeleteResult.Deleted)
            return if (!f.exists() || f.delete()) DeleteResult.Deleted
            else DeleteResult.Failed("파일을 지울 수 없어요")
        }
        return try {
            // 0 rows means the file was already removed (e.g. from the gallery): treat as done.
            context.contentResolver.delete(uri, null, null)
            DeleteResult.Deleted
        } catch (e: SecurityException) {
            // Happens when the app no longer owns the file, e.g. after a reinstall.
            consentFor(context, uri, e)?.let { DeleteResult.NeedsConsent(it) }
                ?: DeleteResult.Failed("파일을 지울 권한이 없어요").also { Log.w(TAG, "delete denied", e) }
        } catch (e: Exception) {
            Log.w(TAG, "delete failed", e)
            DeleteResult.Failed("파일을 지울 수 없어요")
        }
    }

    /**
     * After the user approved the system prompt. On Android 11+ the system already deleted the
     * file; on Android 10 the prompt only grants access, so delete again.
     */
    fun afterConsent(context: Context, uriString: String): DeleteResult =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) DeleteResult.Deleted
        else delete(context, uriString)

    private fun consentFor(context: Context, uri: Uri, e: SecurityException): IntentSender? = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
            MediaStore.createDeleteRequest(context.contentResolver, listOf(uri)).intentSender
        Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && e is RecoverableSecurityException ->
            e.userAction.actionIntent.intentSender
        else -> null
    }
}
