package com.example

import com.example.data.AssetDraft
import com.example.data.AssetValidationError
import com.example.data.AssetValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssetValidatorTest {

    @Test
    fun `missing required fields return all validation errors`() {
        val errors = AssetValidator.validate(
            AssetDraft(
                assetTag = "   ",
                manufacturer = "",
                model = "\t"
            )
        )

        assertEquals(
            setOf(
                AssetValidationError.TAG_REQUIRED,
                AssetValidationError.MANUFACTURER_REQUIRED,
                AssetValidationError.MODEL_REQUIRED
            ),
            errors
        )
    }

    @Test
    fun `valid required fields pass even when optional fields are blank`() {
        val errors = AssetValidator.validate(
            AssetDraft(
                assetTag = " IT-001 ",
                manufacturer = "Lenovo",
                model = "ThinkPad X1",
                serialNumber = "",
                location = ""
            )
        )

        assertTrue(errors.isEmpty())
    }

    @Test
    fun `tag normalization trims and folds case consistently`() {
        assertEquals("it-asset-042", AssetValidator.normalizeTag("  IT-Asset-042  "))
        assertEquals("IT-Asset-042", AssetValidator.trimTag("  IT-Asset-042  "))
    }

    @Test
    fun `serial normalization preserves leading zeros verbatim`() {
        assertEquals("00012345", AssetValidator.normalizeSerial("00012345"))
        assertEquals("000000", AssetValidator.normalizeSerial("  000000  "))
        assertEquals("00A-09", AssetValidator.normalizeSerial(" 00A-09 "))
    }
}
