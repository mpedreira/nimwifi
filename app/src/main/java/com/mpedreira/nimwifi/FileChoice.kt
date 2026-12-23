package com.mpedreira.nimwifi

private const val IMAGE_MIME_TYPE = "image/*"
private const val ESX_MIME_TYPE = "application/vnd.ekahau.esx"
private const val ZIP_MIME_TYPE = "application/zip"
private const val PDF_MIME_TYPE = "application/pdf"

/** PDF and CAD drawings: pickers report DXF/DWG under many names (or as octet-stream), so the type is also read from the file. */
private val PLAN_MIME_TYPES = arrayOf(
    IMAGE_MIME_TYPE, PDF_MIME_TYPE, "image/vnd.dxf", "application/dxf", "application/x-dxf", "image/x-dxf",
    "image/vnd.dwg", "application/acad", "application/x-autocad", "application/octet-stream"
)

/**
 * What the page before the system file picker ([SelectFileActivity]) asks for: the text that says
 * what to look for, the file types the picker offers and whether the app keeps the permission to
 * read the file (a new project's plan is read again while its form is open).
 */
enum class FileChoice(val mimeTypes: Array<String>, val persistGrant: Boolean) {
    /** The plan of the first floor of a new project. */
    FLOOR_PLAN(PLAN_MIME_TYPES, persistGrant = true),

    /** The plan of one more floor of an open project. */
    ADD_FLOOR_PLAN(PLAN_MIME_TYPES, persistGrant = false),

    /** An Ekahau `.esx`, a nimWifi project copy or an export ZIP. */
    PROJECT_FILE(arrayOf(ESX_MIME_TYPE, ZIP_MIME_TYPE, "application/octet-stream"), persistGrant = false);

    val isImage: Boolean get() = this != PROJECT_FILE

    companion object {
        fun of(name: String?): FileChoice = entries.firstOrNull { it.name == name } ?: FLOOR_PLAN
    }
}
