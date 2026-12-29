package com.telezoom.camera.moon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.math.abs

class LunarEphemerisTest {

    @Test
    fun knownFullMoonDateReportsNear100PercentIllumination() {
        // Known Full Moon: 2024-01-25T17:54:00Z
        val epoch = Instant.parse("2024-01-25T17:54:00Z").toEpochMilli()
        val snap = LunarEphemeris.compute(epoch, latitudeDeg = 28.61, longitudeDeg = 77.21)
        assertTrue("Expected illumination > 0.97, got ${snap.illuminationFraction}", snap.illuminationFraction > 0.97)
        assertEquals("Full Moon", snap.phaseName)
        assertTrue(snap.distanceKm in 350_000.0..410_000.0)
        assertTrue(snap.angularDiameterArcmin in 28.5..34.0)
    }

    @Test
    fun knownNewMoonDateReportsNearZeroIllumination() {
        // Known New Moon (Total Solar Eclipse): 2024-04-08T18:21:00Z
        val epoch = Instant.parse("2024-04-08T18:21:00Z").toEpochMilli()
        val snap = LunarEphemeris.compute(epoch, latitudeDeg = 28.61, longitudeDeg = 77.21)
        assertTrue("Expected illumination < 0.03, got ${snap.illuminationFraction}", snap.illuminationFraction < 0.03)
        assertEquals("New Moon", snap.phaseName)
    }

    @Test
    fun firstQuarterAndLastQuarterHaveCorrectWaxingState() {
        // First Quarter: 2024-04-15T19:13:00Z
        val q1 = LunarEphemeris.compute(
            Instant.parse("2024-04-15T19:13:00Z").toEpochMilli(),
            latitudeDeg = 28.61,
            longitudeDeg = 77.21
        )
        assertTrue("Expected Q1 illumination 0.42..0.58, got ${q1.illuminationFraction}", q1.illuminationFraction in 0.42..0.58)
        assertTrue(q1.isWaxing)

        // Last Quarter: 2024-05-01T11:27:00Z
        val q3 = LunarEphemeris.compute(
            Instant.parse("2024-05-01T11:27:00Z").toEpochMilli(),
            latitudeDeg = 28.61,
            longitudeDeg = 77.21
        )
        assertTrue("Expected Q3 illumination 0.42..0.58, got ${q3.illuminationFraction}", q3.illuminationFraction in 0.42..0.58)
        assertFalse(q3.isWaxing)
    }

    @Test
    fun observerHemisphereChangesApparentBrightLimbOrientation() {
        val epoch = Instant.parse("2024-04-15T20:00:00Z").toEpochMilli()
        val north = LunarEphemeris.compute(epoch, latitudeDeg = 45.0, longitudeDeg = 0.0)
        val south = LunarEphemeris.compute(epoch, latitudeDeg = -45.0, longitudeDeg = 0.0)
        val diffDeg = abs(Math.toDegrees(north.brightLimbScreenAngleRad - south.brightLimbScreenAngleRad))
        assertTrue("Expected noticeable limb tilt flip across hemispheres, got $diffDeg deg", diffDeg > 45.0)
    }

    @Test
    fun azimuthAndSeparationHelpersWorkCorrectly() {
        assertEquals(0.0, LunarEphemeris.angularSeparationDeg(30.0, 120.0, 30.0, 120.0), 0.01)
        assertEquals(20.0, LunarEphemeris.angularSeparationDeg(10.0, 0.0, 30.0, 0.0), 0.01)
        assertEquals(20.0, LunarEphemeris.signedAzimuthDeltaDeg(350.0, 10.0), 0.01)
        assertEquals(-20.0, LunarEphemeris.signedAzimuthDeltaDeg(10.0, 350.0), 0.01)
        assertEquals("NE", LunarEphemeris.compassLabel(45.0))
        assertEquals("W", LunarEphemeris.compassLabel(270.0))
    }
}
