package com.watchtv.data

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StartupCoordinatorTest {
    private val home = Home(banners = listOf(Movie("1", "首屏影片")))
    private fun coordinator(
        dispatcher: CoroutineDispatcher,
        check: suspend () -> Unit = {},
        load: suspend () -> Home = { home },
        categories: suspend () -> List<Category> = { listOf(Category("2", "电影")) },
        keywords: suspend () -> List<String> = { listOf("测试") },
        warm: suspend (Home) -> Unit = {},
        library: suspend (String) -> MoviePage = { MoviePage(movies = listOf(Movie("2", "片库影片"))) },
    ) = StartupCoordinator(check, load, categories, keywords, warm, library, dispatcher)

    @Test fun homeIsPublishedBeforeCatalogAndLocalWarmupFinish() = runTest {
        val homeGate = CompletableDeferred<Unit>()
        val categoryGate = CompletableDeferred<Unit>()
        val warmGate = CompletableDeferred<Unit>()
        var homeStarted = false
        var categoriesStarted = false
        var published: Home? = null
        val stages = mutableListOf<StartupStage>()
        val loader = coordinator(StandardTestDispatcher(testScheduler),
            load = { homeStarted = true; homeGate.await(); home },
            categories = { categoriesStarted = true; categoryGate.await(); listOf(Category("2", "电影")) },
            warm = { warmGate.await() })
        val pending = async { loader.load(onHomeReady = { published = it }, onStage = stages::add) }
        runCurrent()
        assertTrue(homeStarted && categoriesStarted)
        homeGate.complete(Unit)
        runCurrent()
        assertEquals(home, published)
        assertFalse(pending.isCompleted)
        categoryGate.complete(Unit)
        runCurrent()
        assertEquals(StartupStage.WARMING, stages.last())
        assertFalse(pending.isCompleted)
        warmGate.complete(Unit)
        advanceUntilIdle()
        val result = pending.await()
        assertEquals(home, result.home)
        assertEquals("2", result.categories.single().id)
        assertEquals("片库影片", result.initialLibrary!!.movies.single().name)
    }

    @Test fun slowOptionalResourcesHaveBoundedWaitAndDoNotBlockHomeForever() = runTest {
        var readyAt: Long? = null
        val loader = coordinator(StandardTestDispatcher(testScheduler),
            categories = { delay(30_000); emptyList() }, keywords = { delay(30_000); emptyList() },
            warm = { delay(30_000) })
        val pending = async { loader.load(onHomeReady = { readyAt = currentTime }, onStage = {}) }
        advanceUntilIdle()
        val result = pending.await()
        assertEquals(home, result.home)
        assertEquals(0L, readyAt)
        assertTrue(result.categories.isEmpty())
        assertNotNull(result.categoryError)
        assertTrue(result.hotKeywords.isEmpty())
        assertTrue(currentTime <= 6_200)
    }

    @Test fun temporaryConnectionFailureRetriesButAuthenticationDoesNot() = runTest {
        var attempts = 0
        val dispatcher = StandardTestDispatcher(testScheduler)
        coordinator(dispatcher, check = { if (++attempts == 1) throw IOException("临时断线") }).load(onStage = {})
        assertEquals(2, attempts)
        attempts = 0
        val failure = runCatching {
            coordinator(dispatcher, check = { attempts++; throw ApiException(403, "无权访问") }).load(onStage = {})
        }.exceptionOrNull()
        assertTrue(failure is ApiException)
        assertEquals(1, attempts)
    }

    @Test fun maintenanceIsNotRetriedOrReportedAsSuccessfulBootstrap() = runTest {
        var attempts = 0
        val failure = runCatching {
            coordinator(StandardTestDispatcher(testScheduler), check = { attempts++; throw SiteUnavailableException("维护中") }).load(onStage = {})
        }.exceptionOrNull()
        assertEquals("维护中", failure?.message)
        assertEquals(1, attempts)
    }

    @Test fun requiredHomeTimeoutBecomesVisibleFailureRatherThanCancellation() = runTest {
        val loader = coordinator(StandardTestDispatcher(testScheduler), load = { awaitCancellation() })
        val pending = async { runCatching { loader.load(onStage = {}) } }
        advanceUntilIdle()
        val failure = pending.await().exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals("首页加载超时，请重试或检查软件源", failure?.message)
    }

    @Test fun cancellingBootstrapCannotProceedIntoHomeOrWarmup() = runTest {
        var warmed = false
        val loader = coordinator(StandardTestDispatcher(testScheduler), load = { awaitCancellation() }, warm = { warmed = true })
        val pending = async { loader.load(onStage = {}) }
        runCurrent()
        pending.cancelAndJoin()
        assertTrue(pending.isCancelled)
        assertFalse(warmed)
    }

    @Test fun validatedNewSourceDoesNotProbeAgainAndLibraryWarmupIsBounded() = runTest {
        var probes = 0
        val loader = coordinator(StandardTestDispatcher(testScheduler), check = { probes++ }, library = { delay(30_000); MoviePage() })
        val pending = async { loader.load(checkConnection = false, onStage = {}) }
        advanceUntilIdle()
        assertEquals(0, probes)
        assertNull(pending.await().initialLibrary)
        assertTrue(currentTime <= 1_500)
    }
}
