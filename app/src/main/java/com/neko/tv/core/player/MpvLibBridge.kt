package com.neko.tv.core.player

import android.content.Context
import android.view.Surface
import dev.jdtech.mpv.MPVLib

/** Production [MpvBridge] backed by `dev.jdtech.mpv:libmpv`. */
object MpvLibBridge : MpvBridge.Factory {

    override fun create(context: Context): MpvBridge = Impl(checkNotNull(MPVLib.create(context)))

    private class Impl(private val lib: MPVLib) : MpvBridge {
        private val adapters = mutableMapOf<MpvBridge.EventObserver, MPVLib.EventObserver>()
        private val logAdapters = mutableMapOf<MpvBridge.LogObserver, MPVLib.LogObserver>()

        /**
         * MPVLib.init() returns void and the binding exposes no native return code. We verify
         * the core became usable by reading `mpv-version` (an initialized mpv always provides it)
         * and treat any exception or missing value as an init failure.
         */
        override fun init(): Int {
            return try {
                lib.init()
                val version = runCatching { lib.getPropertyString("mpv-version") }.getOrNull()
                if (!version.isNullOrBlank()) 0 else -1
            } catch (_: Throwable) {
                -1
            }
        }

        override fun destroy() {
            runCatching { lib.destroy() }
        }

        override fun setOptionString(name: String, value: String): Int = try {
            lib.setOptionString(name, value)
        } catch (_: Throwable) {
            -1
        }

        /**
         * Sets a runtime option through `options/<name>` and verifies the option property reads
         * back the normalized new value (MPVLib.setPropertyString swallows the native return code)
         * so clearing `http-header-fields` cannot succeed while stale headers remain.
         */
        override fun setRuntimeOptionString(name: String, value: String): Int {
            val property = "options/$name"
            return try {
                lib.setPropertyString(property, value)
                val readBack = runCatching { lib.getPropertyString(property) }.getOrNull()
                if (MpvOptionReadback.matches(value, readBack)) 0 else -1
            } catch (_: Throwable) {
                -1
            }
        }

        override fun attachSurface(surface: Surface) {
            lib.attachSurface(surface)
        }

        override fun detachSurface() {
            runCatching { lib.detachSurface() }
        }

        /** MPVLib.command returns void; only exceptions are observable from this binding. */
        override fun command(vararg args: String): Int = try {
            lib.command(args.toList().toTypedArray())
            0
        } catch (_: Throwable) {
            -1
        }

        override fun getPropertyInt(name: String): Int? =
            runCatching { lib.getPropertyInt(name) }.getOrNull()

        override fun getPropertyDouble(name: String): Double? =
            runCatching { lib.getPropertyDouble(name) }.getOrNull()

        override fun getPropertyBoolean(name: String): Boolean? =
            runCatching { lib.getPropertyBoolean(name) }.getOrNull()

        override fun getPropertyString(name: String): String? =
            runCatching { lib.getPropertyString(name) }.getOrNull()

        override fun setPropertyInt(name: String, value: Int): Int = try {
            lib.setPropertyInt(name, value)
            0
        } catch (_: Throwable) {
            -1
        }

        override fun setPropertyDouble(name: String, value: Double): Int = try {
            lib.setPropertyDouble(name, value)
            0
        } catch (_: Throwable) {
            -1
        }

        override fun setPropertyString(name: String, value: String): Int = try {
            lib.setPropertyString(name, value)
            0
        } catch (_: Throwable) {
            -1
        }

        override fun observeProperty(name: String, format: Int): Int = try {
            lib.observeProperty(name, format)
            0
        } catch (_: Throwable) {
            -1
        }

        override fun addObserver(observer: MpvBridge.EventObserver) {
            val adapter = object : MPVLib.EventObserver {
                override fun event(eventId: Int) = observer.event(eventId)
                override fun eventProperty(property: String) = observer.eventProperty(property)
                override fun eventProperty(property: String, value: Long) =
                    observer.eventProperty(property, value)

                override fun eventProperty(property: String, value: Double) =
                    observer.eventProperty(property, value)

                override fun eventProperty(property: String, value: Boolean) =
                    observer.eventProperty(property, value)

                override fun eventProperty(property: String, value: String) =
                    observer.eventProperty(property, value)
            }
            adapters[observer] = adapter
            lib.addObserver(adapter)
        }

        override fun removeObserver(observer: MpvBridge.EventObserver) {
            adapters.remove(observer)?.let(lib::removeObserver)
        }

        override fun addLogObserver(observer: MpvBridge.LogObserver) {
            val adapter = object : MPVLib.LogObserver {
                override fun logMessage(prefix: String, level: Int, text: String) {
                    observer.logMessage(prefix, level, text)
                }
            }
            logAdapters[observer] = adapter
            lib.addLogObserver(adapter)
        }

        override fun removeLogObserver(observer: MpvBridge.LogObserver) {
            logAdapters.remove(observer)?.let(lib::removeLogObserver)
        }
    }
}
