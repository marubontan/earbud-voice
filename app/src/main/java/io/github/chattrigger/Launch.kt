package io.github.chattrigger

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.os.PowerManager
import android.os.Process
import android.service.voice.VoiceInteractionService
import android.util.Log
import java.text.DateFormat
import java.util.Date

internal const val CHATGPT = "com.openai.chatgpt"
internal const val TAG = "ChatTrigger"
internal val Context.prefs get() = getSharedPreferences("diagnostics", Context.MODE_PRIVATE)

internal data class Destination(val key: String, val label: String) {
    val shortcutId: String? get() = if (key.startsWith("shortcut/")) key.removePrefix("shortcut/") else null
}

internal val mainScreen = Destination("main", "Open ChatGPT")
internal val assist = Destination("assist", "ChatGPT assistant action")
internal val lockScreen = Destination("lock-screen-assistant", "Lock-screen voice")

// Reported on a physical device by GPTWake. This is version-dependent, so recheck on every launch.
private fun Context.lockScreenIntent(): Intent? {
    val component = ComponentName(CHATGPT, "com.openai.voice.assistant.AssistantActivity")
    val intent = Intent().setComponent(component)
    val info = packageManager.resolveActivity(intent, 0)?.activityInfo ?: return null
    if (info.packageName != CHATGPT || info.name != component.className ||
        !info.exported || !info.enabled || !info.applicationInfo.enabled || info.permission != null
    ) return null
    return intent
}

private fun Context.chatGptAssistantActive(): Boolean {
    val intent = Intent(VoiceInteractionService.SERVICE_INTERFACE).setPackage(CHATGPT)
    return packageManager.queryIntentServices(intent, 0).any { service ->
        val info = service.serviceInfo
        VoiceInteractionService.isActiveService(this, ComponentName(info.packageName, info.name))
    }
}

private fun Context.assistIntent(): Intent? {
    val intent = Intent(Intent.ACTION_ASSIST).setPackage(CHATGPT)
    val info = packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
        ?: return null
    if (info.packageName != CHATGPT || !info.exported || !info.enabled) return null
    if (info.permission != null && checkSelfPermission(info.permission) != PackageManager.PERMISSION_GRANTED)
        return null
    return intent.setComponent(ComponentName(info.packageName, info.name))
}

private fun Context.publishedShortcuts(
    flags: Int = LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
): List<ShortcutInfo> {
    val launcher = getSystemService(LauncherApps::class.java)
    val query = LauncherApps.ShortcutQuery().setPackage(CHATGPT).setQueryFlags(flags)
    return launcher.getShortcuts(query, Process.myUserHandle()).orEmpty()
        .filter { it.isEnabled }.sortedBy { it.rank }
}

private fun ShortcutInfo.destination() =
    Destination("shortcut/$id", "Shortcut · ${longLabel ?: shortLabel ?: id}")

internal fun Context.savedShortcut(): Destination? {
    val key = prefs.getString("pinnedShortcut", null) ?: return null
    val label = prefs.getString("pinnedLabel", null) ?: return null
    return Destination(key, label)
}

private fun Context.recordPin(pin: Destination?) {
    prefs.edit().putString("pinnedShortcut", pin?.key).putString("pinnedLabel", pin?.label).apply()
}

