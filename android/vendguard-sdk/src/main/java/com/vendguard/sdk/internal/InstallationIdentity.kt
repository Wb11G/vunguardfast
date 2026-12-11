package com.vendguard.sdk.internal

import android.content.Context
import java.util.UUID

internal class InstallationIdentity(context: Context) {
    private val preferences = context.getSharedPreferences("vendguard.identity", Context.MODE_PRIVATE)

    fun get(): String {
        preferences.getString("installation_id", null)?.let { return it }
        val value = UUID.randomUUID().toString()
        preferences.edit().putString("installation_id", value).commit()
        return value
    }
}

