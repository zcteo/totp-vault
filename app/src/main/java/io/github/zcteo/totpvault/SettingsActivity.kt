package io.github.zcteo.totpvault

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.widget.Switch
import android.widget.Toast

class SettingsActivity : Activity() {

    private var updatingSwitches = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        setContentView(R.layout.activity_settings)
        findViewById<View>(R.id.settings_root).setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        findViewById<View>(R.id.back_button).setOnClickListener { finish() }

        val authSwitch = findViewById<Switch>(R.id.auth_on_open_switch)
        updatingSwitches = true
        authSwitch.isChecked = Prefs.requireAuthOnOpen(this)
        updatingSwitches = false
        authSwitch.setOnCheckedChangeListener { _, checked ->
            if (updatingSwitches) return@setOnCheckedChangeListener
            if (checked && !AuthGate.isDeviceSecure(this)) {
                updatingSwitches = true
                authSwitch.isChecked = false
                updatingSwitches = false
                toast(getString(R.string.need_device_lock))
                return@setOnCheckedChangeListener
            }
            Prefs.setRequireAuthOnOpen(this, checked)
        }

        val screenshotsSwitch = findViewById<Switch>(R.id.block_screenshots_switch)
        updatingSwitches = true
        screenshotsSwitch.isChecked = Prefs.blockScreenshots(this)
        updatingSwitches = false
        screenshotsSwitch.setOnCheckedChangeListener { _, checked ->
            if (updatingSwitches) return@setOnCheckedChangeListener
            Prefs.setBlockScreenshots(this, checked)
            ScreenPolicy.apply(this)
        }

        findViewById<View>(R.id.export_all_row).setOnClickListener { exportAll() }
        findViewById<View>(R.id.about_row).setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }
    }

    private fun exportAll() {
        val entries = try {
            VaultStore.entries(this)
        } catch (e: Exception) {
            toast(getString(R.string.vault_load_failed, e.message ?: e.javaClass.simpleName))
            return
        }
        if (entries.isEmpty()) {
            toast(getString(R.string.no_entries))
            return
        }
        AuthGate.authenticate(
            activity = this,
            title = getString(R.string.auth_title),
            subtitle = getString(R.string.auth_subtitle_export),
            onSuccess = {
                startActivity(
                    Intent(this, ExportQrActivity::class.java)
                        .putExtra(ExportQrActivity.EXTRA_MODE, ExportQrActivity.MODE_ALL)
                )
            },
            onCancel = { message -> toast(message) }
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        AuthGate.onActivityResult(requestCode, resultCode)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
