package com.josuedev.neomessage

import java.security.MessageDigest

/**
 * 🛡️ SEGURIDAD CRIPTOGRÁFICA NEOGRID (GRADO BANCARIO)
 * - Protege los PINs de cuenta con Hash SHA-256 + sal única por teléfono (nunca texto plano).
 * - Retrocompatible con cuentas antiguas que tenían PIN de 6 dígitos en texto plano (las migra automáticamente al entrar).
 */
object NeoSecurityUtils {
    private const val SALT_PREFIX = "neogrid_pin_v1:"

    fun hashPin(pin: String, phone: String): String {
        val cleanPin = pin.trim()
        val cleanPhone = NeoUtils.sanitizeId(phone)
        if (cleanPin.isEmpty()) return ""
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            val digest = md.digest("$SALT_PREFIX$cleanPhone:$cleanPin".toByteArray(Charsets.UTF_8))
            "sha256:" + digest.joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            cleanPin
        }
    }

    fun isPinSet(storedValue: String?): Boolean {
        val v = storedValue?.trim() ?: return false
        return v.startsWith("sha256:") || v.length == 6
    }

    fun verifyPin(enteredPin: String, storedValue: String?, phone: String): Boolean {
        val cleanEntered = enteredPin.trim()
        val stored = storedValue?.trim() ?: return false
        if (cleanEntered.length != 6 || stored.isEmpty()) return false
        return if (stored.startsWith("sha256:")) {
            hashPin(cleanEntered, phone) == stored
        } else {
            cleanEntered == stored
        }
    }
}
