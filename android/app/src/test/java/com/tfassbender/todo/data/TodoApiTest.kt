package com.tfassbender.todo.data

import com.tfassbender.todo.data.remote.ApiError
import com.tfassbender.todo.data.remote.ApiResult
import com.tfassbender.todo.data.remote.TodoApi
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TodoApiTest {
    private val server = MockWebServer()
    private var token: String? = "secret-token"
    private lateinit var api: TodoApi

    @Before
    fun setUp() {
        server.start()
        api = TodoApi(server.url("/").toString(), OkHttpClient()) { token }
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun `save sends the version, the token and the content`() = runTest {
        server.enqueue(MockResponse().setBody("""{"filename":"a b","content":"x","icon":"icon_todo_small.png","version":"v2"}"""))

        val result = api.save("ws-1", "a b", "x", "v1")

        assertEquals("v2", (result as ApiResult.Success).value.version)
        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/api/v1/workspaces/ws-1/todos/a%20b", request.path)
        assertEquals("\"v1\"", request.getHeader("If-Match"))
        assertEquals("Bearer secret-token", request.getHeader("Authorization"))
        assertEquals("x", request.body.readUtf8())
    }

    @Test
    fun `the save response of the server is understood, also with null fields`() = runTest {
        // exactly what the server answers to PUT (hidden is only set in listings)
        server.enqueue(MockResponse().setBody("""{"filename":"vtest","content":"x","icon":"icon_todo_small.png","version":"v2","hidden":null}"""))

        val saved = (api.save("default", "vtest", "x", "v1") as ApiResult.Success).value
        assertEquals("v2", saved.version)
        assertEquals(false, saved.hidden)
    }

    @Test
    fun `a stale version is a conflict, a moved file not found`() = runTest {
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"errorMessage":"changed"}"""))
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"errorMessage":"moved or deleted"}"""))

        assertEquals(ApiError.Conflict("changed"), (api.save("w", "f", "x", "v1") as ApiResult.Failure).error)
        assertEquals(ApiError.NotFound("moved or deleted"), (api.save("w", "f", "x", "v1") as ApiResult.Failure).error)
    }

    @Test
    fun `move sends the target and reports a taken name`() = runTest {
        server.enqueue(MockResponse().setBody("""{"filename":"new","content":"x","version":"v1","hidden":false}"""))
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"errorMessage":"exists"}"""))

        assertEquals("new", (api.move("ws-1", "a b", "ws-2", "new") as ApiResult.Success).value.filename)
        val request = server.takeRequest()
        assertEquals("POST /api/v1/workspaces/ws-1/todos/a%20b/move", "${request.method} ${request.path}")
        assertEquals("""{"targetWorkspace":"ws-2","targetFilename":"new"}""", request.body.readUtf8())
        assertEquals(ApiError.Conflict("exists"), (api.copy("ws-1", "a", "ws-1", "new") as ApiResult.Failure).error)
    }

    @Test
    fun `hiding a workspace sends a null filename`() = runTest {
        server.enqueue(MockResponse().setBody("{}"))

        api.setHidden("ws-1", null, true)
        assertEquals("""{"workspaceId":"ws-1","filename":null,"hidden":true}""", server.takeRequest().body.readUtf8())
    }

    @Test
    fun `changing the name returns the user`() = runTest {
        server.enqueue(MockResponse().setBody("""{"id":"u1","email":"a@example.com","displayName":"New","role":"user"}"""))

        assertEquals("New", (api.changeName("New") as ApiResult.Success).value.displayName)
        val request = server.takeRequest()
        assertEquals("POST /auth/change-name", "${request.method} ${request.path}")
        assertEquals("""{"displayName":"New"}""", request.body.readUtf8())
    }

    @Test
    fun `versions are listed and restored`() = runTest {
        server.enqueue(MockResponse().setBody("""[{"id":"2","savedAt":"2026-12-22T08:12:30Z","author":"Ben","content":null},{"id":"1","savedAt":"2026-12-21T08:00:00Z","author":null,"content":null}]"""))
        server.enqueue(MockResponse().setBody("""{"filename":"a b","content":"old","icon":"icon_todo_small.png","version":"v3","hidden":null}"""))

        val versions = (api.history("ws-1", "a b") as ApiResult.Success).value
        assertEquals(listOf("Ben", null), versions.map { it.author })
        assertEquals("v3", (api.restoreVersion("ws-1", "a b", "1") as ApiResult.Success).value.version)

        assertEquals("/api/v1/workspaces/ws-1/todos/a%20b/history", server.takeRequest().path)
        server.takeRequest().let { assertEquals("POST /api/v1/workspaces/ws-1/todos/a%20b/history/1/restore", "${it.method} ${it.path}") }
    }

    @Test
    fun `a deleted file can be restored from the trash`() = runTest {
        server.enqueue(MockResponse().setBody("""{"id":"t1","filename":"a","deletedAt":"2026-12-22T08:12:30Z","deletedBy":"Ben","content":null}"""))
        server.enqueue(MockResponse().setBody("""{"filename":"a (restored)","content":"x","icon":null,"version":"v1","hidden":false}"""))

        val id = (api.delete("ws-1", "a") as ApiResult.Success).value.id
        assertEquals("a (restored)", (api.restoreTrashed("ws-1", id) as ApiResult.Success).value.filename)

        server.takeRequest().let { assertEquals("DELETE /api/v1/workspaces/ws-1/todos/a", "${it.method} ${it.path}") }
        server.takeRequest().let { assertEquals("POST /api/v1/workspaces/ws-1/trash/t1/restore", "${it.method} ${it.path}") }
    }

    @Test
    fun `members are managed by user id`() = runTest {
        server.enqueue(MockResponse().setResponseCode(201).setBody("{}"))
        server.enqueue(MockResponse().setBody("{}"))
        server.enqueue(MockResponse().setResponseCode(204))

        assertTrue(api.addMember("ws-1", "a@example.com", "viewer") is ApiResult.Success)
        assertTrue(api.changeRole("ws-1", "u1", "owner") is ApiResult.Success)
        assertTrue(api.removeMember("ws-1", "u1") is ApiResult.Success)
        assertEquals("/api/v1/workspaces/ws-1/members", server.takeRequest().path)
        assertEquals("PUT /api/v1/workspaces/ws-1/members/u1 HTTP/1.1", server.takeRequest().requestLine)
        assertEquals("DELETE /api/v1/workspaces/ws-1/members/u1 HTTP/1.1", server.takeRequest().requestLine)
    }

    @Test
    fun `without a token no Authorization header is sent`() = runTest {
        token = null
        server.enqueue(MockResponse().setBody("""{"authMode":"none"}"""))

        val status = (api.status() as ApiResult.Success).value
        assertEquals("none", status.authMode)
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `401 means logged out, an HTML page is unexpected`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setBody("<html>not a todo server</html>"))

        assertEquals(ApiError.Unauthorized, (api.workspaces() as ApiResult.Failure).error)
        assertEquals(ApiError.Unexpected, (api.workspaces() as ApiResult.Failure).error)
    }

    @Test
    fun `server addresses are normalized`() {
        assertEquals("https://todo.example.com/", TodoApi.normalizeServerUrl(" todo.example.com "))
        assertEquals("http://10.0.2.2:4711/", TodoApi.normalizeServerUrl("http://10.0.2.2:4711"))
        assertNull(TodoApi.normalizeServerUrl(""))
        assertTrue(TodoApi.normalizeServerUrl("https://host/sub")!!.endsWith("/sub/"))
    }
}
