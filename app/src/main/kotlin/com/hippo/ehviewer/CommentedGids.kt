package com.hippo.ehviewer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import com.ehviewer.core.preferences.DataStorePreferences
import kotlinx.coroutines.flow.map

/** Gids of galleries the user has commented on, detected via the editable flag on own comments. */
object CommentedGids : DataStorePreferences("commented_gids") {
    private val gids = stringSetPref("gids")

    fun allGids(): Set<Long> = gids.value.mapNotNull { it.toLongOrNull() }.toSet()

    suspend fun mark(gid: Long) {
        val key = gid.toString()
        if (key in gids.value) return
        withMutableSnapshot {
            val current = it[gids]
            if (key !in current) it[gids] = current + key
        }
    }

    suspend fun merge(values: Collection<Long>) = withMutableSnapshot {
        it[gids] = it[gids] + values.mapTo(mutableSetOf()) { it.toString() }
    }

    @Composable
    fun containsAsState(gid: Long): State<Boolean> {
        val key = gid.toString()
        val flow = remember(gid) { gids.valueFlow().map { key in it } }
        return flow.collectAsState(key in gids.value)
    }
}
