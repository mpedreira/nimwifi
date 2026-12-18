package com.mpedreira.nimwifi

import com.google.gson.Gson
import java.io.File
import java.util.UUID

/**
 * Where the APs placed on a floor are kept, inside the project directory (so a backup takes them and
 * deleting the project removes them): `aps/<floorId>.json`. Plain java.io, no Android types. A file
 * that cannot be read is treated as no APs placed: nothing else is lost.
 */
class ApLayoutStore(private val projectDirectory: File, private val gson: Gson = Gson()) {
    fun load(floorId: String): ApLayout? {
        val file = file(floorId)
        if (!file.isFile) return null
        return runCatching { gson.readJson(file, ApLayout::class.java, MAX_BYTES, "Unreadable AP layout") }
            .getOrNull()
            ?.takeIf { it.aps.size <= ApLayoutOps.MAX_APS }
    }

    fun save(floorId: String, layout: ApLayout) {
        val target = file(floorId)
        target.parentFile?.mkdirs()
        val temporary = File(target.parentFile, ".${target.name}.${UUID.randomUUID().toString().take(8)}.tmp")
        try {
            gson.writeJson(temporary, layout)
            if (!temporary.renameTo(target)) {
                target.delete()
                require(temporary.renameTo(target)) { "Cannot write the AP layout" }
            }
        } finally {
            temporary.delete()
        }
    }

    private fun file(floorId: String): File {
        require(SAFE_ID.matches(floorId)) { "Invalid floor id" }
        return File(File(projectDirectory, DIRECTORY), "$floorId.json")
    }

    private companion object {
        const val DIRECTORY = "aps"
        const val MAX_BYTES = 1L * 1024L * 1024L
        val SAFE_ID = Regex("[A-Za-z0-9_-]{1,64}")
    }
}
