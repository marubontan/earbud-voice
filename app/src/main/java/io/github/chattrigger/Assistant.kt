package io.github.chattrigger

import android.app.Activity
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

class TriggerService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        setDisabledShowContext(
            VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT
        )
    }

    override fun onLaunchVoiceAssistFromKeyguard() {
        android.util.Log.i(TAG, "Keyguard assistant callback received")
        startActivity(Intent(this, KeyguardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

class KeyguardActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) dispatch(this, "Keyguard assistant callback")
        finish()
    }
}

class SessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession =
        object : VoiceInteractionSession(this) {
            override fun onPrepareShow(args: Bundle?, showFlags: Int) {
                super.onPrepareShow(args, showFlags)
                setUiEnabled(false)
            }

            override fun onShow(args: Bundle?, showFlags: Int) {
                super.onShow(args, showFlags)
                try {
                    dispatch(context, "Assistant session (flags 0x${showFlags.toString(16)})")
                } finally {
                    hide()
                }
            }
        }
}

// Android 15 requires a recognitionService in the assistant metadata. ChatGPT owns the audio.
class RecognitionStub : RecognitionService() {
    override fun onStartListening(intent: Intent, listener: Callback) =
        listener.error(SpeechRecognizer.ERROR_CLIENT)
    override fun onStopListening(listener: Callback) = Unit
    override fun onCancel(listener: Callback) = Unit
}

class TriggerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            when (val action = intent.action) {
                Intent.ACTION_ASSIST, Intent.ACTION_VOICE_COMMAND, "android.intent.action.VOICE_ASSIST",
                RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE -> dispatch(this, action)
            }
        }
        finish()
    }
}

internal fun Context.isAssistant(): Boolean =
    getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT) ||
        VoiceInteractionService.isActiveService(this, ComponentName(this, TriggerService::class.java))
