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
            return LinkoraWire.encode(
                linkedMapOf(
                    "requiredCapability" to REQUIRED_CAPABILITY,
                    "projectId" to "tailscale-owned-project",
                    "message" to fields["message"].orEmpty().take(256),
                    "extensionUid" to Process.myUid().toString(),
                ),
            )
        }

        override fun acceptRuntimeResult(result: String): String {
            LinkoraHostVerifier.enforce(this@TailscaleExtensionService)
            val fields = LinkoraWire.decode(result)
            val sessionId = fields["sessionId"].orEmpty()
            return LinkoraWire.encode(
                linkedMapOf(
                    "accepted" to sessionId.isNotBlank().toString(),
                    "runtimeSessionId" to sessionId,
                    "runtimeUrl" to fields["url"].orEmpty(),
                    "extensionUid" to Process.myUid().toString(),
                ),
            )
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private companion object {
        const val REQUIRED_CAPABILITY = "sample.http.execute"
        val descriptorFields = linkedMapOf(
            "id" to "community.hot0ri.tailscale",
            "name" to "Linkora Tailscale Extension",
            "version" to "0.1.0",
            "protocol.min" to "2",
            "protocol.max" to "2",
            "provides" to "tailscale.http.expose",
            "requires" to REQUIRED_CAPABILITY,
        )
    }
}
