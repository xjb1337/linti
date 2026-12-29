package com.xjb.linti.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import com.xjb.linti.data.images.QuestionImageStore
import java.io.File
import com.xjb.linti.data.import.AiClient
import com.xjb.linti.data.import.AiConnectionTester
import com.xjb.linti.data.import.AnswerFileReader
import com.xjb.linti.data.import.ConfirmImportUseCase
import com.xjb.linti.data.import.CsvDocumentExtractor
import com.xjb.linti.data.import.DocxDocumentExtractor
import com.xjb.linti.data.import.DocumentExtractor
import com.xjb.linti.data.import.DocumentExtractorRegistry
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.import.ImportPipeline
import com.xjb.linti.data.import.LocalQuestionParser
import com.xjb.linti.data.import.OpenAiCompatibleAiClient
import com.xjb.linti.data.import.PdfDocumentExtractor
import com.xjb.linti.data.import.SplitFileImporter
import com.xjb.linti.data.import.TxtDocumentExtractor
import com.xjb.linti.data.import.XlsxDocumentExtractor
import com.xjb.linti.data.aigeneration.AiQuestionRepository
import com.xjb.linti.data.aigeneration.OpenAiQuestionClient
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.explanation.AiExplanationRepository
import com.xjb.linti.data.explanation.OpenAiExplanationClient
import com.xjb.linti.data.lanweb.LanWebController
import com.xjb.linti.data.prefs.AiProvider
import com.xjb.linti.data.aigeneration.AiEndpointValidator
import com.xjb.linti.data.prefs.CustomFontStore
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.data.prefs.PracticeSessionStore
import com.xjb.linti.data.prefs.PrefsPracticeSessionStore
import com.xjb.linti.data.prefs.SecureSettingsStore
import com.xjb.linti.data.prefs.SettingsStore
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.data.update.UpdateClient
import com.xjb.linti.data.update.UpdateInstaller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.InputStream

class AppContainer(
    context: Context,
    val database: LintiDatabase = LintiDatabase.create(context.applicationContext),
) {
    private val applicationContext = context.applicationContext
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val pdfBoxMutex = Mutex()

    val settingsStore: SettingsStore = SecureSettingsStore(applicationContext)
    val quizPreferences = QuizPreferences(applicationContext)
    val customFontStore = CustomFontStore(applicationContext)
    val practiceSessionStore: PracticeSessionStore = PrefsPracticeSessionStore(applicationContext)
    val imageStore = QuestionImageStore(File(applicationContext.filesDir, "question_images"))
    val repository = LintiRepository(database, imageStore) { quizPreferences.masteryThreshold.value }
    val aiQuestionRepository = AiQuestionRepository(
        database = database,
        settings = settingsStore,
        client = OpenAiQuestionClient(),
        onDataChanged = repository::notifyDataChanged,
    )
    val aiExplanationRepository = AiExplanationRepository(database, settingsStore, OpenAiExplanationClient())
    val parser = LocalQuestionParser()
    private val rawPdfExtractor = PdfDocumentExtractor()
    val extractorRegistry = DocumentExtractorRegistry(
        extractors = mapOf(
            DocumentKind.TXT to TxtDocumentExtractor(),
            DocumentKind.CSV to CsvDocumentExtractor(),
            DocumentKind.DOCX to DocxDocumentExtractor(),
            DocumentKind.XLSX to XlsxDocumentExtractor(),
            DocumentKind.PDF to object : DocumentExtractor {
                override suspend fun extract(input: InputStream, fileName: String) =
                    pdfBoxMutex.withLock { rawPdfExtractor.extract(input, fileName) }
            },
        ),
    )
    val aiConnectionTester = AiConnectionTester()
    val importPipeline = ImportPipeline(
        extractorRegistry = extractorRegistry,
        parser = parser,
        aiClientProvider = ::createAiClient,
        imageStore = imageStore,
        callAiWhenLocalFailsProvider = { settingsStore.snapshot().callAiOnlyWhenLocalFails },
    )
    val splitFileImporter = SplitFileImporter(
        extractorRegistry = extractorRegistry,
        parser = parser,
        answerFileReader = AnswerFileReader(),
        imageStore = imageStore,
    )
    val confirmImportUseCase = ConfirmImportUseCase(repository)
    val updateClient = UpdateClient(
        cacheDirectory = applicationContext.cacheDir,
        apkSignerSha256Provider = { apkFile -> UpdateClient.readApkSignerSha256(applicationContext, apkFile) },
    )
    val updateInstaller = UpdateInstaller(applicationContext)
    val lanWebController = LanWebController(
        context = applicationContext,
        repository = repository,
        imageStore = imageStore,
        quizPreferences = quizPreferences,
        scope = appScope,
        aiExplanationRepository = aiExplanationRepository,
        allowedPreviewRoots = listOf(
            File(applicationContext.cacheDir, "ai_import"),
            imageStore.directory,
        ),
    )

    fun start() {
        appScope.launch {
            try {
                repository.seedSampleDataIfEmpty()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("AppContainer", "seedSampleDataIfEmpty failed", error)
            }
            try {
                cleanStaleStagingDirectories(imageStore.directory.parentFile)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("AppContainer", "cleanStaleStagingDirectories failed", error)
            }
            try {
                repository.cleanImages()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("AppContainer", "cleanImages failed", error)
            }
        }
    }

    internal companion object {
        const val STALE_STAGE_MAX_AGE_MS = 60L * 60L * 1000L

        internal fun cleanStaleStagingDirectories(
            parentDir: File?,
            nowMillis: Long = System.currentTimeMillis(),
            maxAgeMillis: Long = STALE_STAGE_MAX_AGE_MS,
        ): Int {
            val dir = parentDir ?: return 0
            val children = dir.listFiles() ?: return 0
            var removed = 0
            children.forEach { child ->
                if (child.isDirectory &&
                    !child.name.startsWith("restore-rollback-") &&
                    (child.name.startsWith("backup-stage-") || child.name.startsWith("bank-share-stage-")) &&
                    nowMillis - child.lastModified() > maxAgeMillis
                ) {
                    if (child.deleteRecursively()) removed++
                }
            }
            return removed
        }
    }

    fun createAiClient(): AiClient? {
        val snapshot = settingsStore.snapshot()
        val apiKey = settingsStore.apiKeyForRequest().trim()
        if (apiKey.isBlank()) return null
        if (AiEndpointValidator.validateApiKey(apiKey) != null) {
            throw com.xjb.linti.data.import.AiConfigurationException("API Key 包含非法字符，请检查是否有多余空格或换行")
        }
        val baseUrl = AiEndpointValidator.resolveBaseUrl(snapshot.baseUrl)
        if (AiEndpointValidator.parseValidHttpsUrl(baseUrl) == null) {
            throw com.xjb.linti.data.import.AiConfigurationException("AI Base URL 无效，必须为标准 HTTPS 地址")
        }
        val defaultModel = AiEndpointValidator.defaultModel(snapshot.provider, baseUrl)
        val model = snapshot.model.trim().ifBlank { defaultModel }
        if (model == apiKey || (apiKey.length >= 8 && (model.contains(apiKey) || baseUrl.contains(apiKey)))) {
            throw com.xjb.linti.data.import.AiConfigurationException("AI 配置无效，请检查接口地址与模型名称")
        }
        return OpenAiCompatibleAiClient(
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = model,
        )
    }
}
