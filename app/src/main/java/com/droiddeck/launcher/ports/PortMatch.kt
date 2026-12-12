package com.droiddeck.launcher.ports

internal class PortMatch(games: Map<String, String>) {
    // Steam apps named like the classic a port was made for: DOOM (2016), Resident Evil 2 (2019) and 3 (2020),
    // Need for Speed Most Wanted (2012), Oblivion Remastered. A port made for one of them names its app id.
    private val REMAKES = setOf("379720", "883710", "952060", "1262560", "2623190")

    // After Decomp Buddy's rules (src/stores.js): a leading possessive ("Sid Meier's") is dropped and store-edition words
    // may follow the title. A subtitle after a colon or dash counts only when it names an edition ("Game of the Year
    // Edition", "Director's Cut") or is a tagline ("Fallout: A Post Nuclear Role Playing Game"); another subtitle is
    // another game ("Fallout: New Vegas", "Half-Life: Alyx"). "Remastered" is left out: those are often new engines.
    private val EDITION = Regex(" (?:goty|game of the year|gold|complete|deluxe|definitive|anniversary|enhanced|classic|steam|gog)(?: edition)?$")
    private val EDITION_WORDS = setOf("goty", "game", "of", "the", "year", "gold", "complete", "deluxe", "definitive", "anniversary", "enhanced",
        "classic", "steam", "gog", "edition", "director", "directors", "s", "cut", "ultimate", "special", "collector", "collectors", "premium",
        "platinum", "hd", "version", "original")
    private val WORD = Regex("[^a-z0-9]+")
    private val MARKS = Regex("[™®©]")
    private val PARENS = Regex("\\([^)]*\\)")
    private val POSSESSIVE = Regex("^[\\w.]+(?: [\\w.]+)?'s ")
    private val OTHER = Regex("[^a-z0-9:–-]+")
    private val SPACES = Regex("\\s+")
    private val SEPARATORS = listOf(":", " -", " –", " :")

    internal fun norm(title: String): String = title.lowercase().replace(MARKS, "").replace("&", " and ")
        .replace(PARENS, " ").replace(POSSESSIVE, "").replace(OTHER, " ").replace(SPACES, " ").trim()

    // The titles a store title answers to: itself, what comes before each subtitle, and itself without an edition.
    internal fun keys(store: String): Set<String> {
        val n = norm(store)
        val out = mutableSetOf(n)
        for (sep in SEPARATORS) {
            var i = n.indexOf(sep)
            while (i > 0) {
                if (minor(n.substring(i + sep.length))) out += n.substring(0, i)
                i = n.indexOf(sep, i + 1)
            }
        }
        EDITION.find(n)?.let { out += n.substring(0, it.range.first) }
        // The same title with or without its punctuation ("The Sims: Legacy Collection", "The Sims™ Legacy Collection").
        out += out.map(::flat)
        return out.filterTo(HashSet()) { it.length >= 2 }
    }

    // A subtitle that leaves the game the same: an edition's name, or a tagline that starts with "a"/"an".
    private fun minor(rest: String): Boolean {
        val words = rest.split(WORD).filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        return words.first() == "a" || words.first() == "an" || words.all { it in EDITION_WORDS } && words.any { it !in setOf("the", "of", "s") }
    }

    internal fun flat(title: String): String = title.replace(Regex("[:–-]"), " ").replace(SPACES, " ").trim()

    internal fun sameGame(wanted: String, store: String): Boolean = keys(store).let { k -> norm(wanted).let { n -> n in k || flat(n) in k } }
    private val ids = games.keys
    private val names = games.filterKeys { it !in REMAKES }.values.flatMapTo(HashSet()) { keys(it) }

    fun matches(port: PortCatalog.Port): Boolean {
        if (port.steamAppIds.isNotEmpty()) return port.steamAppIds.any(ids::contains)
        return port.titles.any { title -> norm(title).let { it in names || flat(it) in names } }
    }
}
