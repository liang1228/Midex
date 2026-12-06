package com.midex.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Ensures UI resources and source files stay free of AI clichés, sparkle icons,
 * emojis, and marketing buzzwords.
 */
class AntiAiAuditTest {
    @Test
    fun noSparkleIconOrAiClicheTracesInAppSources() {
        val helperDir = locateHelperDir()
        val sparklesDrawable = File(helperDir, "res/drawable/ic_sparkles.xml")
        assertFalse("ic_sparkles.xml must remain deleted", sparklesDrawable.exists())

        val bannedTokens = listOf(
            "ic_sparkles",
            "智能引擎",
            "AI 驱动",
            "黑科技",
            "全链路赋能",
            "✨",
            "🚀",
            "🔥",
            "⚡",
            "💡",
        )

        val srcDir = File(helperDir, "src/com/midex/app")
        assertTrue("Expected helper app source dir at ${srcDir.absolutePath}", srcDir.isDirectory)
        val violations = mutableListOf<String>()
        srcDir.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .forEach { file ->
                val text = file.readText(Charsets.UTF_8)
                for (token in bannedTokens) {
                    if (text.contains(token)) {
                        violations.add("${file.name}: contains '$token'")
                    }
                }
            }
        assertTrue("Found banned AI/cliche traces: $violations", violations.isEmpty())
    }

    private fun locateHelperDir(): File {
        val candidates = listOf(
            File("."),
            File("helper"),
            File("../helper"),
        )
        return candidates.firstOrNull { File(it, "src/com/midex/app").isDirectory }
            ?: error("Could not locate helper module directory from ${File(".").absolutePath}")
    }
}
