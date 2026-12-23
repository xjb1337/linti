package com.xjb.linti.data.share

import com.xjb.linti.data.backup.BackupArchive
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.domain.PastPaperSource
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionOrigin
import com.xjb.linti.domain.QuestionType
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class SharedChapter(
    val refId: Int,
    val name: String,
    val sortOrder: Int,
)

data class SharedQuestionGroup(
    val refId: Int,
    val groupType: QuestionGroupType,
    val sharedStem: String,
    val sharedOptions: List<QuestionOption> = emptyList(),
)

data class SharedQuestion(
    val refId: Int,
    val chapterRefId: Int?,
    val groupRefId: Int? = null,
    val groupOrder: Int = 0,
    val type: QuestionType,
    val stem: String,
    val options: List<QuestionOption>,
    val answer: String,
    val explanation: String,
    val tags: String?,
    val knowledgePoint: String?,
    val sourceNumber: String,
    val sourceFileName: String,
    val origin: QuestionOrigin,
    val sourceExcerpt: String?,
    val acceptedAnswers: List<List<String>>,
    val images: List<QuestionImage>,
)

data class SharedPastPaperItem(
    val questionRefId: Int,
    val position: Int,
    val originalNumber: String,
)

data class SharedPastPaper(
    val year: Int,
    val name: String,
    val sourceCategory: PastPaperSource,
    val note: String?,
    val items: List<SharedPastPaperItem>,
)

data class BankSharePayload(
    val version: Int = BankShareArchive.FORMAT_VERSION,
    val exportedAt: Long,
    val bankName: String,
    val bankNote: String?,
    val chapters: List<SharedChapter>,
    val questionGroups: List<SharedQuestionGroup> = emptyList(),
    val questions: List<SharedQuestion>,
    val pastPapers: List<SharedPastPaper>,
)

data class BankShareExportResult(
    val bankName: String,
    val questionCount: Int,
    val chapterCount: Int,
    val pastPaperCount: Int,
    val imageCount: Int,
)

data class BankShareImportResult(
    val bankId: Long,
    val bankName: String,
    val questionCount: Int,
    val chapterCount: Int,
    val pastPaperCount: Int,
    val imageCount: Int,
)

/**
 * 单题库分享包（ZIP）编解码与安全校验：
 * 仅包含题库内容（名称、备注、章节、题目、图片、真题卷），不导出个人作答记录、错题、笔记、收藏、闪卡与模考记录。
 */
object BankShareArchive {
    const val FORMAT_TAG = "linti-bank-share"
    const val FORMAT_VERSION = 2
    const val ENTRY_MANIFEST = "bank.json"
    const val MAX_JSON_BYTES = 32 * 1024 * 1024
    const val MAX_IMAGE_BYTES = BackupArchive.MAX_IMAGE_BYTES
    const val MAX_TOTAL_BYTES = 128L * 1024 * 1024
    const val MAX_ENTRIES = 5000

    data class Staged(
        val directory: File,
        val payload: BankSharePayload,
        val images: Map<String, QuestionImage>,
    )

    fun suggestedFileName(bankName: String): String {
        val safe = bankName.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .trim('_')
            .take(40)
            .ifBlank { "题库" }
        return "$safe-linti-bank.zip"
    }

    fun imageReferences(payload: BankSharePayload): Map<String, QuestionImage> {
        val result = linkedMapOf<String, QuestionImage>()
        payload.questions.forEach { q ->
            require(q.images.size <= QuestionImageStore.MAX_IMAGES) { "单题图片数量超过限制" }
            q.images.forEach { image ->
                require(
                    QuestionImageStore.FILE_NAME.matches(image.fileName) &&
                        image.width in 1..QuestionImageStore.MAX_EDGE &&
                        image.height in 1..QuestionImageStore.MAX_EDGE,
                ) { "分享包图片引用无效" }
                val previous = result.putIfAbsent(image.fileName, image)
                require(previous == null || previous == image) { "分享包图片尺寸不一致" }
            }
        }
        return result
    }

