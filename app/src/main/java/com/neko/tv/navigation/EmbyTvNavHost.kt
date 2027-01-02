package com.neko.tv.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import com.neko.tv.feature.detail.DetailRoute
import com.neko.tv.feature.home.HomeRoute
import com.neko.tv.feature.library.LibraryRoute
import com.neko.tv.feature.library.WatchHubRoute
import com.neko.tv.feature.login.ServerSwitchRoute
import com.neko.tv.feature.player.PlayerActivity
import com.neko.tv.feature.search.SearchRoute
import com.neko.tv.feature.settings.AboutRoute
import com.neko.tv.feature.settings.SettingsRoute
import com.neko.tv.feature.trakt.TraktHubRoute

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
    val motionEnabled = LocalTvMotionEnabled.current
    // "减少动态效果" also disables NavHost transitions (spec: NavHost transitions are None).
    val enterTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        if (motionEnabled) fadeIn(tween(220)) else EnterTransition.None
    }
    val exitTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        if (motionEnabled) fadeOut(tween(180)) else ExitTransition.None
    }
    NavHost(
        navController = navController,
        startDestination = AppRoutes.HOME,
        modifier = modifier,
        enterTransition = enterTransition,
        exitTransition = exitTransition,
        popEnterTransition = enterTransition,
        popExitTransition = exitTransition,
    ) {
        composable(AppRoutes.HOME) {
            HomeRoute(
                onOpenSettings = { navController.navigateTo(AppRoutes.SETTINGS) },
                onOpenServers = { navController.navigateTo(AppRoutes.SERVERS) },
                onOpenSearch = { navController.navigateTo(AppRoutes.SEARCH) },
                onOpenRecent = { navController.navigateTo(AppRoutes.WATCH_HUB) },
                onOpenLibrary = { libraryId, libraryName ->
                    navController.navigateTo(AppRoutes.libraryRoute(libraryId, libraryName))
                },
                onItemClick = { itemId ->
                    navController.navigateTo(AppRoutes.detailRoute(itemId))
                },
                onPlayItem = { itemId ->
                    context.startActivity(PlayerActivity.newIntent(context, itemId))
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
                onOpenHome = { navController.popBackStack(AppRoutes.HOME, inclusive = false) },
                onOpenRecent = { navController.navigateTo(AppRoutes.WATCH_HUB) },
                onOpenSettings = { navController.navigateTo(AppRoutes.SETTINGS) },
                onOpenServers = { navController.navigateTo(AppRoutes.SERVERS) },
            )
        }
        composable(AppRoutes.WATCH_HUB) {
            WatchHubRoute(
                onBack = { navController.popBackStack() },
                onOpenItem = { itemId ->
                    navController.navigateTo(AppRoutes.detailRoute(itemId))
                },
                onOpenSearch = { navController.navigateTo(AppRoutes.SEARCH) },
                onOpenHome = { navController.popBackStack(AppRoutes.HOME, inclusive = false) },
                onOpenLibrary = { libraryId, libraryName ->
                    navController.navigateTo(AppRoutes.libraryRoute(libraryId, libraryName))
                },
                onOpenSettings = { navController.navigateTo(AppRoutes.SETTINGS) },
                onOpenServers = { navController.navigateTo(AppRoutes.SERVERS) },
            )
        }
        composable(AppRoutes.SERVERS) {
            ServerSwitchRoute(
                onBack = { navController.popBackStack() },
                onOpenAbout = { navController.navigateTo(AppRoutes.ABOUT) },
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
                onPlayTrailer = { streamUrl, title ->
                    context.startActivity(
                        PlayerActivity.newTrailerIntent(context, streamUrl, title),
                    )
                },
                onOpenSettings = { navController.navigateTo(AppRoutes.SETTINGS) },
            )
        }
        composable(AppRoutes.SEARCH) {
            SearchRoute(
                onBack = { navController.popBackStack(AppRoutes.HOME, inclusive = false) },
                onOpenItem = { itemId ->
                    navController.navigateTo(AppRoutes.detailRoute(itemId))
                },
                onOpenHome = { navController.popBackStack(AppRoutes.HOME, inclusive = false) },
                onOpenLibrary = { libraryId, libraryName ->
                    navController.navigateTo(AppRoutes.libraryRoute(libraryId, libraryName))
                },
                onOpenRecent = { navController.navigateTo(AppRoutes.WATCH_HUB) },
                onOpenServers = { navController.navigateTo(AppRoutes.SERVERS) },
                onOpenSettings = { navController.navigateTo(AppRoutes.SETTINGS) },
            )
        }
        composable(AppRoutes.SETTINGS) {
            SettingsRoute(
                onBack = { navController.popBackStack() },
                onOpenTrakt = { navController.navigateTo(AppRoutes.TRAKT) },
            )
        }
        composable(AppRoutes.ABOUT) {
            AboutRoute(onBack = { navController.popBackStack() })
        }
        composable(AppRoutes.TRAKT) {
            TraktHubRoute(
                onBack = { navController.popBackStack() },
                onOpenItem = { itemId ->
                    navController.navigateTo(AppRoutes.detailRoute(itemId))
                },
            )
        }
    }
}

private fun NavHostController.navigateTo(route: String) {
    navigate(route) {
        // Ignore repeated OK presses while the destination is already on top.
        launchSingleTop = true
    }
}
