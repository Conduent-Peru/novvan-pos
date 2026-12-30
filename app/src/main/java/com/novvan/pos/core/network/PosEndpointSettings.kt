package com.novvan.pos.core.network

import android.content.Context
import android.security.NetworkSecurityPolicy
import com.novvan.pos.BuildConfig
import com.novvan.pos.core.session.storage.AndroidEncryptedSessionStore
import java.io.File
import java.security.MessageDigest

internal enum class PosEnvironment(val label: String) {
    PRODUCTION("Producción"), TESTING("Testing"),
}

internal class PosEndpointSettings(context: Context) {
    private val preferences = context.getSharedPreferences("pos_endpoint", Context.MODE_PRIVATE)
    private val productionUrl = configuredUrl(BuildConfig.POS_BASE_URL)
    private val testingUrl = configuredUrl(BuildConfig.POS_TESTING_BASE_URL)?.takeUnless { it == productionUrl }
    private val initialUrl: String by lazy {
        val root = context.noBackupFilesDir
        val legacyProduction = productionUrl != null && runCatching {
            AndroidEncryptedSessionStore.hasStoredArtifacts(root)
        }.getOrDefault(true)
        // Existing installations may have opened a Testing service under the
        // old implicit default without ever saving an environment preference.
        val legacyTesting = testingUrl?.let { url ->
            val directory = storageDirectory(root, url)
            directory.isDirectory && runCatching {
                AndroidEncryptedSessionStore.hasStoredArtifacts(directory)
            }.getOrDefault(true)
        } == true
        when {
            legacyProduction -> checkNotNull(productionUrl).also { save(it) }
            legacyTesting -> checkNotNull(testingUrl).also { save(it) }
            else -> (productionUrl ?: testingUrl).orEmpty()
        }
    }
    val currentUrl: String get() = preferences.getString("base_url", null) ?: initialUrl
    val currentEnvironment: PosEnvironment?
        get() = PosEnvironment.entries.firstOrNull { endpoint(it) == currentUrl }

    fun endpoint(environment: PosEnvironment): String? = when (environment) {
        PosEnvironment.PRODUCTION -> productionUrl
        PosEnvironment.TESTING -> testingUrl
    }

    private fun configuredUrl(value: String): String? = runCatching {
        val url = normalizePosBaseUrl(value)
        require(url.isHttps || NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(url.host))
        url.toString()
    }.getOrNull()

    fun save(url: String): Boolean {
        val previous = preferences.getString("base_url", null)
        val saved = preferences.edit().putString("base_url", url).commit()
        if (!saved) preferences.edit().putString("base_url", previous).apply()
        return saved
    }

    fun storageDirectory(root: File, url: String): File {
        // Preserve the encrypted files already installed with the compiled endpoint.
        if (url == productionUrl || url.isEmpty()) return root
        val key = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return root.resolve("pos-endpoints").resolve(key)
    }
}
