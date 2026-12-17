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
        ChatRuntime.active = work
        controller.pause().stop()
        assertFalse(work.cancelled)
        controller.restart().start().resume()
        app.getSharedPreferences("local", 0).edit().putBoolean("background", false).apply()
        controller.pause().stop()
        assertTrue(work.cancelled)
        ChatRuntime.active = null
        controller.destroy()
    }

    @org.junit.Before
    fun resetProcessState() {
        ChatStore::class
            .java
            .getDeclaredField("initialized")
            .apply { isAccessible = true }
            .setBoolean(null, false)
        ChatStore.chats.clear()
        ChatStore.privateChat = null
        ChatRuntime.active = null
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

    private class Fake(val data: String, val status: Int = 200) :
        java.net.HttpURLConnection(java.net.URL("https://example.com")) {
        var closed = false

        override fun getResponseCode() = status

        override fun getContentType() = "text/event-stream"

        override fun getOutputStream() = java.io.ByteArrayOutputStream()

        override fun getInputStream() = data.byteInputStream()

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
        ChatRuntime.active = request
        ChatRuntime.stop()
        assertTrue(request.cancelled)
        assertTrue(latch.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(
            runCatching { ChatService().execute(request) }.exceptionOrNull() is InterruptedException
        )
        ChatRuntime.active = null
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
        ChatRuntime.active = request
        controller.recreate()
        assertSame(request, ChatRuntime.active)
        val views = controller.get().findViewById<ViewGroup>(android.R.id.content).descendants
        assertTrue(views.any { it.contentDescription == "Stop generation" })
        assertEquals(1, c.messages.length())
        ChatRuntime.active = null
        controller.pause().stop().destroy()
    }

    @Test
    fun homeDrawerAndMarkdown() {
        val prefs = app.getSharedPreferences("local", 0)
        prefs.edit().putBoolean("motion", false).putBoolean("asked_notify", true).apply()
        ChatStore.init(app)
        ChatStore.newChat()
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
