package dev.hot0ri.linkora.extension.tailscale

import org.json.JSONObject
import java.lang.reflect.InvocationTargetException

/**
 * Reflection boundary for the gomobile-generated tsnet AAR.
 * Keeping it reflective lets source builds without the generated AAR fail clearly
 * at runtime instead of pretending forwarding is available. Release builds must
 * run scripts/build-tsnet-aar.sh first; Gradle packages app/libs/tsnetbridge.aar.
 */
object TsnetBridge {
    data class Result(val status: String, val hostname: String = "", val url: String = "", val message: String = "")

    private var bridge: Any? = null

    @Synchronized
    fun start(authKey: String, hostname: String, stateDir: String, localPort: Int): Result {
        stopQuietly()
        val instance = newBridge()
        bridge = instance
        val json = invoke(instance, "start", arrayOf(String::class.java, String::class.java, String::class.java, Long::class.javaPrimitiveType),
            arrayOf(authKey, hostname, stateDir, localPort.toLong())) as? String
            ?: throw IllegalStateException("tsnet bridge returned no status")
        return parse(json)
    }

    @Synchronized
    fun stop(): Result {
        val instance = bridge ?: return Result("disconnected")
        bridge = null
        val json = invoke(instance, "stop", emptyArray(), emptyArray()) as? String
        return if (json.isNullOrBlank()) Result("disconnected") else parse(json)
    }

    private fun stopQuietly() {
        try { stop() } catch (_: Exception) { bridge = null }
    }

    private fun newBridge(): Any {
        val clazz = try {
            Class.forName("tsnetbridge.Tsnetbridge")
        } catch (e: ClassNotFoundException) {
            throw IllegalStateException("tsnet AAR is not packaged in this APK. Build it with scripts/build-tsnet-aar.sh.", e)
        }
        val method = clazz.methods.firstOrNull { it.name.equals("newBridge", ignoreCase = true) }
            ?: throw IllegalStateException("tsnet bridge constructor is missing from the packaged AAR")
        return unwrap { method.invoke(null) } ?: throw IllegalStateException("tsnet bridge could not be created")
    }

    private fun invoke(target: Any, name: String, types: Array<Class<*>?>, args: Array<Any?>): Any? {
        val method = target.javaClass.methods.firstOrNull {
            it.name.equals(name, ignoreCase = true) && it.parameterTypes.size == types.size
        } ?: throw IllegalStateException("tsnet bridge method $name is missing")
        return unwrap { method.invoke(target, *args) }
    }

    private fun unwrap(block: () -> Any?): Any? = try {
        block()
    } catch (e: InvocationTargetException) {
        throw IllegalStateException(e.targetException?.message ?: "tsnet bridge failed", e.targetException)
    }

    private fun parse(json: String): Result {
        val obj = JSONObject(json)
        return Result(
            status = obj.optString("status", "unknown"),
            hostname = obj.optString("hostname"),
            url = obj.optString("url"),
            message = obj.optString("message"),
        )
    }
}
