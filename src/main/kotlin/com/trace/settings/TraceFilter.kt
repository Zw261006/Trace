package com.trace.settings

/**
 * Centralised exclusion logic. Reads [TraceSettings] and caches the compiled
 * glob → regex matchers, recompiling only when the underlying lists change.
 *
 *  • Project names match case-insensitively, exact (after trim).
 *  • Path patterns are globs (`*`, `?`) applied to the *full path* with
 *    forward-slash normalisation.
 */
object TraceFilter {

    private data class Compiled(
        val rawProjects: List<String>,
        val rawPaths: List<String>,
        val projects: Set<String>,
        val paths: List<Regex>,
    )

    @Volatile private var cache: Compiled? = null

    private fun compiled(): Compiled {
        val s = TraceSettings.get()
        val rp = s.excludedProjects.toList()
        val rg = s.excludedPathPatterns.toList()
        val c = cache
        if (c != null && c.rawProjects == rp && c.rawPaths == rg) return c

        val projects = rp.asSequence()
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()
        val paths = rg.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map(::globToRegex)
            .toList()

        return Compiled(rp, rg, projects, paths).also { cache = it }
    }

    fun isExcludedProject(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        return compiled().projects.contains(name.trim().lowercase())
    }

    fun isExcludedPath(path: String): Boolean {
        if (path.isEmpty()) return false
        val regexes = compiled().paths
        if (regexes.isEmpty()) return false
        val norm = path.replace('\\', '/')
        return regexes.any { it.matches(norm) }
    }

    private fun globToRegex(glob: String): Regex {
        val sb = StringBuilder("^")
        for (c in glob) {
            when (c) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                '.', '(', ')', '[', ']', '+', '|', '^', '$', '{', '}', '\\' ->
                    sb.append('\\').append(c)
                else -> sb.append(c)
            }
        }
        sb.append('$')
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }
}
