package com.novvan.pos.core.network

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class PosEndpointSettingsTest {
    @Test fun productionIsTheDefaultAndExplicitChoicesAndLegacyServicesArePreserved() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(target.cacheDir.toPath(), "endpoint-settings-").toFile()
        val context = object : ContextWrapper(target) {
            override fun getNoBackupFilesDir() = directory
            override fun getSharedPreferences(name: String?, mode: Int) =
                target.getSharedPreferences(directory.name, mode)
        }
        try {
            val fresh = PosEndpointSettings(context)
            val production = fresh.endpoint(PosEnvironment.PRODUCTION)
            val testing = fresh.endpoint(PosEnvironment.TESTING)
            assumeTrue(production != null && testing != null)
            assertEquals(PosEnvironment.PRODUCTION, fresh.currentEnvironment)
            assertEquals(directory, fresh.storageDirectory(directory, checkNotNull(production)))
            assertNotEquals(directory, fresh.storageDirectory(directory, checkNotNull(testing)))
            assertTrue(fresh.save(testing))
            assertEquals(PosEnvironment.TESTING, PosEndpointSettings(context).currentEnvironment)

            target.deleteSharedPreferences(directory.name)
            val testingDirectory = fresh.storageDirectory(directory, testing)
            assertTrue(testingDirectory.mkdirs())
            assertTrue(testingDirectory.resolve("terminal-session-v1.enc").createNewFile())
            val legacyTesting = PosEndpointSettings(context)
            assertEquals(PosEnvironment.TESTING, legacyTesting.currentEnvironment)

            target.deleteSharedPreferences(directory.name)
            assertTrue(directory.resolve("terminal-session-v1.enc").createNewFile())
            val upgraded = PosEndpointSettings(context)
            assertEquals(PosEnvironment.PRODUCTION, upgraded.currentEnvironment)
            assertTrue(upgraded.save(testing))
            assertEquals(PosEnvironment.TESTING, PosEndpointSettings(context).currentEnvironment)
        } finally {
            target.deleteSharedPreferences(directory.name)
            directory.deleteRecursively()
        }
    }
}
