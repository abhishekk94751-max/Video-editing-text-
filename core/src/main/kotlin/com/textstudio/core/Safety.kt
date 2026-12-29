package com.textstudio.core

/** Checks on values that come from files or the network. */
object Safety {
    private const val DOWNLOADS = "https://github.com/abhishekk94751-max/video-editing-text-/releases/download/"

    /** Media is only ever chosen with the system picker, which gives content:// addresses. */
    fun isPickedMedia(uri: String): Boolean = uri.startsWith("content://")

    /** A font id names a file directly inside the app's font folder, nowhere else. */
    fun isFontFileName(name: String): Boolean =
        name.isNotEmpty() && '/' !in name && '\\' !in name && name != "." && name != ".." &&
            (name.endsWith(".ttf", true) || name.endsWith(".otf", true))

    /** Updates may only come from this project's own releases. */
    fun isOwnDownload(url: String): Boolean =
        url.startsWith(DOWNLOADS, ignoreCase = true) && ".." !in url && url.endsWith(".apk")
}
