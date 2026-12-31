package io.github.l0gic0l.andslice.octoprint

import java.io.File
import java.net.HttpURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * PrusaLink, the server in Prusa's own printers (or on a Raspberry Pi beside an older one). It takes prints and
 * says how they go, but the printer's temperatures, moves and G-code stay with its own screen.
 */
class PrusaLinkClient(baseUrl: String, private val apiKey: String) : PrinterHost {

    private val http = HttpApi(baseUrl, apiKey, "PrusaLink", "PrusaLink did not accept the password. The printer shows it under Settings → Network → PrusaLink.")
    override val baseUrl: String get() = http.baseUrl
    override val remoteControl get() = false

    /** Whether PrusaLink answers at the address, even if only to ask for the password. */
    suspend fun isPrusaLink(): Boolean = withContext(Dispatchers.IO) {
        try {
            val r = http.execute("GET", "/api/version")
            when (r.code) {
                in 200..299 -> JSONObject(r.body).optString("text").startsWith("PrusaLink", true)
                HttpURLConnection.HTTP_UNAUTHORIZED, HttpURLConnection.HTTP_FORBIDDEN -> PrinterAuth.challenge(baseUrl, apiKey)
                else -> false
            }
        } catch (e: Exception) {
            false
        }
    }

    /** Sends a request; one that is refused goes out again, signed with the password or with a fresh challenge. */
    private fun call(method: String, path: String, headers: Map<String, String> = emptyMap(), body: File? = null, onProgress: (Float) -> Unit = {}): HttpApi.Response {
        fun send() = if (body == null) http.execute(method, path, headers = headers) else http.uploadFile(method, path, headers, body, onProgress)
        val first = send()
        if (first.code != HttpURLConnection.HTTP_UNAUTHORIZED && first.code != HttpURLConnection.HTTP_FORBIDDEN) return first
        if (!PrinterAuth.challenge(baseUrl, apiKey)) return first
        return send().also { if (it.code == HttpURLConnection.HTTP_UNAUTHORIZED) PrinterAuth.forget(baseUrl, apiKey) }
    }

    private fun get(path: String): JSONObject = call("GET", path).also(http::check).let { if (it.body.isBlank()) JSONObject() else JSONObject(it.body) }

    override suspend fun version(): OctoPrintVersion = withContext(Dispatchers.IO) {
        val o = get("/api/version")
        val text = o.optString("text").ifBlank { "PrusaLink" }
        OctoPrintVersion(o.optString("server"), o.optString("api"), text)
    }

    override suspend fun status(): PrinterStatus = withContext(Dispatchers.IO) {
        val o = get("/api/v1/status")
        val printer = o.optJSONObject("printer") ?: JSONObject()
        val job = o.optJSONObject("job")
        val state = printer.optString("state").uppercase()
        // Busy or asking for something in the middle of a print is still that print.
        val printing = state == "PRINTING" || (job != null && (state == "BUSY" || state == "ATTENTION"))
        PrinterStatus(
            state = if (state == "ATTENTION") "Needs attention" else state.lowercase().replaceFirstChar { it.uppercase() }.ifEmpty { "Unknown" },
            printing = printing,
            paused = state == "PAUSED",
            ready = state in listOf("IDLE", "READY", "FINISHED", "STOPPED"),
            hotend = printer.temperature("nozzle"),
            bed = printer.temperature("bed"),
            fileName = if (job != null) fileName(job.optLong("id")) else null,
            completion = job?.optNullableDouble("progress"),
            printTimeSeconds = job?.optNullableDouble("time_printing")?.toLong(),
            printTimeLeftSeconds = job?.optNullableDouble("time_remaining")?.toLong(),
            message = printer.optJSONObject("status_printer")?.takeIf { !it.optBoolean("ok", true) }?.optString("message")?.takeIf { it.isNotBlank() },
        )
    }

    private fun JSONObject.temperature(part: String): Temperature? =
        optNullableDouble("temp_$part")?.let { Temperature(it, optNullableDouble("target_$part") ?: 0.0) }

    /** The last job's name: it does not change while the job runs. */
    @Volatile private var named: Pair<Long, String>? = null

    private fun fileName(job: Long): String {
        named?.takeIf { it.first == job }?.let { return it.second }
        val response = call("GET", "/api/v1/job")
        val file = response.takeIf { it.code == HttpURLConnection.HTTP_OK && it.body.isNotBlank() }?.let { JSONObject(it.body).optJSONObject("file") }
        val name = file?.let(::displayName) ?: return "Print"
        named = job to name
        return name
    }

    private fun displayName(file: JSONObject) = file.optString("display_name").ifBlank { file.optString("name") }.ifBlank { null }

    // ------------------------------------------------------------------ files

    private class Storage(val path: String, val writable: Boolean)

    private fun storages(): List<Storage> {
        val list = get("/api/v1/storage").optJSONArray("storage_list")
        return objects(list).filter { it.optBoolean("available", true) && it.optString("path").isNotBlank() }
            .map { Storage("/" + it.optString("path").trim('/'), !it.optBoolean("read_only")) }
    }

