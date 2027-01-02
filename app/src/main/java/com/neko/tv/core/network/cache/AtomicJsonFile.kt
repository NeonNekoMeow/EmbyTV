package com.neko.tv.core.network.cache

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Small best-effort UTF-8 file helper for persistent JSON caches. Writes go to a sibling temp
 * file first and are then atomically swapped in; reads and writes never throw so a corrupt or
 * unwritable cache can never crash the app.
 */
internal class AtomicJsonFile(private val file: File) {

    fun readTextOrNull(): String? = try {
        if (file.isFile && file.length() > 0L) file.readText(Charsets.UTF_8) else null
    } catch (_: Throwable) {
        null
    }

    fun writeText(text: String): Boolean {
        return try {
            val parent = file.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            val temp = File(parent, "${file.name}.tmp")
            FileOutputStream(temp).use { output ->
                output.write(text.toByteArray(Charsets.UTF_8))
                output.flush()
                runCatching { output.fd.sync() }
            }
            val moved = try {
                Files.move(
                    temp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
                true
            } catch (_: Throwable) {
                false
            }
            if (moved) {
                true
            } else {
                try {
                    if (file.exists() && !file.delete()) {
                        temp.delete()
                        false
                    } else if (temp.renameTo(file)) {
                        true
                    } else {
                        temp.copyTo(file, overwrite = true)
                        temp.delete()
                        true
                    }
                } catch (_: Throwable) {
                    temp.delete()
                    false
                }
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun delete(): Boolean = try {
        if (!file.exists()) true else file.delete()
    } catch (_: Throwable) {
        false
    }
}
