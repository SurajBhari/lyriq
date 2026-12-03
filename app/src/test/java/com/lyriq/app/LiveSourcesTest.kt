package com.lyriq.app

import org.junit.Test

class LiveSourcesTest {
    private val songs = listOf(
        Track("Blinding Lights", "The Weeknd", "After Hours", 200040),
        Track("Kesariya (From \"Brahmastra\")", "Pritam, Arijit Singh, Amitabh Bhattacharya", "", 268000),
        Track("Shape of You", "Ed Sheeran", "÷", 233712),
        Track("Pritam - Kesariya | Brahmāstra | Ranbir Kapoor | Alia Bhatt | Arijit Singh", "Sony Music India", "", 0),
        Track("Tum Hi Ho", "Arijit Singh", "Aashiqui 2", 262000),
        Track("Bohemian Rhapsody - Remastered 2011", "Queen", "A Night At The Opera", 354320),
    )

    private fun show(name: String, l: Lyrics?) {
        if (l == null) { println("   $name: —"); return }
        val real = l.lines.filter { !it.gap }
        println("   $name: ${l.sync} ${real.size} lines, ${l.lines.count { it.gap }} gaps")
        real.take(2).forEach { ln ->
            println("      [${ln.start}-${ln.end}] " + ln.words.joinToString(" ") { "${it.text}@${it.start}" + (if (it.space) "" else "~") }.take(160))
        }
    }

    @Test fun live() {
        for (s in songs) {
            println("== ${s.title} / ${s.artist}  queries=${s.queries}")
            show("LRCLIB ", Sources.lrclib(s))
            show("NetEase", Sources.netease(s))
        }
    }
}
