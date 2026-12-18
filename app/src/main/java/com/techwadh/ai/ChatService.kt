package com.techwadh.ai

import android.app.*
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

object ChatRuntime {
    val drafts = mutableMapOf<String, String>()

    data class Job(
        val id: String,
        val prompt: String,
        val history: JSONArray,
        val nvidia: String,
        val tavily: String,
        val model: String,
        val search: String,
        val deep: Boolean,
        val instructions: String,
        val tokens: Int,
        val temperature: Double,
        val notifications: Boolean,
        val background: Boolean,
    ) {
        val request = java.util.UUID.randomUUID().toString()
        val number = java.util.concurrent.ThreadLocalRandom.current().nextInt(1000, Int.MAX_VALUE)
        val links = java.util.concurrent.ConcurrentHashMap.newKeySet<HttpURLConnection>()
        val searches = java.util.concurrent.atomic.AtomicInteger()
        var cache = false
        var cacheHit = false
        var depth = 0
        var planWithAI = false
        var plan = emptyList<String>()
        var autoTitle = false
        var fallback = ""
        var actualModel = model
        var budget = 16384
        var timeout = 180
        var persistent = false
        var previousScope: String? = null
        var retries = 0
        var allowRetry = false
        @Volatile var waitingSince = 0L
        @Volatile var firstMs = -1L
        var estimate = 0
        var inputTokens = -1
        var outputTokens = -1
        var limited = false
        var workspace: () -> String = { "" }
        @Volatile var expired = false

        fun disconnect() {
            val all = links.toList() + listOfNotNull(connection)
            Thread { all.distinct().forEach { runCatching { it.disconnect() } } }.start()
        }

        fun checkpoint() {
            if (!persistent) return
            val row = Pending(id, request, partial, sources.toString(), model)
            ChatStore.dispatch { it.dao.put(row) }
        }

        override fun toString() = "Generation($request)"

        var replaceIndex: Int? = null
        val events = java.util.concurrent.CopyOnWriteArrayList<String>()
        @Volatile
        var phase = "Connecting…"
            set(value) {
                if (field != value) {
                    events.add(field.removeSuffix("…"))
                    field = value
                }
            }

        @Volatile var partial = ""
        @Volatile var cancelled = false
        @Volatile var connection: HttpURLConnection? = null
        @Volatile var sources = JSONArray()
        @Volatile var usage = -1
        val started = SystemClock.elapsedRealtime()
    }

    val jobs = linkedMapOf<String, Job>()
    val errors = mutableMapOf<String, String>()
    val revisions = mutableMapOf<String, Int>()

    fun revision() = revisions[ChatStore.active().id] ?: 0

    val active
        get() = jobs[ChatStore.active().id]

    fun enqueue(job: Job): Boolean {
        if (job.id in jobs) return false
        jobs[job.id] = job
        errors.remove(job.id)
        return true
    }

    fun complete(j: Job, error: String): Boolean {
        if (jobs[j.id] !== j) return false
        jobs.remove(j.id)
        errors[j.id] = error
        revisions[j.id] = (revisions[j.id] ?: 0) + 1
        return true
    }

    fun stop(j: Job? = active) {
        j ?: return
        j.cancelled = true
        j.phase = "Stopping…"
        j.disconnect()
    }
}

