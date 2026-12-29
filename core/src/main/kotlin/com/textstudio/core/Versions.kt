package com.textstudio.core

object Versions {
    /** Release tags are "v<build number>". */
    fun isNewer(tag: String, installed: Int): Boolean =
        (tag.removePrefix("v").toIntOrNull() ?: 0) > installed

    /** Whether a result saved at [savedAt] may be reused. A clock moved backwards makes it stale. */
    fun isFresh(savedAt: Long, now: Long, ttlMs: Long): Boolean = now - savedAt in 0 until ttlMs
}
