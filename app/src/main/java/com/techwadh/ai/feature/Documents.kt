package com.techwadh.ai

import android.content.Context
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import android.text.*
import android.util.Xml
import java.io.*
import java.util.zip.ZipInputStream
import org.json.*
import org.xmlpull.v1.XmlPullParser

object Documents {
    const val LIMIT = 2_000_000
    private val extensions =
        "txt md markdown csv json xml kt kts java py js ts html css sh sql c cpp h rs go yaml yml pdf docx"
            .split(' ')

    private fun bounded(input: InputStream): ByteArray {
        val buffer = ByteArray(8192)
        val output = ByteArrayOutputStream()
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            require(output.size() + n <= LIMIT)
            output.write(buffer, 0, n)
        }
        return output.toByteArray()
    }

    fun read(context: Context, uri: Uri): Pair<String, String> {
        require(uri.scheme == "content")
        val resolver = context.contentResolver
        val name =
            resolver
                .query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null,
                )!!
                .use {
                    require(it.moveToFirst() && it.getLong(1) <= LIMIT)
                    it.getString(0).replace(Regex("[\\p{Cntrl}/]"), "_").takeLast(100)
                }
        val ext = name.substringAfterLast('.').lowercase()
        require(ext in extensions)
        val text =
            when (ext) {
                "pdf" -> {
                    if (android.os.Build.VERSION.SDK_INT < 35) error("PDF text needs Android 15")
                    resolver.openFileDescriptor(uri, "r")!!.use { fd ->
                        require(fd.statSize in 1..LIMIT.toLong())
                        PdfRenderer(fd).use { pdf ->
                            require(pdf.pageCount <= 80)
                            buildString {
                                for (i in 0 until pdf.pageCount) pdf.openPage(i).use { page ->
                                    if (
                                        android.os.Build.VERSION.SDK_INT >= 35 &&
                                            android.os.ext.SdkExtensions.getExtensionVersion(
                                                android.os.Build.VERSION_CODES.S
                                            ) >= 13
                                    ) {
                                        for (item in page.textContents) {
                                            appendLine(item.text)
                                            require(length <= LIMIT)
                                        }
                                    } else error("PDF text extensions unavailable")
                                }
                            }
                        }
                    }
                }
                "docx" -> {
                    val bytes = resolver.openInputStream(uri)!!.use(::bounded)
                    ZipInputStream(bytes.inputStream()).use { zip ->
                        var total = 0
                        var entries = 0
                        while (true) {
                            val entry = zip.nextEntry ?: error("Missing document")
                            val b = bounded(zip)
                            total += b.size
                            require(total <= LIMIT * 3 && ++entries < 256)
                            if (entry.name == "word/document.xml") {
                                val parser = Xml.newPullParser()
                                parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
                                parser.setInput(b.inputStream(), "UTF-8")
                                val output = StringBuilder()
                                while (parser.nextToken() != XmlPullParser.END_DOCUMENT) {
                                    require(parser.eventType != XmlPullParser.DOCDECL)
                                    if (parser.eventType == XmlPullParser.TEXT)
                                        output.append(parser.text)
                                    if (
                                        parser.eventType == XmlPullParser.END_TAG &&
                                            parser.name.substringAfter(':') == "p"
                                    )
                                        output.appendLine()
                                }
                                return name to output.toString().also { require(it.isNotBlank()) }
                            }
                        }
                    }
                    error("Invalid DOCX")
                }
                else ->
                    resolver.openInputStream(uri)!!.use {
                        bounded(it).decodeToString(throwOnInvalidSequence = true)
                    }
            }
        require(text.isNotBlank() && !text.contains('\u0000'))
        return name to text
    }

    fun chunks(text: String) = text.chunked(900)

    fun backup(chats: List<ChatStore.Conversation>): String {
        val rows = JSONArray()
        chats
            .filterNot { it.temporary }
            .forEach {
                rows.put(
                    JSONObject()
                        .put("title", it.title)
                        .put("pinned", it.pinned)
                        .put("updated", it.updated)
                        .put("messages", it.messages)
                )
            }
        return JSONObject().put("format", "techwadh-1").put("chats", rows).toString()
    }

    fun parse(text: String): List<ChatStore.Conversation> {
        val root = JSONObject(text)
        require(root.getString("format") == "techwadh-1")
        val rows = root.getJSONArray("chats")
        require(rows.length() in 1..2000)
        return (0 until rows.length()).map { i ->
            val row = rows.getJSONObject(i)
            val turns = row.getJSONArray("messages")
            for (k in 0 until turns.length()) {
                val m = turns.getJSONObject(k)
                require(
                    m.getString("role") in listOf("user", "assistant") && m.get("content") is String
                )
                if (m.has("time")) m.getLong("time")
                m.remove("hasReferences")
                m.optJSONArray("sources")?.let { refs ->
                    for (r in 0 until refs.length()) require(
                        Evidence.canonical(refs.getJSONObject(r).getString("url")) != null
                    )
                }
            }
            ChatStore.Conversation(
                java.util.UUID.randomUUID().toString(),
                row.getString("title").take(200),
                row.optBoolean("pinned"),
                turns,
                updated = row.optLong("updated"),
            )
        }
    }

    fun write(out: OutputStream, format: String, text: String) {
        if (format != "pdf") {
            val result =
                when (format) {
                    "csv" ->
                        "line,text\r\n" +
                            text
                                .lineSequence()
                                .mapIndexed { i, line ->
                                    val safe =
                                        if (
                                            line.trimStart().firstOrNull() in
                                                listOf('=', '+', '-', '@')
                                        )
                                            "'" + line
                                        else line
                                    "${i+1},\"" + safe.replace("\"", "\"\"") + "\""
                                }
                                .joinToString("\r\n")
                    else -> text
                }
            out.write(result.toByteArray())
            return
        }
        val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f }
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, 520).build()
        val pdf = PdfDocument()
        try {
            var y = 0
            var page = 1
            while (y < layout.height) {
                val p = pdf.startPage(PdfDocument.PageInfo.Builder(600, 840, page++).create())
                val next =
                    if (layout.height - y <= 760) layout.height
                    else layout.getLineTop(layout.getLineForVertical(y + 760))
                require(next > y)
                p.canvas.clipRect(40, 40, 560, 40 + next - y)
                p.canvas.translate(40f, 40f - y)
                layout.draw(p.canvas)
                pdf.finishPage(p)
                y = next
            }
            pdf.writeTo(out)
        } finally {
            pdf.close()
        }
    }
}
