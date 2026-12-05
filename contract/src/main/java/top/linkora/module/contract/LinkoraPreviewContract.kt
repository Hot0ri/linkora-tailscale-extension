package top.linkora.module.contract

object LinkoraPreviewContract {
    const val PROTOCOL_VERSION = 2
    const val EXTENSION_DISCOVERY_ACTION = "top.linkora.extension.v2.BIND"
    const val MAX_PAYLOAD_CHARS = 32 * 1024
    const val WIRE_HEADER = "linkora-module/1"
}

class LinkoraWireException(message: String) : Exception(message)

object LinkoraWire {
    private val keyPattern = Regex("[A-Za-z][A-Za-z0-9]*(?:[._-][A-Za-z0-9]+)*")

    fun encode(fields: Map<String, String>): String {
        val payload = buildString {
            append(LinkoraPreviewContract.WIRE_HEADER)
            fields.forEach { (key, value) ->
                require(keyPattern.matches(key)) { "Invalid field name." }
                append('\n').append(key).append('=').append(escape(value))
            }
        }
        require(payload.length <= LinkoraPreviewContract.MAX_PAYLOAD_CHARS) { "Payload is too large." }
        return payload
    }

    fun decode(payload: String): Map<String, String> {
        if (payload.length > LinkoraPreviewContract.MAX_PAYLOAD_CHARS || payload.contains('\r')) {
            throw LinkoraWireException("Invalid payload size or line ending.")
        }
        val lines = payload.split('\n')
        if (lines.firstOrNull() != LinkoraPreviewContract.WIRE_HEADER) throw LinkoraWireException("Unsupported wire format.")
        val fields = linkedMapOf<String, String>()
        lines.drop(1).filter(String::isNotEmpty).forEach { line ->
            val separator = line.indexOf('=')
            if (separator <= 0) throw LinkoraWireException("Malformed field.")
            val key = line.substring(0, separator)
            if (!keyPattern.matches(key) || fields.containsKey(key)) throw LinkoraWireException("Invalid or duplicate field.")
            fields[key] = unescape(line.substring(separator + 1))
        }
        return fields
    }

    private fun escape(value: String): String = buildString(value.length) {
        value.forEach { character ->
            when (character) {
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '=' -> append("\\=")
                else -> append(character)
            }
        }
    }

    private fun unescape(value: String): String {
        val result = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            if (value[index] != '\\') {
                result.append(value[index++])
                continue
            }
            if (index + 1 >= value.length) throw LinkoraWireException("Dangling escape.")
            result.append(when (value[index + 1]) {
                '\\' -> '\\'
                'n' -> '\n'
                '=' -> '='
                else -> throw LinkoraWireException("Unsupported escape.")
            })
            index += 2
        }
        return result.toString()
    }
}

