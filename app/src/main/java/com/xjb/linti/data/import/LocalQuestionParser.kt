package com.xjb.linti.data.import

import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ParseResult
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import java.text.Normalizer
import java.util.Locale
import kotlin.math.min

// 分文件导入模式的解析开关：
// - sequentialAnswerFallback=false：禁用「按题目顺序回填文末答案」的兜底，只按明确题号匹配；
// - fullWidthNumbers=true：题号识别兼容全角数字（０１），原始编号仍保留用于显示；
// - consumeSingleEndAnswerPair=true：「参考答案」后仅一条答案对也整体移除，不成为新题；
// - skipDuplicateNumberEndAnswers=true：试题题号重复时不回填文末答案（无法唯一确认）；
// - allowNumberGaps=true：合法跳号（缺号）不再标记待核对（分文件按题号匹配，不拦入库）。
data class SplitParseOptions(
    val sequentialAnswerFallback: Boolean = true,
    val fullWidthNumbers: Boolean = false,
    val consumeSingleEndAnswerPair: Boolean = false,
    val skipDuplicateNumberEndAnswers: Boolean = false,
    val allowNumberGaps: Boolean = false,
)

internal data class ExtractedEndAnswers(
    val bodyText: String,
    val answersByNumber: Map<Int, String>,
    val ambiguousNumbers: Set<Int>,
    val hasMultipleSections: Boolean = false,
)

class LocalQuestionParser : QuestionParser {
    private data class IndexedLine(
        val originalIndex: Int,
        val text: String,
    )

    private data class QuestionStart(
        val originalIndex: Int,
        val sourceNumber: String,
        val numberKey: Int?,
        val contentAfterNumber: String,
        val originalLine: String,
        val sectionKey: Int = 0,
    )

    private data class ScopedAnswer(
        val section: Int,
        val number: Int,
        val answer: String,
    )

    private data class EndAnswers(
        val byNumber: Map<Int, String>,
        val bySectionNumber: Map<Pair<Int, Int>, String>,
        val ordered: List<ScopedAnswer>,
        val ambiguousNumbers: Set<Int>,
        val removedLineIndices: Set<Int>,
        val hasMultipleSections: Boolean,
    )

    private enum class SegmentKind {
        CONTENT,
        ANSWER,
        EXPLANATION,
    }

    private data class Segment(
        val kind: SegmentKind,
        val text: String,
    )

    private data class Marker(
        val kind: SegmentKind,
        val start: Int,
        val end: Int,
    )

    private class MutableOption(
        val label: String,
        val text: StringBuilder = StringBuilder(),
    )

    private class BlockState {
        var explicitType: QuestionType? = null
        val stem = StringBuilder()
        val options = mutableListOf<MutableOption>()
        val answer = StringBuilder()
        val explanation = StringBuilder()
        var answerFound = false
        var explanationFound = false
    }

    override fun parse(text: String): ParseResult = parse(text, SplitParseOptions())

    /** 提取文末集中答案列表与剩余正文，供长文档 AI 分片导题做跨片答案回填。 */
    internal fun extractEndAnswerBlock(text: String): ExtractedEndAnswers {
        val normalizedText = text
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace("\uFEFF", "")
        val rawLines = normalizedText.split('\n')
        // 开启严格整行答案对匹配，防止「答案」标题后紧跟含字母题干（如「2. A型血...」）被误剥离
        val endAnswers = extractEndAnswers(rawLines, SplitParseOptions(), strictFullLine = true)
        val crossSectionAmbiguous = endAnswers.ordered
            .map { it.number }
            .filterTo(mutableSetOf()) { it !in endAnswers.byNumber }
        val combinedAmbiguous = endAnswers.ambiguousNumbers + crossSectionAmbiguous
        if (endAnswers.byNumber.isEmpty()) {
            return ExtractedEndAnswers(
                bodyText = normalizedText,
                answersByNumber = emptyMap(),
                ambiguousNumbers = combinedAmbiguous,
                hasMultipleSections = endAnswers.hasMultipleSections,
            )
        }
        val body = rawLines
            .filterIndexed { index, _ -> index !in endAnswers.removedLineIndices }
            .joinToString("\n")
        return ExtractedEndAnswers(
            bodyText = body,
            answersByNumber = endAnswers.byNumber,
            ambiguousNumbers = combinedAmbiguous,
            hasMultipleSections = endAnswers.hasMultipleSections,
        )
    }