    fun encodeJson(payload: BankSharePayload): String {
        val root = JSONObject()
            .put("format", FORMAT_TAG)
            .put("version", payload.version)
            .put("exportedAt", payload.exportedAt)
            .put(
                "bank",
                JSONObject()
                    .put("name", payload.bankName)
                    .put("note", payload.bankNote ?: JSONObject.NULL),
            )
            .put(
                "chapters",
                JSONArray().apply {
                    payload.chapters.forEach { ch ->
                        put(
                            JSONObject()
                                .put("refId", ch.refId)
                                .put("name", ch.name)
                                .put("sortOrder", ch.sortOrder),
                        )
                    }
                },
            )
            .apply {
                if (payload.version >= 2) {
                    put(
                        "questionGroups",
                        JSONArray().apply {
                            payload.questionGroups.forEach { g ->
                                put(
                                    JSONObject()
                                        .put("refId", g.refId)
                                        .put("groupType", g.groupType.name)
                                        .put("sharedStem", g.sharedStem)
                                        .put(
                                            "sharedOptions",
                                            JSONArray().apply {
                                                g.sharedOptions.forEach { opt ->
                                                    put(JSONObject().put("label", opt.label).put("text", opt.text))
                                                }
                                            },
                                        ),
                                )
                            }
                        },
                    )
                }
            }
            .put(
                "questions",
                JSONArray().apply {
                    payload.questions.forEach { q ->
                        put(
                            JSONObject()
                                .put("refId", q.refId)
                                .put("chapterRefId", q.chapterRefId ?: JSONObject.NULL)
                                .apply {
                                    if (payload.version >= 2) {
                                        put("groupRefId", q.groupRefId ?: JSONObject.NULL)
                                        put("groupOrder", q.groupOrder)
                                    }
                                }
                                .put("type", q.type.name)
                                .put("stem", q.stem)
                                .put(
                                    "options",
                                    JSONArray().apply {
                                        q.options.forEach { opt ->
                                            put(JSONObject().put("label", opt.label).put("text", opt.text))
                                        }
                                    },
                                )
                                .put("answer", q.answer)
                                .put("explanation", q.explanation)
                                .put("tags", q.tags ?: JSONObject.NULL)
                                .put("knowledgePoint", q.knowledgePoint ?: JSONObject.NULL)
                                .put("sourceNumber", q.sourceNumber)
                                .put("sourceFileName", q.sourceFileName)
                                .put("origin", q.origin.name)
                                .put("sourceExcerpt", q.sourceExcerpt ?: JSONObject.NULL)
                                .put(
                                    "acceptedAnswers",
                                    JSONArray().apply {
                                        q.acceptedAnswers.forEach { alts ->
                                            put(JSONArray().apply { alts.forEach(::put) })
                                        }
                                    },
                                )
                                .put(
                                    "images",
                                    JSONArray().apply {
                                        q.images.forEach { img ->
                                            put(
                                                JSONObject()
                                                    .put("fileName", img.fileName)
                                                    .put("width", img.width)
                                                    .put("height", img.height),
                                            )
                                        }
                                    },
                                ),
                        )
                    }
                },
            )
            .put(
                "pastPapers",
                JSONArray().apply {
                    payload.pastPapers.forEach { paper ->
                        put(
                            JSONObject()
                                .put("year", paper.year)
                                .put("name", paper.name)
                                .put("sourceCategory", paper.sourceCategory.name)
                                .put("note", paper.note ?: JSONObject.NULL)
                                .put(
                                    "items",
                                    JSONArray().apply {
                                        paper.items.forEach { item ->
                                            put(
                                                JSONObject()
                                                    .put("questionRefId", item.questionRefId)
                                                    .put("position", item.position)
                                                    .put("originalNumber", item.originalNumber),
                                            )
                                        }
                                    },
                                ),
                        )
                    }
                },
            )
        return root.toString()
    }

    fun decodeJson(json: String): BankSharePayload = decodeJsonWithImages(json).first

