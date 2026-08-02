package com.haosky.meal.shared

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object SessionStore {
    private const val PREFERENCES_NAME = "haosky_session"
    private const val SESSION_KEY = "session"
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    fun load(context: Context): Session? {
        val value = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .getString(SESSION_KEY, null)
            ?: return null
        return runCatching { json.decodeFromString<Session>(value) }.getOrNull()
    }

    fun save(context: Context, session: Session) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(SESSION_KEY, json.encodeToString(session))
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(SESSION_KEY)
            .apply()
    }
}
