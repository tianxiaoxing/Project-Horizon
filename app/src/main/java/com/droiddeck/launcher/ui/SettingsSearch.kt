package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.droiddeck.launcher.R

@Composable
internal fun SettingsSearchResults(query: String, onOpen: (SettingsSection) -> Unit) {
    val ctx = LocalContext.current
    val found = remember(query) { SettingsIndex.search(ctx, query) }
    if (found.isEmpty()) {
        Note(stringResource(R.string.settings_search_none, query.trim()))
        return
    }
    Column {
        found.groupBy { it.place }.forEach { (place, entries) ->
            SettingsGroup(stringResource(place.title)) {
                entries.forEach { entry ->
                    val within = entry.within?.let { stringResource(it) }
                    val title = stringResource(entry.title)
                    val section = entry.section
                    val tab = entry.tab
                    if (section != null) {
                        ActionRow(title, within, stringResource(R.string.store_open), onClick = { onOpen(section) })
                    } else if (tab != null) {
                        ActionRow(title, within, stringResource(R.string.store_open), onClick = {
                            if (tab == NavTabs.MORE) MoreTabs.editing = true
                            if (tab == "downloads") DownloadsNav.showSettings = true
                            RailRequest.key = tab
                        })
                    } else {
                        SettingsRow(title, entry.path(ctx).dropLast(1).joinToString(" › ")) {}
                    }
                }
            }
        }
    }
}
