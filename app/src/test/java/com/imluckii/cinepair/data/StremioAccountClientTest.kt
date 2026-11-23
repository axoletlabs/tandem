package com.imluckii.cinepair.data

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
}
