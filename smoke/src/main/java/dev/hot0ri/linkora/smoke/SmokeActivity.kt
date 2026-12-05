package dev.hot0ri.linkora.smoke

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.widget.TextView
import top.linkora.module.contract.ILinkoraExtension
import top.linkora.module.contract.LinkoraPreviewContract
import top.linkora.module.contract.LinkoraWire

class SmokeActivity : Activity() {
    private lateinit var output: TextView
    private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            try {
                val extension = ILinkoraExtension.Stub.asInterface(service)
                check(extension.protocolVersion() == LinkoraPreviewContract.PROTOCOL_VERSION) {
                    "protocol mismatch"
                }
                val descriptor = LinkoraWire.decode(extension.descriptor())
                check(descriptor["id"] == "community.hot0ri.tailscale") { "descriptor id mismatch: $descriptor" }
                check(descriptor["provides"] == "tailscale.http.expose") { "provides mismatch: $descriptor" }
                check(descriptor["requires"] == "runtime.http.execute.v1") { "requires mismatch: $descriptor" }
                val request = LinkoraWire.encode(
                    linkedMapOf(
                        "projectId" to "smoke-project",
                        "projectName" to "Smoke Project",
                        "localPort" to "8787",
                        "message" to "release-smoke",
                    ),
                )
                val result = LinkoraWire.decode(extension.createRuntimeRequest(request))
                check(result["requiredCapability"] == "runtime.http.execute.v1") {
                    "requiredCapability mismatch: $result"
                }
                check(result["projectId"] == "smoke-project") { "projectId mismatch: $result" }
                val pass = "LINKORA_SMOKE_PASS descriptor=${descriptor["id"]} " +
                    "version=${descriptor["version"]} provides=${descriptor["provides"]} " +
                    "requires=${descriptor["requires"]} status=${result["tailscale.status"]}"
                Log.i(TAG, pass)
                output.text = pass
            } catch (error: Throwable) {
                val fail = "LINKORA_SMOKE_FAIL ${error.javaClass.simpleName}: ${error.message}"
                Log.e(TAG, fail, error)
                output.text = fail
            } finally {
                if (bound) {
                    unbindService(this)
                    bound = false
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            Log.w(TAG, "LINKORA_SMOKE_DISCONNECTED $name")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        output = TextView(this).apply { text = "Binding to Tailscale extension..." }
        setContentView(output)
        val intent = Intent(LinkoraPreviewContract.EXTENSION_DISCOVERY_ACTION).apply {
            component = ComponentName(
                "dev.hot0ri.linkora.extension.tailscale",
                "dev.hot0ri.linkora.extension.tailscale.TailscaleExtensionService",
            )
        }
        bound = bindService(intent, connection, Context.BIND_AUTO_CREATE)
        if (!bound) {
            val fail = "LINKORA_SMOKE_FAIL bindService returned false"
            Log.e(TAG, fail)
            output.text = fail
        }
    }

    private companion object {
        const val TAG = "LinkoraSmoke"
    }
}
