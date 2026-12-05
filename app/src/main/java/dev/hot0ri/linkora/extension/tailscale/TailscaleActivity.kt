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
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Extension-owned screen launched explicitly by Linkora. No launcher icon.
 *
 * State-based redesign: setup, project selection, connecting, exposed
 * dashboard, and error are separate screens. A sticky bottom action always
 * shows the one next step for the current state.
 */
class TailscaleActivity : Activity() {
    private enum class Screen { SETUP, PROJECT, CONNECTING, DASHBOARD, ERROR }

    private lateinit var setupSection: LinearLayout
    private lateinit var projectSection: LinearLayout
    private lateinit var connectingSection: LinearLayout
    private lateinit var dashboardSection: LinearLayout
    private lateinit var errorSection: LinearLayout
    private lateinit var stickyButton: Button
    private lateinit var statusDot: View
    private lateinit var statusLabel: TextView
    private lateinit var dashboardProject: TextView
    private lateinit var urlPill: TextView
    private lateinit var detailsText: TextView
    private lateinit var detailsBody: LinearLayout
    private lateinit var connectingText: TextView
    private lateinit var errorTitle: TextView
    private lateinit var errorBody: TextView
    private lateinit var errorFixButton: Button
    private lateinit var authKeyInput: EditText
    private lateinit var authError: TextView
    private lateinit var helpBody: LinearLayout
    private lateinit var advancedBody: LinearLayout
    private lateinit var deviceHostnameInput: EditText
    private lateinit var savedProjectCard: LinearLayout
    private lateinit var savedProjectTitle: TextView
    private lateinit var savedProjectSubtitle: TextView
    private lateinit var emptyProjectCard: LinearLayout
    private lateinit var manualProjectCard: LinearLayout
    private lateinit var manualFields: LinearLayout
    private lateinit var projectNameInput: EditText
    private lateinit var localPortInput: EditText
    private lateinit var projectHint: TextView

