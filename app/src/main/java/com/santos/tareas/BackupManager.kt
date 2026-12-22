package com.santos.tareas

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Exporta e importa todas las notas y tareas (incluidas las de la papelera)
 * como un ZIP (backup.json más los adjuntos), para hacer copia de seguridad o
 * pasar los datos a otro dispositivo. También importa las copias JSON antiguas.
 */
object BackupManager {

    private const val JSON_ENTRY = "backup.json"
    private const val FILES_PREFIX = "files/"
    private val ATTACHMENT_DIRS = setOf("images", "drawings", "tables")

    /** Escribe la copia completa en [target]. Llamar en un hilo de fondo. */
    fun exportZip(context: Context, target: File) {
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(JSON_ENTRY))
            zip.write(exportJson(context).toByteArray())
            zip.closeEntry()

            val added = mutableSetOf<String>()
            val paths = NoteRepository.getAllIncludingDeleted(context).flatMap { it.attachments }
            for (path in paths) {
                val attachment = File(path)
                val dir = attachment.parentFile ?: continue
                if (dir.name !in ATTACHMENT_DIRS) continue
                // Incluye el archivo y sus datos asociados (mismo nombre, p. ej. .json).
                val related = dir.listFiles()
                    ?.filter { it.isFile && it.nameWithoutExtension == attachment.nameWithoutExtension }
                    .orEmpty()
                for (file in related) {
                    val name = "$FILES_PREFIX${dir.name}/${file.name}"
                    if (!added.add(name)) continue
                    zip.putNextEntry(ZipEntry(name))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
    }

    /** Importa una copia ZIP o JSON. Llamar en un hilo de fondo. */
    fun importBackup(context: Context, input: InputStream): Boolean {
        val staging = File(context.cacheDir, "import").apply { deleteRecursively(); mkdirs() }
        return try {
            val stream = input.buffered()
            stream.mark(2)
            val isZip = stream.read() == 'P'.code && stream.read() == 'K'.code
            stream.reset()
            if (!isZip) return importJson(context, stream.bufferedReader().readText())

            var json: String? = null
            val extracted = mutableListOf<Pair<File, File>>()
            ZipInputStream(stream).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name == JSON_ENTRY) {
                        json = zip.readBytes().decodeToString()
                        continue
                    }
                    // Solo se aceptan files/<carpeta conocida>/<nombre>, sin rutas raras.
                    val parts = entry.name.split("/")
                    if (parts.size != 3 || "${parts[0]}/" != FILES_PREFIX) continue
                    val (_, dir, name) = parts
                    if (dir !in ATTACHMENT_DIRS || name.isEmpty() || name.startsWith(".") || '\\' in name) continue
                    val temp = File(staging, "${extracted.size}")
                    temp.outputStream().use { zip.copyTo(it) }
                    extracted.add(temp to File(File(context.filesDir, dir), name))
                }
            }
            val data = json ?: return false
            // Los archivos se colocan antes de importar; si el JSON falla, sobran pero no rompen nada.
            for ((temp, target) in extracted) {
                target.parentFile?.mkdirs()
                if (!target.exists()) temp.copyTo(target)
            }
            importJson(context, data)
        } catch (e: Exception) {
            false
        } finally {
            staging.deleteRecursively()
        }
    }

    /** La ruta guardada puede venir de otro dispositivo o usuario: se rehace aquí. */
    private fun localPath(context: Context, path: String): String {
        val file = File(path)
        val dir = file.parentFile?.name
        return if (dir != null && dir in ATTACHMENT_DIRS) {
            File(File(context.filesDir, dir), file.name).absolutePath
        } else {
            path
        }
    }

    fun exportJson(context: Context): String {
        val root = JSONObject()
        root.put("version", 1)
        root.put("exportedAt", System.currentTimeMillis())

        val notesArray = JSONArray()
        for (note in NoteRepository.getAllIncludingDeleted(context)) {
            val o = JSONObject()
            o.put("id", note.id)
            o.put("title", note.title)
            o.put("text", note.text)
            o.put("deleted", note.deleted)
            o.put("createdAt", note.createdAt)
            o.put("pinned", note.pinned)
            o.put("locked", note.locked)
            o.put("color", note.color ?: JSONObject.NULL)
            o.put("fontFamily", note.fontFamily ?: JSONObject.NULL)
            o.put("attachments", JSONArray(note.attachments))
            notesArray.put(o)
        }
        root.put("notes", notesArray)

        val tasksArray = JSONArray()
        for (task in TaskRepository.getAllIncludingDeleted(context)) {
            val o = JSONObject()
            o.put("id", task.id)
            o.put("title", task.title)
            o.put("done", task.done)
            o.put("deleted", task.deleted)
            o.put("createdAt", task.createdAt)
            o.put("priority", task.priority)
            o.put("reminderAt", task.reminderAt)
            tasksArray.put(o)
        }
        root.put("tasks", tasksArray)

        return root.toString()
    }

    /** Sustituye todos los datos actuales por los del JSON importado. */
    fun importJson(context: Context, json: String): Boolean {
        return try {
            val root = JSONObject(json)
            val notesArray = root.getJSONArray("notes")
            val notes = mutableListOf<Note>()
            for (i in 0 until notesArray.length()) {
                val o = notesArray.getJSONObject(i)
                notes.add(
                    Note(
                        id = o.getLong("id"),
                        title = o.optString("title", ""),
                        text = o.optString("text", ""),
                        deleted = o.optBoolean("deleted", false),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        pinned = o.optBoolean("pinned", false),
                        locked = o.optBoolean("locked", false),
                        color = if (o.isNull("color")) null else o.optString("color"),
                        fontFamily = if (o.isNull("fontFamily")) null else o.optString("fontFamily"),
                        attachments = (0 until o.optJSONArray("attachments")?.length().let { it ?: 0 })
                            .map { idx -> localPath(context, o.getJSONArray("attachments").getString(idx)) }
                            .toMutableList()
                    )
                )
            }

            val tasksArray = root.getJSONArray("tasks")
            val tasks = mutableListOf<Task>()
            for (i in 0 until tasksArray.length()) {
                val o = tasksArray.getJSONObject(i)
                tasks.add(
                    Task(
                        id = o.getLong("id"),
                        title = o.optString("title", ""),
                        done = o.optBoolean("done", false),
                        deleted = o.optBoolean("deleted", false),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        priority = o.optInt("priority", 0),
                        reminderAt = o.optLong("reminderAt", 0L)
                    )
                )
            }

            NoteRepository.replaceAll(context, notes)
            // Los recordatorios antiguos se cancelan y se programan los importados.
            TaskRepository.getAllIncludingDeleted(context)
                .forEach { ReminderManager.cancel(context, it.id) }
            TaskRepository.replaceAll(context, tasks)
            ReminderManager.rescheduleAll(context)
            WidgetUpdater.updateAll(context)
            true
        } catch (e: Exception) {
            false
        }
    }
}
