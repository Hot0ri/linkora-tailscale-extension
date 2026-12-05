package dev.hot0ri.linkora.extension.tailscale

import android.app.Activity
import android.os.Bundle
import android.widget.Toast

class ProviderActivationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Toast.makeText(this, "Tailscale extension enabled for Linkora", Toast.LENGTH_LONG).show()
        finish()
    }
}