    private var authKeyVisible = false
    private var manualProject = false
    private var currentUrl = ""
    private var lastStatus = ""
    private var manualScreen: Screen? = null
    private var savedProjectName = ""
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
        TailscaleState.migrateLegacy(this)
        applyIncomingProject(intent)
        val fresh = TailscaleState.snapshot(this)
        savedProjectName = fresh.projectName

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.ts_background))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(32))
        }
        content.addView(title("Tailscale"))
        content.addView(body("Expose a Linkora project privately to your tailnet. Only devices in your Tailscale network can open it."))

        setupSection = buildSetup(fresh)
        projectSection = buildProject(fresh)
        connectingSection = buildConnecting()
        dashboardSection = buildDashboard()
        errorSection = buildError()
        content.addView(setupSection)
        content.addView(projectSection)
        content.addView(connectingSection)
        content.addView(dashboardSection)
        content.addView(errorSection)

        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
            )
            addView(content)
        })
        stickyButton = primaryButton("Connect") { onStickyAction() }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(20))
            setBackgroundColor(color(R.color.ts_background))
            addView(stickyButton)
        })
        setContentView(root)
        renderStatus(force = true)
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        TailscaleState.migrateLegacy(this)
        applyIncomingProject(intent)
        val fresh = TailscaleState.snapshot(this)
        savedProjectName = fresh.projectName
        if (::projectNameInput.isInitialized) projectNameInput.setText(fresh.projectName)
        if (::localPortInput.isInitialized && fresh.localPort > 0) {
            localPortInput.setText(fresh.localPort.toString())
        }
        lastPortCheck = 0
        renderStatus(force = true)
    }

    /**
     * Dynamic project supplied by Linkora. Contract v2 has no project-list
     * method, so the host supplies one project through activity extras or
     * createRuntimeRequest/acceptRuntimeResult wire fields. Accept the
     * documented names plus common aliases and a runtime URL.
     */
    private fun applyIncomingProject(source: Intent?) {
        if (source == null) return
        fun extra(vararg names: String): String =
            names.firstNotNullOfOrNull { source.getStringExtra(it)?.takeIf(String::isNotBlank) }.orEmpty()
        val projectId = extra("projectId", "id")
        val projectName = extra("projectName", "name", "title")
        val projectUrl = extra("projectUrl", "runtimeUrl", "url")
        var localPort = listOf("localPort", "port").firstNotNullOfOrNull {
            source.getIntExtra(it, 0).takeIf { value -> value in 1..65535 }
        } ?: extra("localPort", "port").toIntOrNull()?.takeIf { it in 1..65535 } ?: 0
        if (localPort == 0 && projectUrl.isNotBlank()) {
            localPort = try {
                java.net.URI(projectUrl).port.takeIf { it in 1..65535 } ?: 0
            } catch (_: Exception) { 0 }
        }
        if (projectId.isBlank() && projectName.isBlank() && localPort == 0) return
        val before = TailscaleState.snapshot(this)
        val nextName = projectName.ifBlank { before.projectName }
        val nextPort = if (localPort > 0) localPort else before.localPort
        val changed = nextName != before.projectName || nextPort != before.localPort ||
            (projectId.isNotBlank() && projectId != before.projectId)
        TailscaleState.saveSelection(
            this,
            nextName,
            projectId.ifBlank { before.projectId },
            nextPort,
            before.deviceHostname,
            source = TailscaleState.SOURCE_LINKORA,
        )
        if (changed && before.status == "exposed") {
            // The live forward still points at the old project. Stop it rather
            // than claim the newly supplied project is live.
            TailscaleForwardService.start(this, TailscaleForwardService.ACTION_STOP)
            TailscaleState.update(
                this, "connected", hostname = before.hostname, url = "",
                message = "Project changed. Expose the new project to update your tailnet URL.",
            )
        }
    }

    private fun buildSetup(state: TailscaleState.Snapshot): LinearLayout {
        val section = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val card = card()
        card.addView(stepTitle("Connect to Tailscale"))
        card.addView(body("Paste an auth key once. It stays encrypted in this extension only."))
        card.addView(label("Tailscale auth key"))
        authKeyInput = input(
            hintText = if (state.hasAuthKey) "Saved auth key — leave blank to keep it" else "tskey-auth-...",
            password = true,
        )
        card.addView(authKeyInput)
        authError = errorText()
        card.addView(authError)
        val row = buttonRow()
        val showButton = secondaryButton("Show key", R.drawable.ic_eye) { }
        showButton.setOnClickListener { toggleAuthKeyVisibility(showButton) }
        row.addView(showButton.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginEnd = dp(8) }
        })
        row.addView(secondaryButton("Get a key", R.drawable.ic_open) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://login.tailscale.com/admin/settings/keys")))
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(8) }
        })
        card.addView(row)
        helpBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(body("In Tailscale admin, open Settings, then Keys, then Generate auth key. Turn reusable on and ephemeral off."))
        }
        card.addView(textButton("How to get a key") { toggle(helpBody) })
        card.addView(helpBody)

        advancedBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(label("Device name on your tailnet"))
            deviceHostnameInput = input(state.deviceHostname)
            addView(deviceHostnameInput)
            addView(secondaryButton("Clear saved auth key") {
                TailscaleState.clearAuthKey(this@TailscaleActivity)
                authKeyInput.hint = "tskey-auth-..."
                Toast.makeText(this@TailscaleActivity, "Saved auth key cleared", Toast.LENGTH_SHORT).show()
            })
        }
        card.addView(textButton("Advanced") { toggle(advancedBody) })
        card.addView(advancedBody)
        section.addView(card)
        return section
    }

    private fun buildProject(state: TailscaleState.Snapshot): LinearLayout {
        val section = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val card = card()
        card.addView(stepTitle("Choose a project"))
        card.addView(body("Pick the Linkora project to expose on your tailnet."))
        savedProjectCard = selectableCard(
            savedProjectName.ifBlank { "Linkora project" },
            "Supplied by Linkora",
        ) { selectProject(manual = false) }
        savedProjectTitle = savedProjectCard.getChildAt(0) as TextView
        savedProjectSubtitle = savedProjectCard.getChildAt(1) as TextView
        card.addView(savedProjectCard)
        emptyProjectCard = selectableCard(
            "No Linkora project supplied yet",
            "Open Tailscale from a Linkora project, or use a manual project below",
        ) { }
        card.addView(emptyProjectCard)
        card.addView(secondaryButton("Refresh project") {
            applyIncomingProject(intent)
            lastPortCheck = 0
            renderStatus(force = true)
            Toast.makeText(this, "Project refreshed", Toast.LENGTH_SHORT).show()
        })
        manualProjectCard = selectableCard(
            "Manual localhost project",
            "Use a project name and port on this phone",
        ) { selectProject(manual = true) }
        card.addView(manualProjectCard)
        manualFields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(label("Project name"))
            projectNameInput = input(state.projectName)
            addView(projectNameInput)
            addView(label("Local port"))
            localPortInput = input(text = state.localPort.toString(), number = true)
            addView(localPortInput)
            addView(body("Manual port is under Advanced use only. Linkora projects usually provide their port automatically."))
        }
        card.addView(manualFields)
        projectHint = body("")
        card.addView(projectHint)
        section.addView(card)
        selectProject(manual = false)
        return section
    }

    private fun buildConnecting(): LinearLayout {
        val section = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val card = card()
        card.gravity = Gravity.CENTER_HORIZONTAL
        card.addView(ProgressBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(16)
                bottomMargin = dp(16)
            }
        })
        connectingText = stepTitle("Connecting to Tailscale...")
        connectingText.gravity = Gravity.CENTER
        card.addView(connectingText)
        card.addView(body("This can take a few seconds. Keep this phone online.").apply {
            gravity = Gravity.CENTER
        })
        section.addView(card)
        return section
    }

    private fun buildDashboard(): LinearLayout {
        val section = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val card = card()
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(10) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color(R.color.ts_success))
            }
        }
        statusLabel = TextView(this).apply {
            text = "Live on your tailnet"
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(R.color.ts_on_surface))
        }
        statusRow.addView(statusDot)
        statusRow.addView(statusLabel)
        card.addView(statusRow)
        dashboardProject = TextView(this).apply {
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(R.color.ts_on_surface))
            setPadding(0, dp(16), 0, dp(8))
        }
        card.addView(dashboardProject)
        urlPill = TextView(this).apply {
            textSize = 16f
            setTextColor(color(R.color.ts_on_primary_container))
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setSingleLine(false)
            background = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(color(R.color.ts_primary_container))
            }
            setOnClickListener { copyUrl() }
        }
        card.addView(urlPill)
        val row = buttonRow()
        row.addView(secondaryButton("Copy URL", R.drawable.ic_copy) { copyUrl() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginEnd = dp(8) }
        })
        row.addView(secondaryButton("Share", R.drawable.ic_share) { shareUrl() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(8) }
        })
        card.addView(row)
        detailsBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            detailsText = body("")
            addView(detailsText)
        }
        card.addView(textButton("Details") { toggle(detailsBody) })
        card.addView(detailsBody)
        section.addView(card)
        return section
    }

    private fun buildError(): LinearLayout {
        val section = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val card = card()
        errorTitle = stepTitle("Something went wrong")
        errorTitle.setTextColor(color(R.color.ts_error))
        card.addView(errorTitle)
        errorBody = body("")
        card.addView(errorBody)
        errorFixButton = secondaryButton("Try again") { }
        card.addView(errorFixButton)
        section.addView(card)
        return section
    }

    private fun onStickyAction() {
        val s = TailscaleState.snapshot(this)
        when (screenFor(s)) {
            Screen.SETUP -> if (saveInputs(requireProject = false)) {
                manualScreen = null
                TailscaleForwardService.start(this, TailscaleForwardService.ACTION_CONNECT)
            }
            Screen.PROJECT -> if (saveInputs(requireProject = true)) {
                manualScreen = null
                TailscaleForwardService.start(this, TailscaleForwardService.ACTION_EXPOSE)
            }
            Screen.CONNECTING, Screen.DASHBOARD ->
                TailscaleForwardService.start(this, TailscaleForwardService.ACTION_STOP)
            Screen.ERROR -> errorFixButton.performClick()
        }
    }

    private fun screenFor(s: TailscaleState.Snapshot): Screen {
        manualScreen?.let { return it }
        return when (s.status) {
            "exposed" -> Screen.DASHBOARD
            "connected" -> Screen.PROJECT
            "connecting", "exposing" -> Screen.CONNECTING
            "error" -> Screen.ERROR
            else -> Screen.SETUP
        }
    }

    private fun renderStatus(force: Boolean = false) {
        if (!::stickyButton.isInitialized) return
        val s = TailscaleState.snapshot(this)
        if (s.status != lastStatus) {
            manualScreen = null
            lastStatus = s.status
        }
        currentUrl = s.url
        val screen = screenFor(s)
        setupSection.visibility = visible(screen == Screen.SETUP)
        projectSection.visibility = visible(screen == Screen.PROJECT)
        connectingSection.visibility = visible(screen == Screen.CONNECTING)
        dashboardSection.visibility = visible(screen == Screen.DASHBOARD)
        errorSection.visibility = visible(screen == Screen.ERROR)

        when (screen) {
            Screen.SETUP -> setSticky("Connect", danger = false)
            Screen.PROJECT -> {
                setSticky("Expose project", danger = false)
                val supplied = s.projectSource == TailscaleState.SOURCE_LINKORA &&
                    s.projectName.isNotBlank() && s.localPort in 1..65535
                savedProjectName = s.projectName
                savedProjectCard.visibility = visible(supplied)
                emptyProjectCard.visibility = visible(!supplied)
                manualProjectCard.visibility = visible(!supplied)
                if (supplied) {
                    if (manualProject) selectProject(manual = false)
                    savedProjectTitle.text = s.projectName
                    savedProjectSubtitle.text =
                        "Supplied by Linkora · 127.0.0.1:${s.localPort}"
                    checkProjectPort(s.localPort)
                } else {
                    if (!manualProject) selectProject(manual = true)
                    projectHint.text =
                        "No project was supplied by Linkora. Manual project is an Advanced fallback."
                    projectHint.setTextColor(color(R.color.ts_warning))
                }
            }
            Screen.CONNECTING -> {
                connectingText.text = if (s.status == "exposing") {
                    "Exposing your project..."
                } else {
                    "Connecting to Tailscale..."
                }
                setSticky("Stop", danger = true)
            }
            Screen.DASHBOARD -> {
                dashboardProject.text = s.projectName.ifBlank { "No project supplied" }
                urlPill.text = s.url.ifBlank { s.hostname }
                detailsText.text = buildString {
                    if (s.hostname.isNotBlank()) append("Hostname: ").append(s.hostname).append("\n")
                    append("Project: ").append(s.projectName)
                    append(" (127.0.0.1:").append(s.localPort).append(")")
                    if (s.message.isNotBlank()) append("\n").append(s.message)
                }
                setSticky("Stop", danger = true)
            }
            Screen.ERROR -> {
                val (title, bodyText, fixLabel, fixScreen) = describeError(s)
                errorTitle.text = title
                errorBody.text = bodyText
                errorFixButton.text = fixLabel
                errorFixButton.setOnClickListener {
                    if (fixScreen == null) {
                        manualScreen = null
                        if (saveInputs(requireProject = true)) {
                            TailscaleForwardService.start(this, TailscaleForwardService.ACTION_EXPOSE)
                        }
                    } else {
                        manualScreen = fixScreen
                        renderStatus(force = true)
                    }
                }
                setSticky(fixLabel, danger = false)
            }
        }
        if (force) lastStatus = s.status
    }

    private data class ErrorInfo(
        val title: String,
        val body: String,
        val fixLabel: String,
        val fixScreen: Screen?,
    )

    private fun describeError(s: TailscaleState.Snapshot): ErrorInfo {
        val msg = s.message.lowercase()
        return when {
            "auth" in msg || "key" in msg || "unauthorized" in msg || "invalid" in msg ->
                ErrorInfo(
                    "Auth key was not accepted",
                    "Tailscale rejected the saved auth key. Create a new reusable key and paste it again.",
                    "Edit auth key",
                    Screen.SETUP,
                )
            "login" in msg || "needslogin" in msg || "not logged" in msg ->
                ErrorInfo(
                    "Tailscale needs login",
                    "This phone is not logged in to your tailnet yet. Connect with an auth key to continue.",
                    "Connect",
                    Screen.SETUP,
                )
            "connection refused" in msg || "no project" in msg || "127.0.0.1" in msg ->
                ErrorInfo(
                    "No project is running",
                    "Nothing answered on port ${s.localPort}. Start the project in Linkora, then expose it again.",
                    "Choose project",
                    Screen.PROJECT,
                )
            else ->
                ErrorInfo(
                    "Forwarding failed",
                    s.message.ifBlank { "Tailscale forwarding stopped. Check your connection and try again." },
                    "Try again",
                    null,
                )
        }
    }

    private var lastPortCheck = 0
    private fun checkProjectPort(port: Int) {
        if (port == lastPortCheck) return
        lastPortCheck = port
        thread {
            val open = try {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) }
                true
            } catch (_: Exception) {
                false
            }
            runOnUiThread {
                if (::projectHint.isInitialized) {
                    projectHint.text = if (open) {
                        "Project detected on port $port. Ready to expose."
                    } else {
                        "No project detected on port $port yet. Start it in Linkora, then expose."
                    }
                    projectHint.setTextColor(
                        color(if (open) R.color.ts_success else R.color.ts_warning)
                    )
                }
            }
        }
    }

    private fun selectProject(manual: Boolean) {
        manualProject = manual
        if (::manualFields.isInitialized) {
            manualFields.visibility = visible(manual)
            styleSelectable(savedProjectCard, !manual)
            styleSelectable(manualProjectCard, manual)
            lastPortCheck = 0
        }
    }

    private fun styleSelectable(card: LinearLayout, selected: Boolean) {
        card.background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(color(if (selected) R.color.ts_primary_container else R.color.ts_surface_variant))
            setStroke(dp(if (selected) 2 else 1), color(if (selected) R.color.ts_primary else R.color.ts_outline))
        }
    }

    private fun toggle(view: View) {
        view.visibility = if (view.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun visible(show: Boolean) = if (show) View.VISIBLE else View.GONE

    private fun setSticky(text: String, danger: Boolean) {
        stickyButton.text = text
        stickyButton.setTextColor(color(if (danger) R.color.ts_on_error else R.color.ts_on_primary))
        stickyButton.background = GradientDrawable().apply {
            cornerRadius = dp(28).toFloat()
            setColor(color(if (danger) R.color.ts_error_container else R.color.ts_primary))
        }
    }

    private fun copyUrl() {
        if (currentUrl.isBlank()) return
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("Tailscale URL", currentUrl))
        Toast.makeText(this, "URL copied", Toast.LENGTH_SHORT).show()
    }

    private fun shareUrl() {
        if (currentUrl.isBlank()) return
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, currentUrl)
            },
            "Share Tailscale URL",
        ))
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
        button.setCompoundDrawablesWithIntrinsicBounds(
            if (authKeyVisible) R.drawable.ic_eye_off else R.drawable.ic_eye, 0, 0, 0,
        )
    }

    private fun saveInputs(requireProject: Boolean): Boolean {
        authError.visibility = View.GONE
        val snapshot = TailscaleState.snapshot(this)
        val supplied = snapshot.projectSource == TailscaleState.SOURCE_LINKORA &&
            snapshot.projectName.isNotBlank() && snapshot.localPort in 1..65535
        if (requireProject && !manualProject && !supplied) {
            projectHint.text = "No Linkora project supplied yet. Open Tailscale from a project or use manual fallback."
            projectHint.setTextColor(color(R.color.ts_error))
            return false
        }
        val port = if (manualProject) {
            localPortInput.text.toString().toIntOrNull()
        } else {
            snapshot.localPort
        }
        if (requireProject && (port == null || port !in 1..65535)) {
            projectHint.text = "Enter a local port from 1 to 65535."
            projectHint.setTextColor(color(R.color.ts_error))
            return false
        }
        val projectName = when {
            manualProject && requireProject -> projectNameInput.text.toString()
            supplied -> savedProjectName
            else -> snapshot.projectName
        }
        TailscaleState.saveSelection(
            this,
            projectName,
            intent?.getStringExtra("projectId").orEmpty()
                .ifBlank { snapshot.projectId },
            port ?: 0,
            deviceHostnameInput.text.toString(),
            source = when {
                manualProject && requireProject -> TailscaleState.SOURCE_MANUAL
                supplied -> TailscaleState.SOURCE_LINKORA
                else -> snapshot.projectSource
            },
        )
        val key = authKeyInput.text.toString().trim()
        if (key.isNotEmpty()) {
            if (!key.startsWith("tskey-auth-")) {
                authError.text = "That does not look like a Tailscale auth key. It should start with tskey-auth-."
                authError.visibility = View.VISIBLE
                manualScreen = Screen.SETUP
                renderStatus(force = true)
                return false
            }
            TailscaleState.saveAuthKey(this, key)
            authKeyInput.text.clear()
            authKeyInput.hint = "Saved auth key — leave blank to keep it"
        } else if (!TailscaleState.snapshot(this).hasAuthKey) {
            authError.text = "Paste a Tailscale auth key to connect."
            authError.visibility = View.VISIBLE
            manualScreen = Screen.SETUP
            renderStatus(force = true)
            return false
        }
        return true
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics,
    ).toInt()

    private fun color(resId: Int): Int = getColor(resId)

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(color(R.color.ts_surface))
            setStroke(dp(1), color(R.color.ts_outline))
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(16) }
    }

    private fun selectableCard(titleText: String, subtitle: String, onClick: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(72)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) }
            addView(TextView(this@TailscaleActivity).apply {
                text = titleText
                textSize = 17f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(color(R.color.ts_on_surface))
            })
            addView(TextView(this@TailscaleActivity).apply {
                text = subtitle
                textSize = 14f
                setTextColor(color(R.color.ts_on_surface_variant))
                setPadding(0, dp(4), 0, 0)
            })
            setOnClickListener { onClick() }
        }

    private fun title(text: String) = TextView(this).apply {
        this.text = text
        textSize = 30f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(color(R.color.ts_on_background))
    }

    private fun stepTitle(text: String) = TextView(this).apply {
        this.text = text
        textSize = 20f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(color(R.color.ts_on_surface))
        setPadding(0, dp(4), 0, dp(8))
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(color(R.color.ts_on_surface_variant))
        setPadding(0, dp(16), 0, dp(8))
    }

    private fun body(text: String) = TextView(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(color(R.color.ts_on_surface_variant))
        setPadding(0, dp(12), 0, dp(8))
        setLineSpacing(0f, 1.25f)
    }

    private fun errorText() = TextView(this).apply {
        textSize = 14f
        setTextColor(color(R.color.ts_error))
        setPadding(0, dp(8), 0, dp(4))
        visibility = View.GONE
    }

    private fun input(
        text: String = "",
        hintText: String = "",
        password: Boolean = false,
        number: Boolean = false,
    ) = EditText(this).apply {
        if (text.isNotEmpty()) setText(text)
        hint = hintText
        setSingleLine(true)
        minimumHeight = dp(56)
        textSize = 16f
        setTextColor(color(R.color.ts_on_surface))
        setHintTextColor(color(R.color.ts_on_surface_variant))
        setPadding(dp(14), dp(8), dp(14), dp(8))
        inputType = when {
            password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            number -> InputType.TYPE_CLASS_NUMBER
            else -> InputType.TYPE_CLASS_TEXT
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(4) }
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(color(R.color.ts_surface_variant))
            setStroke(dp(1), color(R.color.ts_outline))
        }
    }

    /** Button row below an input/card: always 16dp clear of the control above. */
    private fun buttonRow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(16) }
    }

    private fun baseButton(text: String, icon: Int = 0, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 16f
        minimumHeight = dp(56)
        gravity = Gravity.CENTER
        compoundDrawablePadding = dp(8)
        if (icon != 0) setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0)
        setOnClickListener { onClick() }
    }

    private fun primaryButton(text: String, onClick: () -> Unit) =
        baseButton(text, onClick = onClick).apply {
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(R.color.ts_on_primary))
            background = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(color(R.color.ts_primary))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56),
            )
        }

    private fun secondaryButton(text: String, icon: Int = 0, onClick: () -> Unit) =
        baseButton(text, icon, onClick).apply {
            setTextColor(color(R.color.ts_primary))
            background = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), color(R.color.ts_outline))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56),
            ).apply { topMargin = dp(16) }
        }

    private fun textButton(text: String, onClick: () -> Unit) =
        baseButton(text, onClick = onClick).apply {
            setTextColor(color(R.color.ts_primary))
            background = null
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48),
            ).apply { topMargin = dp(8) }
        }
}
