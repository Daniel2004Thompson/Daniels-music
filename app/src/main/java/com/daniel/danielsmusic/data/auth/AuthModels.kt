package com.daniel.danielsmusic.data.auth

data class AuthUser(
    val id: String,
    val name: String,
    val email: String,
    val emailVerified: Boolean,
)

data class StoredAuthSession(
    val user: AuthUser,
    val cookies: Map<String, String>,
)

data class SignUpOutcome(
    val user: AuthUser,
    val signedIn: Boolean,
)

data class VerifyEmailOutcome(
    val user: AuthUser,
    val signedIn: Boolean,
)

enum class OtpType(val apiValue: String) {
    EMAIL_VERIFICATION("email-verification"),
    SIGN_IN("sign-in"),
    FORGET_PASSWORD("forget-password"),
}

/**
 * Error raised by the Managed Better Auth HTTP client. [code] is the machine-readable
 * Better Auth error code when the server supplied one.
 */
class AuthException(
    val code: String?,
    override val message: String,
    val isNetwork: Boolean = false,
    val httpStatus: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause)
