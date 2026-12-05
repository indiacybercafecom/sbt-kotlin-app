package com.schoolbustracker.icc.utils

import android.content.Context
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.database.DatabaseError
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.functions.FirebaseFunctionsException
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.data.remote.RtdbException
import kotlinx.coroutines.TimeoutCancellationException

/** Turns Firebase / Credential Manager failures into clear, non-technical messages (PRD §19). */
object ErrorMessages {
    fun of(context: Context, e: Throwable?): String = when (e) {
        null -> context.getString(R.string.error_generic)
        is FirebaseNetworkException, is TimeoutCancellationException -> context.getString(R.string.error_network)
        is FirebaseTooManyRequestsException -> context.getString(R.string.error_too_many_requests)
        is FirebaseAuthUserCollisionException -> context.getString(R.string.error_email_in_use)
        is FirebaseAuthWeakPasswordException -> context.getString(R.string.error_weak_password)
        is FirebaseAuthInvalidUserException -> when (e.errorCode) {
            "ERROR_USER_DISABLED" -> context.getString(R.string.error_user_disabled)
            else -> context.getString(R.string.error_invalid_credentials)
        }
        is FirebaseAuthInvalidCredentialsException -> context.getString(R.string.error_invalid_credentials)
        is FirebaseAuthException -> e.localizedMessage ?: context.getString(R.string.error_generic)
        is GetCredentialCancellationException -> context.getString(R.string.error_google_cancelled)
        is NoCredentialException -> context.getString(R.string.error_google_no_account)
        is FirebaseFirestoreException -> when (e.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED -> context.getString(R.string.error_permission)
            FirebaseFirestoreException.Code.UNAVAILABLE -> context.getString(R.string.error_network)
            FirebaseFirestoreException.Code.NOT_FOUND -> context.getString(R.string.error_not_found)
            FirebaseFirestoreException.Code.FAILED_PRECONDITION -> context.getString(R.string.error_precondition)
            else -> e.localizedMessage ?: context.getString(R.string.error_generic)
        }
        is FirebaseFunctionsException -> when (e.code) {
            FirebaseFunctionsException.Code.UNAVAILABLE, FirebaseFunctionsException.Code.DEADLINE_EXCEEDED -> context.getString(R.string.error_network)
            FirebaseFunctionsException.Code.NOT_FOUND -> e.message?.takeIf { !it.equals("NOT_FOUND", true) } ?: context.getString(R.string.error_function_missing)
            FirebaseFunctionsException.Code.INTERNAL -> context.getString(R.string.error_server)
            else -> e.message ?: context.getString(R.string.error_generic)
        }
        is RtdbException -> if (e.error.code == DatabaseError.PERMISSION_DENIED) context.getString(R.string.error_permission) else e.error.message
        else -> e.localizedMessage?.takeIf { it.isNotBlank() } ?: context.getString(R.string.error_generic)
    }
}
