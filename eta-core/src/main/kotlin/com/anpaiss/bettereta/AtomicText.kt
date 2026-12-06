package com.anpaiss.bettereta

import java.io.File

/**
 * A text file written whole or not at all: to a temporary file next to it, then renamed over it. Written straight,
 * a process killed half-way left a half file, and its reader dropped the whole memory on the first bad line
 * (way_speeds.txt, surface_ways.txt: Gemini 13.A.10).
 */
object AtomicText {
    fun write(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) throw java.io.IOException("rename to ${f.name} failed") }
    }
}