    fun parse(text: String, options: SplitParseOptions): ParseResult {
        val normalizedText = text
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace("\uFEFF", "")

        if (normalizedText.isBlank()) {
            return ParseResult(
                questions = emptyList(),
                warnings = listOf("输入内容为空，未识别到题目"),
            )
        }

        val rawLines = normalizedText.split('\n')
        val endAnswers = extractEndAnswers(
            lines = rawLines,
            options = options,
            strictFullLine = options.consumeSingleEndAnswerPair,
        )
        val lines = rawLines.mapIndexedNotNull { index, line ->
            if (index in endAnswers.removedLineIndices) null else IndexedLine(index, line)
        }
        val sectionHeaderLineIndices = mutableSetOf<Int>()
        val sectionKeyByLineIndex = HashMap<Int, Int>(lines.size)
        var currentSection = 0
        for (line in lines) {
            val parsedOrdinal = parseSectionOrdinal(line.text)
            if (parsedOrdinal != null) {
                sectionHeaderLineIndices += line.originalIndex
                currentSection = parsedOrdinal
            }
            sectionKeyByLineIndex[line.originalIndex] = currentSection
        }
        val starts = lines.mapNotNull { line ->
            questionStart(line, options, sectionKeyByLineIndex[line.originalIndex] ?: 0)
        }

        if (starts.isEmpty()) {
            return ParseResult(
                questions = emptyList(),
                warnings = listOf("未识别到题目，请检查题号格式或改用手动录入"),
            )
        }

        val warnings = mutableListOf<String>()
        val fallbackAnswers = buildFallbackAnswerMap(starts, endAnswers, warnings, options)
        val extractedGroups = extractQuestionGroups(lines, starts)
        val lineOffsetByOriginalIndex = HashMap<Int, Int>(lines.size)
        lines.forEachIndexed { offset, line ->
            lineOffsetByOriginalIndex[line.originalIndex] = offset
        }
        val parsed = mutableListOf<Pair<QuestionStart, DraftQuestion>>()

        starts.forEachIndexed { startIndex, start ->
            val lineOffset = lineOffsetByOriginalIndex.getValue(start.originalIndex)
            val endLineOffset = if (startIndex + 1 < starts.size) {
                lineOffsetByOriginalIndex.getValue(starts[startIndex + 1].originalIndex)
            } else {
                lines.size
            }
            val blockLines = lines.subList(lineOffset, endLineOffset)
                .filterNot {
                    it.originalIndex in extractedGroups.headerLineIndices ||
                        it.originalIndex in sectionHeaderLineIndices
                }
            val fallback = start.numberKey?.let { fallbackAnswers[start.sectionKey to it] }
            val rawSnippet = blockLines.joinToString("\n") { it.text }
            val matchedGroup = extractedGroups.groupByStartIndex[startIndex]
            parsed += start to parseBlock(
                start = start,
                blockLines = blockLines,
                fallbackAnswer = fallback,
                sourceFileName = "",
                rawSnippet = rawSnippet,
                groupSpec = matchedGroup,
            )
        }

        val withNumbering = applyNumberingChecks(
            questions = parsed.map { it.second },
            sectionKeys = parsed.map { it.first.sectionKey },
            options = options,
        )
        val withGroups = attachGroupMetadata(withNumbering, extractedGroups.groupByStartIndex)
        val unmatched = if (endAnswers.hasMultipleSections) {
            val matchedScoped = starts.mapNotNull { s -> s.numberKey?.let { s.sectionKey to it } }.toSet()
            endAnswers.bySectionNumber.keys
                .filterNot { it in matchedScoped }
                .map { it.second }
                .distinct()
                .sorted()
        } else {
            val matchedNumbers = starts.mapNotNull { it.numberKey }.toSet()
            (endAnswers.byNumber.keys - matchedNumbers).sorted()
        }
        if (unmatched.isNotEmpty()) {
            warnings += "文末答案中的题号 ${unmatched.joinToString("、")} 未找到对应题目"
        }
        if (endAnswers.ambiguousNumbers.isNotEmpty()) {
            warnings += "文末答案中的题号 ${endAnswers.ambiguousNumbers.sorted().joinToString("、")} 重复，无法唯一匹配"
        }
        val filledFromEnd = parsed.count { (start, question) ->
            question.answer.isNotBlank() &&
                start.numberKey?.let { fallbackAnswers.containsKey(start.sectionKey to it) } == true
        }
        if (filledFromEnd > 0) {
            warnings += "已从文末答案列表回填 $filledFromEnd 道题"
        }

        return ParseResult(
            questions = withGroups,
            warnings = warnings.distinct(),
        )
    }

    private data class GroupSpec(
        val key: String,
        val type: QuestionGroupType,
        val headerStartLine: Int,
        val headerEndLineExclusive: Int,
        val range: IntRange,
        val sharedStem: String,
        val sharedOptions: List<QuestionOption>,
        val forceMulti: Boolean = false,
    )

    private data class ExtractedGroups(
        val headerLineIndices: Set<Int>,
        val groupByStartIndex: Map<Int, GroupSpec>,
    )

