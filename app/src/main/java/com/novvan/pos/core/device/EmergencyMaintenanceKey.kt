package com.novvan.pos.core.device

import java.security.MessageDigest
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** The deployment config contains a salted verifier, never the plaintext master key. */
internal object EmergencyMaintenanceKey {
    const val DIGITS = 8

    fun isCandidate(password: String): Boolean = password.length == DIGITS && password.all { it in '0'..'9' }

    fun matches(password: String, verifier: String): Boolean = runCatching {
        if (!isCandidate(password)) return false
        val parts = verifier.split(':')
        if (parts.size != 2) return false
        val salt = Base64.getDecoder().decode(parts[0])
        val expected = Base64.getDecoder().decode(parts[1])
        if (salt.size != 16 || expected.size != 32) return false
        val spec = PBEKeySpec(password.toCharArray(), salt, 120_000, 256)
        try {
            val actual = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try { MessageDigest.isEqual(expected, actual) } finally { actual.fill(0) }
        } finally { spec.clearPassword() }
    }.getOrDefault(false)
}
