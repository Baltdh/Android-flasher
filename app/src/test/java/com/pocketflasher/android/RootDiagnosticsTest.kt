package com.pocketflasher.android

import com.pocketflasher.android.RootDiagnostics.Outcome
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RootDiagnosticsTest {
    private val rootId = "uid=0(root) gid=0(root) context=u:r:magisk:s0"

    @Test
    fun recognizesSdCardEvenWhenKernelSaysNotRemovable() {
        val output = "$rootId\nDEVICE=mmcblk1\nCARD_TYPE=SD\nREMOVABLE=0"
        assertEquals(Outcome.SD_CARD_FOUND, RootDiagnostics.interpret(0, output))
    }

    @Test
    fun doesNotMistakeInternalStorageForSdCard() {
        val output = "$rootId\nDEVICE=mmcblk0\nCARD_TYPE=MMC\nREMOVABLE=1"
        assertEquals(Outcome.NO_SD_CARD, RootDiagnostics.interpret(0, output))
    }

    @Test
    fun requiresUidZero() {
        assertEquals(Outcome.NO_ROOT, RootDiagnostics.interpret(0, "uid=2000(shell) gid=0(root)\nCARD_TYPE=SD"))
        assertEquals(Outcome.NO_ROOT, RootDiagnostics.interpret(0, ""))
        assertEquals(Outcome.FAILED, RootDiagnostics.interpret(13, rootId))
    }

    /** Executa o script num shell real: sintaxe inválida ou saída sem mounts não pode virar erro. */
    @Test
    fun commandRunsAndExitsWithZero() {
        val process = ProcessBuilder("sh", "-c", RootDiagnostics.COMMAND).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(10, TimeUnit.SECONDS))
        assertEquals(output, 0, process.exitValue())
        assertTrue(output, output.contains("uid="))
        assertTrue(output, output.contains("__MOUNTS__"))
    }
}