    private fun extractQuestionGroups(
        lines: List<IndexedLine>,
        starts: List<QuestionStart>,
    ): ExtractedGroups {
        if (lines.isEmpty() || starts.isEmpty()) return ExtractedGroups(emptySet(), emptyMap())
        val rangeRegex = GROUP_RANGE_REGEX
        val xPairHeaderRegex = X_PAIR_HEADER_REGEX
        val xPairQualifier = X_PAIR_QUALIFIER_REGEX
        val xPairQualifierPrefix = X_PAIR_QUALIFIER_PREFIX_REGEX
        val materialMarker = MATERIAL_MARKER_REGEX
        val startLineIndices = starts.map { it.originalIndex }.toSet()
        val headerLineIndices = mutableSetOf<Int>()
        val specs = mutableListOf<GroupSpec>()
        val deferredSpecs = mutableListOf<Triple<Int, Int, GroupSpec>>()

        fun isGroupHeaderStart(text: String): Boolean =
            rangeRegex.containsMatchIn(text) ||
                xPairHeaderRegex.containsMatchIn(text) ||
                materialMarker.containsMatchIn(text)

        fun collectHeaderBody(
            startCursor: Int,
            kind: QuestionGroupType,
            initialStem: String,
        ): Triple<Int, List<String>, List<QuestionOption>> {
            val stemLines = mutableListOf<String>()
            val sharedOpts = mutableListOf<QuestionOption>()
            if (initialStem.isNotEmpty()) stemLines += initialStem
            var cursor = startCursor
            while (cursor < lines.size && lines[cursor].originalIndex !in startLineIndices) {
                val nextLine = lines[cursor].text.trim()
                if (nextLine.isEmpty()) {
                    cursor++
                    continue
                }
                if (isGroupHeaderStart(nextLine)) break
                headerLineIndices += lines[cursor].originalIndex
                if (kind == QuestionGroupType.SHARED_OPTIONS) {
                    val optMatches = OPTION_MARKER.findAll(nextLine).toList()
                    val parsedOpts = if (optMatches.isNotEmpty() && optMatches.first().range.first == 0) {
                        optMatches.mapIndexedNotNull { i, match ->
                            val label = normalizeOptionLabel(match.groupValues[1])
                            val contentStart = match.range.last + 1
                            val contentEnd = if (i + 1 < optMatches.size) {
                                optMatches[i + 1].range.first
                            } else {
                                nextLine.length
                            }
                            val optText = nextLine.substring(contentStart, contentEnd).trim()
                            if (optText.isNotEmpty()) QuestionOption(label, optText) else null
                        }
                    } else {
                        emptyList()
                    }
                    if (parsedOpts.isNotEmpty()) {
                        sharedOpts += parsedOpts
                    } else {
                        stemLines += nextLine
                    }
                } else {
                    stemLines += nextLine
                }
                cursor++
            }
            return Triple(cursor, stemLines, sharedOpts)
        }

        var idx = 0
        while (idx < lines.size) {
            val lineObj = lines[idx]
            if (lineObj.originalIndex in startLineIndices) {
                idx++
                continue
            }
            val line = lineObj.text.trim()
            val rangeMatch = rangeRegex.find(line)
            if (rangeMatch != null) {
                val from = rangeMatch.groupValues[1].toIntOrNull()
                val to = rangeMatch.groupValues[2].toIntOrNull()
                val kind = if (rangeMatch.groupValues[3] == "备选答案") {
                    QuestionGroupType.SHARED_OPTIONS
                } else {
                    QuestionGroupType.SHARED_STEM
                }
                if (from != null && to != null && from <= to) {
                    headerLineIndices += lineObj.originalIndex
                    val modifier = rangeMatch.groupValues[4]
                    val inlineRest = line.substring(rangeMatch.range.last + 1).trim().trimStart(':', '：')
                    val forceMulti = kind == QuestionGroupType.SHARED_OPTIONS &&
                        (xPairQualifier.containsMatchIn(modifier) || xPairQualifierPrefix.containsMatchIn(inlineRest))
                    val (cursor, stemLines, sharedOpts) = collectHeaderBody(
                        startCursor = idx + 1,
                        kind = kind,
                        initialStem = inlineRest,
                    )
                    val endOrig = if (cursor < lines.size) lines[cursor].originalIndex else Int.MAX_VALUE
                    specs += GroupSpec(
                        key = "grp_${lineObj.originalIndex}_${from}_$to",
                        type = kind,
                        headerStartLine = lineObj.originalIndex,
                        headerEndLineExclusive = endOrig,
                        range = from..to,
                        sharedStem = stemLines.joinToString("\n").trim(),
                        sharedOptions = sharedOpts,
                        forceMulti = forceMulti,
                    )
                    idx = cursor
                    continue
                }
            }
            val xPairMatch = xPairHeaderRegex.find(line)
            if (xPairMatch != null) {
                val from = xPairMatch.groupValues[1].toIntOrNull()
                val to = xPairMatch.groupValues[2].toIntOrNull()
                headerLineIndices += lineObj.originalIndex
                val inlineRest = line.substring(xPairMatch.range.last + 1).trim().trimStart(':', '：')
                val (cursor, stemLines, sharedOpts) = collectHeaderBody(
                    startCursor = idx + 1,
                    kind = QuestionGroupType.SHARED_OPTIONS,
                    initialStem = inlineRest,
                )
                val endOrig = if (cursor < lines.size) lines[cursor].originalIndex else Int.MAX_VALUE
                if (from != null && to != null && from <= to) {
                    specs += GroupSpec(
                        key = "xpair_${lineObj.originalIndex}_${from}_$to",
                        type = QuestionGroupType.SHARED_OPTIONS,
                        headerStartLine = lineObj.originalIndex,
                        headerEndLineExclusive = endOrig,
                        range = from..to,
                        sharedStem = stemLines.joinToString("\n").trim(),
                        sharedOptions = sharedOpts,
                        forceMulti = true,
                    )
                } else {
                    val placeholder = GroupSpec(
                        key = "xpair_${lineObj.originalIndex}",
                        type = QuestionGroupType.SHARED_OPTIONS,
                        headerStartLine = lineObj.originalIndex,
                        headerEndLineExclusive = endOrig,
                        range = IntRange.EMPTY,
                        sharedStem = stemLines.joinToString("\n").trim(),
                        sharedOptions = sharedOpts,
                        forceMulti = true,
                    )
                    deferredSpecs += Triple(lineObj.originalIndex, endOrig, placeholder)
                }
                idx = cursor
                continue
            }
            val matMatch = materialMarker.find(line)
            if (matMatch != null) {
                headerLineIndices += lineObj.originalIndex
                val (cursor, stemLines, _) = collectHeaderBody(
                    startCursor = idx + 1,
                    kind = QuestionGroupType.SHARED_STEM,
                    initialStem = matMatch.groupValues[1].trim(),
                )
                val endOrig = if (cursor < lines.size) lines[cursor].originalIndex else Int.MAX_VALUE
                if (stemLines.isNotEmpty()) {
                    val placeholder = GroupSpec(
                        key = "mat_${lineObj.originalIndex}",
                        type = QuestionGroupType.SHARED_STEM,
                        headerStartLine = lineObj.originalIndex,
                        headerEndLineExclusive = endOrig,
                        range = IntRange.EMPTY,
                        sharedStem = stemLines.joinToString("\n").trim(),
                        sharedOptions = emptyList(),
                    )
                    deferredSpecs += Triple(lineObj.originalIndex, endOrig, placeholder)
                }
                idx = cursor
                continue
            }
            idx++
        }

        val allGroupHeaderStarts = (specs.map { it.headerStartLine } + deferredSpecs.map { it.first }).sorted()
        deferredSpecs.forEach { (startOrig, endOrig, spec) ->
            val nextHeaderStart = allGroupHeaderStarts.firstOrNull { it > startOrig } ?: Int.MAX_VALUE
            val followingStarts = starts.filter {
                it.originalIndex >= endOrig && it.originalIndex < nextHeaderStart && it.numberKey != null
            }
            val minSize = if (spec.type == QuestionGroupType.SHARED_OPTIONS && spec.forceMulti) 1 else 2
            if (followingStarts.size >= minSize) {
                val consecutive = mutableListOf(followingStarts.first())
                for (i in 1 until followingStarts.size) {
                    val prev = consecutive.last().numberKey!!
                    val curr = followingStarts[i].numberKey!!
                    if (curr == prev + 1) consecutive += followingStarts[i] else break
                }
                if (consecutive.size >= minSize) {
                    val from = consecutive.first().numberKey!!
                    val to = consecutive.last().numberKey!!
                    specs += spec.copy(
                        key = "${spec.key}_${from}_$to",
                        range = from..to,
                    )
                }
            }
        }

        if (specs.isEmpty()) return ExtractedGroups(headerLineIndices, emptyMap())
        val sortedSpecs = specs.sortedBy { it.headerStartLine }
        // Track section ordinals per line so a group header in one section never captures questions in another section.
        val sectionByLine = mutableMapOf<Int, Int>()
        var currentSection = 0
        lines.forEach { indexedLine ->
            parseSectionOrdinal(indexedLine.text.trim())?.let { currentSection = it }
            sectionByLine[indexedLine.originalIndex] = currentSection
        }
        val groupByStartIndex = mutableMapOf<Int, GroupSpec>()
        starts.forEachIndexed { startIdx, start ->
            val num = start.numberKey ?: return@forEachIndexed
            val startSection = sectionByLine[start.originalIndex] ?: 0
            // 仅匹配位于本题之前、同章节且距离最近的题组头，禁止向后反向挂载或跨章节误挂
            val matched = sortedSpecs.lastOrNull { spec ->
                val specSection = sectionByLine[spec.headerStartLine] ?: 0
                specSection == startSection &&
                    spec.headerStartLine < start.originalIndex &&
                    num in spec.range
            }
            if (matched != null) {
                groupByStartIndex[startIdx] = matched
            }
        }
        return ExtractedGroups(headerLineIndices, groupByStartIndex)
    }

