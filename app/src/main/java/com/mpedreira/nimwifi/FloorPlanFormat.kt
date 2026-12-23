package com.mpedreira.nimwifi

/** What a file offered as a floor plan is, from its name and first bytes (a picker's MIME type is not reliable for CAD files). Pure. */
enum class FloorPlanFormat {
    IMAGE, PDF, DXF,
    /** AutoCAD's `.dwg`: a closed format (readable only through reverse-engineered or licensed libraries), not supported yet. */
    DWG,
    /** A DXF written in binary: not read here (the ASCII one is). */
    DXF_BINARY,
    UNKNOWN;

    companion object {
        private val DWG_MAGIC = Regex("AC10\\d\\d")
        private const val BINARY_DXF = "AutoCAD Binary DXF"

        fun detect(fileName: String?, head: ByteArray): FloorPlanFormat {
            val text = String(head, 0, minOf(head.size, 64), Charsets.ISO_8859_1)
            val name = fileName?.lowercase().orEmpty()
            return when {
                text.startsWith("%PDF-") -> PDF
                text.startsWith(BINARY_DXF) -> DXF_BINARY
                DWG_MAGIC.matches(text.take(6)) || (name.endsWith(".dwg") && !looksLikeAsciiDxf(head)) -> DWG
                name.endsWith(".dxf") || looksLikeAsciiDxf(head) -> DXF
                isImage(head) -> IMAGE
                name.endsWith(".pdf") -> PDF
                else -> UNKNOWN
            }
        }

        /** ASCII DXF: pairs of lines (group code, value) beginning with `0` / `SECTION` (a `999` comment may come first). */
        fun looksLikeAsciiDxf(head: ByteArray): Boolean {
            val text = String(head, 0, minOf(head.size, 400), Charsets.ISO_8859_1)
            val lines = text.lines().map { it.trim() }
            return lines.windowed(2).any { (a, b) -> a == "0" && b == "SECTION" } && lines.take(1).firstOrNull()?.all { it.isDigit() } == true
        }

        private fun isImage(head: ByteArray): Boolean {
            if (head.size < 4) return false
            val b = head.map { it.toInt() and 0xFF }
            return (b[0] == 0x89 && b[1] == 0x50) || (b[0] == 0xFF && b[1] == 0xD8) || (b[0] == 0x47 && b[1] == 0x49) ||
                (b[0] == 0x52 && b[1] == 0x49) || (b[0] == 0x42 && b[1] == 0x4D) ||
                String(head, 4, minOf(head.size - 4, 8), Charsets.ISO_8859_1).startsWith("ftyp")
        }
    }
}
