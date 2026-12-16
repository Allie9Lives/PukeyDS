package com.posthog

/** Takes the place of the tracking library GameNative uses. Nothing is recorded or sent. */
@Suppress("UNUSED_PARAMETER")
object PostHog {
    fun capture(event: String, distinctId: String? = null, properties: Map<String, Any>? = null) = Unit
    fun register(key: String, value: Any) = Unit
}