    private fun attachGroupMetadata(
        questions: List<DraftQuestion>,
        groupByStartIndex: Map<Int, GroupSpec>,
    ): List<DraftQuestion> {
        if (groupByStartIndex.isEmpty()) return questions
        val orderCounters = mutableMapOf<String, Int>()
        return questions.mapIndexed { qIdx, draft ->
            val matched = groupByStartIndex[qIdx] ?: return@mapIndexed draft
            val order = orderCounters.getOrDefault(matched.key, 0)
            orderCounters[matched.key] = order + 1
            draft.copy(
                draftGroupKey = matched.key,
                groupType = matched.type,
                sharedStem = matched.sharedStem.ifBlank { null },
                sharedOptions = matched.sharedOptions,
                groupOrder = order,
            )
        }
    }

    private fun parseBlock(
        start: QuestionStart,
        blockLines: List<IndexedLine>,
        fallbackAnswer: String?,
        sourceFileName: String,
        rawSnippet: String,
        groupSpec: GroupSpec? = null,
    ): DraftQuestion {
        val state = BlockState()
        if (!fallbackAnswer.isNullOrBlank()) {
            state.answer.append(fallbackAnswer)
        }

        blockLines.forEachIndexed { index, line ->
            val lineText = if (index == 0) start.contentAfterNumber else line.text
            if (lineText.isBlank()) return@forEachIndexed
            processLine(lineText, state)
        }
        if (groupSpec?.type == QuestionGroupType.SHARED_OPTIONS && groupSpec.forceMulti) {
            state.explicitType = QuestionType.MULTI
        }

        val stem = collapseWhitespace(state.stem.toString())
        val rawOptions = state.options.map { option ->
            QuestionOption(
                label = option.label,
                text = collapseWhitespace(option.text.toString()),
            )
        }
        val nonEmptyOptions = rawOptions.filter { it.text.isNotBlank() }
        val effectiveOptions = if (
            nonEmptyOptions.isEmpty() &&
            groupSpec?.type == QuestionGroupType.SHARED_OPTIONS &&
            groupSpec.sharedOptions.isNotEmpty()
        ) {
            groupSpec.sharedOptions
        } else {
            nonEmptyOptions
        }
        val optionLabels = effectiveOptions.map { it.label }
        val duplicateLabels = nonEmptyOptions.map { it.label }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        val emptyOptionLabels = rawOptions.filter { it.text.isBlank() }.map { it.label }

        val answerRaw = AnswerNormalizer.normalizeFillForStorage(state.answer.toString())
        val answerLetters = AnswerNormalizer.normalizeLetters(answerRaw)
        val judgeAnswer = AnswerNormalizer.normalizeJudge(answerRaw)
        val type = inferType(
            explicitType = state.explicitType,
            optionCount = effectiveOptions.size,
            answerRaw = answerRaw,
            judgeAnswer = judgeAnswer,
            hasBlanks = hasFillBlank(stem),
        )

        val reasons = mutableListOf<String>()
        if (stem.isBlank()) {
            reasons += "题干为空，请补充题目内容"
        } else if (stem.length < 4) {
            reasons += "题干过短，请核对是否识别完整"
        }
        if (answerRaw.isBlank()) {
            reasons += "未找到答案，请手动确认"
        }
        if ((type == QuestionType.SINGLE || type == QuestionType.MULTI) &&
            effectiveOptions.size < 2
        ) {
            reasons += "选项不足（至少需要 2 个选项）"
        }
        if (duplicateLabels.isNotEmpty()) {
            reasons += "选项字母重复：${duplicateLabels.sorted().joinToString("、")}"
        }
        if (emptyOptionLabels.isNotEmpty()) {
            reasons += "选项 ${emptyOptionLabels.joinToString("、")} 内容为空"
        }

        val normalizedAnswer = when (type) {
            QuestionType.SINGLE, QuestionType.MULTI -> {
                if (answerRaw.isNotBlank() && answerLetters.isBlank()) {
                    reasons += "答案格式无法识别为选项字母"
                }
                if (state.explicitType == QuestionType.SINGLE && answerLetters.length > 1) {
                    reasons += "题型标注为单选，但答案包含多个选项字母"
                }
                if (state.explicitType == QuestionType.MULTI && answerRaw.isNotBlank() && answerLetters.length == 1) {
                    reasons += "题型标注为多选，但答案仅有一个选项字母"
                }
                val invalidLetters = answerLetters.filter { letter ->
                    optionLabels.isNotEmpty() && letter.toString() !in optionLabels
                }
                if (invalidLetters.isNotEmpty()) {
                    reasons += "答案字母 ${invalidLetters.toList().joinToString("")} 不在选项中"
                }
                answerLetters
            }
            QuestionType.JUDGE -> {
                if (answerRaw.isNotBlank() && judgeAnswer == null) {
                    reasons += "判断题答案无法归一为正确或错误"
                }
                judgeAnswer.orEmpty()
            }
            QuestionType.FILL, QuestionType.ESSAY -> answerRaw
        }

        if (state.explicitType == null &&
            answerRaw.isBlank() &&
            effectiveOptions.size < 2 &&
            !hasFillBlank(stem)
        ) {
            reasons += "题型不明确，已暂按单选题处理，请核对"
        }

        if (suspectHeaderOrFooter(rawSnippet)) {
            reasons += "疑似包含页眉、页脚或试卷标题，请核对题目边界"
        }

        val distinctReasons = reasons.distinct()
        return DraftQuestion(
            sourceNumber = start.sourceNumber,
            type = type,
            explicitType = state.explicitType,
            stem = stem,
            options = nonEmptyOptions,
            answer = normalizedAnswer,
            explanation = collapseExplanation(state.explanation.toString()),
            tags = null,
            knowledgePoint = null,
            confidence = confidenceFor(distinctReasons, answerRaw.isBlank()),
            needsReview = distinctReasons.isNotEmpty(),
            reviewReasons = distinctReasons,
            sourceFileName = sourceFileName,
            rawSnippet = rawSnippet.trim().take(8000),
        )
    }

