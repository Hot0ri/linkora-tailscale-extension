package dev.hot0ri.linkora.extension.tailscale

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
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
 *
 * Single clear flow: 1 Connect -> 2 Select project -> 3 Expose / Stop.
 * Material-style cards, 56dp touch targets, status card with copy action.
 */
class TailscaleActivity : Activity() {
    private lateinit var statusTitle: TextView
    private lateinit var statusDetail: TextView
    private lateinit var copyUrlButton: Button
    private lateinit var authKeyInput: EditText
    private lateinit var deviceHostnameInput: EditText
    private lateinit var projectSpinner: Spinner
    private lateinit var projectNameInput: EditText
    private lateinit var localPortInput: EditText
    private var authKeyVisible = false
    private var currentUrl = ""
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
            setPadding(dp(20), dp(24), dp(20), dp(32))
            setBackgroundColor(color(R.color.ts_background))
        }
        root.addView(title("Tailscale"))
        root.addView(body("Expose this Linkora project privately to your tailnet. Only devices in your Tailscale network can open it."))

        // Status card
        val statusCard = card()
        statusTitle = TextView(this).apply {
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(R.color.ts_on_surface))
        }
        statusDetail = body("")
        copyUrlButton = secondaryButton("Copy URL") {
            if (currentUrl.isNotBlank()) {
                val clipboard = getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("Tailscale URL", currentUrl))
                Toast.makeText(this, "URL copied", Toast.LENGTH_SHORT).show()
            }
        }
        statusCard.addView(statusTitle)
        statusCard.addView(statusDetail)
        statusCard.addView(copyUrlButton)
        root.addView(statusCard)

        // Step 1: Connect
        val connectCard = card()
        connectCard.addView(stepTitle("1  Connect to Tailscale"))
        connectCard.addView(label("Tailscale auth key"))
        authKeyInput = input(
            hintText = if (state.hasAuthKey) "Saved auth key (leave blank to keep)" else "tskey-auth-...",
            password = true,
        )
        connectCard.addView(authKeyInput)
        val authRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val showKeyButton = secondaryButton("Show key") { }
        showKeyButton.setOnClickListener { toggleAuthKeyVisibility(showKeyButton) }
        authRow.addView(showKeyButton.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginEnd = dp(8) }
        })
        authRow.addView(secondaryButton("Get a key") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://login.tailscale.com/admin/settings/keys")))
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(8) }
        })
        connectCard.addView(authRow)
        connectCard.addView(body("Create a key in Tailscale admin: Settings, Keys, Generate auth key. Reusable on, ephemeral off. The key stays encrypted in this extension only."))
        connectCard.addView(label("Device name on your tailnet"))
        deviceHostnameInput = input(state.deviceHostname)
        connectCard.addView(deviceHostnameInput)
        connectCard.addView(primaryButton("Connect") {
            if (saveInputs()) {
                TailscaleForwardService.start(this, TailscaleForwardService.ACTION_CONNECT)
                Toast.makeText(this, "Connecting...", Toast.LENGTH_SHORT).show()
            }
        })
        root.addView(connectCard)

        // Step 2 + 3: Select project, Expose / Stop
        val exposeCard = card()
        exposeCard.addView(stepTitle("2  Select project"))
        projectSpinner = Spinner(this).apply {
            minimumHeight = dp(56)
            val choices = listOf(
                incomingProjectName.ifBlank { state.projectName },
                "Manual localhost project",
            ).distinct()
            adapter = ArrayAdapter(this@TailscaleActivity, android.R.layout.simple_spinner_dropdown_item, choices)
        }
        exposeCard.addView(projectSpinner)
        exposeCard.addView(label("Project name"))
        projectNameInput = input(incomingProjectName.ifBlank { state.projectName })
        exposeCard.addView(projectNameInput)
        exposeCard.addView(label("Local project port on this phone"))
        localPortInput = input(
            text = (if (incomingPort > 0) incomingPort else state.localPort).toString(),
            number = true,
        )
        exposeCard.addView(localPortInput)
        exposeCard.addView(body("This is the port your Linkora project runs on, for example 8787."))
        exposeCard.addView(stepTitle("3  Expose"))
        exposeCard.addView(primaryButton("Expose project") {
            if (saveInputs()) {
                TailscaleForwardService.start(this, TailscaleForwardService.ACTION_EXPOSE)
                Toast.makeText(this, "Exposing project...", Toast.LENGTH_SHORT).show()
            }
        })
        exposeCard.addView(secondaryButton("Stop") {
            TailscaleForwardService.start(this, TailscaleForwardService.ACTION_STOP)
        })
        root.addView(exposeCard)

        root.addView(secondaryButton("Clear saved auth key") {
            TailscaleState.clearAuthKey(this)
            authKeyInput.hint = "tskey-auth-..."
            Toast.makeText(this, "Saved auth key cleared", Toast.LENGTH_SHORT).show()
        })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(color(R.color.ts_background))
            addView(root)
        })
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

    private fun toggleAuthKeyVisibility(button: Button) {
        authKeyVisible = !authKeyVisible
        authKeyInput.inputType = if (authKeyVisible) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        } else {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        authKeyInput.setSelection(authKeyInput.text.length)
        button.text = if (authKeyVisible) "Hide key" else "Show key"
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
            if (!key.startsWith("tskey-auth-")) {
                Toast.makeText(this, "That does not look like a Tailscale auth key (tskey-auth-...)", Toast.LENGTH_LONG).show()
                return false
            }
            TailscaleState.saveAuthKey(this, key)
            authKeyInput.text.clear()
            authKeyInput.hint = "Saved auth key (leave blank to keep)"
        }
        return true
    }

    private fun renderStatus() {
        if (!::statusTitle.isInitialized) return
        val s = TailscaleState.snapshot(this)
        currentUrl = s.url
        statusTitle.text = when (s.status) {
            "exposed" -> "Exposed on your tailnet"
            "connected" -> "Connected to Tailscale"
            "connecting", "exposing" -> "Connecting..."
            "error" -> "Something went wrong"
            else -> "Not connected"
        }
        statusTitle.setTextColor(
            if (s.status == "error") color(R.color.ts_error) else color(R.color.ts_on_surface)
        )
        statusDetail.text = buildString {
            if (s.url.isNotBlank()) append(s.url).append("\n")
            else if (s.hostname.isNotBlank()) append(s.hostname).append("\n")
            append("Project: ").append(s.projectName)
            append(" (127.0.0.1:").append(s.localPort).append(")")
            if (s.message.isNotBlank()) append("\n\n").append(s.message)
        }
        copyUrlButton.visibility = if (s.url.isNotBlank()) View.VISIBLE else View.GONE
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics
    ).toInt()

    private fun color(resId: Int): Int = getColor(resId)

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(color(R.color.ts_surface))
            setStroke(dp(1), color(R.color.ts_outline))
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(16) }
    }

    private fun title(text: String) = TextView(this).apply {
        this.text = text
        textSize = 28f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(color(R.color.ts_on_background))
    }

    private fun stepTitle(text: String) = TextView(this).apply {
        this.text = text
        textSize = 18f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(color(R.color.ts_on_surface))
        setPadding(0, dp(4), 0, dp(8))
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(color(R.color.ts_on_surface_variant))
        setPadding(0, dp(12), 0, dp(4))
    }

    private fun body(text: String) = TextView(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(color(R.color.ts_on_surface_variant))
        setPadding(0, dp(8), 0, dp(8))
        setLineSpacing(0f, 1.25f)
    }

    private fun input(text: String = "", hintText: String = "", password: Boolean = false, number: Boolean = false) =
        EditText(this).apply {
            if (text.isNotEmpty()) setText(text)
            hint = hintText
            setSingleLine(true)
            minimumHeight = dp(56)
            textSize = 16f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            inputType = when {
                password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                number -> InputType.TYPE_CLASS_NUMBER
                else -> InputType.TYPE_CLASS_TEXT
            }
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(color(R.color.ts_surface_variant))
                setStroke(dp(1), color(R.color.ts_outline))
            }
        }

    private fun primaryButton(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = 17f
        setTypeface(typeface, Typeface.BOLD)
        minimumHeight = dp(56)
        gravity = Gravity.CENTER
        setTextColor(color(R.color.ts_on_primary))
        background = GradientDrawable().apply {
            cornerRadius = dp(28).toFloat()
            setColor(color(R.color.ts_primary))
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(56)
        ).apply { topMargin = dp(16) }
        setOnClickListener { onClick() }
    }

    private fun secondaryButton(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = 16f
        minimumHeight = dp(56)
        gravity = Gravity.CENTER
        setTextColor(color(R.color.ts_primary))
        background = GradientDrawable().apply {
            cornerRadius = dp(28).toFloat()
            setColor(Color.TRANSPARENT)
            setStroke(dp(1), color(R.color.ts_outline))
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(56)
        ).apply { topMargin = dp(12) }
        setOnClickListener { onClick() }
    }
}
