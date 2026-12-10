package io.github.chattrigger

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import java.util.UUID

internal const val VOICE_SHORTCUT_ID = "Voice"

class VoiceWakeActivity : Activity() {
    private class Request(val app: Context, val target: Destination, val received: String) {
        val id = UUID.randomUUID().toString()
        val deadline = SystemClock.elapsedRealtime() + 4_000
        var holdUntil = 0L
        var presentation = 0
        val submitted get() = holdUntil != 0L
    }

    companion object {
        private val handler = Handler(Looper.getMainLooper())
        private var active: Request? = null
        private const val PENDING = "pendingVoiceWake"
        private const val HANDOFF_MS = 1_200L

        // All headset and assistant entry points and relay callbacks run on the main looper.
        internal fun coalesce(context: Context, target: Destination): Boolean {
            val request = active ?: return false
            val now = SystemClock.elapsedRealtime()
            if (request.submitted && now >= request.holdUntil) {
                active = null
                return false
            }
            if (target.key != request.target.key) {
                active = null
                request.app.prefs.edit().remove(PENDING).apply()
                return false
            }
            if (!request.submitted) {
                if (now >= request.deadline) {
                    submit(request, TIMEOUT)
                } else if (context is TriggerActivity) {
                    val keyguard = context.getSystemService(KeyguardManager::class.java)
                    if (!keyguard.isKeyguardSecure && !keyguard.isDeviceLocked) {
                        bringRelayForward(context, request)?.let { Log.i(TAG, it) }
                    }
                }
            }
            Log.i(TAG, "Voice trigger already being handled")
            return true
        }

        private const val TIMEOUT = "Android took too long to prepare the screen. Wake it or swipe up to continue."

        internal fun start(context: Context, target: Destination, received: String) {
            val request = Request(context.applicationContext, target, received)
            active = request
            context.prefs.edit().putString(PENDING, received)
                .putString("trigger", "$received\nWaking the display for Voice.").apply()
            // Also covers a launch that the system silently declines to show.
            handler.postDelayed({ submit(request, TIMEOUT) },
                (request.deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            bringRelayForward(context, request)?.let { submit(request, it) }
        }

        private fun bringRelayForward(context: Context, request: Request): String? {
            return try {
                // A second NoDisplay command can displace the window while the display is asleep.
                context.startActivity(Intent(context, VoiceWakeActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("request", request.id))
                request.presentation++
                null
            } catch (_: ActivityNotFoundException) {
                "The display wake activity was unavailable."
            } catch (_: SecurityException) {
                "Android denied the display wake request."
            } catch (_: IllegalStateException) {
                "Android could not wake the display."
            }
        }

        private fun submit(request: Request, state: String) {
            if (active !== request || request.submitted) return
            request.holdUntil = SystemClock.elapsedRealtime() + HANDOFF_MS
            val app = request.app
            val result = if (app.selection().key == request.target.key) {
                val locked = app.getSystemService(KeyguardManager::class.java).isKeyguardLocked
                app.launchDestination(request.target, locked)
            } else "Voice request canceled because the destination changed."
            app.recordOutcome("trigger", request.received, "$state $result")
            app.prefs.edit().remove(PENDING).apply()
            handler.postDelayed({ if (active === request) active = null }, HANDOFF_MS)
        }

        internal fun recoverReceipt(context: Context) {
            if (active != null) return
            val received = context.prefs.getString(PENDING, null) ?: return
            if (context.prefs.getString("trigger", null) == "$received\nWaking the display for Voice.") {
                context.recordOutcome("trigger", received, "Display wake interrupted. Voice launch outcome unknown.")
            }
            context.prefs.edit().remove(PENDING).apply()
        }
    }

    private var request: Request? = null
    private var presentation = 0
    private var resumed = false
    private var drawn = false
    private var dismissalRequested = false
    private var dismissalFailure: String? = null
    private val check = Runnable { checkDisplay() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        attachRequest(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        attachRequest(intent)
    }

    private fun attachRequest(intent: Intent) {
        val pending = active
        if (pending != null && pending.id != intent.getStringExtra("request") && request === pending) return
        if (pending == null || pending.id != intent.getStringExtra("request") || pending.submitted) {
            recoverReceipt(this)
            finish()
            return
        }
        setIntent(intent)
        handler.removeCallbacks(check)
        request = pending
        presentation = pending.presentation
        dismissalRequested = false
        dismissalFailure = null
        drawn = false
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard.isKeyguardSecure || keyguard.isDeviceLocked) {
            submit(pending, "Device security changed before display wake.")
            finish()
            return
        }
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setContentView(object : TextView(this) {
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                if (!drawn) post { drawn = true }
            }
        }.apply {
            gravity = Gravity.CENTER
            text = "Opening ChatGPT Voice"
        })
        if (resumed) handler.post(check)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        handler.removeCallbacks(check)
        if (!isFinishing) handler.post(check)
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }

    private fun checkDisplay() {
        val pending = request ?: return
        if (isFinishing) return
        if (active !== pending) {
            finish()
            return
        }
        if (pending.submitted) {
            val remaining = pending.holdUntil - SystemClock.elapsedRealtime()
            if (remaining > 0) handler.postDelayed(check, remaining) else finish()
            return
        }
        val keyguard = getSystemService(KeyguardManager::class.java)
        val decor = window.decorView
        val visible = resumed && drawn && decor.windowVisibility == View.VISIBLE
        val state = when {
            keyguard.isKeyguardSecure || keyguard.isDeviceLocked -> {
                setShowWhenLocked(false)
                "Device security changed while preparing Voice."
            }
            SystemClock.elapsedRealtime() >= pending.deadline -> TIMEOUT
            keyguard.isKeyguardLocked -> {
                if (presentation == pending.presentation) {
                    if (visible && !dismissalRequested) requestSwipeDismissal(keyguard)
                    dismissalFailure
                } else null
            }
            visible && hasWindowFocus() && decor.display?.state == Display.STATE_ON &&
                getSystemService(PowerManager::class.java).isInteractive -> "Display awake."
            else -> null
        }
        if (state == null) {
            handler.postDelayed(check, 60)
        } else {
            submit(pending, state)
            // Give the publisher's activity time to take the foreground.
            handler.postDelayed(check, HANDOFF_MS)
        }
    }

    private fun requestSwipeDismissal(keyguard: KeyguardManager) {
        // A configured credential or a locked SIM rules this out, even on a trusted device.
        if (keyguard.isKeyguardSecure || keyguard.isDeviceLocked) return
        dismissalRequested = true
        val fallback = "Swipe up to continue."
        val owner = request
        val attempt = presentation
        try {
            keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                private fun failed() {
                    if (request === owner && owner?.presentation == attempt) dismissalFailure = fallback
                }
                override fun onDismissCancelled() = failed()
                override fun onDismissError() = failed()
                // checkDisplay observes the actual keyguard state before submitting the shortcut.
            })
        } catch (_: SecurityException) {
            dismissalFailure = fallback
        } catch (_: IllegalStateException) {
            dismissalFailure = fallback
        }
    }

    override fun onStop() {
        super.onStop()
        if (request?.submitted == true) finish()
    }

    override fun onDestroy() {
        handler.removeCallbacks(check)
        super.onDestroy()
    }
}
