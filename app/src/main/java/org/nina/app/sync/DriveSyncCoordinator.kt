package org.nina.app.sync

import android.app.Activity
import android.accounts.Account
import android.net.ConnectivityManager
import android.net.Network
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.collect
import org.nina.app.data.NinaRepository

/** Construct in Activity.onCreate before STARTED; only explicit buttons can launch the consent UI. */
class DriveSyncCoordinator(private val activity: ComponentActivity, private val repository: NinaRepository) {
    private val store = DriveStore(activity)
    private val authorization = Identity.getAuthorizationClient(activity)
    val state = DriveStore.state
    private var job: Job? = null
    private var awaitingResolution = false
    private var resolutionGeneration = DriveStore.generation
    private var closed = false
    private val connectivity = activity.getSystemService(ConnectivityManager::class.java)
    private var networkRegistered = false
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            activity.runOnUiThread {
                if (!closed && activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) authorize(interactive = false)
            }
        }
    }
    private val networkObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            if (!networkRegistered && connectivity != null) {
                networkRegistered = runCatching { connectivity.registerDefaultNetworkCallback(networkCallback); true }.getOrDefault(false)
            }
        }
        override fun onStop(owner: LifecycleOwner) { stopNetworkObserver() }
    }
    private val pendingObserver = activity.lifecycleScope.launch {
        repository.state.collect { snapshot ->
            val pending = withContext(Dispatchers.Default) {
                val folder = store.prefs.getString("folder", null)
                val uploaded = folder?.let { store.receipts(it, "uploaded") }.orEmpty()
                runCatching { DriveChunkCodec.journal(snapshot, snapshot.settings.syncAnnotations).count { it.operationId !in uploaded } }.getOrNull()
            }
            if (pending != null) DriveStore.flow.update { it.copy(pending = pending) }
        }
    }
    private val consent = activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        awaitingResolution = false
        if (closed || resolutionGeneration != DriveStore.generation) return@registerForActivityResult
        if (result.resultCode != Activity.RESULT_OK) {
            store.error("החיבור ל-Google Drive בוטל, אפשר להמשיך לעבוד מקומית")
            return@registerForActivityResult
        }
        try { authorized(authorization.getAuthorizationResultFromIntent(result.data)) }
        catch (error: Exception) { store.error(authorizationError(error)) }
    }
    init { activity.lifecycle.addObserver(networkObserver) }

    fun connect() = authorize(interactive = true)
    fun sync() = authorize(interactive = true)
    fun onAppOpen() {
        if (!store.connected) return
        DriveSyncWorker.schedule(activity)
        authorize(interactive = false)
    }
    fun onReadingFinished() {
        if (!store.connected) return
        DriveSyncWorker.schedule(activity)
        authorize(interactive = false)
    }

    private fun authorize(interactive: Boolean) {
        if (closed || job?.isActive == true || awaitingResolution || (!interactive && !store.connected)) return
        store.attempt()
        if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(activity) != ConnectionResult.SUCCESS) {
            store.error("חיבור Drive דורש Google Play Services פעילים וחשבון Google במכשיר, הקריאה והגיבוי המקומי זמינים")
            return
        }
        val generation = DriveStore.generation
        job = activity.lifecycleScope.launch {
            try {
                val result = authorization.authorize(driveAuthorizationRequest()).awaitResult()
                if (generation != DriveStore.generation || closed) return@launch
                if (result.hasResolution()) {
                    if (!interactive) { store.error("הסנכרון מושהה, יש ללחוץ על חיבור Drive כדי לאשר גישה"); return@launch }
                    val intent = result.pendingIntent ?: error("Missing consent intent")
                    awaitingResolution = true
                    resolutionGeneration = generation
                    consent.launch(IntentSenderRequest.Builder(intent.intentSender).build())
                } else authorized(result)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { store.error(authorizationError(error)) }
        }
    }

    private fun authorized(result: AuthorizationResult) {
        if (closed) return
        val token = result.accessToken
        if (token.isNullOrBlank() || DRIVE_SCOPE !in result.grantedScopes) {
            store.error("לא אושרה הרשאת Drive הנדרשת, הקריאה המקומית זמינה"); return
        }
        store.connected(true)
        DriveSyncWorker.schedule(activity)
        job = activity.lifecycleScope.launch {
            try { DriveSyncEngine(activity.applicationContext, repository).run(token) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (error is DriveHttpException && error.status == 401) {
                    runCatching { authorization.clearToken(ClearTokenRequest.builder().setToken(token).build()).awaitResult() }
                }
                if (error is java.io.IOException) DriveSyncWorker.schedule(activity)
            }
        }
    }

    /** Stop locally immediately, then revoke Google grants. Never delete reading data or Drive chunks. */
    fun disconnect() {
        DriveStore.generation += 1
        job?.cancel(); awaitingResolution = false
        store.connected(false)
        DriveSyncWorker.cancel(activity)
        DriveStore.flow.update { it.copy(working = true, error = null) }
        job = activity.lifecycleScope.launch {
            try {
                // RevokeAccessRequest requires an Account even though normal authorization returns only tokens.
                // Obtain its name transiently via Drive's existing scope; never request extra profile scopes.
                val authorized = authorization.authorize(driveAuthorizationRequest()).awaitResult()
                if (authorized.hasResolution() || authorized.accessToken.isNullOrBlank()) error("Revocation requires existing authorization")
                val name = withContext(Dispatchers.IO) { DriveRestClient(authorized.accessToken!!) {}.accountName() }
                authorization.revokeAccess(RevokeAccessRequest.builder().setAccount(Account(name, "com.google"))
                    .setScopes(listOf(Scope(DRIVE_SCOPE))).build()).awaitResult()
                store.error(null)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                store.error("הסנכרון נעצר במכשיר, ביטול ההרשאה אצל Google לא הושלם, ניתן לבטל דרך הגדרות חשבון Google")
            }
        }
    }

    private fun stopNetworkObserver() {
        if (networkRegistered) { runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }; networkRegistered = false }
    }
    fun close() {
        closed = true; job?.cancel(); pendingObserver.cancel(); stopNetworkObserver(); activity.lifecycle.removeObserver(networkObserver)
        DriveStore.flow.update { it.copy(working = false) }
    }
}

internal const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file"
internal fun driveAuthorizationRequest(): AuthorizationRequest = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DRIVE_SCOPE))).build()

internal suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { result -> if (continuation.isActive) continuation.resume(result) }
    addOnFailureListener { error -> if (continuation.isActive) continuation.resumeWithException(error) }
    addOnCanceledListener { continuation.cancel() }
}

internal fun authorizationError(error: Exception): String = if (error is ApiException && error.statusCode == 10)
    "הגדרת OAuth חסרה או שגויה, יש להפעיל Drive API ולהגדיר לקוח Android עם שם החבילה ו-SHA-1 של החתימה"
else "חיבור Google לא הושלם, בדקו חשבון Google, Google Play Services והגדרת OAuth"
