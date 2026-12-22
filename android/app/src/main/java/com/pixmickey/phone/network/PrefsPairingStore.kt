package com.pixmickey.phone.network

import android.content.Context
import java.util.Base64
import java.util.UUID

/** Paired Macs, in app-private preferences (the app has backup turned off). */
class PrefsPairingStore(context: Context) : PairingStore {
    private val prefs = context.getSharedPreferences("pixmickey_pairing", Context.MODE_PRIVATE)

    override val phoneId: String
        get() = prefs.getString("phone_id", null)
            ?: UUID.randomUUID().toString().also { prefs.edit().putString("phone_id", it).apply() }

    override fun secret(macId: String): ByteArray? =
        prefs.getString("mac:$macId", null)?.let { Base64.getDecoder().decode(it) }

    override fun save(macId: String, secret: ByteArray) {
        prefs.edit().putString("mac:$macId", Base64.getEncoder().encodeToString(secret)).apply()
    }

    override fun clear() {
        val id = phoneId
        prefs.edit().clear().putString("phone_id", id).apply()
    }
}
