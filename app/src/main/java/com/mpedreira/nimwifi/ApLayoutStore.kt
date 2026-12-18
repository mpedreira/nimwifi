package com.mpedreira.nimwifi

import com.google.gson.Gson
import java.io.File
import java.util.UUID

/**
 * Where the APs placed on a floor are kept, inside the project directory (so a backup takes them and
 * deleting the project removes them): `aps/<floorId>.json`. Plain java.io, no Android types. A file
 * that cannot be read is treated as no APs placed: nothing else is lost.
 *
 * The file holds the whole history of the floor's layouts (`versions`) and, for compatibility, the layout in
 * force now as `aps`, which is all an older app version reads. A file written before versions existed has
 * only `aps`: it is read as one version valid from the beginning, marked as assumed, and nothing is rewritten
 * until the user changes something.
 */
@JsonModel
data class StoredAps(
    val aps: List<ApMark>? = null,
    val versions: List<ApLayoutVersion>? = null,
    val usedIds: List<String>? = null
)

class ApLayoutStore(private val projectDirectory: File, private val gson: Gson = Gson()) {
    /** The layout in force now (what every consumer that does not care about time reads). */
    fun load(floorId: String): ApLayout? = loadHistory(floorId)?.current

    /** The whole history of the floor, or null if nothing was ever placed (or the file cannot be read). */
    fun loadHistory(floorId: String): ApHistory? {
        val file = file(floorId)
        if (!file.isFile) return null
        val stored = runCatching { gson.readJson(file, StoredAps::class.java, MAX_BYTES, "Unreadable AP layout") }.getOrNull() ?: return null
        val versions = stored.versions.orEmpty().filter { it.id.isNotBlank() && it.layout.aps.size <= ApLayoutOps.MAX_APS }
        if (versions.isNotEmpty() && versions.size <= ApHistoryOps.MAX_VERSIONS) {
            return ApHistory(versions.sortedBy { it.effectiveAt ?: Long.MIN_VALUE }, stored.usedIds.orEmpty())
        }
        val legacy = stored.aps ?: return null
        if (legacy.size > ApLayoutOps.MAX_APS) return null
        // From before versions: one layout valid from the beginning; its past is unknown, and it is said so.
        return ApHistoryOps.initial(ApLayout(legacy), LEGACY_VERSION_ID, assumed = true)
    }

    fun saveHistory(floorId: String, history: ApHistory) {
        val target = file(floorId)
        target.parentFile?.mkdirs()
        val temporary = File(target.parentFile, ".${target.name}.${UUID.randomUUID().toString().take(8)}.tmp")
        try {
            gson.writeJson(temporary, StoredAps(history.current.aps, history.versions, history.usedIds))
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

    companion object {
        /** The id of the version made from a file that had no versions. */
        const val LEGACY_VERSION_ID = "v-initial"
        private const val DIRECTORY = "aps"
        private const val MAX_BYTES = 1L * 1024L * 1024L
        private val SAFE_ID = Regex("[A-Za-z0-9_-]{1,64}")
    }
}
