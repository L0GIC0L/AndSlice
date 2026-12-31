package io.github.l0gic0l.andslice.octoprint

import io.github.l0gic0l.andslice.monitor.PrintOutcome
import io.github.l0gic0l.andslice.monitor.PrintProgress
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PrusaLinkClientTest {
    private var fake = FakePrusaLink()
    private val asked get() = fake.server.requests.map { it.method + " " + it.path }

    @After fun close() = fake.close()

    private fun use(other: FakePrusaLink) { fake.close(); fake = other }
    private fun connect(key: String = "secret") = runBlocking { PrinterHost.connect(fake.server.url, key) }

    @Test
    fun findsPrusaLinkAndSignsWithThePassword() = runBlocking {
        val host = connect()
        assertTrue(host is PrusaLinkClient)
        assertFalse(host.remoteControl)
        assertEquals("PrusaLink", host.version().text)
        val s = host.status()
        assertEquals("Printing", s.state)
        assertTrue(s.printing)
        assertEquals("bracket_long_name.bgcode", s.fileName)
        assertEquals(42.0, s.completion!!, 0.0)
        assertEquals(900L, s.printTimeLeftSeconds)
        assertEquals(Temperature(214.8, 215.0), s.hotend)
        assertEquals(Temperature(60.1, 60.0), s.bed)
        host.status()
        assertEquals("the name is asked for once", 1, asked.count { it == "GET /api/v1/job" })
        assertNull(host.webcam())
    }

    @Test
    fun countsWhatItSignsWhenTheServerWantsThat() = runBlocking {
        use(FakePrusaLink(qop = true))
        val host = connect("maker:secret")
        repeat(3) { host.status() }
        fake.renew()
        assertTrue(host.status().printing)
    }

    @Test
    fun usesAnApiKeyAsItIs() = runBlocking {
        use(FakePrusaLink(takesKey = true))
        connect().status()
        assertTrue(fake.server.requests.none { "authorization" in it.headers })
    }

    @Test
    fun saysThatThePasswordIsWrong() {
        val host = connect("nonsense")
        assertTrue(host is PrusaLinkClient)
        val e = assertThrows(OctoPrintException::class.java) { runBlocking { host.status() } }
        assertTrue(e.message!!, "password" in e.message!!)
    }

    @Test
    fun sendsAFileSignedAtTheFirstTry() = runBlocking {
        val file = File.createTempFile("part", ".gcode").let { File(it.parentFile, "part one.gcode").apply { writeText("G28\n".repeat(50_000)) } }
        var progress = 0f
        connect().upload(file, print = true) { progress = it }
        val puts = fake.server.requests.filter { it.method == "PUT" }
        assertEquals(1, puts.size)
        assertEquals("?1", puts[0].headers["print-after-upload"])
        assertEquals("?1", puts[0].headers["overwrite"])
        assertEquals(file.readText(), puts[0].body)
        assertEquals(1f, progress, 0f)
        file.delete()
        Unit
    }

    @Test
    fun saysWhenThereIsNoDrive() {
        fake.storages = """{"type":"USB","path":"/usb","available":false}"""
        val e = assertThrows(OctoPrintException::class.java) { runBlocking { connect().upload(File("x.gcode"), false) } }
        assertTrue("USB" in e.message!!)
    }

    @Test
    fun listsFilesOfAllFoldersByTheirLongNames() = runBlocking {
        val host = connect()
        val files = host.files()
        assertEquals(listOf("hook.gcode", "bracket_long_name.bgcode"), files.map { it.name })
        assertEquals("/usb/PARTS/HOOK.GCO", files[0].path)
        assertEquals("${fake.server.url}/thumb/s/usb/BRACKE~1.BGC", files[1].thumbnailUrl)
        val detailed = host.fileDetails(files[1])
        assertEquals(1500L, detailed.estimatedSeconds)
        assertEquals("bracket_long_name.bgcode", detailed.name)
        assertEquals(files[1].thumbnailUrl, detailed.thumbnailUrl)
        assertThrows(OctoPrintException::class.java) { runBlocking { host.printFile(files[0].path) } }
        fake.job = false
        host.printFile(files[0].path)
        host.deleteFile(files[0].path)
    }

    @Test
    fun pausesResumesAndStopsTheJob() = runBlocking {
        val host = connect()
        host.pauseOrResume()
        fake.state = "PAUSED"
        assertTrue(host.status().paused)
        host.pauseOrResume()
        host.cancel()
        assertEquals(
            listOf("PUT /api/v1/job/129/pause", "PUT /api/v1/job/129/resume", "DELETE /api/v1/job/129"),
            asked.filter { "/job/" in it },
        )
        fake.job = false
        assertEquals("Nothing is printing.", assertThrows(OctoPrintException::class.java) { runBlocking { host.cancel() } }.message)
    }

    @Test
    fun aPrintThatNeedsSomethingGoesOnAndOneThatEndedSaysHow() = runBlocking {
        val host = connect()
        val running = host.status()
        fake.state = "ATTENTION"
        val asks = host.status()
        assertTrue(PrintProgress.active(asks))
        assertEquals("Filament ran out.", asks.message)
        fake.job = false
        fake.state = "FINISHED"
        assertEquals(PrintOutcome.Finished, PrintProgress.outcome(running, host.status()))
        fake.state = "STOPPED"
        assertEquals(PrintOutcome.Canceled, PrintProgress.outcome(running, host.status()))
        fake.state = "ERROR"
        assertEquals(PrintOutcome.Failed, PrintProgress.outcome(running, host.status()))
    }

    @Test
    fun picturesAreSignedToo() = runBlocking {
        connect().status()
        fake.renew()
        val c = PrinterAuth.open("${fake.server.url}/api/version", "secret")
        assertEquals(200, c.responseCode)
        c.disconnect()
    }
}
