package com.pocketflasher.android

/**
 * Comando e interpretação do diagnóstico MMC. Só lê metadados: nunca abre um
 * dispositivo de bloco.
 */
internal object RootDiagnostics {
    /**
     * O cartão é reconhecido por CARD_TYPE=SD. O atributo "removable" do kernel costuma
     * valer 0 também para o microSD, então serve só como informação.
     * O "exit 0" final evita que um grep sem resultados pareça uma falha do root.
     */
    val COMMAND = """
        id
        echo __SYS_BLOCK_MMC__
        for p in /sys/block/mmcblk*; do
          [ -e "@p" ] || continue
          n=@{p##*/}
          echo "DEVICE=@n"
          echo "CARD_TYPE=@(cat "@p/device/type" 2>/dev/null)"
          echo "REMOVABLE=@(cat "@p/removable" 2>/dev/null)"
          echo "SECTORS_512B=@(cat "@p/size" 2>/dev/null)"
          echo "SYSFS_PATH=@(readlink -f "@p/device" 2>/dev/null)"
          echo "PARTITIONS=@(ls "@p" 2>/dev/null | grep -E "^@{n}p[0-9]+@" | tr '\n' ' ')"
        done
        echo __BLOCK_NODES__
        ls -l /dev/block/mmcblk* 2>/dev/null
        echo __MOUNTS__
        grep -E '/dev/block/(mmcblk|vold)' /proc/mounts 2>/dev/null
        exit 0
    """.trimIndent().replace('@', '$')

    enum class Outcome { FAILED, NO_ROOT, NO_SD_CARD, SD_CARD_FOUND }

    fun interpret(exitCode: Int, output: String): Outcome {
        val lines = output.lines().map { it.trim() }
        return when {
            exitCode != 0 -> Outcome.FAILED
            lines.none { it.startsWith("uid=0(") || it == "uid=0" || it.startsWith("uid=0 ") } -> Outcome.NO_ROOT
            lines.none { it == "CARD_TYPE=SD" } -> Outcome.NO_SD_CARD
            else -> Outcome.SD_CARD_FOUND
        }
    }

    fun summary(outcome: Outcome, exitCode: Int): String = when (outcome) {
        Outcome.FAILED ->
            "O diagnóstico terminou com o código $exitCode. O gerenciador de root pode ter negado o acesso."
        Outcome.NO_ROOT -> "O acesso root não foi confirmado."
        Outcome.NO_SD_CARD -> "Root confirmado, mas nenhum cartão SD apareceu no barramento MMC."
        Outcome.SD_CARD_FOUND ->
            "Root confirmado e cartão SD identificado. Isso ainda não autoriza nenhuma gravação."
    }
}
