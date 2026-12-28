package com.example.embytv.navigation

import android.net.Uri

/** String routes for the authenticated Navigation Compose graph. */
object AppRoutes {
    const val HOME = "home"
    const val LIBRARY = "library/{libraryId}"
    const val DETAIL = "detail/{itemId}"
    const val SEARCH = "search"
    const val PLAYER = "player"
    const val SETTINGS = "settings"

    const val ARG_LIBRARY_ID = "libraryId"
    const val ARG_ITEM_ID = "itemId"

    fun libraryRoute(libraryId: String): String = "library/${Uri.encode(libraryId)}"

    fun detailRoute(itemId: String): String = "detail/${Uri.encode(itemId)}"
}
