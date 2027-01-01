package com.neko.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DolbyFormatsTest {

    @Test
    fun classifyVideoDynamicRange_mapsEmbyRangeTypesWithoutGuessing() {
        assertEquals(
            VideoDynamicRange.DOLBY_VISION,
            DolbyFormats.classifyVideoDynamicRange("DOVIWithHDR10", "HDR", "SMPTE 2084"),
        )
        assertEquals(
            VideoDynamicRange.DOLBY_VISION,
            DolbyFormats.classifyVideoDynamicRange("DOVI", null, null),
        )
        assertEquals(
            VideoDynamicRange.DOLBY_VISION,
            DolbyFormats.classifyVideoDynamicRange(null, "DOLBY", null),
        )
        assertEquals(
            VideoDynamicRange.HDR10,
            DolbyFormats.classifyVideoDynamicRange("HDR10", "HDR", "SMPTE 2084"),
        )
        assertEquals(
            VideoDynamicRange.HDR10_PLUS,
            DolbyFormats.classifyVideoDynamicRange("HDR10+", "HDR", null),
        )
        assertEquals(
            VideoDynamicRange.HLG,
            DolbyFormats.classifyVideoDynamicRange("HLG", "HLG", "ARIB STD-B67"),
        )
        assertEquals(
            VideoDynamicRange.SDR,
            DolbyFormats.classifyVideoDynamicRange("SDR", "SDR", "BT.709"),
        )
        assertNull(DolbyFormats.classifyVideoDynamicRange(null, null, null))
    }

    @Test
    fun dolbyVision_andAtmosRequireExplicitMetadata() {
        assertTrue(DolbyFormats.isDolbyVision("DOVIWithHDR10", null))
        assertFalse(DolbyFormats.isDolbyVision("HDR10", "HDR"))
        assertFalse(DolbyFormats.isDolbyVision("hevc", null))

        assertTrue(
            DolbyFormats.isDolbyAtmos(
                "Dolby Digital Plus with Dolby Atmos",
                "5.1(side)",
            ),
        )
        assertTrue(DolbyFormats.isDolbyAtmos("Dolby TrueHD with Dolby Atmos", null))
        assertFalse(DolbyFormats.isDolbyAtmos("LC", "5.1(side)"))
        assertFalse(DolbyFormats.isDolbyAtmos("eac3", null))
        assertFalse(DolbyFormats.isDolbyAtmos(null, null))
    }

    @Test
    fun parseDynamicRange_handlesEngineNamesAndUnknownValues() {
        assertEquals(VideoDynamicRange.DOLBY_VISION, DolbyFormats.parseDynamicRange("DOLBY_VISION"))
        assertEquals(VideoDynamicRange.HDR10, DolbyFormats.parseDynamicRange("hdr10"))
        assertNull(DolbyFormats.parseDynamicRange(null))
        assertNull(DolbyFormats.parseDynamicRange(""))
        assertNull(DolbyFormats.parseDynamicRange("NOT_A_RANGE"))
    }
}
