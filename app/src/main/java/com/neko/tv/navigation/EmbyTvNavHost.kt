package com.neko.tv.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.neko.tv.feature.detail.DetailRoute
import com.neko.tv.feature.home.HomeRoute
import com.neko.tv.feature.library.LibraryRoute
import com.neko.tv.feature.player.PlayerActivity
import com.neko.tv.feature.search.SearchRoute
import com.neko.tv.feature.settings.AboutRoute
import com.neko.tv.feature.settings.SettingsRoute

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
                onOpenAbout = { navController.navigateTo(AppRoutes.ABOUT) },
                onOpenSearch = { navController.navigateTo(AppRoutes.SEARCH) },
                onOpenLibrary = { libraryId, libraryName ->
                    navController.navigateTo(AppRoutes.libraryRoute(libraryId, libraryName))
                },
                onItemClick = { itemId ->
                    navController.navigateTo(AppRoutes.detailRoute(itemId))
                },
            )
        }
        composable(
            route = AppRoutes.LIBRARY,
            arguments = listOf(
                navArgument(AppRoutes.ARG_LIBRARY_ID) { type = NavType.StringType },
                navArgument(AppRoutes.ARG_LIBRARY_NAME) {
                    type = NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { entry ->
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
                    context.startActivity(
                        PlayerActivity.newIntent(context, playedItemId, mediaSourceId),
                    )
                },
                onOpenSettings = { navController.navigateTo(AppRoutes.SETTINGS) },
            )
        }
        composable(AppRoutes.SEARCH) {
            SearchRoute(
                onBack = { navController.popBackStack() },
                onOpenItem = { itemId ->
                    navController.navigateTo(AppRoutes.detailRoute(itemId))
                },
                onOpenSettings = { navController.navigateTo(AppRoutes.SETTINGS) },
            )
        }
        composable(AppRoutes.SETTINGS) {
            SettingsRoute(onBack = { navController.popBackStack() })
        }
        composable(AppRoutes.ABOUT) {
            AboutRoute(onBack = { navController.popBackStack() })
        }
    }
}

private fun NavHostController.navigateTo(route: String) {
    navigate(route) {
        // Ignore repeated OK presses while the destination is already on top.
        launchSingleTop = true
    }
}
