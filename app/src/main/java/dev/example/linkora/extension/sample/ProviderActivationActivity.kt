package dev.example.linkora.extension.sample

import android.app.Activity
import android.os.Bundle
import android.widget.Toast

class ProviderActivationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Toast.makeText(this, "Sample extension enabled for Linkora", Toast.LENGTH_LONG).show()
        finish()
    }
}