    override suspend fun upload(file: File, print: Boolean, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        // Asked first in any case, so the file itself goes out signed.
        val storage = storages().firstOrNull { it.writable }
            ?: throw OctoPrintException("The printer has nowhere to keep the file. Is its USB drive plugged in?")
        val headers = buildMap {
            put("Overwrite", "?1")
            if (print) put("Print-After-Upload", "?1")
        }
        val response = call("PUT", address("${storage.path}/${file.name}"), headers, file, onProgress)
        if (response.code == HttpURLConnection.HTTP_CONFLICT) {
            throw OctoPrintException("The printer is busy, or is printing a file of that name.")
        }
        if (response.code == 507) throw OctoPrintException("The printer has no room for the file.")
        http.check(response)
    }

    override suspend fun files(): List<PrinterFile> = withContext(Dispatchers.IO) {
        val out = mutableListOf<PrinterFile>()
        val folders = ArrayDeque(storages().map { it.path })
        var asked = 0
        // Every folder is a request of its own, to a small computer.
        while (folders.isNotEmpty() && asked++ < MAX_FOLDERS) {
            val folder = folders.removeFirst()
            val response = call("GET", address(folder))
            if (response.code == HttpURLConnection.HTTP_NOT_FOUND) continue
            http.check(response)
            for (f in objects(JSONObject(response.body).optJSONArray("children"))) {
                val path = "$folder/${f.optString("name")}"
                when (f.optString("type")) {
                    "FOLDER" -> folders += path
                    "PRINT_FILE" -> out += PrinterFile(
                        path = path,
                        size = f.optLong("size"),
                        modified = f.optLong("m_timestamp"),
                        thumbnailUrl = thumbnail(f),
                        displayName = displayName(f),
                    )
                }
            }
        }
        out.sortedByDescending { it.modified }
    }

    override suspend fun fileDetails(file: PrinterFile): PrinterFile = withContext(Dispatchers.IO) {
        val o = get(address(file.path))
        file.copy(
            size = o.optLong("size", file.size),
            estimatedSeconds = o.optJSONObject("meta")?.optNullableDouble("estimated_print_time")?.toLong(),
            thumbnailUrl = thumbnail(o) ?: file.thumbnailUrl,
            detailed = true,
        )
    }

    private fun thumbnail(file: JSONObject): String? =
        PrinterHost.resolve("$baseUrl/", file.optJSONObject("refs")?.optString("thumbnail")?.takeIf { it != "null" })

    override suspend fun printFile(path: String) = order("POST", address(path), "The printer is busy, or the file is gone.")

    override suspend fun deleteFile(path: String) = order("DELETE", address(path), "The printer is using that file.")

    private fun address(path: String) = "/api/v1/files" + encodePath(path)

    // ------------------------------------------------------------------ the running job

    override suspend fun pauseOrResume() {
        val (id, state) = job()
        order("PUT", "/api/v1/job/$id/" + if (state == "PAUSED") "resume" else "pause", "The printer cannot do that right now.")
    }

    override suspend fun cancel() {
        order("DELETE", "/api/v1/job/${job().first}", "The printer cannot stop the print right now.")
    }

    private suspend fun job(): Pair<Long, String> = withContext(Dispatchers.IO) {
        val o = get("/api/v1/status")
        val job = o.optJSONObject("job") ?: throw OctoPrintException("Nothing is printing.")
        job.optLong("id") to o.optJSONObject("printer")?.optString("state").orEmpty().uppercase()
    }

    private suspend fun order(method: String, path: String, busy: String) = withContext(Dispatchers.IO) {
        val response = call(method, path)
        if (response.code == HttpURLConnection.HTTP_CONFLICT || response.code == HttpURLConnection.HTTP_NOT_FOUND) throw OctoPrintException(busy)
        http.check(response)
    }

    // ------------------------------------------------------------------ camera

    /** The pictures of the first camera set up in PrusaLink; Prusa's printers keep none themselves. */
    override suspend fun webcam(): Webcam? = withContext(Dispatchers.IO) {
        val response = call("GET", "/api/v1/cameras")
        if (response.code !in 200..299 || response.body.isBlank()) return@withContext null
        val cameras = JSONObject(response.body).optJSONArray("camera_list")
        if (cameras == null || cameras.length() == 0) null else Webcam(null, "$baseUrl/api/v1/cameras/snap")
    }

    // ------------------------------------------------------------------ what PrusaLink leaves to the printer

    private fun missing(): Nothing = throw OctoPrintException("PrusaLink does not offer this. Use the printer's own screen.")

    override suspend fun setTemperature(heater: Heater, celsius: Int) = missing()
    override suspend fun moveZOffset(mm: Double) = missing()
    override suspend fun home() = missing()
    override suspend fun jog(x: Double, y: Double, z: Double) = missing()
    override suspend fun sendGcode(script: String) = missing()
    override suspend fun emergencyStop() = missing()

    private fun objects(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }

    private companion object {
        const val MAX_FOLDERS = 25
    }
}
