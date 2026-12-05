package dev.hot0ri.linkora.extension.tailscale

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

/**
 * Extension-owned screen launched explicitly by Linkora (Publish/Extensions ->
 * Tailscale) or from the foreground notification. No launcher icon is declared.
 * Intent extras understood: projectId, projectName, localPort.
 */
class TailscaleActivity : Activity() {
    private lateinit var statusView: TextView
    private lateinit var authKeyInput: EditText
    private lateinit var deviceHostnameInput: EditText
    private lateinit var projectSpinner: Spinner
    private lateinit var projectNameInput: EditText
    private lateinit var localPortInput: EditText
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            renderStatus()
            handler.postDelayed(this, 1500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        val state = TailscaleState.snapshot(this)
        val incomingProjectId = intent?.getStringExtra("projectId").orEmpty()
        val incomingProjectName = intent?.getStringExtra("projectName").orEmpty()
        val incomingPort = intent?.getIntExtra("localPort", 0) ?: 0
        if (incomingProjectId.isNotBlank() || incomingProjectName.isNotBlank() || incomingPort > 0) {
            TailscaleState.saveSelection(
                this,
                incomingProjectName.ifBlank { state.projectName },
                incomingProjectId.ifBlank { state.projectId },
                if (incomingPort > 0) incomingPort else state.localPort,
                state.deviceHostname,
            )
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        root.addView(title("Linkora Tailscale Extension"))
        root.addView(body("Expose a Linkora project privately to your tailnet. Credentials stay in this extension's private storage."))
        statusView = body("")
        root.addView(statusView)

        root.addView(label("Tailscale auth key"))
        authKeyInput = EditText(this).apply {
            hint = if (state.hasAuthKey) "Saved auth key (leave blank to keep)" else "tskey-auth-..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        root.addView(authKeyInput)

        root.addView(label("Device hostname"))
        deviceHostnameInput = EditText(this).apply {
            setText(state.deviceHostname)
            setSingleLine(true)
        }
        root.addView(deviceHostnameInput)

        root.addView(Button(this).apply {
            text = "Connect"
            setOnClickListener { saveInputs(); TailscaleForwardService.start(this@TailscaleActivity, TailscaleForwardService.ACTION_CONNECT) }
        })

        root.addView(label("Select project"))
        projectSpinner = Spinner(this)
        val projectChoices = listOf(
            incomingProjectName.ifBlank { state.projectName },
            "Manual localhost project",
        ).distinct()
        projectSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, projectChoices)
        root.addView(projectSpinner)

        root.addView(label("Project name"))
        projectNameInput = EditText(this).apply {
            setText(incomingProjectName.ifBlank { state.projectName })
            setSingleLine(true)
        }
        root.addView(projectNameInput)

        root.addView(label("Local project port"))
        localPortInput = EditText(this).apply {
            setText((if (incomingPort > 0) incomingPort else state.localPort).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
        }
        root.addView(localPortInput)

        root.addView(Button(this).apply {
            text = "Expose"
            setOnClickListener {
                if (saveInputs()) {
                    TailscaleForwardService.start(this@TailscaleActivity, TailscaleForwardService.ACTION_EXPOSE)
                }
            }
        })
        root.addView(Button(this).apply {
            text = "Stop"
            setOnClickListener { TailscaleForwardService.start(this@TailscaleActivity, TailscaleForwardService.ACTION_STOP) }
        })
        root.addView(Button(this).apply {
            text = "Clear saved auth key"
            setOnClickListener {
                TailscaleState.clearAuthKey(this@TailscaleActivity)
                authKeyInput.hint = "tskey-auth-..."
                Toast.makeText(this@TailscaleActivity, "Saved auth key cleared", Toast.LENGTH_SHORT).show()
            }
        })

        setContentView(ScrollView(this).apply { addView(root) })
        renderStatus()
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private fun saveInputs(): Boolean {
        val port = localPortInput.text.toString().toIntOrNull()
        if (port == null || port !in 1..65535) {
            Toast.makeText(this, "Enter a local port from 1 to 65535", Toast.LENGTH_LONG).show()
            return false
        }
        val selected = projectSpinner.selectedItem?.toString().orEmpty()
        val projectName = if (selected == "Manual localhost project") {
            projectNameInput.text.toString()
        } else selected
        TailscaleState.saveSelection(
            this,
            projectName,
            intent?.getStringExtra("projectId").orEmpty().ifBlank { TailscaleState.snapshot(this).projectId },
            port,
            deviceHostnameInput.text.toString(),
        )
        val key = authKeyInput.text.toString().trim()
        if (key.isNotEmpty()) {
            TailscaleState.saveAuthKey(this, key)
            authKeyInput.text.clear()
            authKeyInput.hint = "Saved auth key (leave blank to keep)"
        }
        return true
    }

    private fun renderStatus() {
        if (!::statusView.isInitialized) return
        val s = TailscaleState.snapshot(this)
        statusView.text = buildString {
            append("Status: ").append(s.status)
            if (s.hostname.isNotBlank()) append("\nHostname: ").append(s.hostname)
            if (s.url.isNotBlank()) append("\nURL: ").append(s.url)
            append("\nProject: ").append(s.projectName).append(" (127.0.0.1:").append(s.localPort).append(")")
            if (s.message.isNotBlank()) append("\n").append(s.message)
        }
    }

    private fun title(text: String) = TextView(this).apply {
        this.text = text
        textSize = 24f
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        textSize = 16f
        setPadding(0, 32, 0, 8)
    }

    private fun body(text: String) = TextView(this).apply {
        this.text = text
        textSize = 16f
        setPadding(0, 16, 0, 16)
    }
}
