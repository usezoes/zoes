package app.zoes.stores

import app.zoes.client.CredentialVault
import app.zoes.client.Credentials
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

class AppModelTest {
    private val saved = listOf("a", "b").map { Credentials("127.0.0.1:9", "tok", it, it, "android-test") }
    private val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
    private val typed = mutableMapOf("a/s1" to "half a thought", "b/s1" to "another")
    private val app = AppModel(
        object : CredentialVault {
            override fun all() = saved
            override fun save(credentials: Credentials) = Unit
            override fun remove(deviceId: String) = Unit
        },
        scope, "phone",
        drafts = object : Drafts {
            override fun get(hostId: String, agentId: String) = typed["$hostId/$agentId"].orEmpty()
            override fun set(hostId: String, agentId: String, text: String) = typed.set("$hostId/$agentId", text)
            override fun forget(hostId: String) { typed.keys.removeAll { it.startsWith("$hostId/") } }
        },
    )

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `restarting a machine dials it anew, in its place and still picked`() {
        app.start()
        app.select("b")
        val old = app.host("b")!!
        app.restart("b")
        assertNotSame(old, app.host("b"))
        assertEquals(listOf("a", "b"), app.hosts.value.map { it.id })
        assertEquals("b", app.selected.value)
    }

    @Test
    fun `a draft outlives the app, and goes with its machine`() {
        app.start()
        val composer = app.host("a")!!.composer("s1")
        assertEquals("half a thought", composer.draft)
        composer.draft = "a whole one"
        assertEquals("a whole one", typed["a/s1"])
        app.forget("a")
        assertEquals(mapOf("b/s1" to "another"), typed)
    }

    @Test
    fun `starting the session a chat's new command asked for clears that command, and no other draft`() {
        app.start()
        val composer = app.host("a")!!.composer("s1")
        composer.startedNew(null)
        assertEquals("half a thought", composer.draft)
        composer.draft = "/new fix it"
        composer.startedNew("fix that")
        assertEquals("/new fix it", composer.draft)
        composer.startedNew("fix it")
        assertEquals("", composer.draft)
    }
}
