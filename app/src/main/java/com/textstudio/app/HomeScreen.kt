package com.textstudio.app

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.textstudio.core.Aspect
import com.textstudio.core.Project
import com.textstudio.core.ProjectTooLargeException

@Composable
fun HomeScreen(
    language: Language,
    store: ProjectStore,
    lightTheme: Boolean,
    onTheme: (Boolean) -> Unit,
    onLanguage: (Language) -> Unit,
    onOpen: (Project) -> Unit,
) {
    val s = language.strings
    var listing by remember { mutableStateOf(store.list()) }
    val projects = listing.projects
    val context = LocalContext.current
    var renaming by remember { mutableStateOf<Project?>(null) }
    var deleting by remember { mutableStateOf<Project?>(null) }
    var languageMenu by remember { mutableStateOf(false) }
    var privacy by remember { mutableStateOf(false) }
    fun refresh() { listing = store.list() }
    /** Saving a copy or a new name can fail, for instance when it takes a project over the size limit. */
    fun change(action: () -> Unit) {
        runCatching(action).onFailure {
            val reason = if (it is ProjectTooLargeException) s.tooLarge else it.message
            Toast.makeText(context, s.failed + ": " + reason, Toast.LENGTH_LONG).show()
        }
        refresh()
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Text Studio", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                Box {
                    TextButton({ languageMenu = true }) { Text(language.title) }
                    DropdownMenu(languageMenu, { languageMenu = false }) {
                        Language.entries.forEach {
                            DropdownMenuItem({ Text(it.title) }, { languageMenu = false; onLanguage(it) })
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(lightTheme, onTheme)
                Text(s.lightTheme)
            }
            UpdateRow(s)
            TextButton({ privacy = true }) { Text(s.privacy) }
            Text(s.newProject, Modifier.padding(top = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
            listOf(Aspect.REEL to s.reel, Aspect.SQUARE to s.square, Aspect.WIDE to s.wide).forEach { (aspect, label) ->
                Button({ onOpen(store.create("${s.project} ${projects.size + 1}", aspect)) }, Modifier.fillMaxWidth()) { Text(label) }
            }
            Text(s.myProjects, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleLarge)
            if (projects.isEmpty() && listing.tooLarge.isEmpty()) Text(s.noProjects, Modifier.padding(top = 8.dp))
        }
        items(listing.tooLarge) { name ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(name, style = MaterialTheme.typography.titleMedium)
                    Text(s.tooLargeToOpen, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        items(projects, key = { it.id }) { project ->
            var menu by remember { mutableStateOf(false) }
            Card(Modifier.fillMaxWidth().clickable { onOpen(project) }) {
                Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(project.name, style = MaterialTheme.typography.titleMedium)
                        Text(project.layers.firstOrNull()?.text?.take(40).orEmpty(), maxLines = 1)
                    }
                    Box {
                        TextButton({ menu = true }) { Text("⋮", style = MaterialTheme.typography.titleLarge) }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text(s.rename) }, { menu = false; renaming = project })
                            DropdownMenuItem({ Text(s.duplicate) }, { menu = false; change { store.duplicate(project) } })
                            DropdownMenuItem({ Text(s.delete) }, { menu = false; deleting = project })
                        }
                    }
                }
            }
        }
    }

    if (privacy) {
        AlertDialog(
            onDismissRequest = { privacy = false },
            title = { Text(s.privacy) },
            text = {
                Text(
                    s.privacyText + "\n\n" + if (BuildConfig.UPDATE_CHECK) s.privacyOnline else s.privacyOffline,
                    Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = { TextButton({ privacy = false }) { Text(s.ok) } },
        )
    }
    renaming?.let { project ->
        var name by remember(project.id) { mutableStateOf(project.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(s.rename) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                TextButton({ renaming = null; change { store.save(project.copy(name = name.trim())) } }, enabled = name.isNotBlank()) { Text(s.ok) }
            },
            dismissButton = { TextButton({ renaming = null }) { Text(s.cancel) } },
        )
    }
    deleting?.let { project ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(project.name) },
            text = { Text(s.deleteAsk) },
            confirmButton = { TextButton({ store.delete(project); deleting = null; refresh() }) { Text(s.delete) } },
            dismissButton = { TextButton({ deleting = null }) { Text(s.cancel) } },
        )
    }
}
