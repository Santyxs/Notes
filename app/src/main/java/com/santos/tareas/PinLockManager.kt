package com.santos.tareas

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object PinLockManager {
    private const val PREFS = "security_prefs"
    private const val KEY_PIN = "app_pin" // formato antiguo, en texto plano
    private const val KEY_HASH = "app_pin_hash"
    private const val KEY_SALT = "app_pin_salt"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun hasPin(context: Context): Boolean =
        prefs(context).contains(KEY_HASH) || prefs(context).contains(KEY_PIN)

    fun setPin(context: Context, pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs(context).edit()
            .putString(KEY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_HASH, Base64.encodeToString(hash(pin, salt), Base64.NO_WRAP))
            .remove(KEY_PIN)
            .apply()
    }

    fun verifyPin(context: Context, pin: String): Boolean {
        val prefs = prefs(context)
        val storedHash = prefs.getString(KEY_HASH, null)
        if (storedHash == null) {
            // PIN guardado por una versión anterior: si acierta, se migra.
            val matches = prefs.getString(KEY_PIN, null) == pin
            if (matches) setPin(context, pin)
            return matches
        }
        val salt = Base64.decode(prefs.getString(KEY_SALT, "") ?: "", Base64.NO_WRAP)
        return MessageDigest.isEqual(Base64.decode(storedHash, Base64.NO_WRAP), hash(pin, salt))
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, 10_000, 256))
            .encoded
}
