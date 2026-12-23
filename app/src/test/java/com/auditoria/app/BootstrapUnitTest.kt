package com.auditoria.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Verificación trivial de que la infraestructura de tests unitarios JVM funciona. */
class BootstrapUnitTest {

    @Test
    fun appName_isAuditoria() {
        assertEquals("Audi-toria", APP_NAME)
    }

    companion object {
        const val APP_NAME = "Audi-toria"
    }
}