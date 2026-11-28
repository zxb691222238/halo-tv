@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package app.orchard.tv.ui.home

import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import app.orchard.tv.ui.home.LocalVideoSurfacePolicy.Output
import app.orchard.tv.wallpaper.ScreensaverVideo
import app.orchard.tv.system.DeviceProfile
import android.os.Build
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.junit.Rule
import org.junit.Assert.*
import org.junit.Test
import org.junit.rules.TemporaryFolder

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28])
class LocalVideoSurfacePolicyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun sdr() = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264)
        .setCodecs("avc1.640028").setWidth(1920).setHeight(1080).build()
    @Test fun confirmedMstarCaseOnlyRoutesItsTwoClearSdrFormatsThroughTexture() {
        assertTrue(LocalVideoSurfacePolicy.affectedMstar(23, "BAOFENG_TV / MST_6A838 / maxim"))
        assertFalse(LocalVideoSurfacePolicy.affectedMstar(23, "another MStar 6a838 TV"))
        assertFalse(LocalVideoSurfacePolicy.affectedMstar(28, "BAOFENG_TV MST_6A838"))
        val fourK = sdr().buildUpon().setWidth(3840).setHeight(2160).build()
        val hevc = sdr().buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).setCodecs("hvc1.1.6.L123.B0").build()
        assertTrue(LocalVideoSurfacePolicy.safeSdr(fourK, true))
        assertTrue(LocalVideoSurfacePolicy.safeSdr(hevc, true))
        assertFalse(LocalVideoSurfacePolicy.safeSdr(hevc))
        assertFalse(LocalVideoSurfacePolicy.safeSdr(hevc.buildUpon().setCodecs("hvc1.2.4.L123.B0").build(), true))
        assertFalse(LocalVideoSurfacePolicy.safeSdr(fourK.buildUpon().setColorInfo(ColorInfo.Builder().setColorTransfer(C.COLOR_TRANSFER_ST2084).build()).build(), true))
    }
    @Test fun reportedAvcHighEightBit1080pIsEligible() {
        assertTrue(LocalVideoSurfacePolicy.safeSdr(sdr()))
    }
    @Test @Config(sdk = [23])
    fun aLocalProfileStillHasTheLastWordOnTheAffectedMstar() {
        val context = RuntimeEnvironment.getApplication()
        ReflectionHelpers.setStaticField(Build::class.java, "MODEL", "BAOFENG_TV MST_6A838")
        try {
            DeviceProfile.setOwn(context, null as String?)
            assertTrue(LocalVideoSurfacePolicy.affectedMstar(context))
            DeviceProfile.setOwn(context, "{}")
            assertFalse(LocalVideoSurfacePolicy.affectedMstar(context))
            DeviceProfile.setOwn(context, """{"localVideoTexture":true}""")
            assertTrue(LocalVideoSurfacePolicy.affectedMstar(context))
        } finally { DeviceProfile.setOwn(context, null as String?) }
    }
    @Test fun fourKHevcHighTenAndUnknownFormatsKeepOriginalOutput() {
        assertFalse(LocalVideoSurfacePolicy.safeSdr(sdr().buildUpon().setWidth(3840).setHeight(2160).build()))
        assertFalse(LocalVideoSurfacePolicy.safeSdr(sdr().buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).build()))
        assertFalse(LocalVideoSurfacePolicy.safeSdr(sdr().buildUpon().setCodecs("avc1.6E0028").build()))
        assertFalse(LocalVideoSurfacePolicy.safeSdr(Format.Builder().build()))
    }
    @Test fun explicitHdrTransfersCannotUseCompatibilityOutput() {
        for (transfer in listOf(C.COLOR_TRANSFER_ST2084, C.COLOR_TRANSFER_HLG)) {
            val color = ColorInfo.Builder().setColorTransfer(transfer).build()
            assertFalse(LocalVideoSurfacePolicy.safeSdr(sdr().buildUpon().setColorInfo(color).build()))
        }
    }
    @Test fun rotatedFilesRetainTheExistingRotationAndCropPath() {
        assertFalse(LocalVideoSurfacePolicy.safeSdr(sdr().buildUpon().setRotationDegrees(90).build()))
    }
    @Test @Config(sdk = [30])
    fun builtInWorkaroundIsLimitedToReportedDeviceHardwareAndOs() {
        val context = RuntimeEnvironment.getApplication()
        ReflectionHelpers.setStaticField(Build::class.java, "MODEL", "MiTV-ASTR0")
        ReflectionHelpers.setStaticField(Build::class.java, "HARDWARE", "amlogic")
        DeviceProfile.setOwn(context, null as String?)
        assertTrue(LocalVideoSurfacePolicy.candidate(context))
        ReflectionHelpers.setStaticField(Build::class.java, "HARDWARE", "other")
        assertFalse(LocalVideoSurfacePolicy.candidate(context))
        ReflectionHelpers.setStaticField(Build::class.java, "MODEL", "MiTV-MFTR0")
        ReflectionHelpers.setStaticField(Build::class.java, "HARDWARE", "amlogic")
        DeviceProfile.setOwn(context, null as String?)
        assertFalse(LocalVideoSurfacePolicy.candidate(context))
    }
    @Test fun ownDeviceProfileCanExplicitlyChooseOrDeclineTheWorkaround() {
        val context = RuntimeEnvironment.getApplication()
        DeviceProfile.setOwn(context, """{"localVideoTexture":true}""")
        assertTrue(LocalVideoSurfacePolicy.candidate(context))
        DeviceProfile.setOwn(context, "{}")
        assertFalse(LocalVideoSurfacePolicy.candidate(context))
    }
    @Test fun realLocalMp4MetadataIsReadWithoutOpeningADecoder() {
        val file = temp.newFile("sdr.mp4")
        file.writeBytes(javaClass.getResourceAsStream("/local-sdr-test.mp4")!!.use { it.readBytes() })
        assertTrue(LocalVideoSurfacePolicy.choose(listOf(ScreensaverVideo("sdr", "SDR", file))))
        assertTrue("A repeated selection may use the metadata cache", LocalVideoSurfacePolicy.choose(listOf(ScreensaverVideo("sdr", "SDR", file))))
    }
    @Test fun corruptedAndMixedPlaylistsFallBackAndChangedFilesAreRechecked() {
        val file = temp.newFile("changed.mp4")
        file.writeBytes(javaClass.getResourceAsStream("/local-sdr-test.mp4")!!.use { it.readBytes() })
        val video = ScreensaverVideo("changed", "SDR", file)
        assertTrue(LocalVideoSurfacePolicy.choose(listOf(video)))
        val bad = temp.newFile("bad.mp4").apply { writeBytes(ByteArray(32)) }
        assertFalse(LocalVideoSurfacePolicy.choose(listOf(video, ScreensaverVideo("bad", "Bad", bad))))
        file.writeBytes(ByteArray(12))
        assertFalse(LocalVideoSurfacePolicy.choose(listOf(video)))
        assertFalse(LocalVideoSurfacePolicy.choose(emptyList()))
    }

    @Test @Config(sdk = [23]) fun onlyAnUnclassifiedSingleMstarFilmWaitsForThePlayer() {
        val unavailable = ScreensaverVideo("manual", "Manual", temp.newFile("local.mkv").apply {
            writeBytes(LocalVideoSurfacePolicyTest::class.java.getResourceAsStream("/local-sdr-test.mkv")!!.use { it.readBytes() })
        })
        val imported = ScreensaverVideo("normal", "Normal", temp.newFile("sdr.mp4").apply {
            writeBytes(LocalVideoSurfacePolicyTest::class.java.getResourceAsStream("/local-sdr-test.mp4")!!.use { it.readBytes() })
        })
        assertEquals(Output.Texture, LocalVideoSurfacePolicy.outputFor(listOf(imported), true))
        assertEquals(Output.AwaitTracks, LocalVideoSurfacePolicy.outputFor(listOf(unavailable), true))
        assertEquals(Output.Surface, LocalVideoSurfacePolicy.outputFor(listOf(unavailable), false))
        assertEquals(Output.Surface, LocalVideoSurfacePolicy.outputFor(listOf(imported, unavailable), true))
        assertEquals(Output.Surface, LocalVideoSurfacePolicy.outputFor(emptyList(), true))
    }

    @Test @Config(sdk = [23]) fun actualSelectedTracksDecideWhetherAPlayerCanUseTheTexture() {
        fun group(vararg tracks: Pair<Format, Boolean>): Tracks.Group = Tracks.Group(
            TrackGroup("video", *tracks.map { it.first }.toTypedArray()), true,
            IntArray(tracks.size) { C.FORMAT_HANDLED }, tracks.map { it.second }.toBooleanArray(),
        )
        fun decide(vararg groups: Tracks.Group) = LocalVideoSurfacePolicy.selectedOutput(Tracks(groups.toList()))
        val uhd = sdr().buildUpon().setWidth(3840).setHeight(2160).build()
        val hevc = sdr().buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).setCodecs("hvc1.1.6.L123.B0").build()
        val ten = hevc.buildUpon().setCodecs("hvc1.2.4.L123.B0").build()
        assertEquals(Output.AwaitTracks, decide())
        assertEquals(Output.AwaitTracks, decide(group(uhd to false)))
        assertEquals(Output.Texture, decide(group(uhd to true)))
        assertEquals(Output.Texture, decide(group(hevc to true, ten to false)))
        assertEquals(Output.Surface, decide(group(hevc to true, ten to true)))
        assertEquals(Output.Surface, decide(group(hevc.buildUpon().setCodecs(null).build() to true)))
        for (color in listOf(
            ColorInfo.Builder().setColorTransfer(C.COLOR_TRANSFER_HLG).build(),
            ColorInfo.Builder().setLumaBitdepth(10).build(),
            ColorInfo.Builder().setHdrStaticInfo(byteArrayOf(1)).build(),
            ColorInfo.Builder().setColorSpace(C.COLOR_SPACE_BT2020).build(),
        )) {
            assertEquals(Output.Surface, decide(group(uhd.buildUpon().setColorInfo(color).build() to true)))
        }
    }

    @Test @Config(sdk = [23]) fun missingCodecStringRequiresRealEightBitSpsOnTheReportedFirmware() {
        fun video(mime: String, hex: String) = sdr().buildUpon().setSampleMimeType(mime).setCodecs(null)
            .setInitializationData(listOf(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())).build()
        // The AVC header is from local-sdr-test.mp4. HEVC Main and Main10 are generated black clips.
        val avc = video(MimeTypes.VIDEO_H264, "000000012764000bac5650c378218d40")
        val hevc = video(MimeTypes.VIDEO_H265, "00000142010101600000030090000003000003001ea010204965959a4932bc05a02000000300200000030021")
        val ten = video(MimeTypes.VIDEO_H265, "0000000142010102200000030090000003000003001ea0102049365959a4932bc05a020000030002000003000210")
        assertTrue(LocalVideoSurfacePolicy.safeSdr(avc, true))
        assertTrue(LocalVideoSurfacePolicy.safeSdr(hevc, true))
        assertFalse(LocalVideoSurfacePolicy.safeSdr(avc))
        assertFalse(LocalVideoSurfacePolicy.safeSdr(ten, true))
        assertFalse(LocalVideoSurfacePolicy.safeSdr(video(MimeTypes.VIDEO_H264, "0000016764"), true))
        assertFalse(LocalVideoSurfacePolicy.safeSdr(hevc.buildUpon().setCodecs("hvc1.2.4.L120").build(), true))
    }
}
