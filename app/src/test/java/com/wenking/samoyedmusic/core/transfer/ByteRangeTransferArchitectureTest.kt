package com.wenking.samoyedmusic.core.transfer

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ByteRangeTransferArchitectureTest {
    @Test
    fun neutralTransferPackageDoesNotDependOnMediaDomainAuthorities() {
        val root = File("src/main/java/com/wenking/samoyedmusic/core/transfer")
        assertTrue("neutral transfer package must exist", root.isDirectory)
        val files = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("neutral transfer package must contain production Kotlin", files.isNotEmpty())

        val neutralPackage = "com.wenking.samoyedmusic.core.transfer"
        val packageDeclaration = Regex("(?m)^\\s*package\\s+([A-Za-z0-9_.]+)\\s*$")
        val importDeclaration = Regex("(?m)^\\s*import\\s+([A-Za-z0-9_.*]+)")
        val foreignSamoyedReference = Regex(
            "com\\.wenking\\.samoyedmusic\\.(?!core\\.transfer(?:\\.|\\b))[A-Za-z0-9_.]+",
        )
        val violations = files.flatMap { file ->
            val source = file.readText()
            buildList {
                val declaredPackage = packageDeclaration.find(source)?.groupValues?.get(1)
                if (declaredPackage != neutralPackage) {
                    add("${file.path}:package=$declaredPackage")
                }
                importDeclaration.findAll(source)
                    .map { it.groupValues[1] }
                    .filter { imported ->
                        (imported.startsWith("com.wenking.samoyedmusic.") &&
                            !imported.startsWith("$neutralPackage.")) ||
                            imported.startsWith("android.provider.MediaStore")
                    }
                    .forEach { imported -> add("${file.path}:import=$imported") }
                foreignSamoyedReference.findAll(source)
                    .map { it.value }
                    .forEach { reference -> add("${file.path}:fq=$reference") }
            }
        }

        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun audioTransferRuntimeDependsDownwardOnNeutralCore() {
        val runtime = File("src/main/java/com/wenking/samoyedmusic/feature/download/DownloadTransferCore.kt").readText() +
            File("src/main/java/com/wenking/samoyedmusic/feature/download/OkHttpDownloadTransferTransport.kt").readText()

        assertTrue(runtime.contains("com.wenking.samoyedmusic.core.transfer"))
    }
}
