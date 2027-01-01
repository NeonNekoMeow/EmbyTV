package com.neko.tv.feature.settings

import android.content.Context
import android.os.StatFs
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Singleton

/** Local-only device facts for the About page; JVM tests use [EMPTY]. */
interface AboutDeviceInfoProvider {
    fun load(): AboutDeviceInfo

    companion object EMPTY : AboutDeviceInfoProvider {
        override fun load(): AboutDeviceInfo = AboutDeviceInfo()
    }
}

/** Production implementation: PackageManager / DisplayMetrics / StatFs only, zero HTTP. */
class AndroidAboutDeviceInfoProvider(
    private val context: Context,
) : AboutDeviceInfoProvider {

    override fun load(): AboutDeviceInfo {
        val buildDate = runCatching {
            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(packageInfo.lastUpdateTime))
        }.getOrDefault("")
        val metrics = context.resources.displayMetrics
        val resolution = runCatching {
            if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                "${metrics.widthPixels} × ${metrics.heightPixels}"
            } else {
                ""
            }
        }.getOrDefault("")
        val refreshRate = runCatching {
            @Suppress("DEPRECATION")
            val display = (context.getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager)
                ?.defaultDisplay
            formatRefreshRate(display?.refreshRate ?: 0f).orEmpty()
        }.getOrDefault("")
        val storage = runCatching {
            StatFs(context.filesDir.path).availableBytes
        }.getOrDefault(0L)
        return AboutDeviceInfo(
            buildDate = buildDate,
            displayResolution = resolution,
            displayRefreshRate = refreshRate,
            availableStorageBytes = storage,
        )
    }
}

@Module
@InstallIn(SingletonComponent::class)
object AboutDeviceInfoModule {
    @Provides
    @Singleton
    fun provideAboutDeviceInfoProvider(
        @ApplicationContext context: Context,
    ): AboutDeviceInfoProvider = AndroidAboutDeviceInfoProvider(context)
}
