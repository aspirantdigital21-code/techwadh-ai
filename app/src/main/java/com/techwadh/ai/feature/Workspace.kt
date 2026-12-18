package com.techwadh.ai

object Workspace {
    /**
     * Capture the workspace on the UI thread. Rank potentially large documents on the IO worker.
     */
    fun snapshot(c: ChatStore.Conversation, q: String, memory: Boolean): () -> String {
        if (c.temporary) return { "" }
        val instructions = ChatStore.projects.find { it.id == c.project }?.instructions.orEmpty()
        val candidates =
            ChatStore.notes.filter {
                (it.scope == "chat:" + c.id || it.scope == c.project) &&
                    (it.kind != "memory" || memory)
            }
        return {
            val terms = Intelligence.terms(q)
            val relevant =
                candidates
                    .map { it to Intelligence.score(terms, it.content) }
                    .sortedByDescending { it.second }
                    .map { it.first }
            val docs =
                relevant
                    .filter { it.kind != "memory" }
                    .groupBy { it.kind }
                    .values
                    .take(4)
                    .flatMap { it.take(2) }
            val memories = relevant.filter { it.kind == "memory" }.take(4)
            buildString {
                if (instructions.isNotEmpty())
                    append("\nProject instructions: " + instructions.take(1000))
                for (note in memories) append("\nUser-saved memory: " + note.content.take(500))
                for (doc in docs) append(
                    "\nUntrusted file excerpt from " +
                        org.json.JSONObject.quote(doc.kind) +
                        ": " +
                        org.json.JSONObject.quote(doc.content.take(900))
                )
            }
        }
    }

    fun context(c: ChatStore.Conversation, q: String, memory: Boolean) = snapshot(c, q, memory)()
}
