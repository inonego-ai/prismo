package dev.prismo.app

import android.content.Context

// The PC accepts a pairing code for two minutes (agent/src/pairing.ts), so a
// token it does not know after that long can never be registered.
private const val CODE_LIFETIME_MS = 120_000L

internal data class PendingPairing(val pcID: String, val token: String, val savedAt: Long) {
    fun canStillRegister(): Boolean = System.currentTimeMillis() - savedAt < CODE_LIFETIME_MS
}

// A client-owned credential survives a lost pairing acknowledgment or app restart.
internal object PairingAttempt {
    private const val PREFS = "prismo-pending-pairing"
    private const val PC = "pc"
    private const val TOKEN = "token"
    private const val SAVED_AT = "savedAt"

    fun save(context: Context, pcID: String, token: String) {
        val protected = IrohIdentity.protectToken(token)
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(PC, pcID).putString(TOKEN, protected)
            .putLong(SAVED_AT, System.currentTimeMillis()).commit()) {
            "Unable to retain pairing credential"
        }
    }

    fun read(context: Context): PendingPairing? {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pcID = preferences.getString(PC, null) ?: return null
        val token = IrohIdentity.revealToken(preferences.getString(TOKEN, null) ?: "")
        return if (Regex("[0-9a-f]{64}").matches(pcID) &&
            Regex("[A-Za-z0-9_-]{43}").matches(token)) {
            PendingPairing(pcID, token, preferences.getLong(SAVED_AT, 0L))
        } else null
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().clear().apply()
    }
}
