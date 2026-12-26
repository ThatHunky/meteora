package dev.thathunky.meteora.ui.theme

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class AppIconTest {
    @Test fun `exactly one launcher entry is on, and it is turned on first`() = AppIcon.entries.forEach { chosen ->
        val states = launcherEntries(chosen)
        assertEquals(AppIcon.entries.toSet(), states.map { it.first }.toSet())
        assertEquals(listOf(chosen), states.filter { it.second }.map { it.first })
        assertEquals(chosen, states.first().first)
    }

    @Test fun `the manifest has an entry for each icon, with only the light one on`() {
        val aliases = Regex("<activity-alias\\s+android:name=\"([^\"]+)\"\\s+android:enabled=\"([^\"]+)\"")
            .findAll(File("src/main/AndroidManifest.xml").readText())
            .associate { "dev.thathunky.meteora" + it.groupValues[1] to it.groupValues[2].toBoolean() }
        assertEquals(AppIcon.entries.associate { it.entry to (it == AppIcon.Light) }, aliases)
    }
}
