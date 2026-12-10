package io.github.chattrigger

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

class MainActivity : Activity(), SharedPreferences.OnSharedPreferenceChangeListener {
    private lateinit var page: LinearLayout
    private lateinit var role: TextView
    private lateinit var target: TextView
    private lateinit var trigger: TextView
    private lateinit var test: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this).apply { fitsSystemWindows = true }
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(24))
        }
        scroll.addView(page)
        setContentView(scroll)
        line("${getString(R.string.app_name)} ${BuildConfig.VERSION_NAME}", 28, bold = true)
        role = line()
        button("Choose default assistant") { chooseAssistant() }
        section("Launch destination")
        target = line()
        button("Choose destination") { chooseTarget() }
        button("Test destination") { dispatch(this, "Test button", manual = true) }
        section("Last assistant trigger")
        trigger = line()
        section("Last button test")
        test = line()
    }

    override fun onResume() {
        super.onResume()
        VoiceWakeActivity.recoverReceipt(this)
        retainShortcut(selection())
        prefs.registerOnSharedPreferenceChangeListener(this)
        refresh()
    }
    override fun onPause() {
        prefs.unregisterOnSharedPreferenceChangeListener(this)
        super.onPause()
    }
    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) = refresh()

    private fun refresh() {
        val destination = selection()
        role.text = when {
            destination.key == lockScreen.key -> "For lock-screen voice, set ChatGPT as the phone’s default assistant."
            isAssistant() -> "Default assistant on this phone"
            else -> "Received headset commands can open ChatGPT. Default assistant selection is optional."
        }
        target.text = when {
            destination.shortcutId == null -> destination.label
            savedShortcut()?.key == destination.key -> "${destination.label}\nSaved for use after changing the default assistant."
            else -> "${destination.label}\nPin unconfirmed. Select ${getString(R.string.app_name)} as default assistant and reopen this screen to save."
        }
        trigger.text = prefs.getString("trigger", "Waiting for an assistant invocation")
        test.text = prefs.getString("test", "No button test yet")
    }

    private fun chooseAssistant() {
        for (action in listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) {
            try {
                startActivity(Intent(action))
                return
            } catch (_: ActivityNotFoundException) {
                continue
            } catch (_: SecurityException) {
                continue
            }
        }
        Toast.makeText(this, "Search system settings for Default digital assistant.", Toast.LENGTH_LONG).show()
    }

    private fun chooseTarget() {
        val choices = destinations()
        AlertDialog.Builder(this)
            .setTitle("Choose destination")
            .setSingleChoiceItems(choices.map { it.label }.toTypedArray(),
                choices.indexOfFirst { it.key == selection().key }) { dialog, which ->
                val selected = choices[which]
                prefs.edit().putString("target", selected.key).putString("label", selected.label).apply()
                retainShortcut(selected)
                refresh()
                dialog.dismiss()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    private fun section(title: String) {
        line(title, 19, bold = true).setPadding(0, dp(22), 0, dp(2))
    }
    private fun line(value: String = "", size: Int = 16, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setPadding(0, dp(4), 0, dp(6))
        setTextColor(Color.rgb(32, 42, 50))
        if (bold) setTypeface(typeface, Typeface.BOLD)
        page.addView(this)
    }
    private fun button(label: String, click: (View) -> Unit) {
        page.addView(Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener(click)
        })
    }
}
