package com.mpedreira.nimwifi

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoShrinkTest {
    @Test fun `a big landscape picture is reduced keeping its proportion`() {
        assertEquals(1280 to 960, PhotoShrink.targetSize(4000, 3000))
    }

    @Test fun `a portrait picture is limited on its height`() {
        assertEquals(960 to 1280, PhotoShrink.targetSize(3000, 4000))
    }

    @Test fun `a small picture is never enlarged`() {
        assertEquals(800 to 600, PhotoShrink.targetSize(800, 600))
    }

    @Test fun `the sample size never leaves less than the target`() {
        assertEquals(2, PhotoShrink.sampleSize(4000, 3000))
        assertEquals(1, PhotoShrink.sampleSize(2000, 1500))
        assertEquals(1, PhotoShrink.sampleSize(1000, 700))
    }
}
