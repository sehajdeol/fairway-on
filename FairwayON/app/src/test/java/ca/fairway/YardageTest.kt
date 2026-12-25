package ca.fairway

import org.junit.Assert.assertEquals
import org.junit.Test

class YardageTest {
    @Test fun sameCoordinateIsZeroYards() {
        assertEquals(0.0, distanceYards(43.0, -79.0, 43.0, -79.0), 0.0)
    }

    @Test fun oneDegreeLatitudeIsAboutSixtyNineMiles() {
        val yards = distanceYards(0.0, 0.0, 1.0, 0.0)
        assertEquals(69.0 * 1760.0, yards, 150.0)
    }

    @Test fun distanceIsSymmetric() {
        assertEquals(
            distanceYards(43.6532, -79.3832, 43.7000, -79.4000),
            distanceYards(43.7000, -79.4000, 43.6532, -79.3832),
            0.0
        )
    }
}
