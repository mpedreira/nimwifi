package com.mpedreira.nimwifi

import com.google.gson.Gson
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * Radios (BSSIDs) the user says belong to **one physical AP**, without having to place that AP on the plan. They only exist to
 * tell the second-AP criterion which radios are the same equipment: a group has no position and no history. An AP placed on the plan
 * (*Place the APs*) with its radios wins over a group when both claim a radio.
 */
@JsonModel
data class RadioGroup(val id: String, val name: String, val bssids: List<String>)

/** Edits of the groups of a floor. Pure: every call returns a new list. */
object RadioGroupOps {
    const val MAX_GROUPS = 500

    fun normalize(bssids: List<String>) = bssids.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct()

    /**
     * Joins [bssids] under [name] (a name that exists adds to that group). A radio belongs to one group only: it leaves the others,
     * and a group left with fewer than two radios is dropped, since it joins nothing. Fewer than two radios makes no group at all.
     */
    fun join(groups: List<RadioGroup>, name: String, bssids: List<String>, newId: () -> String = { "grp-" + UUID.randomUUID().toString().take(8) }): List<RadioGroup> {
        val clean = normalize(bssids)
        val label = name.trim()
        if (label.isEmpty()) return groups
        val existing = groups.firstOrNull { it.name.equals(label, ignoreCase = true) }
        val members = (existing?.bssids.orEmpty() + clean).distinct()
        if (members.size < 2) return groups
        val others = groups.filter { it !== existing }.map { it.copy(bssids = it.bssids - members.toSet()) }.filter { it.bssids.size >= 2 }
        val joined = RadioGroup(existing?.id ?: newId(), existing?.name ?: label, members)
        val result = others + joined
        return if (result.size > MAX_GROUPS) groups else result
    }

    fun remove(groups: List<RadioGroup>, id: String) = groups.filterNot { it.id == id }

    /** Takes [bssid] out of its group (the group goes if it is left with fewer than two radios). */
    fun leave(groups: List<RadioGroup>, bssid: String): List<RadioGroup> {
        val b = bssid.lowercase(Locale.ROOT)
        return groups.map { it.copy(bssids = it.bssids - b) }.filter { it.bssids.size >= 2 }
    }

    fun groupOf(groups: List<RadioGroup>, bssid: String): RadioGroup? = bssid.lowercase(Locale.ROOT).let { b -> groups.firstOrNull { b in it.bssids } }
}

@JsonModel
data class StoredRadioGroups(val groups: List<RadioGroup>? = null)

/** `radio-groups/<floorId>.json` in the project directory (so a backup takes them). A file that cannot be read is no groups. */
class RadioGroupStore(private val projectDirectory: File, private val gson: Gson = Gson()) {
    fun load(floorId: String): List<RadioGroup> {
        val file = file(floorId)
        if (!file.isFile) return emptyList()
        val stored = runCatching { gson.readJson(file, StoredRadioGroups::class.java, MAX_BYTES, "Unreadable radio groups") }.getOrNull() ?: return emptyList()
        return stored.groups.orEmpty().filter { it.id.isNotBlank() && it.name.isNotBlank() && it.bssids.size >= 2 }.take(RadioGroupOps.MAX_GROUPS)
    }

    fun save(floorId: String, groups: List<RadioGroup>) {
        val target = file(floorId)
        if (groups.isEmpty()) { target.delete(); return }
        target.parentFile?.mkdirs()
        val temporary = File(target.parentFile, ".${target.name}.${UUID.randomUUID().toString().take(8)}.tmp")
        try {
            gson.writeJson(temporary, StoredRadioGroups(groups))
            if (!temporary.renameTo(target)) {
                target.delete()
                require(temporary.renameTo(target)) { "Cannot write the radio groups" }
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
        const val DIRECTORY = "radio-groups"
        const val MAX_BYTES = 1L * 1024L * 1024L
        val SAFE_ID = Regex("[A-Za-z0-9_-]{1,64}")
    }
}