class ChatService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val manager
        get() = getSystemService(NotificationManager::class.java)

    private val scope =
        kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate
        )
    private val running = mutableSetOf<String>()
    private val watchdog = Executors.newSingleThreadScheduledExecutor()
    private var foregroundId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        manager.createNotificationChannel(
            NotificationChannel("chat_work", "AI processing", NotificationManager.IMPORTANCE_LOW)
        )
        manager.createNotificationChannel(
            NotificationChannel(
                "chat_done",
                "AI completion",
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        )
    }

    private fun notification(j: ChatRuntime.Job, done: Boolean = false): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open =
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("open_chat", j.id)
        val b =
            Notification.Builder(this, if (done) "chat_done" else "chat_work")
                .setSmallIcon(R.drawable.ic_mark)
                .setGroup("techwadh.responses")
                .setContentTitle("Techwadh AI")
                .setContentText(
                    if (done) "Your response is ready"
                    else if (j.id in running) "Processing your response" else "Queued"
                )
                .setContentIntent(PendingIntent.getActivity(this, j.number, open, flags))
                .setOngoing(!done)
                .setOnlyAlertOnce(true)
                .setAutoCancel(done)
        if (!done) {
            val stop =
                Intent(this, ChatService::class.java)
                    .setAction("stop")
                    .putExtra("request", j.request)
            b.setProgress(0, 0, true)
                .addAction(
                    Notification.Action.Builder(
                            android.graphics.drawable.Icon.createWithResource(
                                this,
                                R.drawable.ic_stop,
                            ),
                            "Stop",
                            PendingIntent.getService(this, j.number, stop, flags),
                        )
                        .build()
                )
        }
        return b.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            ChatRuntime.jobs.values
                .firstOrNull { it.request == intent.getStringExtra("request") }
                ?.let { ChatRuntime.stop(it) }
        }
        schedule()
        return START_NOT_STICKY
    }

    private fun schedule() {
        val pending = ChatRuntime.jobs.values.toList()
        val removed = pending.filter { it.cancelled && it.id !in running }
        if (removed.isNotEmpty()) {
            for (j in removed) {
                ChatRuntime.complete(j, "Cancelled")
                manager.cancel(j.number)
                ChatStore.find(j.id)?.let { ChatStore.persist(it, true) }
            }
            schedule()
            return
        }
        if (pending.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundId = 0
            stopSelf()
            return
        }
        val limit = getSharedPreferences("local", 0).getInt("parallel", 2).coerceIn(1, 3)
        val launchable =
            pending.filter { it.id !in running }.take((limit - running.size).coerceAtLeast(0))
        running.addAll(launchable.map { it.id })
        try {
            for (j in pending) {
                if (j.id !in running && !j.cancelled) j.phase = "Queued…"
                if (j === pending.first()) {
                    foregroundId = j.number
                    startForeground(j.number, notification(j))
                } else manager.notify(j.number, notification(j))
            }
        } catch (e: RuntimeException) {
            for (j in pending) {
                ChatRuntime.stop(j)
                if (j in launchable || j.id !in running) {
                    ChatRuntime.complete(j, "Background work unavailable. Reopen and retry.")
                    ChatStore.find(j.id)?.let { ChatStore.persist(it, true) }
                    running.remove(j.id)
                }
            }
            if (running.isEmpty()) stopSelf()
            return
        }
        for (j in launchable) scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val alarm =
                watchdog.schedule(
                    {
                        j.expired = true
                        j.disconnect()
                    },
                    j.timeout.toLong(),
                    java.util.concurrent.TimeUnit.SECONDS,
                )
            val firstToken =
                watchdog.scheduleWithFixedDelay(
                    {
                        val start = j.waitingSince
                        if (
                            start > 0 &&
                                j.firstMs < 0 &&
                                SystemClock.elapsedRealtime() - start >
                                    (if (j.deep) 120000L else 60000L)
                        ) {
                            j.expired = true
                            j.disconnect()
                        }
                    },
                    1,
                    1,
                    java.util.concurrent.TimeUnit.SECONDS,
                )
            var error = ""
            try {
                if (j.cancelled) throw InterruptedException()
                j.phase = "Connecting…"
                execute(j)
                if (j.autoTitle && j.actualModel == j.model && !j.cancelled) {
                    j.phase = "Naming conversation…"
                    val title =
                        runCatching {
                                engine.auxiliary(
                                    j,
                                    "Return only a short title in the same language for this conversation, maximum eight words. Do not answer the question.",
                                    j.prompt,
                                    40,
                                )
                            }
                            .getOrNull()
                    if (
                        title != null &&
                            title.length in 2..75 &&
                            !title.contains('\n') &&
                            !title.contains('<')
                    ) {
                        main.post {
                            val chat = ChatStore.find(j.id)
                            if (
                                chat != null &&
                                    !chat.temporary &&
                                    !chat.renamed &&
                                    !j.cancelled &&
                                    chat.messages.length() == 1
                            )
                                chat.title = title.trim('"')
                        }
                    }
                }
            } catch (e: Exception) {
                error =
                    when (e) {
                        is java.net.SocketTimeoutException -> "Provider timed out. Retry."
                        is java.net.UnknownHostException ->
                            "Offline or provider unavailable. Check connectivity."
                        is org.json.JSONException -> "Invalid provider response. Retry."
                        is ProviderEngine.ApiException -> e.message.orEmpty()
                        else -> "Connection interrupted. Check your network and retry."
                    }
            } finally {
                firstToken.cancel(false)
                alarm.cancel(false)
                main.post { finish(j, if (j.expired) "Request deadline reached." else error) }
            }
        }
    }

    private fun finish(j: ChatRuntime.Job, error: String) {
        if (!ChatRuntime.complete(j, if (j.cancelled) "Cancelled" else error)) return
        val c = ChatStore.find(j.id)
        val success = !j.cancelled && error.isEmpty()
        if (c != null) {
            if (j.partial.isNotBlank()) {
                val state =
                    when {
                        j.cancelled -> "Cancelled"
                        j.limited -> "Output limit reached"
                        !success -> "Interrupted"
                        else -> "Completed"
                    }
                val m =
                    JSONObject()
                        .put("time", System.currentTimeMillis())
                        .put("role", "assistant")
                        .put("content", j.partial)
                        .put("model", j.actualModel)
                        .put("sources", j.sources)
                        .put("elapsed", (SystemClock.elapsedRealtime() - j.started) / 1000)
                        .put("requestId", j.request)
                        .put("state", state)
                        .put("usage", j.usage)
                        .put("inputTokens", j.inputTokens)
                        .put("outputTokens", j.outputTokens)
                        .put("firstMs", j.firstMs)
                        .put("searchCount", j.searches.get())
                        .put("cacheHit", j.cacheHit)
                        .put("retries", j.retries)
                        .put("contextEstimate", j.estimate)
                        .put("incomplete", !success)
                val index = j.replaceIndex
                if (index != null && success) {
                    val old = c.messages.getJSONObject(index)
                    val alternatives = old.optJSONArray("alternatives") ?: JSONArray()
                    val copy = JSONObject(old.toString()).apply { remove("alternatives") }
                    m.put("alternatives", alternatives.put(copy))
                    c.messages.put(index, m)
                    c.persisted = minOf(c.persisted, index)
                } else if (index == null) c.messages.put(m)
            }
            ChatStore.persist(c, true)
        }
        running.remove(j.id)
        if (foregroundId == j.number) stopForeground(STOP_FOREGROUND_REMOVE)
        manager.cancel(j.number)
        if (success && j.notifications && c != null && !c.temporary)
            runCatching { manager.notify(j.number, notification(j, true)) }
        schedule()
    }

    internal var connectionFactory: (URL) -> HttpURLConnection = {
        it.openConnection() as HttpURLConnection
    }
    private val engine = ProviderEngine { url -> connectionFactory(url) }

    internal fun execute(j: ChatRuntime.Job) = engine.execute(j)

    override fun onTimeout(startId: Int, fgsType: Int) {
        for (job in ChatRuntime.jobs.values.toList()) {
            ChatRuntime.stop(job)
            ChatRuntime.complete(job, "Android stopped background processing. Retry.")
            manager.cancel(job.number)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        watchdog.shutdownNow()
        super.onDestroy()
    }
}
