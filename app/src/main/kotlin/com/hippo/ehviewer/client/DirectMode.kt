/*
 * Direct connection mode.
 *
 * FRONTING keeps the behaviour introduced by the domain-fronting patch and
 * works on every supported Android version; STANDARD is the upstream default.
 */
package com.hippo.ehviewer.client

enum class DirectMode {
    /** Upstream behaviour: system resolver, no injection. */
    STANDARD,

    /** Built-in hosts + Cloudflare CNAME fronting + SNI replaced by peer IP. */
    FRONTING,
}
