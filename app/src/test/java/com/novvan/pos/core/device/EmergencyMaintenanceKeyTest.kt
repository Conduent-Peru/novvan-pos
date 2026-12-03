package com.novvan.pos.core.device

import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import org.junit.Assert.*
import org.junit.Test

class EmergencyMaintenanceKeyTest {
    @Test fun `master key verifies the configured eight digits and rejects ordinary POS pins`() {
        val salt = ByteArray(16) { it.toByte() }
        val spec = PBEKeySpec("12345678".toCharArray(), salt, 120_000, 256)
        val hash = try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
            finally { spec.clearPassword() }
        val verifier = Base64.getEncoder().encodeToString(salt) + ":" + Base64.getEncoder().encodeToString(hash)
        assertTrue(EmergencyMaintenanceKey.matches("12345678", verifier))
        for (key in listOf("12345679", "1234", "123456789", "1234567a", ""))
            assertFalse(EmergencyMaintenanceKey.matches(key, verifier))
        for (bad in listOf("", "invalid:base64!", "AA==:AA==", "$verifier:extra"))
            assertFalse(EmergencyMaintenanceKey.matches("12345678", bad))
    }
}