    private fun decodeJsonWithImages(json: String): Pair<BankSharePayload, Map<String, QuestionImage>> {
        val root = runCatching { JSONObject(json) }.getOrElse {
            throw IllegalArgumentException("题库分享包格式无效")
        }
        require(root.optString("format") == FORMAT_TAG) { "不是有效的临题题库分享包" }
        val version = root.optInt("version", 0)
        require(version in 1..FORMAT_VERSION) { "不支持的题库分享包版本（v$version），请更新应用后重试" }
        val bankObj = root.optJSONObject("bank") ?: throw IllegalArgumentException("分享包缺少题库信息")
        val bankName = bankObj.optString("name", "").trim()
        require(bankName.isNotEmpty()) { "分享包题库名称为空" }
        val bankNote = bankObj.optNullableString("note")

        val chaptersArr = root.optJSONArray("chapters") ?: JSONArray()
        val chapters = mutableListOf<SharedChapter>()
        val chapterRefIds = mutableSetOf<Int>()
        val chapterNames = mutableSetOf<String>()
        for (i in 0 until chaptersArr.length()) {
            val obj = chaptersArr.optJSONObject(i) ?: throw IllegalArgumentException("章节数据无效")
            val refId = obj.optInt("refId", -1)
            val name = obj.optString("name", "").trim()
            val sortOrder = obj.optInt("sortOrder", i)
            require(refId > 0 && chapterRefIds.add(refId) && name.isNotEmpty() && chapterNames.add(name)) {
                "分享包章节数据无效或重复"
            }
            chapters += SharedChapter(refId = refId, name = name, sortOrder = sortOrder)
        }

        val groupsArr = if (version >= 2) root.optJSONArray("questionGroups") ?: JSONArray() else JSONArray()
        val questionGroups = mutableListOf<SharedQuestionGroup>()
        val groupRefIds = mutableSetOf<Int>()
        for (i in 0 until groupsArr.length()) {
            val obj = groupsArr.optJSONObject(i) ?: throw IllegalArgumentException("题组数据无效")
            val refId = obj.optInt("refId", -1)
            require(refId > 0 && groupRefIds.add(refId)) { "分享包题组引用无效或重复" }
            val groupType = runCatching { QuestionGroupType.valueOf(obj.optString("groupType")) }.getOrElse {
                throw IllegalArgumentException("分享包包含不支持的题组类型")
            }
            val sharedStem = obj.optString("sharedStem", "")
            val sharedOptsArr = obj.optJSONArray("sharedOptions") ?: JSONArray()
            val sharedOptions = (0 until sharedOptsArr.length()).map { idx ->
                val o = sharedOptsArr.optJSONObject(idx) ?: throw IllegalArgumentException("共享选项数据无效")
                QuestionOption(o.optString("label", "").trim(), o.optString("text", "").trim())
            }
            questionGroups += SharedQuestionGroup(
                refId = refId,
                groupType = groupType,
                sharedStem = sharedStem,
                sharedOptions = sharedOptions,
            )
        }

        val questionsArr = root.optJSONArray("questions") ?: JSONArray()
        val questions = mutableListOf<SharedQuestion>()
        val questionRefIds = mutableSetOf<Int>()
        val questionsByRef = mutableMapOf<Int, SharedQuestion>()
        for (i in 0 until questionsArr.length()) {
            val obj = questionsArr.optJSONObject(i) ?: throw IllegalArgumentException("题目数据无效")
            val refId = obj.optInt("refId", -1)
            require(refId > 0 && questionRefIds.add(refId)) { "分享包题目引用无效" }
            val chapterRefId = if (obj.isNull("chapterRefId")) null else obj.optInt("chapterRefId", -1).also {
                require(it in chapterRefIds) { "题目引用的章节不存在" }
            }
            val groupRefId = if (version >= 2 && !obj.isNull("groupRefId")) {
                obj.optInt("groupRefId", -1).also { require(it in groupRefIds) { "题目引用的题组不存在" } }
            } else {
                null
            }
            val groupOrder = if (version >= 2) obj.optInt("groupOrder", 0).coerceAtLeast(0) else 0
            val type = runCatching { QuestionType.valueOf(obj.optString("type")) }.getOrElse {
                throw IllegalArgumentException("分享包包含不支持的题型")
            }
            val stem = obj.optString("stem", "").trim()
            require(stem.isNotEmpty()) { "分享包存在题干为空的题目" }
            val optionsArr = obj.optJSONArray("options") ?: JSONArray()
            val options = (0 until optionsArr.length()).map { idx ->
                val o = optionsArr.optJSONObject(idx) ?: throw IllegalArgumentException("选项数据无效")
                QuestionOption(o.optString("label", "").trim(), o.optString("text", "").trim())
            }
            val origin = runCatching { QuestionOrigin.valueOf(obj.optString("origin", QuestionOrigin.IMPORTED.name)) }
                .getOrDefault(QuestionOrigin.IMPORTED)
            val acceptedArr = obj.optJSONArray("acceptedAnswers") ?: JSONArray()
            val acceptedAnswers = (0 until acceptedArr.length()).map { idx ->
                val inner = acceptedArr.optJSONArray(idx) ?: JSONArray()
                (0 until inner.length()).map { j -> inner.optString(j, "") }
            }
            val imagesArr = obj.optJSONArray("images") ?: JSONArray()
            val images = (0 until imagesArr.length()).map { idx ->
                val img = imagesArr.optJSONObject(idx) ?: throw IllegalArgumentException("图片元数据无效")
                QuestionImage(
                    fileName = img.optString("fileName", ""),
                    width = img.optInt("width", 0),
                    height = img.optInt("height", 0),
                )
            }
            val question = SharedQuestion(
                refId = refId,
                chapterRefId = chapterRefId,
                groupRefId = groupRefId,
                groupOrder = groupOrder,
                type = type,
                stem = stem,
                options = options,
                answer = obj.optString("answer", ""),
                explanation = obj.optString("explanation", ""),
                tags = obj.optNullableString("tags"),
                knowledgePoint = obj.optNullableString("knowledgePoint"),
                sourceNumber = obj.optString("sourceNumber", ""),
                sourceFileName = obj.optString("sourceFileName", "分享导入"),
                origin = origin,
                sourceExcerpt = obj.optNullableString("sourceExcerpt"),
                acceptedAnswers = acceptedAnswers,
                images = images,
            )
            questions += question
            questionsByRef[refId] = question
        }

        val papersArr = root.optJSONArray("pastPapers") ?: JSONArray()
        val pastPapers = mutableListOf<SharedPastPaper>()
        for (i in 0 until papersArr.length()) {
            val obj = papersArr.optJSONObject(i) ?: throw IllegalArgumentException("真题卷数据无效")
            val year = obj.optInt("year", 0)
            val name = obj.optString("name", "").trim()
            val sourceCategory = runCatching {
                PastPaperSource.valueOf(obj.optString("sourceCategory", PastPaperSource.UNVERIFIED.name))
            }.getOrElse { throw IllegalArgumentException("真题卷来源类别无效") }
            require(year > 0 && name.isNotEmpty()) { "分享包真题卷元数据无效" }
            val itemsArr = obj.optJSONArray("items") ?: JSONArray()
            val seenQuestionRefs = mutableSetOf<Int>()
            val seenNumbers = mutableSetOf<String>()
            val items = (0 until itemsArr.length()).mapIndexed { idx, _ ->
                val itemObj = itemsArr.optJSONObject(idx) ?: throw IllegalArgumentException("真题题目数据无效")
                val qRef = itemObj.optInt("questionRefId", -1)
                val pos = itemObj.optInt("position", idx + 1)
                val origNum = itemObj.optString("originalNumber", "").trim()
                val refQ = questionsByRef[qRef]
                require(
                    refQ != null && refQ.origin == QuestionOrigin.IMPORTED &&
                        seenQuestionRefs.add(qRef) && origNum.isNotEmpty() && seenNumbers.add(origNum),
                ) { "分享包真题题目引用或题号无效" }
                SharedPastPaperItem(questionRefId = qRef, position = pos, originalNumber = origNum)
            }.sortedBy { it.position }
            require(items.map { it.position } == (1..items.size).toList()) { "分享包真题题序无效" }
            pastPapers += SharedPastPaper(
                year = year,
                name = name,
                sourceCategory = sourceCategory,
                note = obj.optNullableString("note"),
                items = items,
            )
        }

        val payload = BankSharePayload(
            version = version,
            exportedAt = root.optLong("exportedAt", 0L),
            bankName = bankName,
            bankNote = bankNote,
            chapters = chapters,
            questionGroups = questionGroups,
            questions = questions,
            pastPapers = pastPapers,
        )
        val refs = imageReferences(payload)
        return payload to refs
    }

