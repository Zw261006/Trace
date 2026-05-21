package com.trace.settings

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.credentialStore.generateServiceName
import com.intellij.ide.passwordSafe.PasswordSafe

/**
 * Encrypted API-key storage backed by IntelliJ's [PasswordSafe].
 *
 * Keys are scoped per provider id (`openai` / `deepseek` / `claude`).
 * Never persisted to `trace.xml`; goes through the platform's credential
 * store (OS keychain on macOS/Windows, KWallet/GNOME-keyring on Linux,
 * or an encrypted file as fallback).
 */
object TraceSecrets {

    private fun attr(providerId: String): CredentialAttributes =
        CredentialAttributes(generateServiceName("Trace", "ai-key-$providerId"))

    /** Returns the stored key for [providerId], or empty string if none. */
    fun get(providerId: String): String =
        PasswordSafe.instance.get(attr(providerId))?.getPasswordAsString().orEmpty()

    /** Stores (or clears, when [key] is blank) the key for [providerId]. */
    fun set(providerId: String, key: String) {
        val ps = PasswordSafe.instance
        val attrs = attr(providerId)
        if (key.isBlank()) {
            ps.set(attrs, null)
        } else {
            ps.set(attrs, Credentials(providerId, key))
        }
    }
}
