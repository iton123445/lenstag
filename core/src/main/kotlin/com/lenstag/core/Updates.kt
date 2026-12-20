package com.lenstag.core

/** Rules for the in-app updater. GitHub releases are tagged `build-<number>`. */
object Updates {
    private val tagPattern = Regex("""build-(\d+)$""")

    fun buildNumber(tag: String): Int? = tagPattern.find(tag)?.groupValues?.get(1)?.toIntOrNull()

    fun isNewer(tag: String, installedBuild: Int): Boolean {
        val build = buildNumber(tag) ?: return false
        return build > installedBuild
    }
}
