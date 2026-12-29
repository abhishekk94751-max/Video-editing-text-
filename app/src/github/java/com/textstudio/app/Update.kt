package com.textstudio.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.textstudio.core.Safety
import com.textstudio.core.Versions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val LATEST = "https://api.github.com/repos/abhishekk94751-max/video-editing-text-/releases/latest"

private sealed interface Update {
    data object Current : Update
    data object Failed : Update
    data class Available(val apkUrl: String) : Update
}

private const val GOOD_FOR = 6 * 60 * 60 * 1000L
private const val RETRY_AFTER = 15 * 60 * 1000L

/**
 * The automatic check reuses a recent answer, so going back to the home screen does not call GitHub
 * again. [force] is the manual button, which always asks.
 */
private suspend fun checkForUpdate(context: Context, force: Boolean): Update = withContext(Dispatchers.IO) {
    val cache = context.getSharedPreferences("update", Context.MODE_PRIVATE)
    val now = System.currentTimeMillis()
    if (!force) {
        val failed = cache.getBoolean("failed", false)
        if (Versions.isFresh(cache.getLong("at", 0), now, if (failed) RETRY_AFTER else GOOD_FOR)) {
            val tag = cache.getString("tag", "").orEmpty()
            val url = cache.getString("url", "").orEmpty()
            return@withContext when {
                failed -> Update.Failed
                Safety.isOwnDownload(url) && Versions.isNewer(tag, BuildConfig.VERSION_CODE) -> Update.Available(url)
                else -> Update.Current
            }
        }
    }
    fun keep(tag: String, url: String, failed: Boolean = false) =
        cache.edit().putLong("at", now).putString("tag", tag).putString("url", url).putBoolean("failed", failed).apply()
    runCatching {
        val connection = URL(LATEST).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        // The default names the phone model and Android version; GitHub does not need them.
        connection.setRequestProperty("User-Agent", "TextStudio")
        try {
            // 404 means nothing has been published yet.
            if (connection.responseCode == 404) {
                keep("", "")
                return@runCatching Update.Current
            }
            val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val tag = release.getString("tag_name")
            if (!Versions.isNewer(tag, BuildConfig.VERSION_CODE)) {
                keep(tag, "")
                return@runCatching Update.Current
            }
            val assets = release.getJSONArray("assets")
            val apk = (0 until assets.length()).map(assets::getJSONObject).first { it.getString("name").endsWith(".apk") }
            val url = apk.getString("browser_download_url")
            require(Safety.isOwnDownload(url))
            keep(tag, url)
            Update.Available(url)
        } finally {
            connection.disconnect()
        }
    }.getOrElse {
        keep("", "", failed = true)
        Update.Failed
    }
}

/** Checks on opening the home screen, and again on request. The browser downloads the APK. */
@Composable
fun UpdateRow(s: Strings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<Update?>(null) }
    var asked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { state = checkForUpdate(context, force = false) }

    Column {
        val found = state
        if (found is Update.Available) {
            Button({
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(found.apkUrl))) }
                    .onFailure { state = Update.Failed; asked = true }
            }, Modifier.fillMaxWidth()) { Text(s.newVersion) }
        } else {
            TextButton(
                { busy = true; scope.launch { state = checkForUpdate(context, force = true); asked = true; busy = false } },
                enabled = !busy,
            ) { Text("${s.checkUpdate} (${BuildConfig.VERSION_NAME})") }
            if (asked && !busy) Text(if (found == Update.Failed) s.updateFailed else s.upToDate)
        }
    }
}