    private fun processLine(line: String, state: BlockState) {
        splitSegments(line).forEach { segment ->
            when (segment.kind) {
                SegmentKind.ANSWER -> {
                    state.answerFound = true
                    appendBuilder(state.answer, segment.text, separator = " ")
                }
                SegmentKind.EXPLANATION -> {
                    state.explanationFound = true
                    appendBuilder(state.explanation, segment.text, separator = "\n")
                }
                SegmentKind.CONTENT -> processContentSegment(segment.text, state)
            }
        }
    }

    private fun processContentSegment(rawText: String, state: BlockState) {
        var text = rawText
        if (state.stem.isBlank() && state.options.isEmpty()) {
            val stripped = stripTypeHint(text)
            if (stripped != null) {
                state.explicitType = state.explicitType ?: stripped.first
                text = stripped.second
            }
        }
        if (text.isBlank()) return

        if (state.answerFound) {
            if (!state.explanationFound && (state.answer.isBlank() || state.explicitType == QuestionType.ESSAY || state.explicitType == QuestionType.FILL)) {
                val sep = if (state.answer.isBlank()) " " else "\n"
                appendBuilder(state.answer, text, separator = sep)
            } else {
                state.explanationFound = true
                appendBuilder(state.explanation, text, separator = "\n")
            }
            return
        }
        if (state.explanationFound) {
            appendBuilder(state.explanation, text, separator = "\n")
            return
        }

        val matches = OPTION_MARKER.findAll(text).toList()
        if (matches.isEmpty()) {
            if (state.options.isEmpty()) {
                appendBuilder(state.stem, text, separator = " ")
            } else {
                appendBuilder(state.options.last().text, text, separator = " ")
            }
            return
        }

        val before = text.substring(0, matches.first().range.first)
        appendContentBeforeOption(before, state)

        matches.forEachIndexed { index, match ->
            val label = normalizeOptionLabel(match.groupValues[1])
            val contentStart = match.range.last + 1
            val contentEnd = if (index + 1 < matches.size) {
                matches[index + 1].range.first
            } else {
                text.length
            }
            val option = MutableOption(label)
            appendBuilder(option.text, text.substring(contentStart, contentEnd), separator = " ")
            state.options += option
        }
    }

    private fun appendContentBeforeOption(text: String, state: BlockState) {
        if (text.isBlank()) return
        if (state.options.isEmpty()) {
            appendBuilder(state.stem, text, separator = " ")
        } else {
            appendBuilder(state.options.last().text, text, separator = " ")
        }
    }

    private fun stripTypeHint(text: String): Pair<QuestionType, String>? {
        val match = TYPE_HINT.find(text) ?: return null
        val keyword = match.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: return null
        val type = when {
            keyword.startsWith("多选") -> QuestionType.MULTI
            keyword.startsWith("判断") -> QuestionType.JUDGE
            keyword.startsWith("填空") -> QuestionType.FILL
            keyword.startsWith("问答") || keyword.startsWith("简答") -> QuestionType.ESSAY
            else -> QuestionType.SINGLE
        }
        return type to text.substring(match.range.last + 1).trimStart()
    }

    private fun splitSegments(line: String): List<Segment> {
        val markers = mutableListOf<Marker>()
        ANSWER_MARKER.findAll(line).forEach { match ->
            markers += Marker(SegmentKind.ANSWER, match.range.first, match.range.last + 1)
        }
        EXPLANATION_MARKER.findAll(line).forEach { match ->
            markers += Marker(SegmentKind.EXPLANATION, match.range.first, match.range.last + 1)
        }
        if (markers.isEmpty()) {
            return listOf(Segment(SegmentKind.CONTENT, line))
        }
        val sorted = markers.sortedWith(compareBy<Marker> { it.start }.thenByDescending { it.end })
        val segments = mutableListOf<Segment>()
        var cursor = 0
        sorted.forEachIndexed { index, marker ->
            if (marker.start < cursor) return@forEachIndexed
            if (marker.start > cursor) {
                segments += Segment(SegmentKind.CONTENT, line.substring(cursor, marker.start))
            }
            val end = if (index + 1 < sorted.size) sorted[index + 1].start else line.length
            segments += Segment(marker.kind, line.substring(marker.end, end))
            cursor = end
        }
        if (cursor < line.length) {
            segments += Segment(SegmentKind.CONTENT, line.substring(cursor))
        }
        return segments
    }

    private fun inferType(
        explicitType: QuestionType?,
        optionCount: Int,
        answerRaw: String,
        judgeAnswer: String?,
        hasBlanks: Boolean,
    ): QuestionType {
        if (explicitType != null) return explicitType
        val letters = AnswerNormalizer.normalizeLetters(answerRaw)
        val normalizedRaw = Normalizer.normalize(answerRaw, Normalizer.Form.NFKC)
            .trim()
            .uppercase(Locale.ROOT)
        val ambiguousBooleanLetter = normalizedRaw in setOf("T", "F") && optionCount >= 2
        if (judgeAnswer != null && !ambiguousBooleanLetter) return QuestionType.JUDGE
        if (letters.length >= 2) return QuestionType.MULTI
        if (optionCount >= 2) return QuestionType.SINGLE
        if (hasBlanks) return QuestionType.FILL
        return QuestionType.SINGLE
    }

