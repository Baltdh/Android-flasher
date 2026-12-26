package com.pocketflasher.android

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.database.Cursor
import android.graphics.Typeface
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStatVfs
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import java.io.FileOutputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private class Profile(val label: String, val searchName: String) {
        override fun toString() = label
    }

    /** Tarefa em segundo plano; só existe uma por vez. */
    private inner class Job(val title: String) {
        @Volatile var cancelled = false
        private var lastPost = 0L

        fun progress(phase: String, done: Long, total: Long) {
            val now = System.nanoTime()
            if (now - lastPost < PROGRESS_INTERVAL_NANOS) return
            lastPost = now
            runOnUiThread { if (currentJob === this && !cancelled) showProgress(phase, done, total) }
        }
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val ui by lazy { Ui(this) }
    private val idleOnlyViews = mutableListOf<View>()
    private var currentJob: Job? = null

    private var imageUri: Uri? = null
    private var imageName = ""
    private var imageSize = -1L
    private var imageHash: String? = null
    private var destinationTreeUri: Uri? = null
    private var pendingUsbReceiver: BroadcastReceiver? = null

    private lateinit var deviceSpinner: Spinner
    private lateinit var imageInfo: TextView
    private lateinit var hashResult: TextView
    private lateinit var expectedHashInput: EditText
    private lateinit var destinationInfo: TextView
    private lateinit var status: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var progressText: TextView
    private lateinit var cancelButton: View

    private val profiles = listOf(
        Profile("Anbernic R36H", "Anbernic R36H"),
        Profile("Anbernic R36S", "Anbernic R36S"),
        Profile("Anbernic RG351 / RK3326", "Anbernic RG351"),
        Profile("Outro console Linux portátil", "Linux handheld console"),
        Profile("PC / mini PC", "mini PC"),
        Profile("Raspberry Pi", "Raspberry Pi"),
        Profile("Outro dispositivo", "handheld")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        savedInstanceState?.let { restoreSelection(it) }
        refreshImage()
        refreshDestination()
        expectedHashInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = refreshHash()
        })
    }

    // region Tela

    private fun buildUi() {
        val content = ui.column().apply { setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(20)) }
        addHeader(content)
        addDeviceCard(content)
        addImageCard(content)
        addCopyCard(content)
        addUsbCard(content)
        addDiagnosticsCard(content)
        addPhoneCard(content)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        val statusPanel = buildStatusPanel()
        val page = ui.column().apply {
            setBackgroundColor(Palette.BACKGROUND)
            // Evita que o campo de hash abra o teclado ao iniciar.
            isFocusableInTouchMode = true
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(statusPanel, ui.matchWrap())
        }
        // No Android 15 o app ocupa a tela inteira; sem isto o conteúdo fica sob as barras do sistema.
        page.setOnApplyWindowInsetsListener { _, insets ->
            applyInsets(insets, scroll, statusPanel)
            insets
        }
        setContentView(page)
    }

    private fun applyInsets(insets: WindowInsets, scroll: View, statusPanel: View) {
        val left: Int
        val top: Int
        val right: Int
        val bottom: Int
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
            )
            left = bars.left; top = bars.top; right = bars.right; bottom = bars.bottom
        } else {
            @Suppress("DEPRECATION")
            run {
                left = insets.systemWindowInsetLeft
                top = insets.systemWindowInsetTop
                right = insets.systemWindowInsetRight
                bottom = insets.systemWindowInsetBottom
            }
        }
        scroll.setPadding(left, top, right, 0)
        statusPanel.setPadding(ui.dp(16) + left, ui.dp(12), ui.dp(16) + right, ui.dp(12) + bottom)
    }

    private fun addHeader(parent: LinearLayout) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_launcher_foreground)
            background = ui.shape(Palette.SURFACE, 16)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(ui.dp(60), ui.dp(60)).apply { marginEnd = ui.dp(14) })
        row.addView(ui.column().apply {
            addView(ui.heading("Pocket Flasher", 24f))
            addView(ui.text("Confira e copie imagens de sistema para o seu console"))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        parent.addView(row, ui.matchWrap())

        parent.addView(ui.text(
            "Este app copia a imagem como arquivo. Ele não cria um cartão inicializável.",
            color = Palette.ACCENT
        ).apply {
            background = ui.shape(Palette.BACKGROUND, 12, Palette.ACCENT)
            setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
        }, ui.matchWrap(16))
    }

    private fun addDeviceCard(parent: LinearLayout) {
        val card = ui.card(parent, "Console de destino", 1)
        deviceSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_item, profiles
            ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            contentDescription = "Console de destino"
            minimumHeight = ui.dp(48)
        }
        card.addView(ui.field(FrameLayout(this).apply { addView(deviceSpinner) }), ui.matchWrap(12))
        card.addView(ui.secondaryButton("Pesquisar o tipo de tela") {
            val profile = deviceSpinner.selectedItem as? Profile ?: profiles.first()
            val query = profile.searchName + " screen panel resolution display compatibility"
            openUrl("https://www.google.com/search?q=" + Uri.encode(query))
        }, ui.matchWrap(10))
    }

    private fun addImageCard(parent: LinearLayout) {
        val card = ui.card(parent, "Imagem do sistema", 2)
        imageInfo = ui.text("")
        card.addView(imageInfo, ui.matchWrap(10))
        card.addView(idleOnly(ui.primaryButton("Escolher imagem") { pickImage() }), ui.matchWrap(12))

        expectedHashInput = EditText(this).apply {
            hint = "SHA-256 oficial (opcional)"
            textSize = 14f
            setTextColor(Palette.TEXT)
            setHintTextColor(Palette.TEXT_MUTED)
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            minimumHeight = ui.dp(48)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            // A restauração é feita junto com a da imagem, em restoreSelection().
            isSaveEnabled = false
        }
        card.addView(ui.field(expectedHashInput), ui.matchWrap(16))
        card.addView(
            idleOnly(ui.secondaryButton("Calcular SHA-256") { calculateSha256() }), ui.matchWrap(10)
        )
        hashResult = ui.text("").apply { setTextIsSelectable(true) }
        card.addView(hashResult, ui.matchWrap(12))
    }

    private fun addCopyCard(parent: LinearLayout) {
        val card = ui.card(parent, "Copiar para o microSD", 3)
        destinationInfo = ui.text("")
        card.addView(destinationInfo, ui.matchWrap(10))
        card.addView(idleOnly(ui.secondaryButton("Escolher pasta do cartão") {
            launchPicker(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_TREE)
        }), ui.matchWrap(12))
        card.addView(idleOnly(ui.primaryButton("Copiar e verificar") { confirmCopy() }), ui.matchWrap(10))
    }

    private fun addUsbCard(parent: LinearLayout) {
        val card = ui.card(parent, "Leitor USB OTG")
        card.addView(ui.text("Mostra os leitores conectados ao celular. A gravação por USB ainda não existe."),
            ui.matchWrap(8))
        card.addView(idleOnly(ui.secondaryButton("Ver dispositivos USB") { inspectUsbDevices() }), ui.matchWrap(12))
        card.addView(idleOnly(ui.secondaryButton("Autorizar leitor USB") { requestUsbPermission() }), ui.matchWrap(10))
    }

    private fun addDiagnosticsCard(parent: LinearLayout) {
        val card = ui.card(parent, "Diagnóstico")
        card.addView(ui.text("Relatórios somente de leitura, prontos para copiar ou compartilhar."), ui.matchWrap(8))
        card.addView(idleOnly(ui.secondaryButton("Volumes visíveis ao Android") { diagnoseAndroidVolumes() }),
            ui.matchWrap(12))
        card.addView(idleOnly(ui.secondaryButton("Cartão no barramento MMC (requer root)") { diagnoseMmcWithRoot() }),
            ui.matchWrap(10))
    }

    private fun addPhoneCard(parent: LinearLayout) {
        val card = ui.card(parent, "Ajustes do Moto G52")
        card.addView(ui.text(
            "As opções do desenvolvedor não ativam root nem liberam a gravação física no microSD. " +
                "Desbloquear o bootloader pode apagar os dados do celular; siga somente as instruções oficiais."
        ), ui.matchWrap(8))
        card.addView(ui.secondaryButton("Como habilitar as opções do desenvolvedor") { showDeveloperOptionsGuide() },
            ui.matchWrap(12))
        card.addView(ui.secondaryButton("Abrir opções do desenvolvedor") { openDeveloperSettings() }, ui.matchWrap(10))
        card.addView(ui.secondaryButton("Desbloqueio do bootloader (Motorola)") {
            openUrl("https://pt-br.support.motorola.com/app/answers/detail/a_id/89960/")
        }, ui.matchWrap(10))
    }

    /** Fica fixo no rodapé: o resultado aparece mesmo que o botão esteja no topo da página. */
    private fun buildStatusPanel(): View {
        val panel = ui.column().apply {
            setBackgroundColor(Palette.SURFACE)
            elevation = ui.dp(8).toFloat()
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        status = ui.text("Escolha uma imagem para começar.", 14f).apply {
            maxLines = 5
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        row.addView(status, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        cancelButton = ui.secondaryButton("Cancelar") { cancelJob() }.apply { visibility = View.GONE }
        row.addView(cancelButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = ui.dp(12) })
        panel.addView(row, ui.matchWrap())

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = PROGRESS_MAX
            progressTintList = ColorStateList.valueOf(Palette.ACCENT)
            indeterminateTintList = ColorStateList.valueOf(Palette.ACCENT)
            visibility = View.GONE
        }
        panel.addView(progressBar, ui.matchWrap(6))
        progressText = ui.text("", 12f).apply { visibility = View.GONE }
        panel.addView(progressText, ui.matchWrap())
        return panel
    }

    private fun <T : View> idleOnly(view: T): T = view.also { idleOnlyViews += it }

    private fun setStatus(message: String, tone: Tone = Tone.INFO) {
        status.text = message
        status.setTextColor(tone.color)
    }

    private fun refreshImage() {
        if (imageUri == null) {
            imageInfo.text = "IMG, ISO ou arquivo compactado."
        } else {
            val note = when {
                ImageKind.fromName(imageName) == ImageKind.COMPRESSED ->
                    "\nArquivo compactado: extraia a imagem antes de gravá-la com outra ferramenta."
                ImageKind.fromName(imageName) == ImageKind.UNKNOWN ->
                    "\nA extensão não é de imagem de disco. Confira se é o arquivo certo."
                else -> ""
            }
            imageInfo.text = imageName + "\n" + sizeLabel(imageSize) + note
        }
        imageInfo.setTextColor(if (imageUri == null) Palette.TEXT_MUTED else Palette.TEXT)
        refreshHash()
    }

    /** Compara de novo a cada mudança no campo, sem reler a imagem. */
    private fun refreshHash() {
        val actual = imageHash
        val expected = expectedHashInput.text.toString()
        val verdict = when {
            expected.isBlank() -> null
            !Sha256Verifier.isValidExpectedHash(expected) ->
                "O valor informado não é um SHA-256 válido (64 caracteres hexadecimais)." to Tone.WARNING
            actual == null -> null
            Sha256Verifier.matches(actual, expected) == true ->
                "Verificado: o SHA-256 é igual ao oficial." to Tone.SUCCESS
            else ->
                "O SHA-256 é diferente do oficial. Não use esta imagem antes de confirmar a origem." to Tone.ERROR
        }
        hashResult.text = listOfNotNull(verdict?.first, actual?.let { "SHA-256 da imagem:\n$it" }).joinToString("\n\n")
        hashResult.setTextColor((verdict?.second ?: Tone.INFO).color)
        hashResult.visibility = if (hashResult.text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun refreshDestination() {
        val tree = destinationTreeUri
        destinationInfo.text =
            if (tree == null) "Nenhuma pasta escolhida." else "Pasta: " + treeLabel(tree)
        destinationInfo.setTextColor(if (tree == null) Palette.TEXT_MUTED else Palette.TEXT)
    }

    private fun sizeLabel(size: Long) =
        if (size < 0) "Tamanho desconhecido" else ImageFiles.formatSize(size)

    private fun treeLabel(tree: Uri): String {
        val id = try {
            DocumentsContract.getTreeDocumentId(tree)
        } catch (_: IllegalArgumentException) {
            return tree.toString()
        }
        val volume = id.substringBefore(':')
        val path = id.substringAfter(':', "")
        val place = if (volume == "primary") "Armazenamento interno" else volume
        return if (path.isEmpty()) place else "$place / $path"
    }

    // endregion

    // region Tarefas em segundo plano

    private fun <T> runJob(title: String, work: (Job) -> T, onSuccess: (T) -> Unit) {
        if (currentJob != null) return
        val job = Job(title)
        currentJob = job
        setBusy(true)
        setStatus(title)
        worker.execute {
            val result = runCatching { work(job) }
            runOnUiThread {
                if (isDestroyed || currentJob !== job) return@runOnUiThread
                currentJob = null
                setBusy(false)
                result.fold(onSuccess) { error ->
                    if (error is CancellationException) setStatus("Operação cancelada.", Tone.WARNING)
                    else setStatus("$title: falhou. " + describe(error), Tone.ERROR)
                }
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        idleOnlyViews.forEach {
            it.isEnabled = !busy
            it.alpha = if (busy) 0.45f else 1f
        }
        val visibility = if (busy) View.VISIBLE else View.GONE
        cancelButton.isEnabled = true
        cancelButton.visibility = visibility
        progressBar.isIndeterminate = true
        progressBar.visibility = visibility
        progressText.text = ""
        progressText.visibility = visibility
        // Uma imagem de vários GB demora; a tela apagada poderia suspender a cópia.
        if (busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun showProgress(phase: String, done: Long, total: Long) {
        val known = total > 0
        progressBar.isIndeterminate = !known
        if (known) {
            val ratio = (done.toDouble() / total).coerceIn(0.0, 1.0)
            progressBar.progress = (ratio * PROGRESS_MAX).toInt()
            progressText.text = phase + ": " + (ratio * 100).toInt() + "% · " +
                ImageFiles.formatSize(done) + " de " + ImageFiles.formatSize(total)
        } else {
            progressText.text = phase + ": " + ImageFiles.formatSize(done)
        }
    }

    private fun cancelJob() {
        val job = currentJob ?: return
        job.cancelled = true
        cancelButton.isEnabled = false
        setStatus("Cancelando…", Tone.WARNING)
    }

    private fun describe(error: Throwable): String {
        var cause: Throwable? = error
        while (cause != null) {
            if (cause is ErrnoException) {
                when (cause.errno) {
                    OsConstants.ENOSPC -> return "Não há espaço livre suficiente na pasta de destino."
                    OsConstants.EFBIG -> return FAT32_HINT
                }
            }
            cause = cause.cause
        }
        if (error is SecurityException) return "O Android retirou o acesso ao arquivo ou à pasta. Escolha de novo."
        return error.message ?: error.javaClass.simpleName
    }

    // endregion

    // region Imagem e cópia

    private fun pickImage() {
        // Sem filtro de MIME: os provedores não têm um tipo padrão para .img e .xz,
        // e um filtro deixaria esses arquivos bloqueados no seletor.
        launchPicker(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }, REQ_IMAGE)
    }

    @Suppress("DEPRECATION")
    private fun launchPicker(intent: Intent, requestCode: Int) {
        try {
            startActivityForResult(intent, requestCode)
        } catch (_: ActivityNotFoundException) {
            setStatus("Este aparelho não tem um seletor de arquivos disponível.", Tone.ERROR)
        }
    }

    @Deprecated("Deprecated Android API retained for compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_IMAGE -> {
                persistAccess(uri, data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
                imageUri = uri
                imageName = queryName(uri) ?: uri.lastPathSegment ?: "imagem.img"
                imageSize = querySize(uri)
                imageHash = null
                refreshImage()
                setStatus("Imagem escolhida. Calcule o SHA-256 ou escolha a pasta do cartão.")
            }
            REQ_TREE -> {
                persistAccess(uri, data.flags and
                    (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                destinationTreeUri = uri
                refreshDestination()
                setStatus("Pasta escolhida. Confirme que ela fica no microSD antes de copiar.")
            }
        }
    }

    private fun persistAccess(uri: Uri, flags: Int) {
        if (flags == 0) return
        try {
            contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            // Alguns provedores não oferecem permissão persistente; o acesso atual continua valendo.
        }
    }

    private fun calculateSha256() {
        val uri = imageUri
        if (uri == null) {
            setStatus("Escolha uma imagem primeiro.", Tone.WARNING)
            return
        }
        val size = imageSize
        runJob("Calculando o SHA-256", { job ->
            val input = contentResolver.openInputStream(uri) ?: error("Não foi possível abrir a imagem.")
            input.use {
                ImageFiles.digest(it, isCancelled = { job.cancelled }) { done -> job.progress("Lendo", done, size) }
            }
        }) { result ->
            imageHash = result.sha256
            refreshHash()
            when (Sha256Verifier.matches(result.sha256, expectedHashInput.text.toString())) {
                true -> setStatus("Verificado: o SHA-256 é igual ao oficial.", Tone.SUCCESS)
                false -> setStatus("O SHA-256 é diferente do oficial.", Tone.ERROR)
                null -> setStatus("SHA-256 calculado. Cole o valor oficial para comparar.")
            }
        }
    }

    private fun confirmCopy() {
        val source = imageUri
        val tree = destinationTreeUri
        if (source == null) {
            setStatus("Escolha uma imagem primeiro.", Tone.WARNING)
            return
        }
        if (tree == null) {
            setStatus("Escolha primeiro a pasta do cartão.", Tone.WARNING)
            return
        }
        val hash = imageHash
        val warnings = buildString {
            if (hash != null && Sha256Verifier.matches(hash, expectedHashInput.text.toString()) == false) {
                append("\n\nAtenção: o SHA-256 desta imagem é diferente do oficial.")
            }
            if (imageSize > ImageFiles.FAT32_MAX_FILE_SIZE) append("\n\n").append(FAT32_HINT)
        }
        AlertDialog.Builder(this)
            .setTitle("Copiar a imagem como arquivo?")
            .setMessage(
                imageName + " (" + sizeLabel(imageSize) + ")\nPara: " + treeLabel(tree) +
                    "\n\nO cartão não ficará inicializável. Mantenha o app aberto até terminar." + warnings
            )
            .setNegativeButton("Voltar", null)
            .setPositiveButton("Copiar") { _, _ -> copyImage(source, tree) }
            .show()
    }

    private class CopyResult(val name: String, val bytes: Long, val sha256: String)

    private fun copyImage(source: Uri, tree: Uri) {
        val name = imageName
        runJob("Copiando a imagem", { job -> copyAndVerify(job, source, tree, name) }) { result ->
            imageHash = result.sha256
            refreshHash()
            setStatus("Cópia concluída e verificada: " + result.name, Tone.SUCCESS)
            AlertDialog.Builder(this)
                .setTitle("Cópia verificada")
                .setMessage(
                    "Arquivo: " + result.name + "\nTamanho: " + ImageFiles.formatSize(result.bytes) +
                        "\nO SHA-256 da cópia é igual ao da origem.\n\n" +
                        "O cartão contém o arquivo, mas não é inicializável."
                )
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun copyAndVerify(job: Job, source: Uri, tree: Uri, name: String): CopyResult {
        val total = querySize(source)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        // Tipo genérico: com outro tipo o Android pode acrescentar uma segunda extensão ao nome.
        val destination = DocumentsContract.createDocument(contentResolver, parent, "application/octet-stream", name)
            ?: error("O Android não conseguiu criar o arquivo de destino.")
        try {
            val written = writeCopy(job, source, destination, total)
            if (total >= 0 && written.bytes != total) {
                error("A imagem tem " + ImageFiles.formatSize(total) + ", mas só foi possível ler " +
                    ImageFiles.formatSize(written.bytes) + ".")
            }
            val reopened = contentResolver.openInputStream(destination)
                ?: error("O Android não permitiu reabrir a cópia para verificação.")
            val verified = reopened.use {
                ImageFiles.digest(it, isCancelled = { job.cancelled }) { done ->
                    job.progress("Verificando", done, written.bytes)
                }
            }
            if (verified.bytes != written.bytes || verified.sha256 != written.sha256) {
                error("A cópia ficou diferente da origem. O cartão pode estar com defeito.")
            }
            return CopyResult(queryName(destination) ?: name, written.bytes, written.sha256)
        } catch (failure: Throwable) {
            val removed = try {
                DocumentsContract.deleteDocument(contentResolver, destination)
            } catch (_: Exception) {
                false
            }
            if (removed) throw failure
            throw IllegalStateException(
                (if (failure is CancellationException) "Cópia cancelada." else describe(failure)) +
                    " Um arquivo incompleto pode ter ficado na pasta: apague " + name + ".", failure
            )
        }
    }

    private fun writeCopy(job: Job, source: Uri, destination: Uri, total: Long): ImageFiles.Digested {
        val input = contentResolver.openInputStream(source) ?: error("Não foi possível abrir a imagem.")
        return input.use { from ->
            val descriptor = contentResolver.openFileDescriptor(destination, "w")
                ?: error("Não foi possível abrir o arquivo de destino.")
            descriptor.use { target ->
                val free = freeSpace(target.fileDescriptor)
                if (free != null && total > free) {
                    error("Não há espaço suficiente: a imagem tem " + ImageFiles.formatSize(total) +
                        " e a pasta tem " + ImageFiles.formatSize(free) + " livres.")
                }
                FileOutputStream(target.fileDescriptor).use { to ->
                    val result = ImageFiles.digest(from, to, { job.cancelled }) { done ->
                        job.progress("Copiando", done, total)
                    }
                    try {
                        Os.fsync(target.fileDescriptor)
                    } catch (error: ErrnoException) {
                        // Provedores que entregam um pipe não aceitam fsync; erros reais de E/S não são ignorados.
                        if (error.errno != OsConstants.EINVAL && error.errno != OsConstants.ENOSYS) throw error
                    }
                    result
                }
            }
        }
    }

    private fun freeSpace(descriptor: java.io.FileDescriptor): Long? = try {
        val stats: StructStatVfs? = Os.fstatvfs(descriptor)
        if (stats != null && stats.f_blocks > 0) stats.f_bavail * stats.f_frsize else null
    } catch (_: ErrnoException) {
        null
    }

    private fun queryName(uri: Uri): String? =
        queryColumn(uri, OpenableColumns.DISPLAY_NAME) { it.getString(0) }?.takeIf { it.isNotBlank() }

    private fun querySize(uri: Uri): Long = queryColumn(uri, OpenableColumns.SIZE) { it.getLong(0) } ?: -1L

    private fun <T> queryColumn(uri: Uri, column: String, read: (Cursor) -> T): T? = try {
        contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) read(cursor) else null
        }
    } catch (_: RuntimeException) {
        // Um provedor com defeito não deve derrubar o app; o chamador trata o valor ausente.
        null
    }

    // endregion

    // region USB

    private fun UsbDevice.massStorageInterfaces() =
        (0 until interfaceCount).count { getInterface(it).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE }

    private fun inspectUsbDevices() {
        val manager = getSystemService(UsbManager::class.java)
        val devices = manager?.deviceList?.values.orEmpty()
        if (manager == null || devices.isEmpty()) {
            setStatus("Nenhum dispositivo USB encontrado. Conecte o leitor por OTG e tente de novo.", Tone.WARNING)
            return
        }
        setStatus("Dispositivos USB encontrados: " + devices.size)
        showReport("Dispositivos USB", devices.joinToString("\n\n") { device ->
            (device.productName ?: device.deviceName) +
                "\nID: %04x:%04x".format(device.vendorId, device.productId) +
                "\nArmazenamento USB: " + (if (device.massStorageInterfaces() > 0) "sim" else "não identificado") +
                "\nAcesso autorizado: " + (if (manager.hasPermission(device)) "sim" else "não")
        })
    }

    private fun requestUsbPermission() {
        val manager = getSystemService(UsbManager::class.java)
        val target = manager?.deviceList?.values.orEmpty().firstOrNull { it.massStorageInterfaces() > 0 }
        if (manager == null || target == null) {
            setStatus("Nenhum leitor de armazenamento USB encontrado. Conecte-o por OTG e tente de novo.", Tone.WARNING)
            return
        }
        val name = target.productName ?: target.deviceName
        if (manager.hasPermission(target)) {
            setStatus("O acesso a $name já está autorizado.", Tone.SUCCESS)
            return
        }

        unregisterUsbReceiver()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != ACTION_USB_PERMISSION) return
                unregisterUsbReceiver()
                if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                    setStatus("Acesso a $name autorizado. A gravação por USB ainda não existe.", Tone.SUCCESS)
                } else {
                    setStatus("Acesso a $name negado.", Tone.WARNING)
                }
            }
        }
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, filter)
        }
        pendingUsbReceiver = receiver

        // O sistema acrescenta a resposta ao Intent, por isso ele precisa ser mutável no Android 12+.
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        manager.requestPermission(target, PendingIntent.getBroadcast(
            this, target.deviceId, Intent(ACTION_USB_PERMISSION).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or mutable
        ))
        setStatus("Responda ao pedido de acesso USB do Android.")
    }

    private fun unregisterUsbReceiver() {
        pendingUsbReceiver?.let { unregisterReceiver(it) }
        pendingUsbReceiver = null
    }

    // endregion

    // region Diagnóstico

    /** Usa só APIs públicas: mostra volumes lógicos e não concede acesso ao dispositivo de bloco. */
    private fun diagnoseAndroidVolumes() {
        runJob("Consultando os volumes", {
            val volumes = (getSystemService(STORAGE_SERVICE) as StorageManager).storageVolumes
            buildString {
                appendLine("Android API " + Build.VERSION.SDK_INT + " · volumes: " + volumes.size)
                volumes.forEach { volume ->
                    appendLine()
                    appendLine(volume.getDescription(this@MainActivity))
                    appendLine("Removível: " + if (volume.isRemovable) "sim" else "não")
                    appendLine("Principal: " + if (volume.isPrimary) "sim" else "não")
                    appendLine("UUID: " + (volume.uuid ?: "não exposto"))
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        appendLine("Pasta: " + (volume.directory?.absolutePath ?: "não exposta"))
                    }
                    appendLine("Estado: " + volume.state)
                }
                appendLine()
                append("Ver um volume aqui não significa ter acesso para gravar setores.")
            }
        }) { report ->
            setStatus("Relatório de volumes pronto.")
            showReport("Volumes do Android", report)
        }
    }

    private fun diagnoseMmcWithRoot() {
        runJob("Consultando o barramento MMC", { job -> runRootDiagnostic(job) }) { (exitCode, output) ->
            val outcome = RootDiagnostics.interpret(exitCode, output)
            val summary = RootDiagnostics.summary(outcome, exitCode)
            setStatus(summary, if (outcome == RootDiagnostics.Outcome.SD_CARD_FOUND) Tone.SUCCESS else Tone.WARNING)
            showReport("Barramento MMC", summary + "\n\n" + output.ifBlank { "(saída vazia)" })
        }
    }

    private fun runRootDiagnostic(job: Job): Pair<Int, String> {
        val process = try {
            ProcessBuilder("su", "-c", RootDiagnostics.COMMAND).redirectErrorStream(true).start()
        } catch (error: java.io.IOException) {
            throw IllegalStateException("Este aparelho não tem root (comando su indisponível).", error)
        }
        try {
            // A saída é lida em paralelo: se o pipe enchesse, o processo nunca terminaria.
            var output = ""
            val reader = thread {
                output = try {
                    process.inputStream.bufferedReader().readText().trim()
                } catch (_: java.io.IOException) {
                    ""
                }
            }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(ROOT_TIMEOUT_SECONDS)
            while (!process.waitFor(200, TimeUnit.MILLISECONDS)) {
                if (job.cancelled) throw CancellationException()
                if (System.nanoTime() > deadline) {
                    error("O pedido de root não foi respondido. Autorize no gerenciador de root e tente de novo.")
                }
            }
            reader.join(2_000)
            return process.exitValue() to output
        } finally {
            process.destroy()
        }
    }

    private fun showReport(title: String, report: String) {
        val body = ui.text(report, 13f, Palette.TEXT).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(ui.dp(24), ui.dp(12), ui.dp(24), ui.dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("Fechar", null)
            .setNegativeButton("Copiar") { _, _ ->
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText(title, report))
                setStatus("Relatório copiado.")
            }
            .setNeutralButton("Compartilhar") { _, _ ->
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Pocket Flasher: $title")
                    .putExtra(Intent.EXTRA_TEXT, report)
                startActivity(Intent.createChooser(send, "Compartilhar relatório"))
            }
            .show()
    }

    // endregion

    // region Ajustes do celular e links

    private fun showDeveloperOptionsGuide() {
        AlertDialog.Builder(this)
            .setTitle("Opções do desenvolvedor")
            .setMessage(
                "1. Abra Configurações > Sobre o telefone.\n" +
                    "2. Localize Número da versão. Em algumas versões, fica em Versão do Android.\n" +
                    "3. Toque nele 7 vezes e confirme o PIN, se for pedido.\n" +
                    "4. Volte para Configurações > Sistema > Opções do desenvolvedor.\n" +
                    "5. Ative a Depuração USB só se precisar e autorize apenas computadores confiáveis."
            )
            .setPositiveButton("Abrir configurações") { _, _ -> openDeveloperSettings() }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun openDeveloperSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            setStatus("Abra manualmente: Configurações > Sistema > Opções do desenvolvedor.", Tone.WARNING)
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            setStatus("Nenhum navegador disponível para abrir o link.", Tone.ERROR)
        }
    }

    // endregion

    // region Ciclo de vida

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("profile", deviceSpinner.selectedItemPosition)
        outState.putString("image", imageUri?.toString())
        outState.putString("imageName", imageName)
        outState.putLong("imageSize", imageSize)
        outState.putString("imageHash", imageHash)
        outState.putString("expectedHash", expectedHashInput.text.toString())
        outState.putString("tree", destinationTreeUri?.toString())
    }

    private fun restoreSelection(state: Bundle) {
        deviceSpinner.setSelection(state.getInt("profile"))
        imageUri = state.getString("image")?.let(Uri::parse)
        imageName = state.getString("imageName").orEmpty()
        imageSize = state.getLong("imageSize", -1L)
        imageHash = state.getString("imageHash")
        expectedHashInput.setText(state.getString("expectedHash"))
        destinationTreeUri = state.getString("tree")?.let(Uri::parse)
    }

    override fun onDestroy() {
        unregisterUsbReceiver()
        // A tarefa cancelada ainda apaga a cópia incompleta antes de o executor encerrar.
        currentJob?.cancelled = true
        worker.shutdown()
        super.onDestroy()
    }

    // endregion

    companion object {
        private const val REQ_IMAGE = 1001
        private const val REQ_TREE = 1002
        private const val ACTION_USB_PERMISSION = "com.pocketflasher.android.USB_PERMISSION"
        private const val PROGRESS_MAX = 1000
        private const val PROGRESS_INTERVAL_NANOS = 100_000_000L
        private const val ROOT_TIMEOUT_SECONDS = 60L
        private const val FAT32_HINT =
            "Cartões em FAT32 não aceitam arquivos de 4 GB ou mais. Use um cartão formatado em exFAT."
    }
}
