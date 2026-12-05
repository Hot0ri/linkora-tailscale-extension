package top.linkora.module.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LinkoraWireTest {
    @Test fun roundTripsBoundedFields() {
        val fields = linkedMapOf("id" to "io.example.extension", "message" to "one=two\nthree")
        assertEquals(fields, LinkoraWire.decode(LinkoraWire.encode(fields)))
    }
    @Test fun rejectsDuplicateFields() {
        assertThrows(LinkoraWireException::class.java) {
            LinkoraWire.decode("linkora-module/1\nid=a\nid=b")
        }
    }
}

