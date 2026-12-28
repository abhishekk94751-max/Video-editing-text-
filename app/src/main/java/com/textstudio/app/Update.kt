package com.textstudio.app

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

private suspend fun checkForUpdate(): Update = withContext(Dispatchers.IO) {
    runCatching {
        val connection = URL(LATEST).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        try {
            // 404 means nothing has been published yet.
            if (connection.responseCode == 404) return@runCatching Update.Current
            val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            if (!Versions.isNewer(release.getString("tag_name"), BuildConfig.VERSION_CODE)) return@runCatching Update.Current
            val assets = release.getJSONArray("assets")
            val apk = (0 until assets.length()).map(assets::getJSONObject).first { it.getString("name").endsWith(".apk") }
            Update.Available(apk.getString("browser_download_url"))
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(Update.Failed)
}

/** Checks on opening the home screen, and again on request. The browser downloads the APK. */
@Composable
fun UpdateRow(s: Strings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<Update?>(null) }
    var asked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { state = checkForUpdate() }

    Column {
        val found = state
        if (found is Update.Available) {
            Button({
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(found.apkUrl))) }
                    .onFailure { state = Update.Failed; asked = true }
            }, Modifier.fillMaxWidth()) { Text(s.newVersion) }
        } else {
            TextButton(
                { busy = true; scope.launch { state = checkForUpdate(); asked = true; busy = false } },
                enabled = !busy,
            ) { Text("${s.checkUpdate} (${BuildConfig.VERSION_NAME})") }
            if (asked && !busy) Text(if (found == Update.Failed) s.updateFailed else s.upToDate)
        }
    }
}
