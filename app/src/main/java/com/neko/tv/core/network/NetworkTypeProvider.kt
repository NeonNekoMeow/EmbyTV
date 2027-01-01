package com.neko.tv.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/**
 * System connectivity probe abstraction. Settings pages and the playback bitrate cap read the
 * current transport through this interface; JVM tests use [NONE], which never reports cellular.
 */
interface NetworkTypeProvider {
    /** True when the current active network is metered cellular data. */
    fun isCellular(): Boolean

    /** True when any network is connected at all. */
    fun isConnected(): Boolean

    /** True when the active network is validated (captive portals / no-internet Wi-Fi false). */
    fun hasValidatedInternet(): Boolean = false

    /** Short machine-stable transport label used by the settings network page. */
    fun transportLabel(): String

    /** Safe JVM default: no connectivity information available. */
    companion object NONE : NetworkTypeProvider {
        override fun isCellular(): Boolean = false
        override fun isConnected(): Boolean = false
        override fun hasValidatedInternet(): Boolean = false
        override fun transportLabel(): String = "none"
    }
}

/** Production implementation; every call is wrapped so odd devices never crash the app. */
@Singleton
class AndroidNetworkTypeProvider @Inject constructor(
    private val context: Context,
) : NetworkTypeProvider {

    private val connectivity: ConnectivityManager? get() = runCatching {
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }.getOrNull()

    override fun isCellular(): Boolean = runCatching {
        val manager = connectivity ?: return@runCatching false
        val network = manager.activeNetwork ?: return@runCatching false
        val capabilities = manager.getNetworkCapabilities(network) ?: return@runCatching false
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }.getOrDefault(false)

    override fun isConnected(): Boolean = runCatching {
        val manager = connectivity ?: return@runCatching false
        val network = manager.activeNetwork ?: return@runCatching false
        manager.getNetworkCapabilities(network)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(false)

    override fun hasValidatedInternet(): Boolean = runCatching {
        val manager = connectivity ?: return@runCatching false
        val network = manager.activeNetwork ?: return@runCatching false
        val capabilities = manager.getNetworkCapabilities(network) ?: return@runCatching false
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(false)

    override fun transportLabel(): String = runCatching {
        val manager = connectivity ?: return@runCatching "none"
        val network = manager.activeNetwork ?: return@runCatching "none"
        val capabilities = manager.getNetworkCapabilities(network) ?: return@runCatching "none"
        when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            else -> "unknown"
        }
    }.getOrDefault("none")
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkTypeModule {

    @Provides
    @Singleton
    fun provideNetworkTypeProvider(
        @ApplicationContext context: Context,
    ): NetworkTypeProvider = AndroidNetworkTypeProvider(context)
}
