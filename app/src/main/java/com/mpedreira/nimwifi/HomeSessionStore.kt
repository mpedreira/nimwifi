package com.mpedreira.nimwifi

import com.google.gson.Gson
import java.io.File
import java.util.UUID

/**
 * Where the home-mode session of a floor is kept, inside the project directory (so a backup takes
 * it and deleting the project removes it): `home/<floorId>.json`. Plain java.io, no Android types.
 * A file that cannot be read is treated as no session: home mode starts again, nothing else is lost.
 */
class HomeSessionStore(private val projectDirectory: File, private val gson: Gson = Gson()) {
    fun load(floorId: String): HomeSession? {
        val file = file(floorId)
        if (!file.isFile) return null
        return runCatching { gson.readJson(file, HomeSession::class.java, MAX_BYTES, "Unreadable home session") }
            .getOrNull()
            ?.takeIf { it.nodes.size <= MAX_NODES && it.blocked.size <= MAX_BLOCKED }
    }

    fun save(floorId: String, session: HomeSession) {
        val target = file(floorId)
        target.parentFile?.mkdirs()
        val temporary = File(target.parentFile, ".${target.name}.${UUID.randomUUID().toString().take(8)}.tmp")
        try {
            gson.writeJson(temporary, session)
            if (!temporary.renameTo(target)) {
                target.delete()
                require(temporary.renameTo(target)) { "Cannot write the home session" }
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
        const val DIRECTORY = "home"
        const val MAX_BYTES = 1L * 1024L * 1024L
        const val MAX_NODES = 50
        const val MAX_BLOCKED = 5_000
        val SAFE_ID = Regex("[A-Za-z0-9_-]{1,64}")
    }
}
