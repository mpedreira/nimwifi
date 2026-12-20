package com.mpedreira.nimwifi

import org.junit.Assert.assertEquals
import org.junit.Test

class CompareLabelsTest {
    @Test fun `a point is named by its label, not by its id`() {
        val labels = mapOf("ad1de594-c976-41f6-b472-8b2ae78a9ae9" to "P3")
        assertEquals("P3", CompareLabels.point("ad1de594-c976-41f6-b472-8b2ae78a9ae9", labels))
        assertEquals("?", CompareLabels.point("unknown", labels))
    }

    @Test fun `the serving APs are listed by name`() {
        val names = mapOf("ap-1" to "Salón", "ap-4" to "Nodo nuevo")
        assertEquals("Salón ×1, Nodo nuevo ×2", CompareLabels.served(linkedMapOf("ap-1" to 1, "ap-4" to 2), names))
        assertEquals("ap-9 ×1, ? ×3", CompareLabels.served(linkedMapOf("ap-9" to 1, "?" to 3), names))
    }
}
