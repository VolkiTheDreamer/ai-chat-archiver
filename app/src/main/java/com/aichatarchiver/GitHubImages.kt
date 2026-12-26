package com.aichatarchiver

import com.google.gson.JsonArray
import com.google.gson.JsonObject

// Stage the Markdown and image blobs together. Only the last, non-forced ref update publishes them.
internal class GitHubImages(private val request: (String, String, JsonObject?) -> JsonObject) {
    fun upload(archive: Archive, filename: String, branch: String) {
        val head = request("GET", "ref/heads/$branch", null).getAsJsonObject("object").sha()
        val base = request("GET", "commits/$head", null).getAsJsonObject("tree").sha()
        val entries = JsonArray()
        for (image in archive.images) {
            val blob = request("POST", "blobs", JsonObject().apply {
                addProperty("encoding", "base64")
                addProperty("content", image.base64())
            })
            entries.add(file(image.path).apply { addProperty("sha", blob.sha()) })
        }
        entries.add(file(filename).apply { addProperty("content", archive.githubMarkdown()) })
        val tree = request("POST", "trees", JsonObject().apply {
            addProperty("base_tree", base)
            add("tree", entries)
        }).sha()
        if (tree == base) return
        val commit = request("POST", "commits", JsonObject().apply {
            addProperty("message", "Archive ${archive.link.provider.label} conversation with images")
            addProperty("tree", tree)
            add("parents", JsonArray().apply { add(head) })
        })
        request("PATCH", "refs/heads/$branch", JsonObject().apply {
            addProperty("sha", commit.sha())
            addProperty("force", false)
        })
    }

    private fun file(path: String) = JsonObject().apply {
        addProperty("path", "conversations/$path")
        addProperty("mode", "100644")
        addProperty("type", "blob")
    }

    private fun JsonObject.sha(): String = get("sha")?.asString?.takeIf { it.matches(Regex("[0-9a-f]{40,64}")) }
        ?: throw ArchiveException("GitHub nesne kimliğini döndürmedi.")
}
