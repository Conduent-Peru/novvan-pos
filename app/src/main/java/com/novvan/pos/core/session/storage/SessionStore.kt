package com.novvan.pos.core.session.storage

interface SessionStore {
    /** Returns null only when no durable session exists; corruption must throw. */
    suspend fun load(): SessionRecord?

    /** Completes only after the new record has been durably persisted. */
    suspend fun save(record: SessionRecord)

    /** Clears a session after the repository has resolved its durable state. */
    suspend fun clear()
}

/** A deliberately fixed public message, without driver, file, token, or key details. */
class SessionStorageException : Exception(
    "No se pudo acceder a la sesión guardada de forma segura. Conserva los datos y contacta a soporte.",
)
