package com.example.embytv.navigation

import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.embytv.R
import com.example.embytv.feature.detail.DetailRoute
import com.example.embytv.feature.home.HomeRoute
import com.example.embytv.feature.library.LibraryRoute
import com.example.embytv.feature.player.PlayerScreen
import com.example.embytv.feature.search.SearchRoute
import com.example.embytv.feature.settings.SettingsScreen

/**
 * Authenticated navigation graph. Login/restore gating lives above this NavHost in MainActivity,
 * so this graph only renders after SessionManager reports Authenticated.
 */
@Composable
fun EmbyTvNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    val context = LocalContext.current
    NavHost(
        navController = navController,
        startDestination = AppRoutes.HOME,
        modifier = modifier,
    ) {
        composable(AppRoutes.HOME) {
            HomeRoute(
                onOpenSettings = { navController.navigateTo(AppRoutes.SETTINGS) },
                onOpenSearch = { navController.navigateTo(AppRoutes.SEARCH) },
                onOpenLibrary = { libraryId ->
                    navController.navigateTo(AppRoutes.libraryRoute(libraryId))
                },
                onItemClick = { itemId ->
                    navController.navigateTo(AppRoutes.detailRoute(itemId))
                },
            )
        }
        composable(AppRoutes.LIBRARY) { entry ->
            val libraryId = entry.arguments?.getString(AppRoutes.ARG_LIBRARY_ID).orEmpty()
            LibraryRoute(
                libraryId = libraryId,
                onBack = { navController.popBackStack() },
                onOpenItem = { itemId ->
                    navController.navigateTo(AppRoutes.detailRoute(itemId))
                },
                onOpenSearch = { navController.navigateTo(AppRoutes.SEARCH) },
            )
        }
        composable(AppRoutes.DETAIL) { entry ->
            val itemId = entry.arguments?.getString(AppRoutes.ARG_ITEM_ID).orEmpty()
            DetailRoute(
                itemId = itemId,
                onBack = { navController.popBackStack() },
                onOpenItem = { nextItemId ->
                    navController.navigateTo(AppRoutes.detailRoute(nextItemId))
                },
                onPlay = { playedItemId, mediaSourceId ->
                    // Stage 4 placeholder: log + Toast only; no player navigation yet.
                    Log.d(
                        "EmbyTvPlay",
                        "onPlay(itemId=$playedItemId, mediaSourceId=$mediaSourceId)",
                    )
                    Toast.makeText(
                        context,
                        context.getString(
                            R.string.detail_play_placeholder,
                            playedItemId,
                            mediaSourceId ?: "-",
                        ),
                        Toast.LENGTH_SHORT,
                    ).show()
                },
            )
        }
        composable(AppRoutes.SEARCH) {
            SearchRoute(
                onBack = { navController.popBackStack() },
                onOpenItem = { itemId ->
                    navController.navigateTo(AppRoutes.detailRoute(itemId))
                },
            )
        }
        composable(AppRoutes.PLAYER) {
            PlayerScreen(onBack = { navController.popBackStack() })
        }
        composable(AppRoutes.SETTINGS) {
            SettingsScreen(onBack = { navController.popBackStack() })
        }
    }
}

private fun NavHostController.navigateTo(route: String) {
    navigate(route) {
        // Ignore repeated OK presses while the destination is already on top.
        launchSingleTop = true
    }
}
