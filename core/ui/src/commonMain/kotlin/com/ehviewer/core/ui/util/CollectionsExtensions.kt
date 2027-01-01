package com.ehviewer.core.ui.util

import androidx.compose.runtime.snapshots.SnapshotStateMap

fun <K, V> SnapshotStateMap<K, V>.takeAndClear() = toMap().values.also { clear() }