    private fun extractEndAnswers(
        lines: List<String>,
        options: SplitParseOptions,
        strictFullLine: Boolean,
    ): EndAnswers {
        val splitMode = options.consumeSingleEndAnswerPair
        val removed = mutableSetOf<Int>()
        val ordered = mutableListOf<ScopedAnswer>()
        var currentBodySection = 0
        var index = 0
        while (index < lines.size) {
            val markerMatch = END_ANSWER_MARKER.matchEntire(lines[index])
            if (markerMatch == null) {
                val bodySectionOrdinal = parseSectionOrdinal(lines[index])
                if (bodySectionOrdinal != null) {
                    currentBodySection = bodySectionOrdinal
                }
                index++
                continue
            }
            val remainder = markerMatch.groupValues[1]
            val pairs = completeAnswerPairs(remainder, splitMode, strictFullLine)
            if (pairs.size >= 2 || (splitMode && pairs.size == 1)) {
                removed += index
                ordered += pairs.map { (num, ans) -> ScopedAnswer(currentBodySection, num, ans) }
                index++
                continue
            }

            val lookahead = mutableListOf<ScopedAnswer>()
            val lookaheadIndices = mutableListOf<Int>()
            var activeAnswerSection = currentBodySection
            var cursor = index + 1
            while (cursor < lines.size && lookahead.size < 5_000) {
                if (lines[cursor].isBlank()) {
                    var peek = cursor + 1
                    while (peek < lines.size && lines[peek].isBlank()) peek++
                    if (peek < lines.size && parseSectionOrdinal(lines[peek]) != null) {
                        var answerPeek = peek + 1
                        while (answerPeek < lines.size && lines[answerPeek].isBlank()) answerPeek++
                        if (answerPeek < lines.size &&
                            completeAnswerPairs(lines[answerPeek], splitMode, strictFullLine).isNotEmpty()
                        ) {
                            for (blankIdx in cursor until peek) lookaheadIndices += blankIdx
                            cursor = peek
                            continue
                        }
                    }
                    break
                }
                val sectionOrdinal = parseSectionOrdinal(lines[cursor])
                if (sectionOrdinal != null) {
                    var peek = cursor + 1
                    while (peek < lines.size && lines[peek].isBlank()) peek++
                    if (peek < lines.size &&
                        completeAnswerPairs(lines[peek], splitMode, strictFullLine).isNotEmpty()
                    ) {
                        activeAnswerSection = sectionOrdinal
                        for (consumedIdx in cursor until peek) lookaheadIndices += consumedIdx
                        cursor = peek
                        continue
                    }
                    break
                }
                val nextPairs = completeAnswerPairs(lines[cursor], splitMode, strictFullLine)
                if (nextPairs.isEmpty()) break
                lookahead += nextPairs.map { (num, ans) -> ScopedAnswer(activeAnswerSection, num, ans) }
                lookaheadIndices += cursor
                cursor++
            }
            if (lookahead.size >= 2 || (splitMode && lookahead.size >= 1)) {
                removed += index
                removed += lookaheadIndices
                ordered += lookahead
                index = cursor
            } else {
                index++
            }
        }

        val sectionCount = ordered.map { it.section }.toSet().size
        val hasMultipleSections = sectionCount > 1

        val groupedBySection = ordered.groupBy(
            { it.section to it.number },
            { AnswerNormalizer.normalizeFillForStorage(it.answer) },
        )
        val bySectionNumber = mutableMapOf<Pair<Int, Int>, String>()
        val ambiguous = mutableSetOf<Int>()
        groupedBySection.forEach { (key, values) ->
            val distinct = values.distinct()
            if (distinct.size == 1) {
                bySectionNumber[key] = distinct.first()
            } else {
                ambiguous += key.second
            }
        }

        // 供无大题命名空间的调用方（如 OpenAiCompatibleAiClient）使用：仅保留全卷值唯一的题号
        val groupedByNumber = ordered.groupBy(
            { it.number },
            { AnswerNormalizer.normalizeFillForStorage(it.answer) },
        )
        val byNumber = mutableMapOf<Int, String>()
        groupedByNumber.forEach { (number, values) ->
            val distinct = values.distinct()
            if (distinct.size == 1) {
                byNumber[number] = distinct.first()
            }
        }

        return EndAnswers(
            byNumber = byNumber,
            bySectionNumber = bySectionNumber,
            ordered = ordered.distinctBy { Triple(it.section, it.number, it.answer) },
            ambiguousNumbers = ambiguous,
            removedLineIndices = removed,
            hasMultipleSections = hasMultipleSections,
        )
    }

    private fun parseAnswerPairs(text: String): List<Pair<Int, String>> =
        END_ANSWER_PAIR.findAll(text).mapNotNull { match ->
            val number = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val answer = match.groupValues[2].trim()
            if (answer.isBlank()) null else number to answer
        }.toList()

    // 分文件模式与 extractEndAnswerBlock 只认「整行都是答案对」的行：
    // 去掉结尾标点后，匹配必须从行首覆盖到行尾且中间仅允许空白/常见分隔标点。
    // 防止 findAll 从「2. A 型血题干…」或「说明 1.A」这类行里截走题目；普通导入保持既有宽松行为。
    // 分文件先把行做 NFKC 归一（１.Ｂ → 1.B），文末答案行兼容全角数字/字母/分隔符。
    private fun completeAnswerPairs(
        text: String,
        splitMode: Boolean,
        strictFullLine: Boolean,
    ): List<Pair<Int, String>> {
        val normalized = if (splitMode) Normalizer.normalize(text, Normalizer.Form.NFKC) else text
        val pairs = parseAnswerPairs(normalized)
        if (!strictFullLine || pairs.isEmpty()) return pairs
        val trimmed = normalized.trim().trimEnd('。', '；', ';', '，', ',')
        if (trimmed.isEmpty()) return emptyList()
        val matches = END_ANSWER_PAIR.findAll(trimmed).toList()
        if (matches.isEmpty() ||
            matches.first().range.first != 0 ||
            matches.last().range.last != trimmed.length - 1
        ) {
            return emptyList()
        }
        for (i in 0 until matches.size - 1) {
            val gap = trimmed.substring(matches[i].range.last + 1, matches[i + 1].range.first)
            if (!ANSWER_PAIR_GAP.matches(gap)) return emptyList()
        }
        return pairs
    }

