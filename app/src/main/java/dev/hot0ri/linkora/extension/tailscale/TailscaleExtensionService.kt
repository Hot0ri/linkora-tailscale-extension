package dev.hot0ri.linkora.extension.tailscale

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.Process
import top.linkora.module.contract.ILinkoraExtension
import top.linkora.module.contract.LinkoraPreviewContract
import top.linkora.module.contract.LinkoraWire

class TailscaleExtensionService : Service() {
    private val binder = object : ILinkoraExtension.Stub() {
        override fun protocolVersion(): Int = LinkoraPreviewContract.PROTOCOL_VERSION

        override fun descriptor(): String {
            LinkoraHostVerifier.enforce(this@TailscaleExtensionService)
            return LinkoraWire.encode(descriptorFields)
        }

        override fun createRuntimeRequest(request: String): String {
            LinkoraHostVerifier.enforce(this@TailscaleExtensionService)
            val fields = LinkoraWire.decode(request)
            val state = TailscaleState.snapshot(this@TailscaleExtensionService)
            val supplied = listOf("projectId", "projectName", "localPort", "port", "url", "runtimeUrl")
                .any { !fields[it].isNullOrBlank() }
            val projectId = fields["projectId"]?.takeIf { it.isNotBlank() } ?: state.projectId
            val projectName = fields["projectName"]?.takeIf { it.isNotBlank() }
                ?: fields["name"]?.takeIf { it.isNotBlank() } ?: state.projectName
            val localPort = fields["localPort"]?.toIntOrNull()?.takeIf { it in 1..65535 }
                ?: fields["port"]?.toIntOrNull()?.takeIf { it in 1..65535 }
                ?: parsePort(fields["url"]) ?: parsePort(fields["runtimeUrl"]) ?: state.localPort
            if (supplied) {
                TailscaleState.saveSelection(
                    this@TailscaleExtensionService, projectName, projectId, localPort,
                    state.deviceHostname, source = TailscaleState.SOURCE_LINKORA,
                )
            }
            return LinkoraWire.encode(
                linkedMapOf(
                    "requiredCapability" to REQUIRED_CAPABILITY,
                    "projectId" to projectId,
                    "projectName" to projectName,
                    "localPort" to localPort.toString(),
                    "projectSource" to if (supplied) TailscaleState.SOURCE_LINKORA else state.projectSource,
                    "message" to fields["message"].orEmpty().take(256),
                    "extensionUid" to Process.myUid().toString(),
                    "tailscale.status" to state.status,
                    "tailscale.hostname" to state.hostname,
                    "tailscale.url" to state.url,
                ),
            )
        }

        override fun acceptRuntimeResult(result: String): String {
            LinkoraHostVerifier.enforce(this@TailscaleExtensionService)
            val fields = LinkoraWire.decode(result)
            val sessionId = fields["sessionId"].orEmpty()
            val state = TailscaleState.snapshot(this@TailscaleExtensionService)
            val supplied = listOf("projectId", "projectName", "localPort", "port", "url", "runtimeUrl")
                .any { !fields[it].isNullOrBlank() }
            val projectId = fields["projectId"]?.takeIf { it.isNotBlank() } ?: state.projectId
            val projectName = fields["projectName"]?.takeIf { it.isNotBlank() }
                ?: fields["name"]?.takeIf { it.isNotBlank() } ?: state.projectName
            val localPort = fields["localPort"]?.toIntOrNull()?.takeIf { it in 1..65535 }
                ?: fields["port"]?.toIntOrNull()?.takeIf { it in 1..65535 }
                ?: parsePort(fields["url"]) ?: parsePort(fields["runtimeUrl"]) ?: state.localPort
            if (supplied) {
                TailscaleState.saveSelection(
                    this@TailscaleExtensionService, projectName, projectId, localPort,
                    state.deviceHostname, source = TailscaleState.SOURCE_LINKORA,
                )
            }
            // Contract v2 has no status/hostname method. These extra wire fields
            // are the closest available surface; Core may ignore unknown keys.
            val latest = TailscaleState.snapshot(this@TailscaleExtensionService)
            return LinkoraWire.encode(
                linkedMapOf(
                    "accepted" to sessionId.isNotBlank().toString(),
                    "runtimeSessionId" to sessionId,
                    "runtimeUrl" to fields["url"].orEmpty(),
                    "extensionUid" to Process.myUid().toString(),
                    "projectId" to projectId,
                    "projectName" to projectName,
                    "localPort" to localPort.toString(),
                    "tailscale.status" to latest.status,
                    "tailscale.hostname" to latest.hostname,
                    "tailscale.url" to latest.url,
                    "hostname" to latest.hostname,
                    "status" to latest.status,
                ),
            )
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun parsePort(url: String?): Int? {
        if (url.isNullOrBlank()) return null
        return try {
            val uri = java.net.URI(url)
            if (uri.port in 1..65535) uri.port else null
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        const val REQUIRED_CAPABILITY = "runtime.http.execute.v1"
        val descriptorFields = linkedMapOf(
            "id" to "community.hot0ri.tailscale",
            "name" to "Linkora Tailscale Extension",
            "version" to "0.2.4",
            "protocol.min" to "2",
            "protocol.max" to "2",
            "provides" to "tailscale.http.expose",
            "requires" to REQUIRED_CAPABILITY,
        )
    }
}
