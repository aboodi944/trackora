package com.example

import com.example.data.SignatureEncoding
import org.junit.Assert.*
import org.junit.Test

class CustodyDocumentTest {
    @Test fun vectorSignatureValidationRejectsTypedNamesAndUnsafeInput() {
        val signature = "0.1,0.2;0.3,0.4;0.8,0.7"
        assertTrue(SignatureEncoding.valid(signature))
        assertFalse(SignatureEncoding.valid("Fixture Employee"))
        assertFalse(SignatureEncoding.valid("0.1,0.2"))
        assertFalse(SignatureEncoding.valid("0.1,0.2;1.2,0.4"))
        assertFalse(SignatureEncoding.valid("0.1,0.2;0.3,0.4\u0000"))
    }
}
