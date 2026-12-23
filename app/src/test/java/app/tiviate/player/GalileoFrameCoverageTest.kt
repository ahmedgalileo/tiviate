package app.tiviate.player

import org.junit.Assert.assertTrue
import org.junit.Test

class GalileoFrameCoverageTest {
    @Test fun completeContinuousFramesAreSampledAtLeastFourTimesPerSecond() {
        val coverage = GalileoFrameCoverage(2_000_000L)
        val times = mutableListOf<Long>()
        for (pts in 0L until 2_000_000L step 40_000L) {
            if (coverage.needsSample(pts)) { coverage.sampled(pts); times += pts }
        }
        coverage.complete()
        assertTrue(times.size >= 8)
        assertTrue(times.zipWithNext().all { (a, b) -> b - a <= 250_000 })
    }

    @Test(expected = java.io.IOException::class) fun missingFrameGapFailsClosed() {
        val coverage = GalileoFrameCoverage(2_000_000L)
        coverage.needsSample(0); coverage.sampled(0)
        coverage.needsSample(300_000)
    }

    @Test(expected = java.io.IOException::class) fun missingTailFailsClosed() {
        val coverage = GalileoFrameCoverage(2_000_000L)
        for (pts in 0L until 800_000L step 40_000L) if (coverage.needsSample(pts)) coverage.sampled(pts)
        coverage.complete()
    }

    @Test(expected = java.io.IOException::class) fun outOfOrderFrameFailsClosed() {
        val coverage = GalileoFrameCoverage(2_000_000L)
        coverage.needsSample(100_000); coverage.sampled(100_000)
        coverage.needsSample(90_000)
    }
}
