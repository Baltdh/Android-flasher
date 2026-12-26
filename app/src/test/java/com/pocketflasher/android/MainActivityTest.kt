package com.pocketflasher.android

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** Abre a tela real e percorre o fluxo com um provedor de documentos falso, baseado em arquivos. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
class MainActivityTest {
    private val image = "conteúdo da imagem".toByteArray().let { seed -> ByteArray(2_500_000) { seed[it % seed.size] } }
    private val imageHash = ImageFiles.digest(image.inputStream()).sha256
    private val imageUri = Uri.parse("content://$AUTHORITY/document/image")
    private val treeUri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "1A2B-3C4D:Imagens")

    @Before
    fun setUp() {
        FakeDocuments.directory = File(RuntimeEnvironment.getApplication().cacheDir, "docs").apply {
            deleteRecursively()
            mkdirs()
        }
        FakeDocuments.corruptReads = false
        FakeDocuments.source().writeBytes(image)
        Robolectric.setupContentProvider(FakeDocuments::class.java, AUTHORITY)
    }

    @Test
    fun opensWithEveryStepVisible() {
        val activity = launch()
        listOf("Console de destino", "Imagem do sistema", "Copiar para o microSD", "Diagnóstico")
            .forEach { assertNotNull(it, activity.find(it)) }
        screenshot(activity, "1-inicio")
    }

    @Test
    @Config(qualifiers = "w411dp-h1700dp-xhdpi")
    fun wholePageRenders() = screenshot(launch(), "2-pagina-inteira")

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    fun smallScreenWithLargeFontRenders() = screenshot(launch(), "3-tela-pequena")

    @Test
    fun comparesHashAgainWithoutRereadingTheImage() {
        val activity = launch().also { choose(it) }
        activity.click("Calcular SHA-256")
        waitUntil(activity) { activity.find("SHA-256 da imagem:\n$imageHash") != null }

        val field = activity.views().filterIsInstance<EditText>().single()
        FakeDocuments.source().delete()
        field.setText("$imageHash  ArkOS.img")
        assertTrue(activity.texts().any { it.startsWith("Verificado: o SHA-256") })
        field.setText("0".repeat(64))
        assertTrue(activity.texts().any { it.startsWith("O SHA-256 é diferente do oficial") })
    }

    @Test
    fun copiesAndVerifiesTheImage() {
        val activity = launch().also { choose(it) }
        activity.views().filterIsInstance<EditText>().single().setText(imageHash)
        activity.click("Copiar e verificar")
        latestDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        waitUntil(activity) { activity.texts().any { it.startsWith("Cópia concluída e verificada") } }

        assertArrayEquals(image, FakeDocuments.copy().readBytes())
        assertTrue(activity.find("Copiar e verificar")!!.isEnabled)
        screenshot(activity, "4-copia-verificada")
    }

    @Test
    fun deletesTheCopyWhenVerificationFails() {
        val activity = launch().also { choose(it) }
        FakeDocuments.corruptReads = true
        activity.click("Copiar e verificar")
        latestDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        waitUntil(activity) { activity.texts().any { it.contains("A cópia ficou diferente da origem") } }
        assertFalse(FakeDocuments.copy().exists())
    }

    @Test
    fun keepsTheSelectionWhenRecreated() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        choose(controller.get())
        controller.recreate()
        assertTrue(controller.get().texts().any { it.startsWith("ArkOS.img") })
        assertNotNull(controller.get().find("Pasta: 1A2B-3C4D / Imagens"))
    }

    @Test
    fun asksForAnImageBeforeCopying() {
        val activity = launch()
        activity.click("Copiar e verificar")
        assertNotNull(activity.find("Escolha uma imagem primeiro."))
        assertNull(ShadowDialog.getLatestDialog())
    }

    @Test
    fun imagePickerDoesNotFilterByMimeType() {
        val activity = launch()
        activity.click("Escolher imagem")
        val intent = shadowOf(activity).nextStartedActivityForResult.intent
        assertEquals("*/*", intent.type)
        assertFalse(intent.hasExtra(Intent.EXTRA_MIME_TYPES))
    }

    private fun launch(): MainActivity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

    private fun choose(activity: MainActivity) {
        activity.click("Escolher imagem")
        answer(activity, imageUri)
        activity.click("Escolher pasta do cartão")
        answer(activity, treeUri)
    }

    private fun answer(activity: MainActivity, uri: Uri) {
        val request = shadowOf(activity).nextStartedActivityForResult.intent
        shadowOf(activity).receiveResult(request, Activity.RESULT_OK, Intent().setData(uri))
    }

    private fun latestDialog() = ShadowDialog.getLatestDialog() as AlertDialog

    private fun waitUntil(activity: Activity, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 20_000_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            check(System.nanoTime() < deadline) { "Tempo esgotado. Tela: " + activity.texts() }
            Thread.sleep(20)
        }
    }

    private fun Activity.views(): List<View> {
        fun walk(view: View): List<View> =
            listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { walk(view.getChildAt(it)) } else emptyList()
        return walk(window.decorView)
    }

    private fun Activity.texts() = views().filterIsInstance<TextView>().map { it.text.toString() }

    private fun Activity.find(text: String) =
        views().filterIsInstance<TextView>().firstOrNull { it.text.toString() == text }

    private fun Activity.click(text: String) {
        assertTrue(checkNotNull(find(text)) { "Botão ausente: $text" }.performClick())
    }

    private fun screenshot(activity: Activity, name: String) {
        shadowOf(Looper.getMainLooper()).idle()
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    class FakeDocuments : ContentProvider() {
        override fun onCreate() = true

        override fun query(
            uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?
        ): Cursor {
            val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            return MatrixCursor(columns).apply {
                addRow(columns.map { if (it == OpenableColumns.SIZE) fileFor(uri).length() else "ArkOS.img" })
            }
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = fileFor(uri)
            if (corruptReads && mode == "r" && file == copy()) file.appendBytes(byteArrayOf(1))
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
        }

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle = when (method) {
            "android:createDocument" -> {
                copy().createNewFile()
                Bundle().apply {
                    putParcelable("uri", DocumentsContract.buildDocumentUri(AUTHORITY, "copy"))
                }
            }
            "android:deleteDocument" -> Bundle().also { copy().delete() }
            else -> error("Chamada inesperada: $method")
        }

        private fun fileFor(uri: Uri) = if (uri.lastPathSegment == "copy") copy() else source()

        override fun getType(uri: Uri) = "application/octet-stream"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

        companion object {
            lateinit var directory: File
            var corruptReads = false
            fun source() = File(directory, "source")
            fun copy() = File(directory, "copy")
        }
    }

    private companion object {
        const val AUTHORITY = "com.pocketflasher.test.documents"
    }
}
