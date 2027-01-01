package io.github.l0gic0l.andslice

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/** A plate kept in the app: its 3MF project and a picture of it, in a folder of their own. */
data class SavedPlate(val folder: File, val name: String, val printer: String, val objects: Int, val savedAt: Long) {
    val project: File get() = File(folder, PROJECT)
    /** Missing when the 3D view could not be copied. */
    val picture: File get() = File(folder, PICTURE)

    companion object {
        const val PROJECT = "plate.3mf"
        const val PICTURE = "picture.jpg"
        const val DETAILS = "plate.json"
    }
}

/** The plates kept in [root], the latest first. Everything but [all] touches files, so not for the main thread. */
class SavedPlates(private val root: File) {
    var all by mutableStateOf<List<SavedPlate>>(emptyList()); private set

    fun named(name: String): SavedPlate? = all.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    fun load() {
        all = root.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }.orEmpty().mapNotNull(::read).sortedByDescending { it.savedAt }
    }

    private fun read(folder: File): SavedPlate? = try {
        val o = JSONObject(File(folder, SavedPlate.DETAILS).readText())
        SavedPlate(folder, o.getString("name"), o.optString("printer"), o.optInt("objects"), o.optLong("saved")).takeIf { it.project.exists() }
    } catch (_: Exception) {
        null
    }

    /** Keeps what [write] puts in the project file as [name], in place of a plate that already has that name. */
    fun save(name: String, printer: String, objects: Int, picture: Bitmap?, now: Long = System.currentTimeMillis(), write: (File) -> Unit) {
        // Complete before it takes the place of the old one, so that a full disk costs nothing.
        val draft = File(root, ".draft").apply { deleteRecursively() }
        if (!draft.mkdirs()) throw IOException("Cannot write to the app's storage.")
        try {
            write(File(draft, SavedPlate.PROJECT))
            picture?.let { p -> File(draft, SavedPlate.PICTURE).outputStream().use { p.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
            describe(draft, SavedPlate(draft, name.trim(), printer, objects, now))
            val old = named(name)
            if (!draft.renameTo(File(root, UUID.randomUUID().toString()))) throw IOException("Cannot write to the app's storage.")
            old?.folder?.deleteRecursively()
        } finally {
            draft.deleteRecursively()
            load()
        }
    }

    fun rename(plate: SavedPlate, name: String) {
        describe(plate.folder, plate.copy(name = name.trim()))
        load()
    }

    fun delete(plate: SavedPlate) {
        plate.folder.deleteRecursively()
        load()
    }

    private fun describe(folder: File, plate: SavedPlate) {
        val text = JSONObject().put("name", plate.name).put("printer", plate.printer).put("objects", plate.objects).put("saved", plate.savedAt).toString()
        val temp = File(folder, SavedPlate.DETAILS + ".new").apply { writeText(text) }
        if (!temp.renameTo(File(folder, SavedPlate.DETAILS))) throw IOException("Cannot write to the app's storage.")
    }
}
