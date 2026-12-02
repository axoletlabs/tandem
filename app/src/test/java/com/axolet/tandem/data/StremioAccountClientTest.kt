package com.axolet.tandem.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StremioAccountClientTest {

    private val transport = FakeHttpTransport { call ->
        when {
            call.url.endsWith("/login") -> jsonResponse(
                """
                {"result":{"authKey":"key-12345","user":{"_id":"user-1","email":"lucky@example.com"}}}
                """.trimIndent(),
            )
            call.url.endsWith("/loginWithToken") -> jsonResponse(
                """{"result":{"authKey":"token-key","user":{"_id":"user-1","email":"lucky@example.com"}}}""",
            )
            call.url.endsWith("/datastoreGet") -> jsonResponse(
                """
                {"result":[{"_id":"tt123","name":"A Film","type":"movie","removed":false,"temp":false,
                "_mtime":"2026-01-02T00:00:00Z","state":{"timeOffset":9000,"duration":100000}}]}
                """.trimIndent(),
            )
            call.url.endsWith("/datastorePut") -> jsonResponse("""{"result":{"success":true}}""")
            call.url.endsWith("/logout") -> jsonResponse("""{"result":{"success":true}}""")
            else -> jsonResponse("""{"error":{"code":1,"message":"Session does not exist"}}""")
        }
    }

    private val client = StremioAccountClient(transport)

    @Test
    fun logsInWithTheOfficialLoginBody() = runTest {
        val account = client.login(" lucky@example.com ", "hunter2")
        assertEquals("key-12345", account.authKey)
        assertEquals("lucky@example.com", account.email)
        val call = transport.callsTo("/login").single()
        assertEquals("POST", call.method)
        val body = AddonProtocol.json.parseToJsonElement(call.body!!).jsonObject
        assertEquals("Login", body["type"]!!.jsonPrimitive.content)
        assertEquals("lucky@example.com", body["email"]!!.jsonPrimitive.content)
        assertEquals(false, (body["facebook"] as JsonPrimitive).content.toBoolean())
    }

    @Test
    fun tokenPasteAcceptsTheHtmlEncodedSessionBlob() = runTest {
        val raw = """{"authKey":"token-key","user":{"email":"lucky@example.com"}}"""
        val account = client.loginWithToken(raw)
        assertEquals("token-key", account.authKey)
        val body = AddonProtocol.json.parseToJsonElement(transport.callsTo("/loginWithToken").single().body!!).jsonObject
        assertEquals("LoginWithToken", body["type"]!!.jsonPrimitive.content)
        assertEquals("token-key", body["token"]!!.jsonPrimitive.content)
    }

    @Test
    fun tokenExtractionRejectsJunkAndKeepsBareKeys() {
        assertEquals("abcdefghij", client.extractToken("  \"abcdefghij\" "))
        assertNull(client.extractToken("short"))
        assertNull(client.extractToken(""))
        assertEquals(
            "abcdefghij",
            client.extractToken("""{"authKey":"abcdefghij","user":{}}"""),
        )
    }

    @Test
    fun sendsApiErrorsAsCopy() = runTest {
        val wrong = FakeHttpTransport {
            jsonResponse("""{"error":{"code":3,"message":"Wrong passphrase","wrongPass":true}}""")
        }
        val message = runCatching { StremioAccountClient(wrong).login("a@b.com", "nope") }
            .exceptionOrNull() as StremioApiException
        assertEquals("That email and password don't match a Stremio account.", message.message)
    }

    @Test
    fun readsAndWritesTheLibraryItemCollection() = runTest {
        val account = StremioAccount("key-12345", "lucky@example.com")
        val items = client.libraryItems(account)
        assertEquals(1, items.size)
        val getBody = AddonProtocol.json.parseToJsonElement(
            transport.callsTo("/datastoreGet").single().body!!,
        ).jsonObject
        assertEquals("libraryItem", getBody["collection"]!!.jsonPrimitive.content)
        assertEquals(true, getBody["all"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(0, getBody["ids"]!!.jsonArray.size)

        client.pushLibraryItems(
            account,
            listOf(
                StremioLibraryItem(
                    id = "tt123",
                    name = "A Film",
                    mtime = "2026-01-02T00:00:00Z",
                ),
            ),
        )
        val putBody = AddonProtocol.json.parseToJsonElement(
            transport.callsTo("/datastorePut").single().body!!,
        ).jsonObject
        val change = putBody["changes"]!!.jsonArray.single().jsonObject
        assertEquals("tt123", change["_id"]!!.jsonPrimitive.content)
        assertEquals("A Film", change["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun linkCreateReadsTheTopLevelShape() = runTest {
        val linkTransport = FakeHttpTransport { call ->
            assertEquals("GET", call.method)
            assertNull(call.body)
            assertTrue(call.url.startsWith("https://link.stremio.com/api/v2/create?type=Create"))
            jsonResponse(
                """
                {"success":true,"code":"9NSA","link":"https://link.stremio.com/9NSA",
                "qrcode":"https://link.stremio.com/qr?data=abc"}
                """.trimIndent(),
            )
        }
        val link = StremioAccountClient(linkTransport).linkCreate()
        assertEquals("9NSA", link.code)
        assertEquals("https://link.stremio.com/9NSA", link.link)
        assertEquals("https://link.stremio.com/qr?data=abc", link.qrcode)
    }

    @Test
    fun linkCreateReadsTheResultWrappedShape() = runTest {
        val linkTransport = FakeHttpTransport {
            jsonResponse(
                """{"result":{"success":true,"code":"9NSA","link":"https://link.stremio.com/9NSA"}}""",
            )
        }
        val link = StremioAccountClient(linkTransport).linkCreate()
        assertEquals("9NSA", link.code)
        assertEquals("https://link.stremio.com/9NSA", link.link)
    }

    @Test
    fun linkReadIsPendingUntilStremioApproves() = runTest {
        var approved = false
        val linkTransport = FakeHttpTransport { call ->
            assertEquals("GET", call.method)
            assertNull(call.body)
            assertTrue(call.url.endsWith("/read?type=Read&code=9NSA"))
            if (approved) {
                jsonResponse("""{"authKey":"session-key"}""")
            } else {
                jsonResponse("""{"error":{"code":101,"message":"Invalid or expired token"}}""")
            }
        }
        val linkClient = StremioAccountClient(linkTransport)
        assertEquals(StremioLinkRead.Pending, linkClient.linkRead("9NSA"))
        approved = true
        assertEquals(StremioLinkRead.AuthKey("session-key"), linkClient.linkRead("9NSA"))
    }

    @Test
    fun linkReadAcceptsTheResultWrappedKey() = runTest {
        val linkTransport = FakeHttpTransport {
            jsonResponse("""{"result":{"authKey":"session-key"}}""")
        }
        assertEquals(
            StremioLinkRead.AuthKey("session-key"),
            StremioAccountClient(linkTransport).linkRead("9NSA"),
        )
    }

    @Test
    fun linkReadTurnsAnyOtherErrorIntoCopy() = runTest {
        val linkTransport = FakeHttpTransport {
            jsonResponse("""{"error":{"code":7,"message":"Something else"}}""")
        }
        val result = StremioAccountClient(linkTransport).linkRead("9NSA") as StremioLinkRead.Failed
        assertEquals("Stremio couldn't do that (error 7).", result.message)
    }

    @Test
    fun linkReadTreatsANonJsonBodyAsUnreachable() = runTest {
        val linkTransport = FakeHttpTransport { jsonResponse("<html>Bad gateway</html>") }
        val result = StremioAccountClient(linkTransport).linkRead("9NSA") as StremioLinkRead.Unreachable
        assertEquals("Stremio sent an unreadable response.", result.message)
    }

    @Test
    fun linkReadTreatsADroppedRequestAsUnreachable() = runTest {
        val linkTransport = FakeHttpTransport { throw HttpTransportException("The connection dropped.") }
        val result = StremioAccountClient(linkTransport).linkRead("9NSA") as StremioLinkRead.Unreachable
        assertEquals("The connection dropped.", result.message)
    }
}
