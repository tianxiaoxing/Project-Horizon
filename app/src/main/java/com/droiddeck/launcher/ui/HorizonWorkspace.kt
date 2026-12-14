package com.droiddeck.launcher.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
internal fun Color.wallpaperPanelTint(): Color =
    if (LocalLauncherWallpaperVisible.current) copy(alpha = alpha * 0.40f) else this

@Composable
internal fun HorizonWorkspace(
    title: String?,
    modifier: Modifier,
    summary: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier, contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 1040.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (title != null) HorizonWorkspaceHeading(title, summary)
            content()
        }
    }
}

@Composable
internal fun HorizonWorkspaceHeading(title: String, summary: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Title(title)
        if (!summary.isNullOrBlank()) {
            Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun HorizonWorkspaceSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalPalette.current
    Surface(
        Modifier.fillMaxWidth().border(1.dp, palette.line, Shape16),
        shape = Shape16, color = palette.surface.wallpaperPanelTint(), contentColor = palette.onBackground,
    ) {
        val compact = compactLibrary()
        Column(Modifier.padding(if (compact) 10.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
