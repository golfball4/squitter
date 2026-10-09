package app.squitter

import app.squitter.data.AircraftRepository
import app.squitter.data.SavedCamera
import app.squitter.data.photo.AircraftPhoto
import app.squitter.data.photo.AircraftPhotoSource
import app.squitter.data.source.AdsbSource
import app.squitter.domain.Aircraft
import app.squitter.domain.PositionSource
import app.squitter.ui.SquitterViewModel
import app.squitter.ui.Viewport
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private class FakeSource(
        override val id: String,
        private val clock: () -> Long,
        var fail: Boolean = false,
        override val minRequestIntervalMs: Long = 1_000,
    ) : AdsbSource {
        override val displayName = id
        override val attribution = "data $id"
        override val maxRadiusNm = 250
        val requestTimes = mutableListOf<Long>()
        val radii = mutableListOf<Int>()
        var area: List<Aircraft> = listOf(ac("aaaaaa", "BAW1"), ac("bbbbbb", "RCH123", squawk = "7700"))
        var elsewhere: List<Aircraft> = listOf(ac("cccccc", "DLH4"))

        override suspend fun aircraftNear(lat: Double, lon: Double, radiusNm: Int): List<Aircraft> {
            requestTimes += clock()
            radii += radiusNm
            if (fail) throw IOException("down")
            return area
        }
        override suspend fun byHex(hex: String) = (area + elsewhere).filter { it.hex == hex }
        override suspend fun byCallsign(callsign: String) = (area + elsewhere).filter { it.callsign == callsign }
        override suspend fun byRegistration(registration: String) = emptyList<Aircraft>()
    }

    private fun TestScope.setup(vararg ids: String): Pair<SquitterViewModel, List<FakeSource>> {
        val clock = { testScheduler.currentTime }
        val sources = ids.map { FakeSource(it, clock) }
        val vm = SquitterViewModel(AircraftRepository(sources, clock), NoPhotos, SavedCamera(0.0, 0.0, 8.0), {}, clock)
        vms += vm
        return vm to sources
    }

    @Test
    fun pollsOnlyWhileForegroundAndRespectsInterval() = runVmTest {
        val (vm, sources) = setup("a")
        val src = sources[0]
        vm.onViewportChanged(Viewport(51.0, 0.0, 40.0, 8.0), settled = true)
        runCurrent()
        assertTrue(src.requestTimes.isEmpty())

        vm.onForegroundChanged(true)
        runCurrent()
        assertEquals(1, src.requestTimes.size)
        assertEquals(44, src.radii.single())
        assertEquals(2, vm.state.value.aircraft.size)
        assertEquals(1, vm.state.value.emergencies.size)

        // Rapid panning must not exceed the source's rate limit.
        repeat(20) { i ->
            vm.onViewportChanged(Viewport(51.0 + i, 0.0, 40.0, 8.0), settled = false)
            advanceTimeBy(100)
        }
        advanceTimeBy(10_000)
        src.requestTimes.zipWithNext().forEach { (a, b) -> assertTrue("too fast: $a -> $b", b - a >= 1_000) }

        vm.onForegroundChanged(false)
        runCurrent()
        val count = src.requestTimes.size
        advanceTimeBy(30_000)
        assertEquals(count, src.requestTimes.size)
        vm.viewModelScopeCancel()
    }

    @Test
    fun fallsBackToSecondSource() = runVmTest {
        val (vm, sources) = setup("primary", "fallback")
        sources[0].fail = true
        vm.onViewportChanged(Viewport(51.0, 0.0, 40.0, 8.0), settled = true)
        vm.onForegroundChanged(true)
        runCurrent()
        advanceTimeBy(1)
        assertEquals("fallback", vm.state.value.status.sourceName)
        assertNull(vm.state.value.status.error)
        vm.viewModelScopeCancel()
    }

    @Test
    fun searchFindsLocalAndRemoteAndSelectionFollows() = runVmTest {
        val (vm, _) = setup("a")
        vm.onViewportChanged(Viewport(51.0, 0.0, 40.0, 8.0), settled = true)
        vm.onForegroundChanged(true)
        runCurrent()

        vm.onSearchActiveChanged(true)
        vm.onSearchQueryChanged("rch")
        assertEquals(listOf("bbbbbb"), vm.state.value.search.results.map { it.hex })

        vm.onSearchQueryChanged("DLH4")
        // Debounce plus throttled callsign + registration lookups.
        advanceTimeBy(5_000)
        val remote = vm.state.value.search.results.single()
        assertEquals("cccccc", remote.hex)

        vm.onSearchResultChosen(remote)
        val s = vm.state.value
        assertEquals("cccccc", s.selectedHex)
        assertNotNull(s.selected)
        assertTrue(s.following)
        assertTrue(!s.search.active)

        // Panning away stops following; deselecting clears everything.
        vm.setFollowing(false)
        assertTrue(!vm.state.value.following)
        vm.select(null)
        assertNull(vm.state.value.selected)
        vm.viewModelScopeCancel()
    }

    private fun SquitterViewModel.viewModelScopeCancel() = onForegroundChanged(false)

    /** Stops the endless poll loop even when an assertion fails, so runTest can finish. */
    private fun runVmTest(body: suspend TestScope.() -> Unit) = runTest(dispatcher) {
        try {
            body()
        } finally {
            vms.forEach { it.onForegroundChanged(false) }
            runCurrent()
        }
    }

    private val vms = mutableListOf<SquitterViewModel>()

    private object NoPhotos : AircraftPhotoSource {
        override suspend fun photoFor(hex: String, registration: String?): AircraftPhoto? = null
    }

    companion object {
        fun ac(hex: String, callsign: String, squawk: String? = null) = Aircraft(
            hex = hex, callsign = callsign, registration = null, typeCode = "A320", typeDescription = null,
            operator = null, lat = 51.0, lon = 0.0, altitudeFt = 30_000, onGround = false, groundSpeedKt = 400.0,
            trackDeg = 90.0, verticalRateFpm = 0, squawk = squawk, emergencyStatus = null, category = "A3",
            source = PositionSource.ADSB, isMilitary = false, isInteresting = false, isPia = false,
            isLadd = false, positionTimeMillis = 0,
        )
    }
}
