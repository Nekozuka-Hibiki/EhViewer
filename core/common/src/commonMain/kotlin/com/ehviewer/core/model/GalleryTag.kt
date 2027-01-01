package com.ehviewer.core.model

import kotlinx.serialization.Serializable

enum class VoteStatus(val display: String) {
    None(""),
    Up("↑"),
    Down("↓"),
}

enum class PowerStatus {
    Solid,
    Active,
    Weak,
}

@Serializable
data class GalleryTag(
    val text: String,
    val power: PowerStatus,
    val vote: VoteStatus,
)