    fun write(output: OutputStream, payload: BankSharePayload, store: QuestionImageStore): BankShareExportResult {
        val refs = imageReferences(payload)
        val jsonBytes = encodeJson(payload).toByteArray(Charsets.UTF_8)
        require(jsonBytes.size <= MAX_JSON_BYTES && refs.size + 1 <= MAX_ENTRIES) { "分享题库内容过大" }
        val totalBytes = refs.keys.sumOf { File(store.directory, it).length() } + jsonBytes.size
        require(totalBytes <= MAX_TOTAL_BYTES) { "分享题库内容过大（上限 128 MB）" }
        ZipOutputStream(output.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(ENTRY_MANIFEST))
            zip.write(jsonBytes)
            zip.closeEntry()
            refs.forEach { (name, image) ->
                val file = File(store.directory, name)
                BackupArchive.verifyImageForExport(file, image)
                zip.putNextEntry(ZipEntry("images/$name"))
                file.inputStream().buffered().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return BankShareExportResult(
            bankName = payload.bankName,
            questionCount = payload.questions.size,
            chapterCount = payload.chapters.size,
            pastPaperCount = payload.pastPapers.size,
            imageCount = refs.size,
        )
    }

    fun stage(input: InputStream, parent: File): Staged {
        parent.mkdirs()
        val directory = Files.createTempDirectory(parent.toPath(), "bank-share-stage-").toFile()
        try {
            var json: String? = null
            var total = 0L
            val names = mutableSetOf<String>()
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(names.size < MAX_ENTRIES && names.add(entry.name)) { "分享包条目重复或过多" }
                    val name = entry.name
                    require(!name.startsWith('/') && !name.contains('\\') && name.split('/').none { it == ".." || it == "." }) {
                        "分享包路径无效"
                    }
                    if (entry.isDirectory) {
                        require(name == "images/") { "分享包目录无效" }
                        zip.closeEntry()
                        continue
                    }
                    require(
                        name == ENTRY_MANIFEST ||
                            (name.startsWith("images/") && QuestionImageStore.FILE_NAME.matches(name.removePrefix("images/"))),
                    ) { "分享包包含不支持的文件，请确认是否为临题题库分享包" }
                    val limit = if (name == ENTRY_MANIFEST) MAX_JSON_BYTES else MAX_IMAGE_BYTES
                    val out = if (name == ENTRY_MANIFEST) ByteArrayOutputStream() else File(directory, name.removePrefix("images/")).outputStream()
                    var size = 0L
                    out.use { stream ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            size += n
                            total += n
                            require(size <= limit && total <= MAX_TOTAL_BYTES) { "分享包文件过大" }
                            stream.write(buffer, 0, n)
                        }
                    }
                    if (out is ByteArrayOutputStream) {
                        json = out.toString(Charsets.UTF_8.name())
                    }
                    zip.closeEntry()
                }
            }
            val manifestText = requireNotNull(json) { "不是有效的题库分享包（缺少 $ENTRY_MANIFEST）" }
            val (payload, refs) = decodeJsonWithImages(manifestText)
            val actualImages = names.filter { it.startsWith("images/") && it != "images/" }
                .map { it.removePrefix("images/") }
                .toSet()
            require(actualImages == refs.keys) { "分享包图片缺失或多余" }
            refs.forEach { (name, image) -> BackupArchive.verifyImage(File(directory, name), image) }
            return Staged(directory, payload, refs)
        } catch (error: Throwable) {
            directory.deleteRecursively()
            throw error
        }
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }
}
