package com.textstudio.core

object Versions {
    /** Release tags are "v<build number>". */
    fun isNewer(tag: String, installed: Int): Boolean =
        (tag.removePrefix("v").toIntOrNull() ?: 0) > installed
}
