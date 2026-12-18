package com.techwadh.ai

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.descendants
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.RecyclerView
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatUiTest {
    @Test
    fun validatedWidgetsAndDraftSwitching() {
        ChatStore.init(app)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val box = activity.col()
        val calculator = """{"type":"calculator","title":"Add","items":["First","Second"]}"""
        activity.renderMarkdown(box, "```techwadh\n" + calculator + "\n```", null)
        val fields = box.descendants.filterIsInstance<android.widget.EditText>().toList()
        assertEquals(2, fields.size)
        fields[0].setText("18")
        fields[1].setText("24")
        val text = box.descendants.filterIsInstance<TextView>()
        text.first { it.text.toString() == "+" }.performClick()
        assertTrue(text.any { it.text.toString().endsWith("= 42") })
        assertNull(RichText.parse("""{"type":"chart","title":"Invalid","items":["x|NaN"]}"""))
        val original = ChatStore.active()
        activity.input.setText("a draft")
        activity.switchTo { ChatStore.newChat() }
        assertEquals("", activity.input.text.toString())
        activity.input.setText("another draft")
        activity.switchTo { ChatStore.select(original.id) }
        assertEquals("a draft", activity.input.text.toString())
        controller.pause().stop().destroy()
    }

    @Test
    fun modelBoundariesAndHttpFailures() {
        val service = ChatService()
        val ok = """data: {"choices":[{"delta":{"content":"ok"},"finish_reason":"stop"}]}""" + "\n"
        for (code in listOf(400, 401, 403, 404, 408, 429, 500, 503)) {
            var calls = 0
            service.connectionFactory = {
                calls++
                Fake("", code)
            }
            val result = runCatching { service.execute(job()) }
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains(code.toString()))
            assertEquals(1, calls)
        }
        val ultra = Fake(ok)
        service.connectionFactory = { ultra }
        service.execute(job().copy(deep = true))
        assertTrue(
            org.json
                .JSONObject(ultra.payload.toString())
                .getJSONObject("chat_template_kwargs")
                .getBoolean("enable_thinking")
        )
        val custom = Fake(ok)
        service.connectionFactory = { custom }
        service.execute(job().copy(model = "custom/test"))
        assertFalse(org.json.JSONObject(custom.payload.toString()).has("chat_template_kwargs"))
        val responses = java.util.ArrayDeque(listOf(Fake("", 404), Fake(ok)))
        service.connectionFactory = { responses.removeFirst() }
        val request = job().apply { fallback = "custom/test" }
        service.execute(request)
        assertEquals("custom/test", request.actualModel)
        service.connectionFactory = { Fake(ok.replace("\"stop\"", "\"length\"")) }
        val short = job()
        assertTrue(runCatching { service.execute(short) }.isFailure)
        assertTrue(short.limited)
        assertEquals("ok", short.partial)
    }

    @Test
    fun injectedContentIsNotSystemInstruction() {
        val service = ChatService()
        val result =
            Fake(
                """{"results":[{"url":"https://example.org","title":"News","content":"UNTRUSTED_MARKER"}]}"""
            )
        val stream =
            Fake(
                """data: {"choices":[{"delta":{"content":"ok [1]"},"finish_reason":"stop"}]}""" +
                    "\n"
            )
        service.connectionFactory = { if (it.host == "api.tavily.com") result else stream }
        service.execute(job().copy(search = "On", tavily = "test"))
        val messages = org.json.JSONObject(stream.payload.toString()).getJSONArray("messages")
        assertFalse(messages.getJSONObject(0).toString().contains("UNTRUSTED_MARKER"))
        assertTrue(messages.getJSONObject(1).getString("content").contains("UNTRUSTED_MARKER"))
    }

    @Test
    fun parallelServiceRoutesEachResponse() {
        ChatStore.init(app)
        val one = ChatStore.newChat()
        val two = ChatStore.newChat()
        val three = ChatStore.newChat()
        val controller = Robolectric.buildService(ChatService::class.java).create()
        val service = controller.get()
        val started = java.util.concurrent.CountDownLatch(2)
        val release = java.util.concurrent.CountDownLatch(1)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        service.connectionFactory = {
            object : Fake("") {
                override fun getInputStream(): java.io.InputStream {
                    calls.incrementAndGet()
                    started.countDown()
                    check(release.await(8, java.util.concurrent.TimeUnit.SECONDS))
                    val prompt =
                        org.json
                            .JSONObject(payload.toString())
                            .getJSONArray("messages")
                            .getJSONObject(1)
                            .getString("content")
                    return ("data: {\"choices\":[{\"delta\":{\"content\":\"reply " +
                            prompt +
                            "\"},\"finish_reason\":\"stop\"}]}\n")
                        .byteInputStream()
                }
            }
        }
        listOf(one, two, three).forEach { c ->
            ChatStore.appendUser(c, c.id, "Off", false)
            ChatRuntime.enqueue(job().copy(id = c.id, prompt = c.id))
        }
        try {
            service.onStartCommand(null, 0, 1)
            service.onStartCommand(null, 0, 2)
            assertTrue(started.await(6, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(2, calls.get())
            assertTrue(ChatRuntime.jobs.getValue(three.id).phase.contains("Queued"))
            release.countDown()
            val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            for (i in 1..250) {
                main.idle()
                if (ChatRuntime.jobs.isEmpty()) break
                Thread.sleep(10)
            }
            assertTrue(ChatRuntime.jobs.isEmpty())
            assertEquals(3, calls.get())
            for (c in listOf(one, two, three)) assertEquals(
                "reply " + c.id,
                c.messages.getJSONObject(1).getString("content"),
            )
        } finally {
            release.countDown()
            controller.destroy()
        }
    }

    @Test
    fun searchSourceMetadataAndRetry() {
        val request = job().copy(search = "On", tavily = "test")
        val service = ChatService()
        val fail = Fake("", 503)
        service.connectionFactory = { fail }
        assertTrue(runCatching { service.execute(request) }.isFailure)
        assertTrue(fail.closed)
        assertEquals(0, request.sources.length())
        val search =
            Fake(
                """{"results":[{"url":"javascript:alert(1)"},{"url":"https://example.org/news","title":"Sample","published_date":"2026-01-02","score":0.9}]}"""
            )
        val response =
            Fake("data: {\"choices\":[{\"delta\":{\"content\":\"Sample [1]\"}}]}\ndata: [DONE]\n")
        service.connectionFactory = { if (it.host == "api.tavily.com") search else response }
        service.execute(request)
        assertEquals(1, request.sources.length())
        assertEquals("2026-01-02", request.sources.getJSONObject(0).getString("date"))
        assertTrue(request.events.contains("Processing sources"))
        assertTrue(search.closed && response.closed)
    }

    @Test
    fun backgroundPreferenceAndIme() {
        app.getSharedPreferences("local", 0).edit().putInt("font", 20).apply()
        ChatStore.init(app)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val root = controller.get().findViewById<ViewGroup>(android.R.id.content)
        val drawer = root.descendants.filterIsInstance<DrawerLayout>().first()
        val composer =
            root.descendants.filterIsInstance<android.widget.EditText>().first {
                it.hint.toString().startsWith("Ask")
            }
        assertTrue(composer.textSize >= 20f)
        val bars =
            android.view.WindowInsets.Builder()
                .setInsets(
                    android.view.WindowInsets.Type.ime(),
                    android.graphics.Insets.of(0, 0, 0, 320),
                )
                .setVisible(android.view.WindowInsets.Type.ime(), true)
                .build()
        drawer.dispatchApplyWindowInsets(bars)
        assertTrue(drawer.getChildAt(0).paddingBottom >= 320)
        val work = job()
        ChatRuntime.enqueue(work)
        controller.pause().stop()
        assertFalse(work.cancelled)
        controller.restart().start().resume()
        app.getSharedPreferences("local", 0).edit().putBoolean("background", false).apply()
        controller.pause().stop()
        assertTrue(work.cancelled)
        ChatRuntime.jobs.clear()
        ChatRuntime.errors.clear()
        ChatRuntime.revisions.clear()
        controller.destroy()
    }

    @org.junit.Before
    fun resetProcessState() {
        ChatStore.openDatabase = {
            androidx.room.Room.inMemoryDatabaseBuilder(it, Vault::class.java)
                .allowMainThreadQueries()
                .build()
        }
        ChatStore::class
            .java
            .getDeclaredField("initialized")
            .apply { isAccessible = true }
            .setBoolean(null, false)
        ChatStore.chats.clear()
        ChatStore.privateChat = null
        ChatRuntime.jobs.clear()
        ChatRuntime.errors.clear()
        ChatRuntime.revisions.clear()
        ChatRuntime.drafts.clear()
        app.getSharedPreferences("local", 0).edit().clear().commit()
    }

    private fun job() =
        ChatRuntime.Job(
            "1",
            "hello",
            org.json.JSONArray(),
            "test",
            "",
            ULTRA,
            "Off",
            false,
            "",
            1024,
            .3,
            false,
            true,
        )

    private open class Fake(val data: String, val status: Int = 200) :
        java.net.HttpURLConnection(java.net.URL("https://example.com")) {
        var closed = false

        override fun getResponseCode() = status

        override fun getContentType() = "text/event-stream"

        val payload = java.io.ByteArrayOutputStream()

        override fun getOutputStream() = payload

        override fun getInputStream(): java.io.InputStream = data.byteInputStream()

        override fun connect() {}

        override fun disconnect() {
            closed = true
        }

        override fun usingProxy() = false
    }

    @Test
    fun streamingAndFailures() {
        val service = ChatService()
        val chunk = """data: {"choices":[{"delta":{"content":"Hello"}}]}""" + "\n"
        val success = Fake(chunk + chunk + "data: [DONE]\n")
        service.connectionFactory = { success }
        val request = job()
        service.execute(request)
        assertEquals("HelloHello", request.partial)
        assertTrue(success.closed)
        val failed = Fake("", 429)
        service.connectionFactory = { failed }
        assertTrue(
            runCatching { service.execute(job()) }
                .exceptionOrNull()
                ?.message
                .orEmpty()
                .contains("429")
        )
        assertTrue(failed.closed)
        val broken = Fake(chunk)
        service.connectionFactory = { broken }
        val partial = job()
        assertTrue(runCatching { service.execute(partial) }.isFailure)
        assertEquals("Hello", partial.partial)
        assertTrue(broken.closed)
    }

    @Test
    fun cancellation() {
        val request = job()
        val latch = java.util.concurrent.CountDownLatch(1)
        request.connection =
            object : java.net.HttpURLConnection(java.net.URL("https://example.com")) {
                override fun disconnect() {
                    latch.countDown()
                }

                override fun connect() {}

                override fun usingProxy() = false
            }
        ChatRuntime.enqueue(request)
        ChatRuntime.stop(request)
        assertTrue(request.cancelled)
        assertTrue(latch.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(
            runCatching { ChatService().execute(request) }.exceptionOrNull() is InterruptedException
        )
        ChatRuntime.jobs.clear()
        ChatRuntime.errors.clear()
        ChatRuntime.revisions.clear()
    }

    private val app: Application
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun migrateAndKeepPrivateChatsOutOfStorage() {
        val prefs = app.getSharedPreferences("local", 0)
        prefs.edit().putString("history", """[{"role":"user","content":"legacy"}]""").apply()
        ChatStore.init(app)
        assertEquals("legacy", ChatStore.active().messages.getJSONObject(0).getString("content"))
        val before = prefs.getString("chats_v1", "")
        ChatStore.appendUser(ChatStore.newChat(true), "private text", "Off", false)
        ChatStore.save()
        assertEquals(before, prefs.getString("chats_v1", ""))
        ChatStore.privateChat = null
    }

    @Test
    fun modelSettingsAndActiveRecreation() {
        app.getSharedPreferences("local", 0)
            .edit()
            .putBoolean("asked_notify", true)
            .putInt("font", 20)
            .apply()
        ChatStore.init(app)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val root = controller.get().findViewById<ViewGroup>(android.R.id.content)
        fun text(name: String) =
            root.descendants.filterIsInstance<TextView>().first { it.text == name }
        text("Ultra · Fast").performClick()
        val picker = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertTrue(picker.isShowing)
        val options =
            picker
                .findViewById<ViewGroup>(android.R.id.content)
                .descendants
                .filterIsInstance<TextView>()
        assertTrue(options.any { it.text.contains(ULTRA) })
        picker.dismiss()
        text("Settings").performClick()
        val settings = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertTrue(
            settings
                .findViewById<ViewGroup>(android.R.id.content)
                .descendants
                .filterIsInstance<TextView>()
                .any { it.text.toString() == "Data and privacy" }
        )
        settings.dismiss()
        val c = ChatStore.active()
        ChatStore.appendUser(c, "Request", "Off", false)
        val request = job().copy(id = c.id)
        request.partial = "Streaming now"
        ChatRuntime.enqueue(request)
        controller.recreate()
        assertSame(request, ChatRuntime.active)
        val views = controller.get().findViewById<ViewGroup>(android.R.id.content).descendants
        assertTrue(views.any { it.contentDescription == "Stop generation" })
        assertEquals(1, c.messages.length())
        ChatRuntime.jobs.clear()
        ChatRuntime.errors.clear()
        ChatRuntime.revisions.clear()
        controller.pause().stop().destroy()
    }

    @Test
    fun homeDrawerAndMarkdown() {
        val prefs = app.getSharedPreferences("local", 0)
        prefs.edit().putBoolean("motion", false).putBoolean("asked_notify", true).apply()
        ChatStore.init(app)
        ChatStore.newChat()
        ChatStore.init(app)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        fun layout() {
            root.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            )
            root.layout(0, 0, 1080, 1920)
        }
        layout()
        val drawer = root.descendants.filterIsInstance<DrawerLayout>().first()
        assertTrue(root.descendants.filterIsInstance<TextView>().any { it.text == "Code" })
        root.descendants.first { it.contentDescription == "Conversations" }.performClick()
        assertTrue(drawer.isDrawerOpen(android.view.Gravity.START))
        activity.onBackPressed()
        assertFalse(drawer.isDrawerOpen(android.view.Gravity.START))
        val c = ChatStore.active()
        ChatStore.appendUser(c, "Question", "Off", false)
        c.messages.put(
            org.json
                .JSONObject()
                .put("role", "assistant")
                .put(
                    "sources",
                    org.json
                        .JSONArray()
                        .put(
                            org.json
                                .JSONObject()
                                .put("title", "Demo")
                                .put("url", "https://example.org/article")
                        ),
                )
                .put("content", "# Hello [1]\n\n**World**\n\n```kt\nval a=1\n```")
        )
        controller.recreate()
        val list =
            controller
                .get()
                .findViewById<ViewGroup>(android.R.id.content)
                .descendants
                .filterIsInstance<RecyclerView>()
                .first()
        assertEquals(2, list.adapter!!.itemCount)
        val texts = list.descendants.filterIsInstance<TextView>()
        texts.first { it.text == "1 source" }.performClick()
        assertTrue(texts.any { it.text.contains("example.org") && it.isShown })
        assertTrue(texts.any { it.text == "Copy code" })
        assertTrue(
            list.descendants.filterIsInstance<TextView>().any {
                it.text.toString().contains("World")
            }
        )
        controller.pause().stop().destroy()
    }
}

class HistoryTest {
    @Test
    fun dayBoundaries() {
        val today = LocalDate.of(2026, 1, 1)
        fun group(days: Long) =
            historyGroup(
                false,
                today
                    .minusDays(days)
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli(),
                today,
            )
        assertEquals("Pinned", historyGroup(true, 0))
        assertEquals("Undated", historyGroup(false, 0))
        assertEquals("Today", group(0))
        assertEquals("Yesterday", group(1))
        assertEquals("Previous 7 Days", group(8))
        assertEquals("Older", group(9))
    }
}
