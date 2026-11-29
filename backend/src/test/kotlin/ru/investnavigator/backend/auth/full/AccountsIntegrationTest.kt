package ru.investnavigator.backend.auth.full

import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AccountsIntegrationTest {
    @Test
    fun registrationSmtpFailureAndResendVerificationWithUniformAcceptedResponse() = AccountsTestServer().use { app ->
        val email = "learner@example.test"
        app.smtp.failNextDelivery()
        val requestId = "A45F9199-69BC-42E7-B1A3-20ED5DB54DFD"
        val registered = app.request(
            "auth/register", "POST", """{"email":"Learner@example.test","password":"initial-complex-password"}""",
            requestId = requestId,
        )
        assertEquals(202, registered.status)
        assertEquals("", registered.body)
        assertEquals(requestId, registered.requestId)
        val first = app.smtp.next()
        assertTrue(first.rejected)
        assertEquals(email, first.recipient)
        assertTrue(first.lines.any { it == "Subject: Confirm your InvestNavigator email" })
        app.request("me", requestId = requestId).also {
            assertEquals(requestId, it.requestId)
            it.assertError(401, "unauthorized")
        }
        app.login(email).assertError(401, "unauthorized")
        app.login("unknown@example.test").assertError(401, "unauthorized")

        val unknown = app.request("auth/resend-verification", "POST", """{"email":"unknown@example.test"}""")
        val retried = app.request("auth/resend-verification", "POST", """{"email":"$email"}""")
        assertEquals(202, retried.status)
        assertEquals(unknown.status, retried.status)
        assertEquals(unknown.body, retried.body)
        val verification = app.smtp.next()
        assertFalse(verification.rejected)
        assertTrue(first.token != verification.token)
        app.db.connection.use { db ->
            db.query(
                """
                SELECT o.password_hash, o.token_hash, s.digest FROM demo_owner AS o
                JOIN account_secret AS s ON s.owner_id = o.id WHERE o.email = ?
                """.trimIndent(),
                email,
            ) {
                assertTrue(it.next())
                assertTrue(it.getString("password_hash").startsWith("pbkdf2-sha256"))
                assertFalse(it.getString("password_hash").contains("initial-complex-password"))
                assertTrue(it.getBytes("token_hash") == null)
                assertTrue(it.getBytes("digest").contentEquals(AccountSecrets.tokenDigest(verification.token)))
            }
        }
        app.request("auth/verify-email", "POST", """{"token":"${first.token}"}""").assertError(400, "invalid_request")
        val verifyBody = """{"token":"${verification.token}"}"""
        assertEquals(204, app.request("auth/verify-email", "POST", verifyBody).status)
        app.request("auth/verify-email", "POST", verifyBody).assertError(400, "invalid_request")
        assertEquals(202, app.register(email, "replacement-not-authorized").status)
        app.login(email, "replacement-not-authorized").assertError(401, "unauthorized")
        assertEquals(200, app.login(email).status)
    }

    @Test
    fun restoreRefreshRotateAndRevokeSessionsWithSmtpPasswordReset() = AccountsTestServer().use { app ->
        val email = "reset@example.test"
        val login = app.verifiedAccount(email)
        val oldAccess = login.get("accessToken").asString
        val oldRefresh = login.get("refreshToken").asString
        app.clock.advance(Duration.ofMinutes(16))
        app.request("me", bearer = oldAccess).assertError(401, "unauthorized")
        val refreshed = app.request("auth/refresh", "POST", """{"refreshToken":"$oldRefresh"}""")
        assertEquals(200, refreshed.status)
        val access = refreshed.json.get("accessToken").asString
        val refresh = refreshed.json.get("refreshToken").asString
        assertTrue(oldAccess != access && oldRefresh != refresh)
        assertEquals(200, app.request("me", bearer = access).status)
        app.request("auth/refresh", "POST", """{"refreshToken":"$oldRefresh"}""").assertError(401, "unauthorized")
        val secondLogin = app.login(email).json
        app.request("auth/logout", "POST", """{"refreshToken":"${secondLogin.get("refreshToken").asString}"}""", access)
            .assertError(401, "unauthorized")
        assertEquals(204, app.request("auth/logout", "POST", """{"refreshToken":"$refresh"}""", access).status)
        app.request("me", bearer = access).assertError(401, "unauthorized")
        app.request("auth/refresh", "POST", """{"refreshToken":"$refresh"}""").assertError(401, "unauthorized")

        val outsider = app.request("auth/password/forgot", "POST", """{"email":"unknown@example.test"}""")
        val forgotBody = """{"email":"$email"}"""
        val accepted = app.request("auth/password/forgot", "POST", forgotBody)
        assertEquals(202, accepted.status)
        assertEquals(outsider.status, accepted.status)
        assertEquals(outsider.body, accepted.body)
        val expired = app.smtp.next()
        assertTrue(expired.lines.any { it == "Subject: Reset your InvestNavigator password" })
        app.clock.advance(Duration.ofMinutes(31))
        val changed = "fresh-complex-password"
        app.request("auth/password/reset", "POST", """{"token":"${expired.token}","newPassword":"$changed"}""")
            .assertError(400, "invalid_request")
        val beforeReset = app.login(email).json
        assertEquals(202, app.request("auth/password/forgot", "POST", forgotBody).status)
        val reset = app.smtp.next()
        val body = """{"token":"${reset.token}","newPassword":"$changed"}"""
        assertEquals(204, app.request("auth/password/reset", "POST", body).status)
        app.request("auth/password/reset", "POST", body).assertError(400, "invalid_request")
        app.request("me", bearer = beforeReset.get("accessToken").asString).assertError(401, "unauthorized")
        app.request("auth/refresh", "POST", """{"refreshToken":"${secondLogin.get("refreshToken").asString}"}""")
            .assertError(401, "unauthorized")
        app.login(email).assertError(401, "unauthorized")
        assertEquals(200, app.login(email, changed).status)
    }

    @Test
    fun verificationExpiryAndBoundedStrictInput() = AccountsTestServer().use { app ->
        assertEquals(202, app.register().status)
        val verify = app.smtp.next()
        app.clock.advance(Duration.ofHours(25))
        app.request("auth/verify-email", "POST", """{"token":"${verify.token}"}""").assertError(400, "invalid_request")
        app.request("auth/register", "POST", """{"email":"learner@example.test","password":"short"}""")
            .assertError(400, "invalid_request")
        app.request("auth/register", "POST", """{"email":"learner@example.test","password":123456789012}""")
            .assertError(400, "invalid_request")
        app.request("auth/register", "POST", """{"email":"learner@example.test","password":"${"a".repeat(18_000)}"}""")
            .assertError(400, "invalid_request")
        val invalid = app.request("demo/sessions", "POST", """{"mode":"PRO",}""", requestId = "invalid")
        invalid.assertError(400, "invalid_request")
        assertTrue(invalid.requestId != "invalid")
        Unit
    }
}
