package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.MainViewModel
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.ResultsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.WorkspaceScreen
import com.example.ui.theme.VideoPixelDiffTheme
import kotlinx.serialization.Serializable

@Serializable object WorkspaceRoute
@Serializable object ResultsRoute
@Serializable object HistoryRoute
@Serializable object SettingsRoute

private data class NavDestinationItem(
    val route: Any,
    val labelResId: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VideoPixelDiffTheme {
                VideoPixelDiffApp()
            }
        }
    }
}

@Composable
fun VideoPixelDiffApp(viewModel: MainViewModel = viewModel()) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    val workspaceState by viewModel.workspace.collectAsStateWithLifecycle()
    val inspectorState by viewModel.inspector.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val historyRuns by viewModel.historyRuns.collectAsStateWithLifecycle()
    val activeProgress by viewModel.activeProgress.collectAsStateWithLifecycle()

    val destinations = listOf(
        NavDestinationItem(
            route = WorkspaceRoute,
            labelResId = R.string.nav_setup,
            selectedIcon = Icons.Filled.Compare,
            unselectedIcon = Icons.Outlined.Compare,
            testTag = "nav_workspace"
        ),
        NavDestinationItem(
            route = ResultsRoute,
            labelResId = R.string.nav_results,
            selectedIcon = Icons.Filled.Layers,
            unselectedIcon = Icons.Outlined.Layers,
            testTag = "nav_inspector"
        ),
        NavDestinationItem(
            route = HistoryRoute,
            labelResId = R.string.nav_history,
            selectedIcon = Icons.Filled.History,
            unselectedIcon = Icons.Outlined.History,
            testTag = "nav_history"
        ),
        NavDestinationItem(
            route = SettingsRoute,
            labelResId = R.string.nav_settings,
            selectedIcon = Icons.Filled.Settings,
            unselectedIcon = Icons.Outlined.Settings,
            testTag = "nav_settings"
        )
    )

    fun navigateTo(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar {
                        destinations.forEach { dest ->
                            val selected = currentDestination?.hasRoute(dest.route::class) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelResId)
                                    )
                                },
                                label = { Text(stringResource(dest.labelResId)) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail) {
                    NavigationRail {
                        destinations.forEach { dest ->
                            val selected = currentDestination?.hasRoute(dest.route::class) == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelResId)
                                    )
                                },
                                label = { Text(stringResource(dest.labelResId)) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = WorkspaceRoute,
                    modifier = Modifier.weight(1f)
                ) {
                    composable<WorkspaceRoute> {
                        WorkspaceScreen(
                            state = workspaceState,
                            settings = settings,
                            activeProgress = activeProgress,
                            onSelectReferenceVideo = viewModel::selectReferenceVideo,
                            onSelectComparisonVideo = viewModel::selectComparisonVideo,
                            onTogglePreviewPlay = viewModel::togglePreviewPlayback,
                            onPlaybackPositionUpdate = viewModel::onPlaybackPositionUpdate,
                            onPlaybackCompleted = viewModel::onPlaybackCompleted,
                            onSeekPreviewTimestamp = viewModel::seekPreviewTimestamp,
                            onStepPreviewFrame = viewModel::stepPreviewFrame,
                            onConfirmReferenceFrame = viewModel::confirmCurrentFrameAsReference,
                            onUpdateAnalysisName = viewModel::updateAnalysisName,
                            onUpdateSettings = viewModel::updateSettings,
                            onStartComparison = {
                                viewModel.startComparison {
                                    navigateTo(ResultsRoute)
                                }
                            },
                            onPauseAnalysis = viewModel::pauseActiveAnalysis,
                            onResumeAnalysis = viewModel::resumeAnalysis,
                            onCancelAnalysis = viewModel::cancelAnalysis,
                            onOpenInspector = { navigateTo(ResultsRoute) }
                        )
                    }
                    composable<ResultsRoute> {
                        ResultsScreen(
                            state = inspectorState,
                            activeProgress = activeProgress,
                            onSelectViewMode = viewModel::setInspectionViewMode,
                            onSelectFrame = viewModel::selectFrameForInspection,
                            onToggleChangedOnly = viewModel::toggleChangedFramesFilter,
                            onToggleMicroMotionOnly = viewModel::toggleMicroMotionFilter,
                            onSetDiffGainMultiplier = viewModel::setDiffGainMultiplier,
                            onToggleCumulativeBinaryMask = viewModel::toggleCumulativeBinaryMask,
                            onToggleIsolateDiffOnly = viewModel::toggleIsolateDiffPixelsOnly,
                            onSetDiffDisplayBufferPx = viewModel::setDiffDisplayBufferPx,
                            onToggleFramePlayback = viewModel::toggleFramePlayback,
                            onStepFrame = viewModel::stepInspectorFrame,
                            onSetPlaybackFps = viewModel::setPlaybackFps,
                            onPause = viewModel::pauseActiveAnalysis,
                            onResume = viewModel::resumeAnalysis,
                            onCancel = viewModel::cancelAnalysis,
                            onExportPng = viewModel::exportCurrentBitmapPng,
                            onExportCsv = viewModel::exportCsv,
                            onExportJson = viewModel::exportJson,
                            onExportHtml = viewModel::exportHtml,
                            onExportVideo = { uri, name -> viewModel.exportAnnotatedVideo(uri, name) },
                            onDismissFeedback = viewModel::clearExportFeedback
                        )
                    }
                    composable<HistoryRoute> {
                        HistoryScreen(
                            runs = historyRuns,
                            checkVideoAccessible = viewModel::checkVideoAccessibility,
                            onOpenRun = { id ->
                                viewModel.openRunInInspector(id)
                                navigateTo(ResultsRoute)
                            },
                            onResumeRun = { id ->
                                viewModel.resumeAnalysis(id)
                                viewModel.openRunInInspector(id)
                                navigateTo(ResultsRoute)
                            },
                            onDeleteRun = viewModel::deleteHistoryRun
                        )
                    }
                    composable<SettingsRoute> {
                        SettingsScreen(
                            settings = settings,
                            onUpdateSettings = viewModel::updateSettings,
                            onResetDefaults = viewModel::resetSettingsToDefaults
                        )
                    }
                }
            }
        }
    }
}
