package com.techwadh.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.descendants
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** Android view renders with synthetic content, no network calls or device chrome. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenRenderTest {
    private fun draw(root: View, name: String) {
        root.measure(
            View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1688, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, 780, 1688)
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val dir = File("build/reports/native-views").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    @Test
    fun screens() {
        ChatStore.openDatabase = {
            androidx.room.Room.inMemoryDatabaseBuilder(it, Vault::class.java)
                .allowMainThreadQueries()
                .build()
        }
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("local", 0)
            .edit()
            .putBoolean("asked_notify", true)
            .putBoolean("motion", false)
            .apply()
        ChatStore.init(app)
        ChatRuntime.jobs.clear()
        ChatStore.chats.clear()
        val c = ChatStore.newChat()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        fun root() = controller.get().findViewById<ViewGroup>(android.R.id.content)
        fun click(text: String) =
            root().descendants.filterIsInstance<TextView>().first { it.text == text }.performClick()
        draw(root(), "home")
        org.junit.Assert.assertFalse(
            root().descendants.filterIsInstance<TextView>().any {
                it.isShown && it.text.isEmpty() && it.compoundDrawables.first() != null
            }
        )
        root().descendants.first { it.contentDescription == "Web search and tools" }.performClick()
        val tools = ShadowDialog.getLatestDialog()
        draw(tools.window!!.decorView, "tools")
        tools
            .findViewById<ViewGroup>(android.R.id.content)
            .descendants
            .filterIsInstance<TextView>()
            .first { it.text.toString() == "Research depth" }
            .performClick()
        val research = ShadowDialog.getLatestDialog()
        draw(research.window!!.decorView, "research")
        research.dismiss()
        ChatStore.projects.add(Project("sample", "Kotlin study", "A sample workspace", ""))
        controller.get().projects()
        val workspaces = ShadowDialog.getLatestDialog()
        draw(workspaces.window!!.decorView, "projects")
        workspaces.dismiss()
        ChatStore.projects.clear()
        controller.get().memories()
        val memory = ShadowDialog.getLatestDialog()
        draw(memory.window!!.decorView, "memory")
        memory.dismiss()
        click("Ultra · Fast")
        val model = ShadowDialog.getLatestDialog()
        draw(model.window!!.decorView, "model")
        model.dismiss()
        ChatStore.appendUser(c, "How does Kotlin handle null values?", "Off", false)
        c.messages.put(
            JSONObject()
                .put("role", "assistant")
                .put(
                    "content",
                    "## Safe calls in Kotlin\n\nA **safe call** returns null when the receiver is null. [1]\n\n```kotlin\nval size = name?.length\n```\n\nUse `?:` to provide a fallback.",
                )
                .put(
                    "sources",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("title", "Null safety")
                                .put("url", "https://kotlinlang.org/docs/null-safety.html")
                        ),
                )
        )
        ChatStore.newChat().apply {
            title = "Writing a project brief"
            pinned = true
        }
        ChatStore.select(c.id)
        controller.recreate()
        draw(root(), "chat")
        click("1 source")
        draw(root(), "sources")
        root().descendants.first { it.contentDescription == "Conversations" }.performClick()
        draw(root(), "drawer")
        click("Settings")
        val settings = ShadowDialog.getLatestDialog()
        draw(settings.window!!.decorView, "settings")
        settings.dismiss()
        val next = ChatStore.newChat()
        ChatStore.appendUser(next, "Explain safe calls in Kotlin", "Off", false)
        ChatRuntime.jobs[next.id] =
            ChatRuntime.Job(
                next.id,
                "Explain safe calls in Kotlin",
                JSONArray(),
                "",
                "",
                ULTRA,
                "Off",
                false,
                "",
                2048,
                .3,
                false,
                true,
            )
        controller.recreate()
        draw(root(), "loading")
        ChatRuntime.jobs.getValue(next.id).phase = "Generating response…"
        ChatRuntime.jobs.getValue(next.id).partial =
            "## Safe calls\n\nThis is **bold** and `nullable`.\n\n```kotlin\nval length = name?.length"
        controller.recreate()
        draw(root(), "streaming")
        val streaming =
            root().descendants.filterIsInstance<TextView>().map { it.text.toString() }.toList()
        org.junit.Assert.assertTrue(streaming.any { it.contains("This is bold") })
        org.junit.Assert.assertTrue("Copy code" in streaming)
        ChatRuntime.jobs.clear()
        controller.pause().stop().destroy()
    }
}
