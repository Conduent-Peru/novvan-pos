package com.novvan.pos.core.network

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun exportConnectionDiagnostics(context: Context, diagnostics: ConnectionDiagnostics): String =
    withContext(Dispatchers.IO) {
        val name = "NovvanPOS-reconexion-${Instant.now().toString().replace(':', '-')}.tsv"
        val path = "${Environment.DIRECTORY_DOWNLOADS}/NovvanPOS"
        val data = diagnostics.snapshot()
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/tab-separated-values")
            put(MediaStore.Downloads.RELATIVE_PATH, path)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("No se pudo crear el archivo.")
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("No se pudo escribir el archivo.")
            output.use { it.write(data.toByteArray(Charsets.UTF_8)) }
            val published = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            if (resolver.update(uri, published, null, null) != 1) throw IOException("No se pudo publicar el archivo.")
        } catch (failure: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw failure
        }
        "$path/$name"
    }
