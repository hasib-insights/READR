package com.readr.app.domain.update

/**
 * Pure version and release-note helpers for the in-app updater. Kept free of
 * Android imports so the logic runs on the JVM in unit tests.
 */
object UpdateLogic {

    /**
     * Parses "v1.3.0", "1.3", "1.10.2" into numeric components. Anything that
     * is not a dotted numeric version (pre-release suffixes like "-beta" are
     * stripped) returns null, and null never triggers an update prompt.
     */
    fun parseVersion(raw: String): List<Int>? {
        val cleaned = raw.trim()
            .removePrefix("v").removePrefix("V")
            .substringBefore('-').substringBefore('+')
        if (cleaned.isEmpty() || !cleaned.all { it.isDigit() || it == '.' }) return null
        if (cleaned.startsWith('.') || cleaned.endsWith('.')) return null
        val parts = cleaned.split('.')
        if (parts.any { it.isEmpty() }) return null
        return parts.map { it.toInt() }
    }

    /** Component-wise comparison; missing components count as 0 (1.3 == 1.3.0). */
    fun compareVersions(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return if (x > y) 1 else -1
        }
        return 0
    }

    /**
     * True when the release tag is a strictly newer version than the one
     * installed. Unparseable tags or versions never prompt (fail safe).
     */
    fun isNewer(latestTag: String, currentVersion: String): Boolean {
        val latest = parseVersion(latestTag) ?: return false
        val current = parseVersion(currentVersion) ?: return false
        return compareVersions(latest, current) > 0
    }

    /**
     * The complete update decision, kept pure for unit tests:
     *
     *  1. the release tag must be strictly newer than the installed
     *     [currentVersion] (the versionName read from PackageManager — the
     *     versionCode only gates installability, GitHub releases carry no
     *     versionCode, so the tag is the source of truth);
     *  2. the tag must not be the exact release the user already answered
     *     "Later" to in a previous session — otherwise every app restart
     *     re-prompts for the same version forever (the 1.4.1 → v1.4.1.1
     *     hotfix loop). A genuinely newer tag re-prompts as normal.
     */
    fun shouldPrompt(latestTag: String, currentVersion: String, dismissedTag: String?): Boolean =
        isNewer(latestTag, currentVersion) && latestTag != dismissedTag

    /**
     * Turns the markdown release body into plain text for the update dialog:
     * headings lose their marks, links collapse to their label, emphasis and
     * code ticks are dropped, and "-" bullets become "•". Empty lines are
     * removed so the notes stay compact.
     */
    fun formatReleaseNotes(body: String?): String {
        if (body.isNullOrBlank()) return "No release notes were provided for this version."
        return body.lines()
            .map { line ->
                var t = line.trim()
                t = Regex("^#{1,6}\\s*").replace(t, "")
                t = Regex("!\\[.*?]\\(.*?\\)").replace(t, "")
                t = Regex("\\[([^]]*)]\\([^)]*\\)").replace(t, "$1")
                t = t.replace("**", "").replace("__", "").replace("`", "")
                if (t.startsWith("-") || t.startsWith("*")) "•  " + t.drop(1).trim() else t
            }
            .filter { it.isNotBlank() }
            .joinToString("\n")
    }
}
