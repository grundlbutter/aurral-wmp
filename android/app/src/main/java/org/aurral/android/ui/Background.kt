package org.aurral.android.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Whether Android's battery optimisation may cut Aurral off in the background, and asking the user to lift it. */
object Background {
    fun unrestricted(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

    /** Android's own one-tap prompt; its battery settings list when a phone doesn't offer it. */
    @SuppressLint("BatteryLife")
    fun ask(context: Context) {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        runCatching { context.startActivity(direct) }.recoverCatching { context.startActivity(list) }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("onboarding", Context.MODE_PRIVATE)

    fun asked(context: Context) = prefs(context).getBoolean("backgroundAsked", false)

    fun markAsked(context: Context) = prefs(context).edit().putBoolean("backgroundAsked", true).apply()

    val isSamsung get() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
}

/** Re-reads the battery setting each time the app comes back, as after returning from Android's prompt. */
@Composable
private fun rememberUnrestricted(): Boolean {
    val context = LocalContext.current
    var checks by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        checks++
        onPauseOrDispose {}
    }
    return remember(checks) { Background.unrestricted(context) }
}

private const val WHY =
    "So music keeps playing, and syncs and compressing finish while your phone is locked, let Aurral run " +
        "without Android's battery limits. Aurral only works in the background while it's playing, syncing or " +
        "compressing, so this costs no battery on its own."

private const val SAMSUNG =
    "On Samsung phones, also open Settings › Battery › Background usage limits and add Aurral to Never sleeping apps."

/** Recommends lifting battery limits once, for new users. Returns true while it's showing. */
@Composable
fun BackgroundOnboarding(): Boolean {
    val context = LocalContext.current
    val unrestricted = rememberUnrestricted()
    var asked by remember { mutableStateOf(Background.asked(context)) }
    if (unrestricted || asked) return false
    AlertDialog(
        onDismissRequest = {},
        containerColor = Glass.Panel,
        titleContentColor = Glass.Text,
        textContentColor = Glass.Muted,
        icon = { Icon(Icons.Filled.BatteryChargingFull, null, tint = Glass.Sky) },
        title = { Text("Keep Aurral working in the background") },
        text = {
            Column {
                Text(WHY)
                if (Background.isSamsung) {
                    Spacer(Modifier.height(8.dp))
                    Text(SAMSUNG)
                }
                Spacer(Modifier.height(8.dp))
                Text("You can change this later in Settings.", fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                Background.markAsked(context)
                asked = true
                Background.ask(context)
            }) { Text("Allow", color = Glass.Sky) }
        },
        dismissButton = {
            TextButton(onClick = {
                Background.markAsked(context)
                asked = true
            }) { Text("Not now", color = Glass.Muted) }
        },
    )
    return true
}

/** The Settings row: shows whether Aurral is limited, and asks Android when tapped. */
@Composable
fun BackgroundSetting() {
    val context = LocalContext.current
    val unrestricted = rememberUnrestricted()
    Row(
        Modifier.fillMaxWidth().clickable(enabled = !unrestricted) { Background.ask(context) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("Work in the background", color = Glass.Text)
            Text(
                if (unrestricted) {
                    "Allowed. Playing, syncing and compressing keep going with the screen off."
                } else {
                    "Limited by battery saving, so Android may stop syncs and playback. Tap to allow."
                },
                fontSize = 13.sp,
                color = Glass.Muted,
            )
            if (Background.isSamsung) Text(SAMSUNG, fontSize = 13.sp, color = Glass.Subtle)
        }
        if (unrestricted) {
            Icon(Icons.Filled.CheckCircle, null, Modifier.size(22.dp), tint = Glass.Aqua)
        } else {
            Text("Allow", color = Glass.Sky)
        }
    }
}