    private fun buildFallbackAnswerMap(
        starts: List<QuestionStart>,
        endAnswers: EndAnswers,
        warnings: MutableList<String>,
        options: SplitParseOptions,
    ): Map<Pair<Int, Int>, String> {
        if (endAnswers.ordered.isEmpty()) return emptyMap()
        val allKeys = starts.mapNotNull { start ->
            start.numberKey?.let { start.sectionKey to it }
        }
        // 同一大题内重复的原题号无法与文末答案唯一确认，不回填
        val keys = if (options.skipDuplicateNumberEndAnswers) {
            val counts = allKeys.groupingBy { it }.eachCount()
            allKeys.filter { counts.getValue(it) == 1 }
        } else {
            allKeys
        }
        val bySectionComplete = keys.isNotEmpty() && keys.all { it in endAnswers.bySectionNumber }
        if (bySectionComplete) {
            return keys.associateWith { endAnswers.bySectionNumber.getValue(it) }
        }
        if (!endAnswers.hasMultipleSections) {
            val byNumberComplete = keys.isNotEmpty() && keys.all { it.second in endAnswers.byNumber }
            if (byNumberComplete) {
                return keys.associateWith { endAnswers.byNumber.getValue(it.second) }
            }
        }

        if (options.sequentialAnswerFallback &&
            keys.size == endAnswers.ordered.size &&
            endAnswers.ambiguousNumbers.isEmpty() &&
            keys.distinct().size == keys.size
        ) {
            warnings += "文末答案未能按题号唯一匹配，已按题目顺序回填，请逐题核对"
            val result = mutableMapOf<Pair<Int, Int>, String>()
            keys.forEachIndexed { index, key ->
                result[key] = endAnswers.ordered[index].answer
            }
            return result
        }

        return keys.mapNotNull { key ->
            val answer = endAnswers.bySectionNumber[key]
                ?: if (!endAnswers.hasMultipleSections) endAnswers.byNumber[key.second] else null
            answer?.let { key to it }
        }.toMap()
    }

    private fun applyNumberingChecks(
        questions: List<DraftQuestion>,
        sectionKeys: List<Int>,
        options: SplitParseOptions,
    ): List<DraftQuestion> {
        if (questions.size < 2) return questions
        val result = questions.toMutableList()
        var previousSection: Int? = null
        var previousNumber: Int? = null
        var previousIndex: Int? = null
        result.forEachIndexed { index, question ->
            val currentSection = sectionKeys.getOrElse(index) { 0 }
            if (previousSection != null && currentSection != previousSection) {
                previousNumber = null
                previousIndex = null
            }
            previousSection = currentSection
            val current = normalizeQuestionNumber(question.sourceNumber)
            if (current == null) return@forEachIndexed
            val previous = previousNumber
            if (previous != null) {
                when {
                    current > previous + 1 -> {
                        // 分文件模式按题号匹配答案，合法跳号不拦入库
                        if (!options.allowNumberGaps) {
                            val reason = "题号从 $previous 跳到 $current，请核对是否缺题或题号有误"
                            previousIndex?.let { result[it] = result[it].appendReviewReason(reason) }
                            result[index] = result[index].appendReviewReason(reason)
                        }
                    }
                    current == previous -> {
                        result[index] = result[index].appendReviewReason(
                            "题号 $current 重复出现，请核对题目边界",
                        )
                    }
                    current < previous -> {
                        result[index] = result[index].appendReviewReason(
                            "题号 $current 在 $previous 之后出现，顺序异常",
                        )
                    }
                }
            }
            previousNumber = current
            previousIndex = index
        }
        return result
    }

    private fun DraftQuestion.appendReviewReason(reason: String): DraftQuestion {
        if (reason in reviewReasons) return this
        return copy(
            needsReview = true,
            reviewReasons = reviewReasons + reason,
            confidence = min(confidence, 0.72),
        )
    }

    private fun questionStart(
        line: IndexedLine,
        options: SplitParseOptions,
        sectionKey: Int,
    ): QuestionStart? {
        val pattern = if (options.fullWidthNumbers) QUESTION_START_FULLWIDTH else QUESTION_START
        val match = pattern.matchEntire(line.text) ?: return null
        val numberValue = match.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: return null
        return QuestionStart(
            originalIndex = line.originalIndex,
            sourceNumber = numberValue,
            numberKey = normalizeQuestionNumber(numberValue),
            contentAfterNumber = match.groupValues[5].trimStart(),
            originalLine = line.text,
            sectionKey = sectionKey,
        )
    }

