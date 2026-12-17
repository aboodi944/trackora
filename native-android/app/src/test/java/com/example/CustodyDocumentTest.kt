package com.example

import com.example.data.CustodyEvent
import com.example.data.SignatureEncoding
import com.example.ui.screens.CustodyDocument
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CustodyDocumentTest {
    @Test fun signedEventProducesPdfAndRejectsTypedSignature() {
        val signature = "0.1,0.2;0.3,0.4;0.8,0.7"
        assertTrue(SignatureEncoding.valid(signature))
        assertFalse(SignatureEncoding.valid("Fixture Employee"))
        val event = CustodyEvent("account_fixture", "event-1", CustodyEvent.ASSIGN,
            "asset-1", "LT-0007", "00007", "person-1", "Fixture Employee", "E-01",
            "Good", "Charger included", signature, "IT Supervisor", signature, 1_800_000_000_000)
        val bytes = ByteArrayOutputStream()
        CustodyDocument.write(event, bytes)
        val data = bytes.toByteArray()
        assertTrue(data.size > 1_000)
        assertEquals("%PDF", data.copyOfRange(0, 4).toString(Charsets.US_ASCII))
    }
}
