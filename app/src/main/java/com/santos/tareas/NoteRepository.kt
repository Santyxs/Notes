package com.santos.tareas

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Almacena las notas en SharedPreferences como JSON. "Eliminar" mueve la nota
 * a la papelera en vez de borrarla directamente.
 */
object NoteRepository {

    private const val PREFS = "notas_prefs"
    private const val KEY_NOTES = "notes_json"
    private const val KEY_NEXT_ID = "next_id"

    // Caché en memoria de la lista completa (activas + papelera). Evita volver
    // a parsear todo el JSON de SharedPreferences en cada operación (fijar,
    // bloquear, cambiar color, etc.), que antes se hacía siempre desde cero.
    // Se invalida sola si otra instancia del proceso cambia el archivo, pero
    // como toda la app pasa por este objeto singleton, siempre está al día.
    private var cache: MutableList<Note>? = null

    private fun getAllRaw(context: Context): MutableList<Note> {
        cache?.let { return it }

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json = prefs.getString(KEY_NOTES, null)
        if (json == null) {
            val seed = mutableListOf(
                Note(id = nextId(context), title = "Bienvenido a Notas", text = ""),
                Note(id = nextId(context), title = "", text = "Toca + para crear una nota nueva")
            )
            saveNotes(context, seed)
            return seed
        }
        val array = JSONArray(json)
        val list = mutableListOf<Note>()
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            val attachments = mutableListOf<String>()
            if (o.has("attachments")) {
                val arr = o.getJSONArray("attachments")
                for (j in 0 until arr.length()) attachments.add(arr.getString(j))
            }
            list.add(
                Note(
                    id = o.getLong("id"),
                    title = if (o.has("title")) o.getString("title") else "",
                    text = o.getString("text"),
                    deleted = if (o.has("deleted")) o.getBoolean("deleted") else false,
                    createdAt = if (o.has("createdAt")) o.getLong("createdAt") else 0L,
                    pinned = if (o.has("pinned")) o.getBoolean("pinned") else false,
                    locked = if (o.has("locked")) o.getBoolean("locked") else false,
                    color = if (o.has("color") && !o.isNull("color")) o.getString("color") else null,
                    fontFamily = if (o.has("fontFamily") && !o.isNull("fontFamily")) o.getString("fontFamily") else null,
                    attachments = attachments
                )
            )
        }
        cache = list
        return list
    }

    /** Notas activas (no eliminadas), ancladas primero. */
    fun getNotes(context: Context): MutableList<Note> =
        getAllRaw(context).filter { !it.deleted }
            .sortedByDescending { it.pinned }
            .toMutableList()

    /** Notas en la papelera. */
    fun getDeletedNotes(context: Context): MutableList<Note> =
        getAllRaw(context).filter { it.deleted }.toMutableList()

    private fun saveNotes(context: Context, notes: List<Note>) {
        cache = notes.toMutableList()
        val array = JSONArray()
        for (n in notes) {
            val o = JSONObject()
            o.put("id", n.id)
            o.put("title", n.title)
            o.put("text", n.text)
            o.put("deleted", n.deleted)
            o.put("createdAt", n.createdAt)
            o.put("pinned", n.pinned)
            o.put("locked", n.locked)
            o.put("color", n.color)
            o.put("fontFamily", n.fontFamily)
            val attArray = JSONArray()
            n.attachments.forEach { attArray.put(it) }
            o.put("attachments", attArray)
            array.put(o)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_NOTES, array.toString())
            .apply()
    }

    private fun nextId(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = prefs.getLong(KEY_NEXT_ID, 1L)
        prefs.edit().putLong(KEY_NEXT_ID, id + 1).apply()
        return id
    }

    fun addNote(context: Context, title: String, text: String): Long {
        val notes = getAllRaw(context)
        val id = nextId(context)
        notes.add(0, Note(id = id, title = title, text = text))
        saveNotes(context, notes)
        WidgetUpdater.updateAll(context)
        return id
    }

    fun updateNote(context: Context, note: Note) {
        val notes = getAllRaw(context)
        val idx = notes.indexOfFirst { it.id == note.id }
        if (idx >= 0) {
            notes[idx] = note
            saveNotes(context, notes)
            WidgetUpdater.updateAll(context)
        }
    }

    fun deleteNote(context: Context, id: Long) {
        val notes = getAllRaw(context)
        val idx = notes.indexOfFirst { it.id == id }
        if (idx >= 0) {
            notes[idx] = notes[idx].copy(deleted = true)
            saveNotes(context, notes)
            WidgetUpdater.updateAll(context)
        }
    }

    fun restoreNote(context: Context, id: Long) {
        val notes = getAllRaw(context)
        val idx = notes.indexOfFirst { it.id == id }
        if (idx >= 0) {
            notes[idx] = notes[idx].copy(deleted = false)
            saveNotes(context, notes)
            WidgetUpdater.updateAll(context)
        }
    }

    fun permanentlyDeleteNote(context: Context, id: Long) {
        val notes = getAllRaw(context)
        notes.removeAll { it.id == id }
        saveNotes(context, notes)
        WidgetUpdater.updateAll(context)
    }

    /** Todas las notas, incluidas las de la papelera (para copia de seguridad). */
    fun getAllIncludingDeleted(context: Context): List<Note> = getAllRaw(context)

    /** Sustituye todos los datos por una lista importada (copia de seguridad). */
    fun replaceAll(context: Context, notes: List<Note>) {
        saveNotes(context, notes)
        // Sin esto, lo que se cree después de importar podría repetir un id.
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val maxId = notes.maxOfOrNull { it.id } ?: 0L
        if (maxId >= prefs.getLong(KEY_NEXT_ID, 1L)) {
            prefs.edit().putLong(KEY_NEXT_ID, maxId + 1).apply()
        }
    }

    fun emptyTrash(context: Context) {
        val notes = getAllRaw(context)
        notes.removeAll { it.deleted }
        saveNotes(context, notes)
        WidgetUpdater.updateAll(context)
    }

    fun setPinned(context: Context, id: Long, pinned: Boolean) {
        val notes = getAllRaw(context)
        val idx = notes.indexOfFirst { it.id == id }
        if (idx >= 0) {
            notes[idx] = notes[idx].copy(pinned = pinned)
            saveNotes(context, notes)
            WidgetUpdater.updateAll(context)
        }
    }

    fun setLocked(context: Context, id: Long, locked: Boolean) {
        val notes = getAllRaw(context)
        val idx = notes.indexOfFirst { it.id == id }
        if (idx >= 0) {
            notes[idx] = notes[idx].copy(locked = locked)
            saveNotes(context, notes)
            WidgetUpdater.updateAll(context)
        }
    }

    fun setColor(context: Context, id: Long, color: String?) {
        val notes = getAllRaw(context)
        val idx = notes.indexOfFirst { it.id == id }
        if (idx >= 0) {
            notes[idx] = notes[idx].copy(color = color)
            saveNotes(context, notes)
            WidgetUpdater.updateAll(context)
        }
    }

    fun setFontFamily(context: Context, id: Long, fontFamily: String?) {
        val notes = getAllRaw(context)
        val idx = notes.indexOfFirst { it.id == id }
        if (idx >= 0) {
            notes[idx] = notes[idx].copy(fontFamily = fontFamily)
            saveNotes(context, notes)
        }
    }

    fun addAttachment(context: Context, id: Long, path: String) {
        val notes = getAllRaw(context)
        val idx = notes.indexOfFirst { it.id == id }
        if (idx >= 0) {
            val updated = notes[idx].attachments.toMutableList().apply { add(path) }
            notes[idx] = notes[idx].copy(attachments = updated)
            saveNotes(context, notes)
        }
    }

    fun removeAttachment(context: Context, id: Long, path: String) {
        val notes = getAllRaw(context)
        val idx = notes.indexOfFirst { it.id == id }
        if (idx >= 0) {
            val updated = notes[idx].attachments.toMutableList().apply { remove(path) }
            notes[idx] = notes[idx].copy(attachments = updated)
            saveNotes(context, notes)
        }
    }
}
