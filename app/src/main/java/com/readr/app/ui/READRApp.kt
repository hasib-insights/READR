package com.readr.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.readr.app.ReadrApplication
import com.readr.app.di.AppContainer
import com.readr.app.domain.model.AppPrefs
import com.readr.app.domain.model.AppThemeMode
import com.readr.app.ui.details.DetailsScreen
import com.readr.app.ui.home.HomeScreen
import com.readr.app.ui.reader.ReaderScreen
import com.readr.app.ui.settings.SettingsScreen
import com.readr.app.ui.theme.READRTheme
import com.readr.app.ui.update.UpdateDialog
import com.readr.app.domain.update.UpdateUiState

object Routes {
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val DETAILS = "details/{id}"
    const val READER = "reader/{id}"

    fun details(id: Long) = "details/$id"
    fun reader(id: Long) = "reader/$id"
}

/**
 * Root of the app: home with the bookshelf, the chrome-free Reading Room,
 * document details and settings. The old four-tab bottom navigation was
 * removed in 1.1.0 — Paper Studio and Eye Comfort live inside the reader's
 * settings sheet, exactly where they are used.
 */
@Composable
fun READRApp() {
    val container = (LocalContext.current.applicationContext as ReadrApplication).container
    val appPrefs by container.preferencesRepository.appPrefs
        .collectAsStateWithLifecycle(initialValue = AppPrefs())

    val darkTheme = when (appPrefs.appThemeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    CompositionLocalProvider(AppContainer.Local provides container) {
        // One lightweight GitHub Releases check per app launch; the dialog
        // floats over whatever screen READR is showing.
        val updateManager = remember { container.updateManager }
        val updateState by updateManager.state.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { updateManager.checkOnLaunch() }

        READRTheme(darkTheme = darkTheme) {
            val navController = rememberNavController()

            Scaffold { padding ->
                NavHost(
                    navController = navController,
                    startDestination = Routes.HOME,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                ) {
                    composable(Routes.HOME) {
                        HomeScreen(
                            onOpenDocument = { id -> navController.navigate(Routes.reader(id)) },
                            onOpenDetails = { id -> navController.navigate(Routes.details(id)) },
                            onOpenSettings = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                        )
                    }
                    composable(Routes.SETTINGS) {
                        SettingsScreen(onBack = { navController.popBackStack() })
                    }
                    composable(
                        Routes.DETAILS,
                        arguments = listOf(navArgument("id") { type = NavType.LongType }),
                    ) { entry ->
                        val id = entry.arguments?.getLong("id") ?: 0L
                        DetailsScreen(
                            documentId = id,
                            onOpen = { navController.navigate(Routes.reader(id)) },
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(
                        Routes.READER,
                        arguments = listOf(navArgument("id") { type = NavType.LongType }),
                    ) { entry ->
                        val id = entry.arguments?.getLong("id") ?: 0L
                        ReaderScreen(documentId = id, onBack = { navController.popBackStack() })
                    }
                }
            }

            when (val s = updateState) {
                is UpdateUiState.Available,
                    is UpdateUiState.Downloading,
                    is UpdateUiState.ReadyToInstall,
                    is UpdateUiState.Failed,
                    -> UpdateDialog(state = s, manager = updateManager)
                else -> Unit
            }
        }
    }
}
