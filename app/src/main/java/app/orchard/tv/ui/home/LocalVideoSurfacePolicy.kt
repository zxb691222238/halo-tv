@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.orchard.tv.ui.home

import android.content.Context
import android.os.Build
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.container.NalUnitUtil
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import app.orchard.tv.system.DeviceProfile
import app.orchard.tv.wallpaper.ScreensaverVideo
import java.io.File

/** Local video output workarounds for HaloTV issues #29 and #58. */
internal object LocalVideoSurfacePolicy {
    enum class Output { Probe, AwaitTracks, Surface, Texture }

    /** Only a single local film on the reported MStar can be reclassified by its actual track. */
    fun outputFor(files: List<ScreensaverVideo>, mstar: Boolean): Output = when {
        choose(files, mstar) -> Output.Texture
        mstar && files.size == 1 -> Output.AwaitTracks
        else -> Output.Surface
    }

    /** Empty and audio-only notifications can arrive before the video group is selected. */
    fun selectedOutput(tracks: Tracks): Output {
        var selected = false
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSelected(i)) continue
                selected = true
                if (!safeSdr(group.getTrackFormat(i), mstar = true)) return Output.Surface
            }
        }
        return if (selected) Output.Texture else Output.AwaitTracks
    }

    fun candidate(context: Context): Boolean = DeviceProfile.current(context).localVideoTexture &&
        (DeviceProfile.origin(context) == DeviceProfile.Origin.ThisTv ||
            Build.VERSION.SDK_INT == 30 && Build.HARDWARE == "amlogic")

    /** #58: the separate hardware plane showed the boot frame even after onRenderedFirstFrame. */
    internal fun affectedMstar(sdk: Int, identity: String): Boolean =
        sdk == 23 && identity.contains("baofeng", ignoreCase = true) && identity.contains("6a838", ignoreCase = true)

    fun affectedMstar(context: Context): Boolean = affectedMstar(Build.VERSION.SDK_INT,
        listOf(Build.MANUFACTURER, Build.BRAND, Build.MODEL, Build.DEVICE, Build.BOARD, Build.PRODUCT).joinToString(" ")) &&
        (DeviceProfile.origin(context) != DeviceProfile.Origin.ThisTv || DeviceProfile.current(context).localVideoTexture)

    /** Clear SDR AVC up to HD by default. The reported MStar also accepts UHD AVC and HD HEVC Main. */
    internal fun safeSdr(format: Format, mstar: Boolean = false): Boolean {
        val codec = format.codecs.orEmpty()
        val profile = if (codec.isBlank() && mstar) initializationProfile(format) else when (format.sampleMimeType) {
            MimeTypes.VIDEO_H264 -> AVC_PROFILE.find(codec)?.groupValues?.get(1)?.toIntOrNull(16)
            MimeTypes.VIDEO_H265 -> HEVC_PROFILE.matchEntire(codec)?.groupValues?.get(1)?.toIntOrNull()
            else -> null
        }
        val color = format.colorInfo
        val transfer = color?.colorTransfer
        val avc = format.sampleMimeType == MimeTypes.VIDEO_H264 && profile in setOf(66, 77, 88, 100)
        val hevcMain = mstar && format.sampleMimeType == MimeTypes.VIDEO_H265 && profile == 1
        val withinSize = format.width in 1..1920 && format.height in 1..1088 ||
            mstar && avc && format.width in 1..3840 && format.height in 1..2160
        return (avc || hevcMain) && withinSize && format.rotationDegrees == 0 && format.drmInitData == null &&
            (color == null || color.lumaBitdepth <= 8 && color.chromaBitdepth <= 8 &&
                color.hdrStaticInfo == null && color.colorSpace != C.COLOR_SPACE_BT2020) &&
            sdrTransfer(transfer)
    }

    private val AVC_PROFILE = Regex("""^avc[13]\.([0-9a-f]{2})""", RegexOption.IGNORE_CASE)
    private val HEVC_PROFILE = Regex("""(?:hvc1|hev1)\.(\d+)\..+""", RegexOption.IGNORE_CASE)
    private fun sdrTransfer(value: Int?) = value == null || value == Format.NO_VALUE ||
        value == C.COLOR_TRANSFER_SDR || value == C.COLOR_TRANSFER_LINEAR

    /** Some extractors supply the decoder configuration without a codecs string. Only accept
     * an actual 8-bit SPS. Malformed, unrecognized or wide-gamut metadata retains native output. */
    private fun initializationProfile(format: Format): Int? {
        val hevc = format.sampleMimeType == MimeTypes.VIDEO_H265
        if (!hevc && format.sampleMimeType != MimeTypes.VIDEO_H264) return null
        for (data in format.initializationData.take(4)) {
            if (data.size > 64 * 1024) continue
            val prefixes = BooleanArray(3)
            var start = NalUnitUtil.findNalUnit(data, 0, data.size, prefixes)
            while (start + 4 < data.size) {
                val header = start + 3
                val end = NalUnitUtil.findNalUnit(data, header + 1, data.size, prefixes)
                val isSps = if (hevc) NalUnitUtil.getH265NalUnitType(data, start) == NalUnitUtil.H265_NAL_UNIT_TYPE_SPS
                    else NalUnitUtil.getNalUnitType(data, start) == NalUnitUtil.H264_NAL_UNIT_TYPE_SPS
                if (isSps) return runCatching {
                    if (hevc) NalUnitUtil.parseH265SpsNalUnit(data, header, end, null).run {
                        profileTierLevel?.generalProfileIdc?.takeIf { bitDepthLumaMinus8 == 0 && bitDepthChromaMinus8 == 0 &&
                            colorSpace != C.COLOR_SPACE_BT2020 && sdrTransfer(colorTransfer) }
                    } else NalUnitUtil.parseSpsNalUnit(data, header, end).run {
                        profileIdc.takeIf { bitDepthLumaMinus8 == 0 && bitDepthChromaMinus8 == 0 &&
                            colorSpace != C.COLOR_SPACE_BT2020 && sdrTransfer(colorTransfer) }
                    }
                }.getOrNull()
                start = end
            }
        }
        return null
    }

    private val cache = object : LinkedHashMap<String, Boolean>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 64
    }

    /** Off main. Read metadata with Media3 only: no retriever or extra video decoder. */
    fun choose(files: List<ScreensaverVideo>, mstar: Boolean = false): Boolean {
        if (files.isEmpty()) return false
        val until = System.nanoTime() + 1_500_000_000L
        return files.all { film ->
            if (Thread.currentThread().isInterrupted || System.nanoTime() >= until) return false
            val f = film.file
            val key = "$mstar:${f.absolutePath}:${f.length()}:${f.lastModified()}"
            synchronized(cache) { cache[key] } ?: run {
                // A slow cold-start read is inconclusive, not a persistent decision about this file.
                val format = runCatching { probe(f) }.getOrNull() ?: return false
                val safe = safeSdr(format, mstar)
                synchronized(cache) { cache[key] = safe }
                safe
            }
        }
    }

    /** Bounded MP4 metadata reads, including moov-at-end files. */
    private fun probe(file: File): Format? {
        var format: Format? = null
        var videoTracks = 0
        var bytes = 0
        val until = System.nanoTime() + 300_000_000L
        val extractor = Mp4Extractor(SubtitleParser.Factory.UNSUPPORTED, 0)
        extractor.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput {
                if (type != C.TRACK_TYPE_VIDEO) return DiscardingTrackOutput()
                videoTracks++
                return object : TrackOutput by DiscardingTrackOutput() {
                    override fun format(f: Format) { format = f }
                }
            }
            override fun endTracks() = Unit
            override fun seekMap(seekMap: SeekMap) = Unit
        })
        try {
            val seek = PositionHolder()
            var position = 0L
            repeat(4) {
                val source = FileDataSource()
                try {
                    source.open(DataSpec.Builder().setUri(file.toUri()).setPosition(position).build())
                    val reader = DataReader { buffer, offset, length ->
                        check(!Thread.currentThread().isInterrupted && System.nanoTime() < until && bytes < 2 * 1024 * 1024)
                        source.read(buffer, offset, minOf(length, 2 * 1024 * 1024 - bytes)).also { if (it > 0) bytes += it }
                    }
                    val input = DefaultExtractorInput(reader, position, file.length())
                    while (format == null) {
                        check(!Thread.currentThread().isInterrupted && System.nanoTime() < until)
                        val result = extractor.read(input, seek)
                        if (result == Extractor.RESULT_END_OF_INPUT) return format.takeIf { videoTracks == 1 }
                        if (result == Extractor.RESULT_SEEK) { position = seek.position; break }
                    }
                    if (format != null) return format.takeIf { videoTracks == 1 }
                } finally { source.close() }
            }
            return null
        } finally { extractor.release() }
    }
}
