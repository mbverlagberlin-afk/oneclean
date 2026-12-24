package de.onemultimedia.oneclean

import android.net.Uri

enum class Kind { IMAGE, VIDEO, FILE, FOLDER, DOC, EVENT, CALL, SMS }

/** Ein löschbarer Eintrag. Bei Kopien zeigt [keep] auf das Original, das erhalten bleiben muss. */
class Entry(
    val name: String,
    val size: Long,
    val date: Long,
    val kind: Kind,
    val uri: Uri? = null,
    val path: String? = null,
    val info: String = "",
    val keep: Entry? = null,
    /** Laufende Terminserie: nur Termine entfernen, die zu diesem Zeitpunkt vorbei waren. */
    val trim: Long = 0,
) {
    var selected = false

    /** Dieselbe Datei kann in mehreren Gruppen stehen und hat dort denselben Schlüssel. */
    val key: String get() = path ?: uri.toString()
}

/**
 * [safe] = wird bei „Jetzt bereinigen“ vorgeschlagen. Alles andere wählt der Nutzer selbst aus.
 * [selectOnOpen] = beim Antippen der Gruppe ist alles ausgewählt, einzelne Einträge lassen sich abwählen.
 */
class Group(val icon: Icon, val title: String, val hint: String, entries: List<Entry>, val safe: Boolean = false, val selectOnOpen: Boolean = false) {
    val entries: MutableList<Entry> = entries.toMutableList()

    init { if (safe) entries.forEach { it.selected = true } }

    val size: Long get() = entries.sumOf { it.size }
    val selected: List<Entry> get() = entries.filter { it.selected }
}

/** Laufende Arbeit im Hintergrund, die der Nutzer mit „Zurück“ abbrechen kann. */
class Job(val cancellable: Boolean = true) {
    @Volatile var cancelled = false
    @Volatile var progress: (String) -> Unit = {}
}
