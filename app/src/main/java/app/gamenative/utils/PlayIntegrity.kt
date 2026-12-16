package app.gamenative.utils

/** GameNative's servers only serve its own builds, and PukeyDS never calls them, so there is no token to ask for. */
object PlayIntegrity {
    val signingCertSha256: String? = null

    @Suppress("UNUSED_PARAMETER", "RedundantSuspendModifier")
    suspend fun requestToken(requestBodyBytes: ByteArray): String? = null
}
