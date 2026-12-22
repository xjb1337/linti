package com.xjb.linti.data.ocr

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.OcrImportSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class ImageOcrCropAndFlowTest {
    private lateinit var app: Application
    private lateinit var server: MockWebServer
    private lateinit var httpClient: OkHttpClient
    private val tempFiles = mutableListOf<File>()
    private var container: AppContainer? = null
    private var activeVm: LintiViewModel? = null

    @Before fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        app = ApplicationProvider.getApplicationContext()
        val cert = HeldCertificate.Builder()
            .addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1")
            .build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false); start() }
        httpClient = OkHttpClient.Builder()
            .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
            .readTimeout(3, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    @After fun teardown() {
        activeVm?.viewModelScope?.cancel()
        activeVm = null
        container?.let {
            it.appScope.cancel()
            it.database.close()
        }
        container = null
        server.shutdown()
        tempFiles.forEach { it.delete() }
        tempFiles.clear()
        Dispatchers.resetMain()
    }

    private fun createSplitColorImage(name: String, width: Int = 200, height: Int = 400): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawRect(0f, 0f, width.toFloat(), height / 2f, Paint().apply { color = Color.RED })
        canvas.drawRect(0f, height / 2f, width.toFloat(), height.toFloat(), Paint().apply { color = Color.BLUE })
        val file = File.createTempFile(name, ".png", app.cacheDir).also { tempFiles += it }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file
    }

    @Test fun rotatedPartialCropCropsExactRegionWithoutNegativeCoordinateShift() {
        // 原图竖排 200x400：上半红、下半蓝。
        // 顺时针旋转 90° 后变为横排 400x200：左半蓝、右半红。
        val image = createSplitColorImage("rot_crop_", 200, 400)
        val upload = ImageOcrBitmaps.prepareUploadCopy(
            sourcePath = image.absolutePath,
            rotationDegrees = 90,
            previewCropRect = CropRect(0f, 0f, 0.5f, 1f),
            previewWidth = 1f,
            previewHeight = 1f,
            outputDir = app.cacheDir,
        ).also { tempFiles += it }

        val decoded = BitmapFactory.decodeFile(upload.absolutePath)
        assertNotNull(decoded)
        assertEquals(200, decoded.width)
        assertEquals(200, decoded.height)
        val centerPixel = decoded.getPixel(decoded.width / 2, decoded.height / 2)
        assertTrue(
            "旋转90°后裁切左半应为蓝色，实际 #${"%08X".format(centerPixel)}",
            Color.blue(centerPixel) > 180 && Color.red(centerPixel) < 80,
        )
        decoded.recycle()

        // 顺时针旋转 270° 后变为横排 400x200：左半红、右半蓝；裁切右半应为蓝色。
        val upload270 = ImageOcrBitmaps.prepareUploadCopy(
            sourcePath = image.absolutePath,
            rotationDegrees = 270,
            previewCropRect = CropRect(0.5f, 0f, 1f, 1f),
            previewWidth = 1f,
            previewHeight = 1f,
            outputDir = app.cacheDir,
        ).also { tempFiles += it }
        val decoded270 = BitmapFactory.decodeFile(upload270.absolutePath)
        assertNotNull(decoded270)
        val center270 = decoded270.getPixel(decoded270.width / 2, decoded270.height / 2)
        assertTrue(
            "旋转270°后裁切右半应为蓝色，实际 #${"%08X".format(center270)}",
            Color.blue(center270) > 180 && Color.red(center270) < 80,
        )
        decoded270.recycle()
    }

    private fun ocrSuccessJson(text: String, purpose: String = DeepSeekOcrClient.PURPOSE_TEXT_RECOGNITION): String {
        val pages = JSONArray().put(
            JSONObject()
                .put("index", 0)
                .put("text", text)
                .put("finish_reason", "stop"),
        )
        return JSONObject()
            .put("id", "ocr-test")
            .put("object", "ocr.result")
            .put("created", 1762790000)
            .put("purpose", purpose)
            .put("page_count", 1)
            .put("pages", pages)
            .toString()
    }

    @Test fun multiImageBatchCachesCompletedPagesAndRetriesFailedPageWithoutDoubleBilling() = runBlocking {
        val img1 = createSplitColorImage("batch_1_", 120, 120)
        val img2 = createSplitColorImage("batch_2_", 120, 120)
        val db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val testContainer = AppContainer(app, db).also { container = it }
        testContainer.settingsStore.setCallAiOnlyWhenLocalFails(false)
        val endpoint = server.url("/v1/tools/ocr").toString()
        val vm = LintiViewModel(
            application = app,
            container = testContainer,
            ocrClientFactory = { DeepSeekOcrClient("sk-test", httpClient, endpoint) },
            ocrKeySourceOverride = OcrKeySource.ReuseAi,
        ).also { activeVm = it }

        assertTrue(
            vm.prepareImageOcrBatch(
                listOf(Uri.fromFile(img1), Uri.fromFile(img2)),
                DocumentKind.IMAGE,
                ImportMethod.LOCAL_ONLY,
            ),
        )
        vm.setImageOcrRecognitionMode(OcrRecognitionMode.RICH_LAYOUT)
        assertEquals(2, vm.imageOcrState.value.pages.size)

        // 更换当前图时必须保留解析方式与版面模式
        val img1Replacement = createSplitColorImage("batch_1_rep_", 120, 120)
        assertTrue(vm.replaceCurrentImageOcr(Uri.fromFile(img1Replacement), DocumentKind.IMAGE))
        assertEquals(OcrRecognitionMode.RICH_LAYOUT, vm.imageOcrState.value.recognitionMode)
        assertEquals(ImportMethod.LOCAL_ONLY, vm.imageOcrState.value.importMethod)

        // 第 1 张成功，第 2 张 500 失败 -> 第 1 张已缓存（按实际上传文件名路由确保并发下结果确定）
        val page1UploadName = OcrUploadNaming.imageUploadFileName(vm.imageOcrState.value.pages[0].fileName)
        val page2UploadName = OcrUploadNaming.imageUploadFileName(vm.imageOcrState.value.pages[1].fileName)
        val page1Text = "1. 第一张图片题干？\nA. 甲\nB. 乙\n答案：A"
        val page2Text = "2. 第二张图片题干？\nA. 丙\nB. 丁\n答案：B"
        val page2FailedOnce = AtomicBoolean(false)
        val sawRichLayout = AtomicBoolean(false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                if (body.contains("rich_layout_recognition")) sawRichLayout.set(true)
                return when {
                    body.contains("filename=\"$page1UploadName\"") -> {
                        MockResponse().setResponseCode(200)
                            .setBody(ocrSuccessJson(page1Text, DeepSeekOcrClient.PURPOSE_RICH_LAYOUT))
                    }
                    body.contains("filename=\"$page2UploadName\"") -> {
                        if (page2FailedOnce.compareAndSet(false, true)) {
                            Thread.sleep(150)
                            MockResponse().setResponseCode(500).setBody("""{"error":{"message":"busy"}}""")
                        } else {
                            MockResponse().setResponseCode(200)
                                .setBody(ocrSuccessJson(page2Text, DeepSeekOcrClient.PURPOSE_RICH_LAYOUT))
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        assertFalse(vm.submitImageOcrBatch())
        assertEquals(2, server.requestCount)
        assertTrue(vm.imageOcrState.value.pages[0].hasCachedOcr)
        assertFalse(vm.imageOcrState.value.pages[1].hasCachedOcr)

        // 重试时只上传第 2 张，不重复上传第 1 张
        assertTrue(vm.submitImageOcrBatch())
        assertEquals(3, server.requestCount)

        // 校验上传的 purpose 确实为 rich_layout_recognition
        assertTrue(sawRichLayout.get())

        // 校验入库草稿包含 2 道题且各自映射到第 1 / 2 张原图预览
        val importState = vm.importState.value
        assertEquals(2, importState.drafts.size)
        assertEquals(2, importState.originalPreviewPaths.size)
        assertEquals(1, importState.sourcePages[0])
        assertEquals(2, importState.sourcePages[1])
        assertEquals(importState.originalPreviewPaths[0], importState.originalImagePreviewPathFor(0))
        assertEquals(importState.originalPreviewPaths[1], importState.originalImagePreviewPathFor(1))
        assertEquals(OcrImportSource.IMAGE, importState.ocrSource)

        vm.onImageOcrScreenLeft()
        vm.clearImport()
    }

    @Test fun multiImageBatchLimitsConcurrencyToThreeAndPreservesOriginalOrder() = runBlocking {
        val images = (1..5).map { idx -> createSplitColorImage("conc_${idx}_", 120, 120) }
        val db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val testContainer = AppContainer(app, db).also { container = it }
        testContainer.settingsStore.setCallAiOnlyWhenLocalFails(false)
        val endpoint = server.url("/v1/tools/ocr").toString()
        val vm = LintiViewModel(
            application = app,
            container = testContainer,
            ocrClientFactory = { DeepSeekOcrClient("sk-test", httpClient, endpoint) },
            ocrKeySourceOverride = OcrKeySource.ReuseAi,
        ).also { activeVm = it }

        assertTrue(
            vm.prepareImageOcrBatch(
                images.map(Uri::fromFile),
                DocumentKind.IMAGE,
                ImportMethod.LOCAL_ONLY,
            ),
        )
        val uploadNames = vm.imageOcrState.value.pages.map { OcrUploadNaming.imageUploadFileName(it.fileName) }
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val active = inFlight.incrementAndGet()
                maxInFlight.updateAndGet { prev -> maxOf(prev, active) }
                return try {
                    val body = request.body.readUtf8()
                    val zeroIdx = uploadNames.indexOfFirst { name -> body.contains("filename=\"$name\"") }
                    if (zeroIdx < 0) return MockResponse().setResponseCode(404)
                    val idx = zeroIdx + 1
                    // 故意让前面的图片更慢，验证最终仍严格按原页序合并
                    Thread.sleep((6 - idx) * 40L)
                    val text = "$idx. 第${idx}张并发题干？\nA. 甲\nB. 乙\n答案：A"
                    MockResponse().setResponseCode(200).setBody(ocrSuccessJson(text))
                } finally {
                    inFlight.decrementAndGet()
                }
            }
        }

        assertTrue(vm.submitImageOcrBatch())
        assertEquals(5, server.requestCount)
        assertTrue("并发数不应超过 3，实际 ${maxInFlight.get()}", maxInFlight.get() in 1..3)
        val importState = vm.importState.value
        assertEquals(5, importState.drafts.size)
        assertEquals(
            (1..5).map { "第${it}张并发题干？" },
            importState.drafts.map { it.stem },
        )
        assertEquals(listOf(1, 2, 3, 4, 5), (0..4).map { importState.sourcePages[it] })

        vm.onImageOcrScreenLeft()
        vm.clearImport()
    }

    @Test fun ocrRespectsAutoAiFallbackDisabledAndAllowsSwitchingToAiWithoutReuploading() = runBlocking {
        val img = createSplitColorImage("fallback_check_", 120, 120)
        val db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val testContainer = AppContainer(app, db).also { container = it }
        testContainer.settingsStore.setCallAiOnlyWhenLocalFails(false)
        val endpoint = server.url("/v1/tools/ocr").toString()
        val vm = LintiViewModel(
            application = app,
            container = testContainer,
            ocrClientFactory = { DeepSeekOcrClient("sk-test", httpClient, endpoint) },
            ocrKeySourceOverride = OcrKeySource.ReuseAi,
        ).also { activeVm = it }

        assertTrue(vm.prepareImageOcr(Uri.fromFile(img), DocumentKind.IMAGE, ImportMethod.LOCAL_ONLY))
        // OCR 返回无题号纯段落，本地规则无法切分
        server.enqueue(MockResponse().setResponseCode(200).setBody(ocrSuccessJson("无题号纯文字：这道题选A")))

        assertFalse(vm.submitImageOcrBatch())
        assertEquals(1, server.requestCount)
        assertTrue(vm.imageOcrState.value.canRetryAiOnly)
        assertFalse(vm.imageOcrState.value.pendingBillingConfirm)
        assertTrue(vm.imageOcrState.value.pages.single().hasCachedOcr)

        // 切到 AI 模式再重试（未配 AI Key 时应直接提示缺 AI Key，且绝不重新发起 OCR 请求）
        vm.setImageOcrImportMethod(ImportMethod.AI_ONLY)
        assertFalse(vm.submitImageOcrBatch())
        assertEquals(1, server.requestCount)
        assertTrue(vm.imageOcrState.value.error.orEmpty().contains("AI Key"))
        assertTrue(vm.imageOcrState.value.canRetryAiOnly)

        vm.onImageOcrScreenLeft()
    }

    @Test fun backgroundImageOcrPersistsReviewDraftAndClearsProgressOnCompletion() = runBlocking {
        val img = createSplitColorImage("bg_ocr_", 120, 120)
        val db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val testContainer = AppContainer(app, db).also { container = it }
        val endpoint = server.url("/v1/tools/ocr").toString()
        val vm = LintiViewModel(
            application = app,
            container = testContainer,
            ocrClientFactory = { DeepSeekOcrClient("sk-test", httpClient, endpoint) },
            ocrKeySourceOverride = OcrKeySource.ReuseAi,
        ).also { activeVm = it }

        assertTrue(vm.prepareImageOcr(Uri.fromFile(img), DocumentKind.IMAGE, ImportMethod.LOCAL_ONLY))
        server.enqueue(
            MockResponse()
                .setHeadersDelay(300, TimeUnit.MILLISECONDS)
                .setResponseCode(200)
                .setBody(ocrSuccessJson("1. 后台识别题干？\nA. 甲\nB. 乙\n答案：A")),
        )

        vm.startImageOcr()
        vm.backgroundImageOcr()
        assertTrue(vm.importProgress.value.isImporting)
        assertTrue(vm.importProgress.value.isBackgrounded)
        assertEquals(OcrImportSource.IMAGE, vm.importProgress.value.activeOcrSource)

        kotlinx.coroutines.withTimeout(5_000) {
            vm.importProgress.first { !it.isImporting }
        }
        assertFalse(vm.importProgress.value.isImporting)
        val completedMessage = kotlinx.coroutines.withTimeout(3_000) {
            vm.message.first { it?.contains("识别完成") == true }
        }
        assertTrue(completedMessage.orEmpty().contains("识别完成"))
        val pendingJobs = kotlinx.coroutines.withTimeout(3_000) {
            testContainer.repository.pendingImportReviews.first { it.isNotEmpty() }
        }
        assertEquals(1, pendingJobs.size)
        assertEquals(1, pendingJobs.single().recognizedCount)
        vm.deleteImportJob(pendingJobs.single().id)
    }
}
