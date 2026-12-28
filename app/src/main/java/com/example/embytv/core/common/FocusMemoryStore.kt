package com.example.embytv.core.common

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Process-wide in-memory focus memory for destinations whose back stack entry may be cleared
 * while navigating away. ViewModels also persist focus in SavedStateHandle when available.
 */
@Singleton
class FocusMemoryStore @Inject constructor() {

    data class RowFocus(
        val rowKey: String,
        val itemId: String,
        val index: Int,
    )

    private val homeFocus = HashMap<String, RowFocus>()
    private val gridFocus = HashMap<String, String>()

    @Synchronized
    fun saveHomeFocus(userId: String, focus: RowFocus) {
        homeFocus[userId] = focus
    }

    @Synchronized
    fun homeFocus(userId: String): RowFocus? = homeFocus[userId]

    @Synchronized
    fun saveGridItemId(key: String, itemId: String) {
        gridFocus[key] = itemId
    }

    @Synchronized
    fun gridItemId(key: String): String? = gridFocus[key]
}
