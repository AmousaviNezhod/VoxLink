package com.example.core

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.ui.theme.VoxPurplePrimary
import com.example.ui.theme.VoxSurfaceElevated
import com.example.ui.theme.VoxTextPrimary
import com.example.ui.theme.VoxTextSecondary

/** Walk a ContextWrapper chain up to the hosting Activity, or null. */
fun Context.findActivity(): Activity? {
    var ctx: Context = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

fun Context.hasMicPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

fun Context.hasBluetoothPermission(): Boolean {
    // BLUETOOTH_CONNECT only exists from API 31; below that the legacy
    // BLUETOOTH permission is granted at install time, so treat as granted.
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return true
    return ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
}

/** Deep-link to this app's system settings page (for a permanently-denied permission). */
fun Context.openAppSettings() {
    startActivity(
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}

/**
 * Microphone-permission state machine shared by the create/join screens.
 *
 * The system dialog can only be shown twice; after the user picks "don't ask
 * again" every later launch resolves instantly to denied without any UI. This
 * controller tells the two cases apart so the screens can show the right
 * message — "try again" vs "you must enable it in Settings" — instead of a
 * button that silently does nothing.
 */
@Stable
class MicPermissionController internal constructor(
    private val context: Context,
    private val requestFn: () -> Unit,
    private val deniedState: MutableState<Boolean>,
    private val blockedState: MutableState<Boolean>,
    private val awaitingSettingsState: MutableState<Boolean>,
    private val resumeCheck: () -> Unit,
) {
    /** Denied once; the system prompt can still be shown again. */
    val denied: Boolean get() = deniedState.value

    /** Permanently denied; the system prompt will not appear — send to Settings. */
    val blocked: Boolean get() = blockedState.value

    /** Ask for the mic (or run the pending action when already granted). */
    fun request() = requestFn()

    /** Dismiss whichever state dialog is showing. */
    fun acknowledge() {
        deniedState.value = false
        blockedState.value = false
    }

    /** Open the app's settings page; the pending action resumes on return. */
    fun openSettings() {
        awaitingSettingsState.value = true
        context.openAppSettings()
    }

    internal fun onResumed() = resumeCheck()
}

/**
 * @param onGranted runs once the mic permission is held — either immediately
 *   (already granted) or after the user accepts the system prompt (or returns
 *   from Settings having flipped it on).
 */
@Composable
fun rememberMicPermission(onGranted: () -> Unit): MicPermissionController {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val currentOnGranted by rememberUpdatedState(onGranted)

    val denied = remember { mutableStateOf(false) }
    val blocked = remember { mutableStateOf(false) }
    val awaitingSettings = remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            denied.value = false
            blocked.value = false
            currentOnGranted()
        } else {
            // rationale == true  -> the system will still show the dialog
            // rationale == false -> first refusal OR permanent denial; the
            //   two are indistinguishable from the callback alone, so treat
            //   a hard "false" as blocked (the dialog copy covers both).
            val canAsk = activity?.let {
                ActivityCompat.shouldShowRequestPermissionRationale(
                    it, Manifest.permission.RECORD_AUDIO
                )
            } ?: true
            if (canAsk) denied.value = true else blocked.value = true
        }
    }

    val controller = remember(activity, launcher) {
        MicPermissionController(
            context = context,
            requestFn = {
                if (context.hasMicPermission()) currentOnGranted()
                else launcher.launch(Manifest.permission.RECORD_AUDIO)
            },
            deniedState = denied,
            blockedState = blocked,
            awaitingSettingsState = awaitingSettings,
            resumeCheck = {
                // Returning from Settings with the permission now on: clear the
                // dialog and run the action the user originally asked for.
                if (awaitingSettings.value) {
                    awaitingSettings.value = false
                    if (context.hasMicPermission()) {
                        denied.value = false
                        blocked.value = false
                        currentOnGranted()
                    }
                }
            },
        )
    }

    LifecycleResumeEffect(Unit) {
        controller.onResumed()
        onPauseOrDispose { }
    }

    return controller
}

/**
 * Rationale / settings dialog. Shown for both refusal kinds; only the blocked
 * case offers the Settings deep-link (a plain refusal just gets "Try Again").
 */
@Composable
fun MicPermissionDialog(
    blocked: Boolean,
    onDismiss: () -> Unit,
    onTryAgain: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VoxSurfaceElevated,
        title = {
            Text(
                text = "Microphone Access Needed",
                style = MaterialTheme.typography.titleLarge,
                color = VoxTextPrimary
            )
        },
        text = {
            Text(
                text = if (blocked) {
                    "VoxLink was denied microphone access permanently. Open " +
                            "the app settings and enable the Microphone " +
                            "permission, then come back to start talking."
                } else {
                    "VoxLink needs the microphone to broadcast your voice. " +
                            "Grant it to join or host a channel."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = VoxTextSecondary
            )
        },
        confirmButton = {
            Button(
                onClick = if (blocked) onOpenSettings else onTryAgain,
                colors = ButtonDefaults.buttonColors(containerColor = VoxPurplePrimary)
            ) {
                Text(if (blocked) "Open Settings" else "Try Again")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Not Now", color = VoxTextSecondary)
            }
        }
    )
}
