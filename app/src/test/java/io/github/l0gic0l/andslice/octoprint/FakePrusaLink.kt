package io.github.l0gic0l.andslice.octoprint

import java.security.MessageDigest

/** Answers like the PrusaLink in a Prusa printer: signed requests only, files on a USB drive. */
class FakePrusaLink(
    private val password: String = "secret",
    /** Newer firmware sends one, and counts what is signed with a nonce. */
    private val qop: Boolean = false,
    private val takesKey: Boolean = false,
) {
    private var nonce = "n0"
    private var lastCount = 0
    var state = "PRINTING"
    var job = true
    var storages = """{"type":"USB","path":"/usb","name":"usb","read_only":false,"available":true}"""

    /** The nonce is used up, as after the printer restarts. */
    fun renew() { nonce += "x"; lastCount = 0 }

    val server = FakeHttpServer(
        headers = { code -> if (code == 401) "WWW-Authenticate: Digest realm=\"Printer API\", nonce=\"$nonce\"${if (qop) ", qop=\"auth\", algorithm=MD5" else ""}, stale=\"false\"\r\n" else "" },
    ) { r -> if (signed(r)) respond(r) else 401 to "" }

    fun close() = server.close()

    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun signed(r: FakeHttpServer.Request): Boolean {
        if (takesKey && r.headers["x-api-key"] == password) return true
        val f = Regex("""(\w+)=(?:"([^"]*)"|([^\s,"]+))""").findAll(r.headers["authorization"] ?: return false)
            .associate { it.groupValues[1] to it.groupValues[2] + it.groupValues[3] }
        if (f["nonce"] != nonce || f["uri"] != r.path || f["username"] != "maker") return false
        val a = md5("maker:Printer API:$password")
        val b = md5("${r.method}:${r.path}")
        if (!qop) return f["response"] == md5("$a:$nonce:$b") && "qop" !in f
        val count = f.getValue("nc").toInt(16)
        if (count <= lastCount) return false
        lastCount = count
        return f["response"] == md5("$a:$nonce:${f["nc"]}:${f["cnonce"]}:auth:$b")
    }

    private fun respond(r: FakeHttpServer.Request): Pair<Int, String> = when (r.method + " " + r.path) {
        "GET /api/version" -> 200 to """{"api":"2.0.0","server":"2.1.2","nozzle_diameter":0.4,"text":"PrusaLink","hostname":"mk4","capabilities":{"upload-by-put":true}}"""
        "GET /api/v1/status" -> 200 to """{${if (job) """"job":{"id":129,"progress":42.0,"time_remaining":900,"time_printing":600},""" else ""}
            "printer":{"state":"$state","temp_bed":60.1,"target_bed":60.0,"temp_nozzle":214.8,"target_nozzle":215.0,"axis_z":4.2,"flow":100,"speed":100,
            "fan_hotend":0,"fan_print":0,"status_printer":{"ok":${state != "ATTENTION"},"message":"${if (state == "ATTENTION") "Filament ran out." else "OK"}"}}}"""
        "GET /api/v1/job" -> if (!job) 204 to "" else 200 to """{"id":129,"state":"$state","progress":42.0,"file":{"name":"BRACKE~1.BGC","display_name":"bracket_long_name.bgcode","path":"/usb"}}"""
        "GET /api/v1/storage" -> 200 to """{"storage_list":[$storages]}"""
        "GET /api/v1/files/usb" -> 200 to """{"type":"FOLDER","name":"usb","children":[
            {"name":"BRACKE~1.BGC","display_name":"bracket_long_name.bgcode","type":"PRINT_FILE","size":4200000,"m_timestamp":1760000000,"refs":{"thumbnail":"/thumb/s/usb/BRACKE~1.BGC"}},
            {"name":"FW.BBF","display_name":"fw.bbf","type":"FIRMWARE","size":1,"m_timestamp":1},
            {"name":"PARTS","display_name":"Parts","type":"FOLDER","m_timestamp":1}]}"""
        "GET /api/v1/files/usb/PARTS" -> 200 to """{"type":"FOLDER","children":[{"name":"HOOK.GCO","display_name":"hook.gcode","type":"PRINT_FILE","size":1800000,"m_timestamp":1770000000}]}"""
        "GET /api/v1/files/usb/BRACKE~1.BGC", "GET /api/v1/files/usb/BRACKE%7E1.BGC" -> 200 to """{"name":"BRACKE~1.BGC","type":"PRINT_FILE","size":4200000,"meta":{"estimated_print_time":1500}}"""
        "PUT /api/v1/files/usb/part%20one.gcode" -> 201 to ""
        "POST /api/v1/files/usb/PARTS/HOOK.GCO" -> if (job) 409 to "" else 204 to ""
        "PUT /api/v1/job/129/pause", "PUT /api/v1/job/129/resume", "DELETE /api/v1/job/129", "DELETE /api/v1/files/usb/PARTS/HOOK.GCO" -> 204 to ""
        else -> 404 to ""
    }
}
