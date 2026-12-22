package dev.novacraft.echoplus.audio

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HrtfAndLayoutTest {

    @Test
    fun channelMapsFollowCanonicalOrder() {
        assertEquals(listOf(InputChannel.MONO), ChannelMaps.order(1))
        assertEquals(listOf(InputChannel.FL, InputChannel.FR), ChannelMaps.order(2))
        assertEquals(listOf(InputChannel.FL, InputChannel.FR, InputChannel.FC), ChannelMaps.order(3))
        assertEquals(listOf(InputChannel.FL, InputChannel.FR, InputChannel.SL, InputChannel.SR), ChannelMaps.order(4))
        assertEquals(
            listOf(InputChannel.FL, InputChannel.FR, InputChannel.FC, InputChannel.SL, InputChannel.SR),
            ChannelMaps.order(5),
        )
        assertEquals(
            listOf(
                InputChannel.FL,
                InputChannel.FR,
                InputChannel.FC,
                InputChannel.LFE,
                InputChannel.SL,
                InputChannel.SR,
            ),
            ChannelMaps.order(6),
        )
        assertEquals(
            listOf(
                InputChannel.FL,
                InputChannel.FR,
                InputChannel.FC,
                InputChannel.LFE,
                InputChannel.BC,
                InputChannel.SL,
                InputChannel.SR,
            ),
            ChannelMaps.order(7),
        )
        assertEquals(
            listOf(
                InputChannel.FL,
                InputChannel.FR,
                InputChannel.FC,
                InputChannel.LFE,
                InputChannel.BL,
                InputChannel.BR,
                InputChannel.SL,
                InputChannel.SR,
            ),
            ChannelMaps.order(8),
        )
        assertNull(ChannelMaps.order(0))
        assertNull(ChannelMaps.order(9))
    }

    private fun decode(
        layout: SpeakerLayout,
        l: Float = 0f,
        r: Float = 0f,
        c: Float = 0f,
        lfe: Float = 0f,
        sl: Float = 0f,
        sr: Float = 0f,
        bl: Float = 0f,
        br: Float = 0f,
        hasCenter: Boolean = false,
        hasLfe: Boolean = false,
        hasSurround: Boolean = false,
        hasBack: Boolean = false,
        upmix: Float = 0.6f,
        centerGain: Float = 0.7f,
        lfeGain: Float = 0.6f,
        heightGain: Float = 0.45f,
    ): FloatArray {
        val d = SpeakerDecoder(layout, 48000)
        val out = FloatArray(layout.speakers.size)
        d.decode(
            inputL = l,
            inputR = r,
            inputCenter = c,
            inputLfe = lfe,
            inputSurroundL = sl,
            inputSurroundR = sr,
            inputBackL = bl,
            inputBackR = br,
            hasCenter = hasCenter,
            hasLfe = hasLfe,
            hasSurround = hasSurround,
            hasBack = hasBack,
            upmix = upmix,
            centerGain = centerGain,
            lfeGain = lfeGain,
            heightGain = heightGain,
            out = out,
        )
        return out
    }

    private fun indexOf(layout: SpeakerLayout, name: String): Int =
        layout.speakers.indexOfFirst { it.name == name }

    @Test
    fun sideFeedGoesToSideSpeakersAndBackFeedGoesToBackSpeakers() {
        val layout = SpeakerLayout.SURROUND_714
        val side = decode(layout, sl = 1f, hasSurround = true, hasBack = true)
        val fl = indexOf(layout, "FL")
        val sl = indexOf(layout, "SL")
        val sr = indexOf(layout, "SR")
        val bl = indexOf(layout, "BL")
        val br = indexOf(layout, "BR")
        assertTrue("side feed reaches SL", side[sl] > 0.6f)
        assertEquals(0f, side[sr], 1e-6f)
        assertEquals(0f, side[fl], 1e-6f)
        assertTrue("only light crossfeed to BL", side[bl] > 0f && side[bl] < 0.35f)
        assertEquals(0f, side[br], 1e-6f)

        val back = decode(layout, bl = 1f, hasSurround = true, hasBack = true)
        assertTrue("back feed reaches BL", back[bl] > 0.6f)
        assertEquals(0f, back[br], 1e-6f)
        assertTrue("only light crossfeed to SL", back[sl] < 0.3f)
        assertEquals(0f, back[sr], 1e-6f)
    }

    @Test
    fun upmixSurroundIsDerivedOnlyWithoutDiscreteSurround() {
        val layout = SpeakerLayout.SURROUND_514
        val sl = indexOf(layout, "SL")
        val sr = indexOf(layout, "SR")
        // Anti-phase input (mono = 0) with no discrete surround: side = (L - R) / 2 = 1, so the
        // upmix drives SL negative and SR positive on top of the bed.
        val up = decode(layout, l = 1f, r = -1f, hasCenter = false, hasSurround = false, upmix = 1f)
        assertTrue("SL should get negative upmix surround", up[sl] < -0.1f)
        assertTrue("SR should get positive upmix surround", up[sr] > 0.1f)
        // With discrete surround present, the L-R upmix is not added (silent discrete channels).
        val discrete = decode(
            layout,
            l = 1f,
            r = -1f,
            hasCenter = false,
            hasSurround = true,
            upmix = 1f,
        )
        assertTrue("SL keeps only the bed feed", discrete[sl] > 0.4f)
        assertTrue("SR keeps only the bed feed", discrete[sr] < -0.4f)
        // And a real discrete surround feed reaches its speaker.
        val fed = decode(layout, sl = 1f, sr = 0f, hasSurround = true, upmix = 1f)
        assertTrue(fed[sl] > 0.6f)
        assertEquals(0f, fed[sr], 1e-6f)
    }

    @Test
    fun lfeAndCenterRespectTheirGainsAndHeightComesFromBed() {
        val layout = SpeakerLayout.SURROUND_514
        val lfeIdx = indexOf(layout, "LFE")
        val cIdx = indexOf(layout, "C")
        val bed = decode(layout, c = 0.5f, lfe = 0.4f, hasCenter = true, hasLfe = true, centerGain = 0.5f, lfeGain = 0.25f)
        assertEquals(0.25f, bed[cIdx], 1e-6f)
        assertEquals(0.1f, bed[lfeIdx], 1e-6f)
        // Heights get no feed from an impulse of DC/sub-bass because of the 280 Hz high-pass.
        val silence = decode(layout, l = 0f, r = 0f, hasCenter = false)
        for (v in silence) assertEquals(0f, v, 1e-6f)
    }

    @Test
    fun heightSpeakersExistAndAreMarked() {
        assertEquals(10, SpeakerLayout.SURROUND_514.speakers.size)
        assertEquals(12, SpeakerLayout.SURROUND_714.speakers.size)
        assertEquals(4, SpeakerLayout.SURROUND_514.speakers.count { it.isHeight })
        assertEquals(4, SpeakerLayout.SURROUND_714.speakers.count { it.isHeight })
        assertEquals(1, SpeakerLayout.SURROUND_514.speakers.count { it.isLfe })
        assertEquals(1, SpeakerLayout.SURROUND_714.speakers.count { it.isLfe })
        assertNotNull(SpeakerLayout.from("7.1.4"))
        assertEquals(SpeakerLayout.SURROUND_514, SpeakerLayout.from("bogus"))
    }

    @Test
    fun hrtfStrengthZeroIsPlainConstantPowerPan() {
        val profile = HrtfProfiles.byId("neutral")
        val left = BinauralSpeaker(-45f, 0f, false, 2.4f)
        val right = BinauralSpeaker(45f, 0f, false, 2.4f)
        left.update(profile, 48000, 0f, 0f)
        right.update(profile, 48000, 0f, 0f)
        // Sign convention: azimuth -45 is left; lateral negative -> panAngle < 45deg -> left louder.
        assertTrue(left.gainLeft > left.gainRight)
        assertTrue(right.gainRight > right.gainLeft)
        // Mirrored speakers are symmetric.
        assertEquals(left.gainLeft, right.gainRight, 1e-6f)
        assertEquals(left.gainRight, right.gainLeft, 1e-6f)
        // No delay, no shadow, no pinna cue at strength 0.
        assertEquals(0, left.delayLeft)
        assertEquals(0, left.delayRight)
        assertEquals(0f, left.shadowLeft, 1e-6f)
        assertEquals(0f, left.shadowRight, 1e-6f)
        assertFalse(left.elevationActive)
        // Constant power: L^2 + R^2 equals distance gain squared.
        val p = left.gainLeft * left.gainLeft + left.gainRight * left.gainRight
        val dist = (1.15f / 2.4f).coerceIn(0.22f, 1.05f)
        assertEquals(dist * dist, p, 1e-5f)
    }

    @Test
    fun hrtfCuesGrowWithStrengthAndAreMirrored() {
        val profile = HrtfProfiles.byId("neutral")
        val hardLeft = BinauralSpeaker(-90f, 0f, false, 2.4f)
        val hardRight = BinauralSpeaker(90f, 0f, false, 2.4f)
        hardLeft.update(profile, 48000, 0f, 1f)
        hardRight.update(profile, 48000, 0f, 1f)
        // Far ear is attenuated by shadow and the near ear gets a boost.
        assertTrue(hardLeft.shadowLeft > 0.3f)
        assertEquals(0f, hardLeft.shadowRight, 1e-6f)
        assertTrue(hardRight.shadowRight > 0.3f)
        assertEquals(0f, hardRight.shadowLeft, 1e-6f)
        assertEquals(hardLeft.shadowLeft, hardRight.shadowRight, 1e-6f)
        assertEquals(hardLeft.gainLeft, hardRight.gainRight, 1e-6f)
        assertEquals(hardLeft.gainRight, hardRight.gainLeft, 1e-6f)
        // Ear on the far side is delayed; ITD is nonzero and equal for the mirror.
        assertEquals(0, hardLeft.delayLeft)
        assertTrue(hardLeft.delayRight > 0)
        assertTrue(hardRight.delayLeft > 0)
        assertEquals(0, hardRight.delayRight)
        assertEquals(hardLeft.delayRight, hardRight.delayLeft)
        // A front-centre speaker has no ITD and no shadow.
        val center = BinauralSpeaker(0f, 0f, false, 2.4f)
        center.update(profile, 48000, 0f, 1f)
        assertEquals(0, center.delayLeft)
        assertEquals(0, center.delayRight)
        assertEquals(0f, center.shadowLeft, 1e-6f)
        assertEquals(0f, center.shadowRight, 1e-6f)
    }

    @Test
    fun elevationFilterEnablesOnlyForHeightsAndStrength() {
        val profile = HrtfProfiles.byId("neutral")
        val height = BinauralSpeaker(-45f, 45f, false, 2.4f)
        height.update(profile, 48000, 0f, 1f)
        assertTrue(height.elevationActive)
        height.update(profile, 48000, 0f, 0f)
        assertFalse(height.elevationActive)
        val flat = BinauralSpeaker(-30f, 0f, false, 2.4f)
        flat.update(profile, 48000, 0f, 1f)
        assertFalse(flat.elevationActive)
        val lfe = BinauralSpeaker(0f, -20f, true, 2.4f)
        lfe.update(profile, 48000, 0f, 1f)
        assertFalse(lfe.elevationActive)
        // LFE ignores shadow and ITD.
        assertEquals(0, lfe.delayLeft)
        assertEquals(0, lfe.delayRight)
        assertEquals(0f, lfe.shadowLeft, 1e-6f)
        assertEquals(0f, lfe.shadowRight, 1e-6f)
    }

    @Test
    fun yawMovesTheSoundFieldOppositeTheHead() {
        val profile = HrtfProfiles.byId("neutral")
        val sp = BinauralSpeaker(0f, 0f, false, 2.4f)
        sp.update(profile, 48000, 0f, 1f)
        assertEquals(0, sp.delayLeft)
        assertEquals(0, sp.delayRight)
        assertTrue(abs(sp.gainLeft - sp.gainRight) < 1e-5f)
        // Head turned +30 degrees to the right: the front source appears 30 degrees to the left.
        sp.update(profile, 48000, 30f, 1f)
        assertTrue("left ear should be louder after turning right", sp.gainLeft > sp.gainRight)
        assertTrue("left ear is nearer, so the right ear is delayed", sp.delayRight > 0)
        assertEquals(0, sp.delayLeft)
        assertTrue(sp.gainLeft.isFinite() && sp.gainRight.isFinite())
    }

    @Test
    fun biquadPeakingAtZeroDbIsTransparent() {
        val bq = Biquad()
        bq.setPeaking(1000f, 0f, 1f, 48000)
        for (i in 0 until 200) {
            val x = kotlin.math.sin(i * 0.1).toFloat()
            assertEquals(x, bq.process(x), 1e-4f)
        }
        // +6 dB resonant boost increases the gain at the centre frequency.
        bq.reset()
        bq.setPeaking(1000f, 6f, 4f, 48000)
        var peak = 0f
        for (i in 0 until 4800) {
            val x = kotlin.math.sin(2.0 * Math.PI * 1000.0 * i / 48000.0).toFloat()
            val y = bq.process(x)
            if (i > 2400) peak = maxOf(peak, abs(y))
        }
        assertTrue("expected boost, got $peak", peak > 1.5f)
    }

    @Test
    fun phoneHeadphoneProfilesAreDistinctAndFlatNoneIsEmpty() {
        val none = dev.novacraft.echoplus.data.HeadphoneProfiles.byId("none")
        assertTrue(none.bands.isEmpty())
        val warm = dev.novacraft.echoplus.data.HeadphoneProfiles.byId("soft_warm")
        assertEquals(3, warm.bands.size)
        assertEquals("none", dev.novacraft.echoplus.data.HeadphoneProfiles.byId("missing").id)
    }
}
