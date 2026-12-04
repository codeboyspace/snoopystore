package com.quackkey.quickpeek.data

import android.content.Context
import android.net.Uri
import com.quackkey.quickpeek.GifPopupActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.ArrayDeque
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

object SnoopyGifCollection {
    const val DIRECTORY_NAME = "snoopy_store_gifs"

    private const val COLLECTION_PATH = "gifs/"
    private const val SHA_MAP_KEY = "snoopy_gif_sha_map"
    private const val TREE_URL =
        "https://api.github.com/repos/codeboyspace/snoopystore/git/trees/master?recursive=1"
    private const val TREE_BASE_URL =
        "https://api.github.com/repos/codeboyspace/snoopystore/git/trees"
    private const val RAW_URL = "https://raw.githubusercontent.com/codeboyspace/snoopystore"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000

    data class LocalGif(
        val relativePath: String,
        val file: File,
    ) {
        val displayName: String
            get() = file.nameWithoutExtension
    }

    data class SyncResult(
        val downloaded: Int,
        val total: Int,
    )

    internal fun gifIndex(storedIndex: Int, gifCount: Int): Int {
        require(gifCount > 0) { "A GIF index needs a non-empty collection." }
        return Math.floorMod(storedIndex, gifCount)
    }

    suspend fun fetchLatest(context: Context): SyncResult =
        withContext(Dispatchers.IO) {
            fetchLatestBlocking(context.applicationContext)
        }

    suspend fun localGifs(context: Context): List<LocalGif> =
        withContext(Dispatchers.IO) {
            val root = File(context.applicationContext.filesDir, DIRECTORY_NAME)
            if (!root.isDirectory) return@withContext emptyList()

            root.walkTopDown()
                .filter { it.isFile && it.extension.equals("gif", ignoreCase = true) }
                .map { file ->
                    LocalGif(
                        relativePath = file.relativeTo(root).invariantSeparatorsPath,
                        file = file,
                    )
                }
                .sortedBy { it.relativePath.lowercase() }
                .toList()
        }

    suspend fun delete(context: Context, relativePath: String) {
        withContext(Dispatchers.IO) {
            val root = File(context.applicationContext.filesDir, DIRECTORY_NAME).canonicalFile
            val target = File(root, relativePath).canonicalFile
            if (!target.path.startsWith(root.path + File.separator) ||
                !target.isFile ||
                !target.delete()
            ) {
                throw IOException("Could not delete this GIF.")
            }
        }
    }

    private fun fetchLatestBlocking(context: Context): SyncResult {
        val tree = parseTree(fetchText(TREE_URL))
        val commitSha = tree.optString("sha")
        if (commitSha.isBlank()) throw IOException("GitHub returned an invalid collection.")
        val remoteGifs = if (tree.optBoolean("truncated")) {
            collectGifsByDirectory(commitSha)
        } else {
            parseRemoteGifs(tree.optJSONArray("tree"))
        }

        val root = File(context.filesDir, DIRECTORY_NAME)
        if (!root.exists() && !root.mkdirs()) {
            throw IOException("Could not create the local GIF collection.")
        }
        val oldShaMap = readShaMap(context)
        val newShaMap = JSONObject()
        var downloaded = 0

        remoteGifs.forEach { gif ->
            val destination = safeFile(root, gif.relativePath)
            if (destination.isFile && oldShaMap.optString(gif.relativePath) == gif.sha) {
                newShaMap.put(gif.relativePath, gif.sha)
                return@forEach
            }

            val parent = destination.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw IOException("Could not create a folder for ${destination.name}.")
            }
            downloadGif(
                url = rawGifUrl(commitSha, gif.path),
                destination = destination,
            )
            newShaMap.put(gif.relativePath, gif.sha)
            downloaded++
        }

        val remotePaths = remoteGifs.mapTo(HashSet()) { it.relativePath }
        root.walkTopDown()
            .filter { it.isFile && it.extension.equals("gif", ignoreCase = true) }
            .filter { it.relativeTo(root).invariantSeparatorsPath !in remotePaths }
            .forEach { file ->
                if (!file.delete()) throw IOException("Could not remove an outdated GIF.")
            }

        val saved = context.getSharedPreferences(
            GifPopupActivity.PREFERENCES_NAME,
            Context.MODE_PRIVATE,
        ).edit().putString(SHA_MAP_KEY, newShaMap.toString()).commit()
        if (!saved) throw IOException("Could not save collection information.")

