package com.example.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.serialization.Serializable

@Serializable data object DashboardRoute
@Serializable data object ImportRoute
@Serializable data object AnalysisRoute
@Serializable data object AiLabRoute
@Serializable data object EditorRoute
@Serializable data object ExportsRoute
@Serializable data object SettingsRoute

data class StudioTab(
    val route: Any,
    val label: String,
    val testTag: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

val studioTabs = listOf(
    StudioTab(
        route = DashboardRoute,
        label = "Painel",
        testTag = "nav_dashboard",
        selectedIcon = Icons.Filled.Dashboard,
        unselectedIcon = Icons.Outlined.Dashboard
    ),
    StudioTab(
        route = ImportRoute,
        label = "Importar",
        testTag = "nav_import",
        selectedIcon = Icons.Filled.FileDownload,
        unselectedIcon = Icons.Outlined.FileDownload
    ),
    StudioTab(
        route = AnalysisRoute,
        label = "Análise",
        testTag = "nav_analysis",
        selectedIcon = Icons.Filled.Analytics,
        unselectedIcon = Icons.Outlined.Analytics
    ),
    StudioTab(
        route = AiLabRoute,
        label = "IA",
        testTag = "nav_ai_lab",
        selectedIcon = Icons.Filled.AutoAwesome,
        unselectedIcon = Icons.Outlined.AutoAwesome
    ),
    StudioTab(
        route = EditorRoute,
        label = "Editor",
        testTag = "nav_editor",
        selectedIcon = Icons.Filled.ContentCut,
        unselectedIcon = Icons.Outlined.ContentCut
    ),
    StudioTab(
        route = ExportsRoute,
        label = "Exportar",
        testTag = "nav_exports",
        selectedIcon = Icons.Filled.RocketLaunch,
        unselectedIcon = Icons.Outlined.RocketLaunch
    ),
    StudioTab(
        route = SettingsRoute,
        label = "Config",
        testTag = "nav_settings",
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings
    )
)
