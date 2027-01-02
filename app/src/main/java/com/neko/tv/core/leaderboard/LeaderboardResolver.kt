package com.neko.tv.core.leaderboard

import com.neko.tv.core.detail.DetailRepository
import com.neko.tv.core.detail.DetailResult
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/** Resolves an external leaderboard item on demand to an Emby library item id. */
@Singleton
class EmbyLeaderboardItemResolver @Inject constructor(
    private val detailRepository: DetailRepository,
) : LeaderboardItemResolver {

    override suspend fun resolve(userId: String, item: LeaderboardItem): LeaderboardResolveResult = try {
        when (
            val result = detailRepository.findLibraryItemForExternalItem(
                userId = userId,
                lookupKey = item.lookupKey,
                mediaType = item.mediaType,
                tmdbId = item.tmdbId,
                title = item.title,
                originalTitle = item.originalTitle,
                year = item.year,
            )
        ) {
            is DetailResult.Success -> result.value?.let { LeaderboardResolveResult.Found(it) }
                ?: LeaderboardResolveResult.NotFound
            is DetailResult.Failure -> LeaderboardResolveResult.Failed
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        LeaderboardResolveResult.Failed
    }
}
