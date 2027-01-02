package com.neko.tv.navigation

import android.net.Uri

/** String routes for the authenticated Navigation Compose graph. */
object AppRoutes {
    const val HOME = "home"
    const val LIBRARY = "library/{libraryId}?libraryName={libraryName}"
    const val DETAIL = "detail/{itemId}"
    const val SEARCH = "search"
    const val WATCH_HUB = "watch"
    const val SERVERS = "servers"
    const val SETTINGS = "settings"
    const val ABOUT = "about"
    const val TRAKT = "trakt"

    const val ARG_LIBRARY_ID = "libraryId"
    const val ARG_LIBRARY_NAME = "libraryName"
    const val ARG_ITEM_ID = "itemId"

    fun libraryRoute(libraryId: String, libraryName: String? = null): String {
        val encodedId = Uri.encode(libraryId)
        return if (libraryName.isNullOrBlank()) {
            "library/$encodedId"
        } else {
            "library/$encodedId?libraryName=${Uri.encode(libraryName)}"
        }
    }

    fun detailRoute(itemId: String): String = "detail/${Uri.encode(itemId)}"
}