    private fun parseSectionOrdinal(line: String): Int? {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.length > 60) return null
        val match = SECTION_HEADER.matchEntire(trimmed) ?: return null
        val rawOrdinal = match.groupValues.subList(1, 4).firstOrNull { it.isNotBlank() } ?: return null
        val rest = match.groupValues[4].trim()
        val hasExplicitPartWord = trimmed.contains("部分") || trimmed.contains("大题")
        if (!hasExplicitPartWord && !SECTION_HEADER_KEYWORD.containsMatchIn(rest)) {
            return null
        }
        return parseChineseOrArabicInt(rawOrdinal)
    }

    private fun parseChineseOrArabicInt(raw: String): Int? {
        val normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC).trim()
        normalized.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
        val digits = mapOf(
            '零' to 0,
            '〇' to 0,
            '一' to 1,
            '二' to 2,
            '三' to 3,
            '四' to 4,
            '五' to 5,
            '六' to 6,
            '七' to 7,
            '八' to 8,
            '九' to 9,
        )
        var total = 0
        var current = 0
        for (ch in normalized) {
            val d = digits[ch]
            if (d != null) {
                current = d
            } else when (ch) {
                '十' -> {
                    total += (if (current == 0) 1 else current) * 10
                    current = 0
                }
                '百' -> {
                    total += (if (current == 0) 1 else current) * 100
                    current = 0
                }
                else -> return null
            }
        }
        return (total + current).takeIf { it > 0 }
    }

    private fun normalizeOptionLabel(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFKC).uppercase(Locale.ROOT).take(1)

    private fun hasFillBlank(stem: String): Boolean = FILL_BLANK.containsMatchIn(stem)

    private fun suspectHeaderOrFooter(text: String): Boolean =
        HEADER_FOOTER.containsMatchIn(text)

    private fun appendBuilder(builder: StringBuilder, raw: String, separator: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        if (builder.isNotEmpty()) builder.append(separator)
        builder.append(text)
    }

    private fun collapseWhitespace(text: String): String =
        text.replace('\u00A0', ' ')
            .replace(HORIZONTAL_SPACE_REGEX, " ")
            .replace(NEWLINE_WITH_SPACE_REGEX, " ")
            .trim()

    private fun collapseExplanation(text: String): String =
        text.replace('\u00A0', ' ')
            .replace(HORIZONTAL_SPACE_REGEX, " ")
            .replace(MULTI_BLANK_LINE_REGEX, "\n\n")
            .trim()

    private fun confidenceFor(reasons: List<String>, answerMissing: Boolean): Double = when {
        reasons.isEmpty() -> 1.0
        answerMissing -> 0.45
        reasons.any { it.contains("选项") || it.contains("答案字母") } -> 0.55
        else -> 0.68
    }

    private companion object {
        val HORIZONTAL_SPACE_REGEX = Regex("[\\t ]+")
        val NEWLINE_WITH_SPACE_REGEX = Regex("\\s*\\n\\s*")
        val MULTI_BLANK_LINE_REGEX = Regex("\\n{3,}")

        val GROUP_RANGE_REGEX = Regex(
            """[（(]?\s*第?\s*(\d+)\s*[-~～—至到]\s*(\d+)\s*题\s*共用(题干|备选答案)(?:\s*[,，、;；:：/·]\s*([^）)】\]]+))?\s*[）)]?""",
        )
        val X_PAIR_HEADER_REGEX = Regex(
            """(?:[【\[]\s*(?:[XxＸｘ]\s*型\s*配对题?|多选\s*配伍题?|多选\s*配对题?)\s*[】\]]|(?:^|\s)(?:[XxＸｘ]\s*型\s*配对题?|多选\s*配伍题?|多选\s*配对题?))(?:\s*[（(]?\s*第?\s*(\d+)\s*[-~～—至到]\s*(\d+)\s*题\s*[）)]?)?""",
        )
        val X_PAIR_QUALIFIER_REGEX = Regex("""[XxＸｘ]\s*型|配对|多选""")
        val X_PAIR_QUALIFIER_PREFIX_REGEX = Regex("""^\s*[（(\[【]?\s*(?:[XxＸｘ]\s*型|配对|多选)""")
        val MATERIAL_MARKER_REGEX = Regex("""材料如下[:：]\s*(.*)""")

        val QUESTION_START = Regex(
            """^\s*(?:第\s*(\d+)\s*题\s*[：:.、]?|（\s*(\d+)\s*）\s*|\(\s*(\d+)\s*\)\s*|(\d+)\s*[.、)）]\s*)(.*)$""",
        )

        val QUESTION_START_FULLWIDTH = Regex(
            """^\s*(?:第\s*([0-9０-９]+)\s*题\s*[：:.、．]?|（\s*([0-9０-９]+)\s*）\s*|\(\s*([0-9０-９]+)\s*\)\s*|([0-9０-９]+)\s*[.、)）．]\s*)(.*)$""",
        )

        val SECTION_HEADER = Regex(
            """^\s*(?:第\s*([一二三四五六七八九十百\d]+)\s*(?:部分|大题)\s*[、.．:：\s]*|[（(]\s*([一二三四五六七八九十百]+)\s*[）)]\s*[、.．:：\s]*|([一二三四五六七八九十百]+)\s*[、.．:：]\s*)(.*)$""",
        )

        val SECTION_HEADER_KEYWORD = Regex(
            """(单选|单项选择|多选|多项选择|不定项|判断|是非|填空|简答|问答|论述|配伍|配对|共用|综合|案例|材料|计算|名词解释|阅读理解|完形|写作|翻译|改错|选择题|客观题|主观题|[ABXＡＢＸ]\s*[1234]?\s*型)""",
        )

        val OPTION_MARKER = Regex(
            """(?:^|\s)([A-Ha-hＡ-Ｈａ-ｈ])\s*[.、．)）:：]\s*""",
        )

        val TYPE_HINT = Regex(
            """^\s*(?:[【\[（(]\s*(单选题?|多选题?|判断题?|填空题?|问答题?|简答题?)\s*[】\]）)]\s*[·:：、]?\s*|(?:题型\s*[:：]\s*)?(单选题?|多选题?|判断题?|填空题?|问答题?|简答题?)(?=\s|$|[·:：、]))""",
        )

        val ANSWER_MARKER = Regex(
            """(?:【\s*(?:参考|正确|标准)?答案\s*】|(?:参考|正确|标准)?答案\s*[:：]|(?:参考|正确|标准)?答案\s+(?=(?:[A-Ha-hＡ-Ｈａ-ｈ]{1,8}|正确|错误|对|错|√|×|[TtFf]|true|false)(?:\s|$|[。；;，,])))""",
            RegexOption.IGNORE_CASE,
        )

        val EXPLANATION_MARKER = Regex(
            """(?:【\s*(?:答案)?解析\s*】|(?:答案\s*)?解析\s*[:：]|【\s*考点\s*】|考点\s*[:：])""",
            RegexOption.IGNORE_CASE,
        )

        val END_ANSWER_MARKER = Regex(
            """^\s*(?:参考\s*答案|标准\s*答案|答案汇总|答案)\s*[:：]?\s*(.*)$""",
            RegexOption.IGNORE_CASE,
        )

        val END_ANSWER_PAIR = Regex(
            """(\d+)\s*[.、)）:：]\s*(true|false|正确|错误|对|错|√|×|[A-Ha-h]{1,8}(?:(?:[ \t]*[,，、][ \t]*|[ \t]+)[A-Ha-h](?![.、)）:：a-zA-Z])){0,7}|[TtFf])(?=$|\s|[;；,，、])""",
            RegexOption.IGNORE_CASE,
        )

        val ANSWER_PAIR_GAP = Regex("""[\s;；,，、]*""")

        val FILL_BLANK = Regex("""_{2,}|＿{2,}|（\s*）|\(\s*\)""")

        val HEADER_FOOTER = Regex(
            """(内部练习题|仅供内部|第\s*\d+\s*页|共\s*\d+\s*页|密封线|姓名\s*[:：]|学号\s*[:：]|班级\s*[:：])""",
        )
    }
}
