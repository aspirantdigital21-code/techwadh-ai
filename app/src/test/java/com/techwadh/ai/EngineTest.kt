package com.techwadh.ai

import android.app.Application
import androidx.room.Room
import java.io.File
import kotlin.system.measureNanoTime
import org.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EngineTest {
    @Test
    fun isolationAndDelete() {
        val dao = store.dao
        for ((id, scope) in listOf("a" to "project", "b" to "other", "c" to "project")) {
            dao.put(ThreadRow(id, id, false, 100, scope))
            store.append(id, 0, msg("cactus $id"))
        }
        assertEquals(listOf("cactus a"), dao.excerpts("cactus", "project", "c"))
        store.db.runInTransaction { store.remove("a") }
        assertTrue(dao.excerpts("cactus", "project", "c").isEmpty())
        val note = Note("memory", "project", "memory", "preference")
        dao.put(note)
        dao.index(Lookup("note:memory", note.content))
        dao.unindex("note:memory")
        dao.deleteNote("memory")
        assertTrue(dao.notes().isEmpty())
        assertTrue(dao.find("preference").isEmpty())
    }

    @Test
    fun malformedAndDuplicateRowsStayRecoverable() {
        for (raw in
            listOf("invalid", """[{"id":"same","messages":[]},{"id":"same","messages":[]}]""")) {
            prefs.edit().putString("chats_v1", raw).commit()
            assertTrue(runCatching { store.migrate(prefs) }.isFailure)
            assertEquals(0, store.dao.size())
            assertEquals(raw, prefs.getString("chats_v1", ""))
        }
    }

    @Test
    fun draftReopensFromDisk() {
        val name = "sample.db"
        val db = Room.databaseBuilder(app, Vault::class.java, name).allowMainThreadQueries().build()
        try {
            db.archive().put(Draft("x", "unsent"))
        } finally {
            db.close()
        }
        val reopened =
            Room.databaseBuilder(app, Vault::class.java, name).allowMainThreadQueries().build()
        try {
            assertEquals("unsent", reopened.archive().drafts().single().text)
        } finally {
            reopened.close()
            app.deleteDatabase(name)
        }
    }

    val app: Application
        get() = RuntimeEnvironment.getApplication()

    private val prefs
        get() = app.getSharedPreferences("test-migration", 0)

    lateinit var store: ArchiveStore

    @Before
    fun open() {
        prefs.edit().clear().commit()
        store =
            ArchiveStore(
                Room.inMemoryDatabaseBuilder(app, Vault::class.java)
                    .allowMainThreadQueries()
                    .build()
            )
    }

    @After
    fun close() {
        store.db.close()
    }

    private fun msg(body: String) = JSONObject().put("role", "user").put("content", body)

    @Test
    fun verifiedMigration() {
        val turn =
            msg("हिन्दी example")
                .put("time", 42)
                .put("sources", JSONArray().put(JSONObject().put("url", "https://example.org")))
        val row =
            JSONObject()
                .put("id", "x")
                .put("title", "Title")
                .put("pinned", true)
                .put("updated", 88)
                .put("messages", JSONArray().put(turn))
        prefs
            .edit()
            .putString("chats_v1", JSONArray().put(row).toString())
            .putString("history", JSONArray().put(turn).toString())
            .putString("current_chat", "x")
            .putString("nvidia", "sealed")
            .commit()
        repeat(2) { store.migrate(prefs) }
        assertFalse(prefs.contains("history"))
        assertFalse(prefs.contains("chats_v1"))
        assertEquals("sealed", prefs.getString("nvidia", ""))
        val dao = store.dao
        assertEquals("x", dao.meta("current"))
        assertEquals(1, dao.size())
        assertTrue(dao.page(0, 1).first().pinned)
        val restored = store.decode(dao.turns("x", 0, 10).single())
        assertEquals(turn.length(), restored.length())
        turn.keys().forEach { key ->
            assertEquals(turn.get(key).toString(), restored.get(key).toString())
        }
        assertEquals(listOf("x"), dao.find("exa*"))
        dao.put(Draft("x", "unfinished"))
        assertEquals("unfinished", dao.drafts().single().text)
        store.remove("x")
        store.migrate(prefs)
        assertEquals(0, dao.size())
        assertTrue(dao.drafts().isEmpty())
        assertTrue(dao.find("exa*").isEmpty())
    }

    @Test
    fun invalidMigrationRollsBack() {
        val original =
            """[{"id":"a","messages":[{"role":"user","content":"test"}]},{"id":"b","messages":[{}]}]"""
        prefs.edit().putString("chats_v1", original).commit()
        assertTrue(runCatching { store.migrate(prefs) }.isFailure)
        assertEquals(original, prefs.getString("chats_v1", ""))
        assertEquals(0, store.dao.size())
        assertTrue(store.dao.find("test").isEmpty())
        assertNull(store.dao.meta("migration"))
    }

    @Test
    fun interruptedRecovery() {
        prefs.edit().putString("history", JSONArray().put(msg("question")).toString()).commit()
        store.migrate(prefs)
        val id = store.dao.meta("current")!!
        store.dao.put(Pending(id, "r", "partial", "[]", ULTRA))
        repeat(2) { store.migrate(prefs) }
        val result = store.dao.turns(id, 0, 3)
        assertEquals(2, result.size)
        assertEquals("Interrupted", result.last().state)
        assertTrue(store.dao.pending().isEmpty())
    }

    @Test
    fun multilineAndDuplicate() {
        val input =
            ": waiting\n\nid: 1\ndata: {\"value\":\ndata: \"हेलो\"}\n\nid: 1\ndata: {\"value\":1}\n\ndata: [DONE]\n\n"
        val parts = mutableListOf<String>()
        assertTrue(
            Stream.read(input.byteInputStream().bufferedReader(), {}) {
                parts.add(it.getString("value"))
            }
        )
        assertEquals(listOf("हेलो"), parts)
        assertTrue(
            runCatching { Stream.read("data: {bad\n\n".reader().buffered(), {}) {} }.isFailure
        )
    }

    @Test
    fun independentJobs() {
        fun job(id: String) =
            ChatRuntime.Job(
                id,
                "prompt",
                JSONArray(),
                "secret",
                "",
                ULTRA,
                "Off",
                false,
                "",
                1024,
                .2,
                false,
                true,
            )
        val a = job("a")
        val b = job("b")
        assertTrue(ChatRuntime.enqueue(a))
        assertTrue(ChatRuntime.enqueue(b))
        assertFalse(ChatRuntime.enqueue(job("a")))
        ChatRuntime.stop(a)
        assertFalse(b.cancelled)
        assertTrue(a.cancelled)
        assertFalse(a.toString().contains("secret"))
        assertFalse(ChatRuntime.complete(job("b"), ""))
        assertTrue(ChatRuntime.complete(a, "Cancelled"))
        assertSame(b, ChatRuntime.jobs["b"])
        assertTrue(ChatRuntime.complete(b, ""))
    }

    @Test
    fun contextPriority() {
        val turns = JSONArray().put(msg("remember my cactus"))
        repeat(99) { turns.put(msg("generic message $it")) }
        val selected = Intelligence.context(turns, "cactus", 145)
        assertTrue(selected.toString().contains("cactus"))
        assertTrue(selected.toString().contains("message 98"))
        assertTrue(selected.length() < 100)
    }

    @Test
    fun researchRouting() {
        assertFalse(Intelligence.search("Translate today's latest news into Hindi"))
        assertFalse(Intelligence.search("Write a poem about the weather"))
        assertTrue(Intelligence.search("आज का मौसम"))
        assertTrue(
            Intelligence.query("What about India?", JSONArray().put(msg("weather")))
                .contains("weather")
        )
        assertTrue(Intelligence.plan("compare Java and Kotlin", 3).size <= 3)
        val rows =
            listOf(
                    "https://example.com/x?utm_source=ads",
                    "https://example.com/x",
                    "javascript:alert(1)",
                )
                .map { JSONObject().put("url", it) }
        assertEquals(1, Evidence.rank(rows, "q").length())
        assertTrue(Evidence.warning("x [2]", 1).isNotBlank())
        assertTrue(Evidence.warning("[1]", 1).isEmpty())
        assertNull(Evidence.canonical("https://good.org@other.org"))
    }

    @Test
    fun privateContextAndFiles() {
        val c = ChatStore.Conversation("c", "test", project = "p")
        val notes =
            listOf(Note("n", "p", "memory", "green"), Note("q", "other", "memory", "private"))
        ChatStore.notes.addAll(notes)
        try {
            assertTrue(Workspace.context(c, "green", true).contains("green"))
            assertFalse(Workspace.context(c, "green", true).contains("private"))
            assertFalse(Workspace.context(c, "green", false).contains("green"))
            assertEquals("", Workspace.context(c.copy(temporary = true), "green", true))
            assertEquals(
                1,
                Documents.parse(Documents.backup(listOf(c, c.copy(temporary = true)))).size,
            )
            val csv = java.io.ByteArrayOutputStream()
            Documents.write(csv, "csv", "=1+1")
            assertTrue(csv.toString().contains("'=1+1"))
            assertEquals(3, Documents.chunks("a".repeat(1900)).size)
        } finally {
            ChatStore.notes.removeAll(notes)
        }
    }

    @Test
    fun safeCards() {
        val valid = """{"type":"quiz","title":"Pick","items":["a","b"],"answer":1}"""
        assertNotNull(RichText.parse(valid))
        assertNull(RichText.parse(valid.replace("1", "4")))
        assertNull(RichText.parse(valid.replace("quiz", "script")))
    }

    @Test
    fun largeIndex() {
        val dao = store.dao
        val insert = measureNanoTime {
            store.db.runInTransaction {
                repeat(1000) { i ->
                    val id = "chat$i"
                    dao.put(ThreadRow(id, id, false, i.toLong()))
                    repeat(20) { k -> store.append(id, k, msg("example keyword$i turn $k")) }
                }
            }
        }
        val samples =
            (1..31)
                .map { i -> measureNanoTime { assertEquals(1, dao.find("keyword" + i).size) } }
                .sorted()
        assertEquals(1000, dao.size())
        assertEquals(20, dao.count("chat500"))
        val report = File("build/reports/room-benchmark.txt")
        report.parentFile!!.mkdirs()
        report.writeText(
            "Robolectric API 35, unencrypted in-memory Room, synthetic 1000 threads x 20 turns, single transaction. Insert ${insert/1000000} ms. 31 exact FTS queries median ${samples[15]/1000} us, p95 ${samples[29]/1000} us."
        )
    }
}
