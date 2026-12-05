package dev.hot0ri.linkora.extension.tailscale

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** Activation entry point kept for Linkora; opens the extension screen. No launcher icon. */
class ProviderActivationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, TailscaleActivity::class.java).apply {
            putExtras(intent)
        })
        finish()
    }
}
