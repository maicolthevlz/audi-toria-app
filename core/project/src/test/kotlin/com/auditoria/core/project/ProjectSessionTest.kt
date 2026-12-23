package com.auditoria.core.project

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@OptIn(ExperimentalCoroutinesApi::class)
class ProjectSessionTest {

    private class FakeStore : ProjectStore {
        val saved = mutableListOf<ProjectDocument>()
        var failNext = false
        override fun list() = ProjectListing.EMPTY
        override fun load(id: ProjectId): LoadResult = LoadResult.NotFound
        override fun save(document: ProjectDocument) {
            if (failNext) {
                failNext = false
                throw ProjectStoreException("disco lleno")
            }
            saved += document
        }
        override fun delete(id: ProjectId) = Unit
        override fun exists(id: ProjectId) = saved.any { it.id == id }
        override fun lastOpenedProject(): ProjectId? = null
        override fun setLastOpenedProject(id: ProjectId?) = Unit
    }

    private val lifecycle = ProjectLifecycle(appVersion = "t", clock = { 0L })

    private fun TestScope.session(store: FakeStore) = ProjectSession(
        initial = lifecycle.create(ProjectType.VIDEO, "S"),
        store = store,
        lifecycle = lifecycle,
        scope = this,
        ioDispatcher = StandardTestDispatcher(testScheduler),
        autosaveDelayMs = 1_000,
    )

    @Test
    fun autosaveIsDebounced() = runTest {
        val store = FakeStore()
        val session = session(store)

        session.rename("A")
        advanceTimeBy(500)
        session.rename("B")
        advanceTimeBy(500)
        session.rename("C")
        assertTrue(store.saved.isEmpty())
        assertEquals(SaveState.Pending, session.saveState.value)

        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(listOf("C"), store.saved.map { it.header.name })
        assertEquals(SaveState.Saved(3), session.saveState.value)
        assertFalse(session.hasUnsavedChanges)
    }

    @Test
    fun flushSavesImmediately() = runTest {
        val store = FakeStore()
        val session = session(store)
        session.rename("Ahora")
        session.flush()
        assertEquals(1, store.saved.size)
        // Sin cambios nuevos, flush no reescribe.
        session.flush()
        assertEquals(1, store.saved.size)
    }

    @Test
    fun failedSaveIsReportedAndRetried() = runTest {
        val store = FakeStore().apply { failNext = true }
        val session = session(store)
        session.rename("X")
        session.flush()
        assertTrue(session.saveState.value is SaveState.Failed)
        assertTrue(session.hasUnsavedChanges)

        session.flush()
        assertEquals(SaveState.Saved(1), session.saveState.value)
    }

    @Test
    fun noopEditDoesNotDirty() = runTest {
        val store = FakeStore()
        val session = session(store)
        assertFalse(session.edit { it })
        assertFalse(session.hasUnsavedChanges)
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidEditIsRejected() = runTest {
        val session = session(FakeStore())
        session.edit { it.copy(content = AudioContent()) }
    }

    @Test
    fun unexpectedStoreErrorIsReportedInsteadOfCrashing() = runTest {
        val store = object : ProjectStore by FakeStore() {
            override fun save(document: ProjectDocument) = throw IllegalStateException("almacén roto")
        }
        val session = ProjectSession(
            initial = lifecycle.create(ProjectType.VIDEO, "S"),
            store = store,
            lifecycle = lifecycle,
            scope = this,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            autosaveDelayMs = 1_000,
        )

        session.rename("Y")
        advanceTimeBy(1_001)
        runCurrent()

        // Antes, la excepción escapaba del autosave (cierre de la app) y el estado se quedaba en Saving.
        val state = session.saveState.value
        assertTrue("estado: $state", state is SaveState.Failed)
        assertTrue(session.hasUnsavedChanges)
    }

    /**
     * Regresión: onStop llama a `runBlocking { flush() }` en el hilo principal. Si en ese momento
     * un autosave lanzado en el hilo principal estaba guardando, necesitaba volver a ese hilo para
     * soltar el mutex, y el hilo estaba bloqueado esperando ese mismo mutex: la app se congelaba (ANR).
     */
    @Test(timeout = 20_000)
    fun blockingFlushOnMainThreadDoesNotDeadlockWithRunningAutosave() {
        val mainExecutor = Executors.newSingleThreadExecutor { Thread(it, "fake-main").apply { isDaemon = true } }
        val main = mainExecutor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + main)
        val saveStarted = CountDownLatch(1)
        val releaseSave = CountDownLatch(1)
        val saved = java.util.Collections.synchronizedList(mutableListOf<String>())

        val store = object : ProjectStore by FakeStore() {
            override fun save(document: ProjectDocument) {
                if (saved.isEmpty()) {
                    saveStarted.countDown()
                    releaseSave.await(10, TimeUnit.SECONDS)
                }
                saved += document.header.name
            }
        }
        try {
            val session = ProjectSession(
                initial = lifecycle.create(ProjectType.VIDEO, "S"),
                store = store,
                lifecycle = lifecycle,
                scope = scope,
                ioDispatcher = Dispatchers.IO,
                autosaveDelayMs = 0,
            )

            mainExecutor.submit { session.rename("Primero") }.get()
            assertTrue("el autosave no empezó", saveStarted.await(5, TimeUnit.SECONDS))
            session.rename("Segundo")

            // El hilo principal entra en onStop mientras el autosave sigue escribiendo.
            val stop = mainExecutor.submit { runBlocking { session.flush() } }
            releaseSave.countDown()

            try {
                stop.get(5, TimeUnit.SECONDS)
            } catch (e: TimeoutException) {
                throw AssertionError("flush bloqueante en el hilo principal se quedó colgado (ANR)")
            }
            assertEquals(listOf("Primero", "Segundo"), saved.toList())
            assertFalse(session.hasUnsavedChanges)
        } finally {
            releaseSave.countDown()
            scope.cancel()
            mainExecutor.shutdownNow()
        }
    }
}
