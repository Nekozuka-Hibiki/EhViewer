package com.ehviewer.core.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

internal expect fun getDateStore(name: String?): DataStore<Preferences>

abstract class DataStorePreferences(private val dataStore: DataStore<Preferences>) {
    constructor(name: String?) : this(getDateStore(name))

    // Single-process in-memory snapshot: synchronous PrefDelegate.value reads
    // must not block the main thread on a fresh DataStore transaction each time.
    @Volatile
    private var cachedSnapshot: Snapshot? = null

    internal fun cachedSnapshot(): Snapshot = cachedSnapshot ?: synchronized(this) {
        cachedSnapshot ?: runBlocking { snapshot() }.also { cachedSnapshot = it }
    }

    val data: Flow<Snapshot>
        get() = dataStore.data.map { Snapshot(it) }

    suspend fun snapshot(): Snapshot = data.first().also { cachedSnapshot = it }

    suspend fun withMutableSnapshot(block: (MutableSnapshot) -> Unit) {
        val updated = dataStore.edit {
            val mutable = MutableSnapshot(it)
            block(mutable)
        }
        cachedSnapshot = Snapshot(updated)
    }

    /** Raw preferences map keyed by preference name, used by backup/restore. */
    suspend fun rawSnapshot(): Map<String, Any> {
        val preferences = dataStore.data.first()
        cachedSnapshot = Snapshot(preferences)
        return preferences.asMap().mapKeys { it.key.name }
    }

    suspend fun importRaw(values: Map<String, Any>, allow: (String, Any) -> Boolean) {
        val updated = dataStore.edit { preferences ->
            values.forEach { (name, value) ->
                if (!allow(name, value)) return@forEach
                runCatching {
                    when (value) {
                        is Boolean -> preferences[booleanPreferencesKey(name)] = value
                        is Int -> preferences[intPreferencesKey(name)] = value
                        is Long -> preferences[longPreferencesKey(name)] = value
                        is Float -> preferences[floatPreferencesKey(name)] = value
                        is Double -> preferences[doublePreferencesKey(name)] = value
                        is String -> preferences[stringPreferencesKey(name)] = value
                        is Set<*> -> if (value.all { it is String }) {
                            @Suppress("UNCHECKED_CAST")
                            preferences[stringSetPreferencesKey(name)] = value as Set<String>
                        }
                        is ByteArray -> preferences[byteArrayPreferencesKey(name)] = value
                    }
                }
            }
        }
        cachedSnapshot = Snapshot(updated)
    }

    protected fun boolPref(
        key: String,
        defaultValue: Boolean,
    ) = PrefDelegate(this, booleanPreferencesKey(name = key), defaultValue = defaultValue)

    protected fun intPref(
        key: String,
        defaultValue: Int,
    ) = PrefDelegate(this, intPreferencesKey(name = key), defaultValue = defaultValue)

    protected fun floatPref(
        key: String,
        defaultValue: Float,
    ) = PrefDelegate(this, floatPreferencesKey(name = key), defaultValue = defaultValue)

    protected fun doublePref(
        key: String,
        defaultValue: Double,
    ) = PrefDelegate(this, doublePreferencesKey(name = key), defaultValue = defaultValue)

    protected fun longPref(
        key: String,
        defaultValue: Long,
    ) = PrefDelegate(this, longPreferencesKey(name = key), defaultValue = defaultValue)

    protected fun stringPref(
        key: String,
        defaultValue: String,
    ) = PrefDelegate(this, stringPreferencesKey(name = key), defaultValue = defaultValue)

    protected fun stringOrNullPref(
        key: String,
    ) = PrefDelegate(this, stringPreferencesKey(name = key), null)

    protected fun stringSetPref(
        key: String,
        defaultValue: Set<String> = emptySet(),
    ) = PrefDelegate(this, stringSetPreferencesKey(name = key), defaultValue = defaultValue)

    protected fun stringSetOrNullPref(
        key: String,
    ) = PrefDelegate(this, stringSetPreferencesKey(name = key), null)

    protected fun byteArrayPref(
        key: String,
        defaultValue: ByteArray,
    ) = PrefDelegate(this, byteArrayPreferencesKey(name = key), defaultValue = defaultValue)
}
