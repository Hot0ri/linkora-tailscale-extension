package dev.hot0ri.linkora.extension.tailscale

import org.junit.Assert.assertEquals
import org.junit.Test

class TailscaleStateTest {
    @Test
    fun sanitizeHostnameNormalizesInput() {
        assertEquals("linkora-phone", TailscaleState.sanitizeHostname("Linkora Phone!"))
        assertEquals("linkora-phone", TailscaleState.sanitizeHostname("  "))
        assertEquals("my-node-1", TailscaleState.sanitizeHostname("My_Node_1"))
    }
}