        return SyncResult(downloaded = downloaded, total = remoteGifs.size)
    }

    private fun parseRemoteGifs(entries: org.json.JSONArray?): List<RemoteGif> {
        val treeEntries = entries ?: throw IOException("GitHub returned an invalid collection.")
        val gifs = mutableListOf<RemoteGif>()
        for (index in 0 until treeEntries.length()) {
            val entry = treeEntries.optJSONObject(index) ?: continue
            val path = entry.optString("path")
            if (entry.optString("type") != "blob" ||
                !path.startsWith(COLLECTION_PATH) ||
                !path.endsWith(".gif", ignoreCase = true)
            ) {
                continue
            }
            val relativePath = path.removePrefix(COLLECTION_PATH)
            if (!isSafeRelativePath(relativePath)) continue
            val sha = entry.optString("sha")
            if (sha.isBlank()) throw IOException("GitHub returned an invalid GIF entry.")
            gifs += RemoteGif(path, relativePath, sha)
        }
        return gifs
    }

    private fun collectGifsByDirectory(treeSha: String): List<RemoteGif> {
        val root = parseTree(fetchText("$TREE_BASE_URL/$treeSha"))
        val rootEntries = root.optJSONArray("tree")
            ?: throw IOException("GitHub returned an invalid collection.")
        var gifsTreeSha: String? = null
        for (index in 0 until rootEntries.length()) {
            val entry = rootEntries.optJSONObject(index) ?: continue
            if (entry.optString("path") == COLLECTION_PATH.removeSuffix("/") &&
                entry.optString("type") == "tree"
            ) {
                gifsTreeSha = entry.optString("sha")
                break
            }
        }
        val firstTreeSha = gifsTreeSha
            ?: return emptyList()

        val pendingTrees = ArrayDeque<Pair<String, String>>()
        pendingTrees.addLast(firstTreeSha to COLLECTION_PATH.removeSuffix("/"))
        val gifs = mutableListOf<RemoteGif>()
        while (pendingTrees.isNotEmpty()) {
            val (sha, prefix) = pendingTrees.removeFirst()
            val directory = parseTree(fetchText("$TREE_BASE_URL/$sha"))
            if (directory.optBoolean("truncated")) {
                throw IOException("A GIF folder is too large for GitHub to list completely.")
            }
            val entries = directory.optJSONArray("tree")
                ?: throw IOException("GitHub returned an invalid collection.")
            for (index in 0 until entries.length()) {
                val entry = entries.optJSONObject(index) ?: continue
                val name = entry.optString("path")
                if (!isSafeRelativePath(name)) continue
                val path = "$prefix/$name"
                when (entry.optString("type")) {
                    "tree" -> {
                        val childSha = entry.optString("sha")
                        if (childSha.isBlank()) {
                            throw IOException("GitHub returned an invalid GIF folder.")
                        }
                        pendingTrees.addLast(childSha to path)
                    }
                    "blob" -> if (name.endsWith(".gif", ignoreCase = true)) {
                        val blobSha = entry.optString("sha")
                        if (blobSha.isBlank()) {
                            throw IOException("GitHub returned an invalid GIF entry.")
                        }
                        gifs += RemoteGif(
                            path = path,
                            relativePath = path.removePrefix(COLLECTION_PATH),
                            sha = blobSha,
                        )
                    }
                }
            }
        }
        return gifs
    }

    private fun fetchText(url: String): String {
        val connection = openConnection(url)
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IOException("GitHub collection request failed (HTTP $code).")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun parseTree(json: String): JSONObject =
        try {
            JSONObject(json)
        } catch (exception: JSONException) {
            throw IOException("GitHub returned an invalid collection.", exception)
        }

    private fun readShaMap(context: Context): JSONObject {
        val stored = context.getSharedPreferences(
            GifPopupActivity.PREFERENCES_NAME,
            Context.MODE_PRIVATE,
        ).getString(SHA_MAP_KEY, null) ?: return JSONObject()
        return try {
            JSONObject(stored)
        } catch (exception: JSONException) {
            throw IOException("Could not read saved collection information.", exception)
        }
    }

    private fun downloadGif(url: String, destination: File) {
        val temporary = File(destination.parentFile, "${destination.name}.tmp")
        val connection = openConnection(url)
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IOException("Could not download ${destination.name} (HTTP $code).")
            }
            connection.inputStream.use { input ->
                FileOutputStream(temporary).use { output ->
                    val header = ByteArray(6)
                    var headerSize = 0
                    while (headerSize < header.size) {
                        val count = input.read(header, headerSize, header.size - headerSize)
                        if (count < 0) break
                        headerSize += count
                    }
                    val headerText = String(header, 0, headerSize, Charsets.US_ASCII)
                    if (headerSize != 6 || (headerText != "GIF87a" && headerText != "GIF89a")) {
                        throw IOException("${destination.name} is not a valid GIF.")
                    }
                    output.write(header)
                    input.copyTo(output)
                }
            }
            try {
                Files.move(
                    temporary.toPath(),
                    destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temporary.toPath(),
                    destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } catch (exception: IOException) {
            temporary.delete()
            throw exception
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("User-Agent", "SnoopyStore-Android")
            setRequestProperty("Accept", "application/vnd.github+json")
        }

    private fun rawGifUrl(commitSha: String, path: String): String {
        val encodedPath = path.split('/').joinToString("/") { Uri.encode(it) }
        return "$RAW_URL/$commitSha/$encodedPath"
    }

    private fun safeFile(root: File, relativePath: String): File {
        val canonicalRoot = root.canonicalFile
        val file = File(root, relativePath).canonicalFile
        if (!file.path.startsWith(canonicalRoot.path + File.separator)) {
            throw IOException("GitHub returned an invalid GIF path.")
        }
        return file
    }

    private fun isSafeRelativePath(path: String): Boolean =
        path.isNotBlank() &&
            !path.startsWith("/") &&
            path.split('/').all { it.isNotBlank() && it != "." && it != ".." } &&
            '\\' !in path

    private data class RemoteGif(
        val path: String,
        val relativePath: String,
        val sha: String,
    )
}