// Android keeps each host's own pins. Only report a saved pin after Android confirms it.
internal fun Context.retainShortcut(destination: Destination) {
    val id = destination.shortcutId ?: return
    val launcher = getSystemService(LauncherApps::class.java)
    try {
        if (!launcher.hasShortcutHostPermission()) return
        val pins = publishedShortcuts(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
        val current = pins.firstOrNull { it.id == id }
        if (current != null) {
            recordPin(current.destination())
            return
        }
        recordPin(pins.firstOrNull()?.destination())
        if (publishedShortcuts().none { it.id == id }) return
        launcher.pinShortcuts(CHATGPT, listOf(id), Process.myUserHandle())
        // The new set replaces all pins this app owned for this publisher.
        recordPin(null)
        val confirmed = publishedShortcuts(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
            .firstOrNull { it.id == id }
        recordPin(confirmed?.destination())
    } catch (_: SecurityException) {
        Log.i(TAG, "Android denied shortcut pin access")
    } catch (_: IllegalStateException) {
        Log.i(TAG, "Pinning unavailable in current profile state")
    }
}

// IDs come from the installed publisher. The user identifies Voice using its localized label.
internal fun Context.destinations(): List<Destination> = buildList {
    add(mainScreen)
    if (lockScreenIntent() != null) add(lockScreen)
    if (assistIntent() != null) add(assist)
    val shortcuts = try {
        if (getSystemService(LauncherApps::class.java).hasShortcutHostPermission()) publishedShortcuts()
        else emptyList()
    } catch (_: SecurityException) {
        Log.i(TAG, "Shortcut enumeration denied")
        emptyList()
    } catch (_: IllegalStateException) {
        Log.i(TAG, "Shortcut enumeration unavailable in current profile state")
        emptyList()
    }
    shortcuts.forEach { add(it.destination()) }
    savedShortcut()?.let { saved -> if (none { it.key == saved.key }) add(saved) }
}

internal fun Context.selection() = Destination(
    prefs.getString("target", mainScreen.key) ?: mainScreen.key,
    prefs.getString("label", mainScreen.label) ?: mainScreen.label
)

private fun Context.requestLaunch(target: Destination, locked: Boolean): String {
    try {
        packageManager.getApplicationInfo(CHATGPT, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        return "ChatGPT is missing in this Android profile."
    }
    return when (target.key) {
        mainScreen.key -> {
            val intent = packageManager.getLaunchIntentForPackage(CHATGPT)
                ?: return "ChatGPT has no available launcher activity."
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "ChatGPT launch requested."
        }
        assist.key -> {
            val intent = assistIntent() ?: return "The selected ChatGPT assistant action is unavailable."
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "ChatGPT assistant action requested."
        }
        lockScreen.key -> {
            val intent = lockScreenIntent() ?: return "This ChatGPT version has no accessible lock-screen voice activity."
            if (!chatGptAssistantActive())
                return "Select ChatGPT under Choose default assistant. Keep ${getString(R.string.app_name)} as the headset command handler."
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "ChatGPT lock-screen voice activity requested."
        }
        else -> {
            val launcher = getSystemService(LauncherApps::class.java)
            val id = target.shortcutId ?: return "Choose a current destination."
            try {
                // Android checks the caller's own pin or its current host permission at launch.
                launcher.startShortcut(CHATGPT, id, null, null, Process.myUserHandle())
            } catch (_: SecurityException) {
                return "Shortcut access denied. Set ${getString(R.string.app_name)} as default assistant, then reopen it to save the shortcut."
            } catch (_: ActivityNotFoundException) {
                return "Shortcut unavailable. Choose a current destination."
            }
            val label = target.label.removePrefix("Shortcut · ")
            when {
                locked && id == VOICE_SHORTCUT_ID ->
                    "Voice shortcut requested while locked. Check for a reply before unlocking."
                locked -> "Shortcut requested while locked · $label."
                else -> "Shortcut requested · $label."
            }
        }
    }
}

internal fun Context.launchDestination(target: Destination, locked: Boolean): String = try {
    requestLaunch(target, locked)
} catch (_: ActivityNotFoundException) {
    "Android could not resolve the selected destination."
} catch (_: SecurityException) {
    "Android denied this launch. Check the assistant role and shortcut access."
} catch (_: IllegalStateException) {
    "Android could not launch in the current device or profile state."
}

internal fun Context.recordOutcome(key: String, received: String, result: String) {
    Log.i(TAG, "$key outcome · $result")
    prefs.edit().putString(key, "$received\n$result").apply()
}

internal fun dispatch(context: Context, source: String, manual: Boolean = false) = with(context) {
    val target = selection()
    if (!manual && VoiceWakeActivity.coalesce(this, target)) return@with
    val time = DateFormat.getDateTimeInstance().format(Date())
    val keyguard = getSystemService(KeyguardManager::class.java)
    val locked = keyguard.isKeyguardLocked
    val key = if (manual) "test" else "trigger"
    val received = "$time · $source · ${if (locked) "keyguard showing" else "unlocked"}"
    Log.i(TAG, "$key received · $received")
    if (!manual && target.shortcutId == VOICE_SHORTCUT_ID &&
        (locked || !getSystemService(PowerManager::class.java).isInteractive) &&
        !keyguard.isKeyguardSecure && !keyguard.isDeviceLocked
    ) {
        VoiceWakeActivity.start(this, target, received)
    } else {
        prefs.edit().putString(key, "$received\nRequest pending").apply()
        recordOutcome(key, received, launchDestination(target, locked))
    }
}
