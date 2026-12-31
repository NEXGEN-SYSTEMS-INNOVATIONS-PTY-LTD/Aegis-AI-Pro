package com.example.firebase

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private const val AUTH_TAG = "Auth"
const val MICROSOFT_PROVIDER_ID = "microsoft.com"

private val MICROSOFT_DOMAINS = setOf(
    "outlook.com", "hotmail.com", "live.com", "msn.com",
    "outlook.com.au", "hotmail.com.au", "live.com.au", "passport.com"
)
private val SAFE_EMAIL_REGEX = Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,24}$")

/**
 * Normalizes and validates an optional Outlook/Hotmail email hint before passing it to Microsoft OAuth.
 * Returns null if blank or invalid so untrusted strings are never appended as OAuth parameters.
 */
fun normalizeMicrosoftEmailHint(rawEmail: String): String? {
    val cleaned = rawEmail.trim().lowercase()
    if (cleaned.isEmpty() || cleaned.length > 254) return null
    return cleaned.takeIf { SAFE_EMAIL_REGEX.matches(it) }
}

/**
 * Returns true when the given email belongs to a consumer Microsoft domain (Outlook, Hotmail, Live, MSN).
 */
fun isMicrosoftConsumerEmail(rawEmail: String): Boolean {
    val normalized = normalizeMicrosoftEmailHint(rawEmail) ?: return false
    val domain = normalized.substringAfter('@')
    return domain in MICROSOFT_DOMAINS || domain.startsWith("outlook.") || domain.startsWith("hotmail.")
}

/**
 * Resolves a human-readable authentication provider label for the currently signed-in Firebase user.
 */
fun resolveActiveProviderLabel(): String {
    val user = Firebase.auth.currentUser ?: return "Signed Out"
    val providers = user.providerData.map { it.providerId }
    return when {
        MICROSOFT_PROVIDER_ID in providers -> "Microsoft (Outlook / Hotmail)"
        "google.com" in providers -> "Google"
        else -> providers.firstOrNull { it != "firebase" } ?: "Federated Auth"
    }
}

tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope
) {
    if (Firebase.auth.currentUser != null) {
        onAuthSuccess()
        return
    }
    val activity = context.findActivity() ?: run {
        onUnauthenticated()
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onUnauthenticated()
        return
    }
    // Single credential option per request for Android API 36 Credential Manager responsiveness
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()

    scope.launch {
        try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onUnauthenticated()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {}
) {
    val activity = context.findActivity() ?: run {
        onAuthError("Unable to launch Google Sign-In without an Activity context")
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onAuthError("Google Sign-In configuration missing: default_web_client_id not found")
        return
    }
    // Interactive sign-in uses GetSignInWithGoogleOption exclusively (one option per request)
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()

    scope.launch {
        try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onAuthError("Unexpected credential type returned by Google Sign-In.")
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w(AUTH_TAG, "Google Sign-In cancelled or dismissed: ${e.message}", e)
            onAuthCancelled()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(AUTH_TAG, "Google Sign-In failed", e)
            onAuthError(e.localizedMessage ?: "Sign in failed")
        }
    }
}

/**
 * Recovers an in-flight Microsoft OAuth sign-in result if Android recreated the Activity during the browser redirect.
 */
fun checkPendingMicrosoftAuthResult(
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope
) {
    val pending = Firebase.auth.pendingAuthResult ?: return
    scope.launch {
        try {
            pending.await()
            onAuthSuccess()
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseAuthException) {
            if (e.errorCode == "ERROR_WEB_CONTEXT_CANCELED") {
                Log.w(AUTH_TAG, "Pending Microsoft OAuth flow cancelled by user")
            } else {
                Log.e(AUTH_TAG, "Pending Microsoft OAuth failed (${e.errorCode})", e)
                onAuthError(formatMicrosoftAuthError(e))
            }
        } catch (e: Exception) {
            Log.e(AUTH_TAG, "Pending Microsoft OAuth failed", e)
            onAuthError(e.localizedMessage ?: "Microsoft sign-in failed.")
        }
    }
}

/**
 * Initiates Microsoft OAuth 2.0 sign-in / automatic sign-up via Firebase Authentication.
 * Supports personal Outlook, Hotmail, Live, and MSN accounts (`tenant=common`).
 */
fun onMicrosoftSignInClicked(
    context: Context,
    emailHint: String,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {}
) {
    val activity = context.findActivity() ?: run {
        onAuthError("Unable to launch Microsoft Sign-In without an Activity context.")
        return
    }

    val safeHint = normalizeMicrosoftEmailHint(emailHint)
    if (emailHint.isNotBlank() && safeHint == null) {
        onAuthError("Please enter a valid Outlook or Hotmail email address, or leave the field blank.")
        return
    }

    val customParams = mutableMapOf(
        "prompt" to "select_account",
        "tenant" to "common"
    )
    if (safeHint != null) {
        customParams["login_hint"] = safeHint
    }

    val provider = OAuthProvider.newBuilder(MICROSOFT_PROVIDER_ID)
        .setScopes(listOf("openid", "email", "profile"))
        .addCustomParameters(customParams)
        .build()

    scope.launch {
        try {
            val pending = Firebase.auth.pendingAuthResult
            if (pending != null) {
                pending.await()
            } else {
                Firebase.auth.startActivityForSignInWithProvider(activity, provider).await()
            }
            onAuthSuccess()
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseAuthUserCollisionException) {
            Log.w(AUTH_TAG, "Microsoft account collision with existing provider", e)
            onAuthError(
                "An account with this email already exists using another sign-in method (such as Google). Please sign in with Google."
            )
        } catch (e: FirebaseAuthException) {
            if (e.errorCode == "ERROR_WEB_CONTEXT_CANCELED") {
                Log.w(AUTH_TAG, "Microsoft Sign-In cancelled by user")
                onAuthCancelled()
            } else {
                Log.e(AUTH_TAG, "Microsoft Sign-In failed (${e.errorCode})", e)
                onAuthError(formatMicrosoftAuthError(e))
            }
        } catch (e: Exception) {
            Log.e(AUTH_TAG, "Microsoft Sign-In failed", e)
            onAuthError(e.localizedMessage ?: "Microsoft sign-in failed.")
        }
    }
}

private fun formatMicrosoftAuthError(e: FirebaseAuthException): String {
    return when (e.errorCode) {
        "ERROR_OPERATION_NOT_ALLOWED" ->
            "Microsoft Outlook/Hotmail sign-in isn't enabled on this Firebase project yet. Enable the Microsoft provider in Firebase Console (Authentication -> Sign-in method) with your Microsoft Entra ID app credentials."
        "ERROR_INVALID_CREDENTIAL" ->
            "Microsoft returned an invalid credential. Verify the Entra ID client secret and redirect URI in Firebase Console."
        "ERROR_NETWORK_REQUEST_FAILED" ->
            "Network error while contacting Microsoft authentication servers. Check your connection and try again."
        else -> e.localizedMessage ?: "Microsoft sign-in failed (${e.errorCode})."
    }
}

fun signOutGoogle(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit = {}
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(AUTH_TAG, "Failed to clear credential state: ${e.message}")
            } finally {
                Firebase.auth.signOut()
                onSignOutComplete()
            }
        }
    }
}
