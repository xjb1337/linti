package com.xjb.linti.data.prefs

import android.content.Context
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.PracticeSessionDescriptor
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

interface PracticeSessionStore {
    fun load(): PracticeSessionDescriptor?
    fun save(descriptor: PracticeSessionDescriptor)
    fun clear()
}

class PrefsPracticeSessionStore(
    context: Context,
    private val backgroundExecutor: (Runnable) -> Unit = { defaultWriterExecutor.execute(it) },
) : PracticeSessionStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
    private class WriteOp(val descriptor: PracticeSessionDescriptor?)

    private val lock = Any()
    private var latestWrite: WriteOp? = null
    private var flushScheduled = false

    override fun load(): PracticeSessionDescriptor? {
        synchronized(lock) {
            latestWrite?.let { return it.descriptor }
        }
        return runCatching {
            val raw = prefs.getString(KEY_SESSION, null) ?: return null
            decode(raw)
        }.onFailure { android.util.Log.w("PracticeSession", "无法读取上次练习", it) }.getOrNull()
    }

    override fun save(descriptor: PracticeSessionDescriptor) {
        synchronized(lock) {
            latestWrite = WriteOp(descriptor)
            if (!flushScheduled) {
                flushScheduled = true
                backgroundExecutor(Runnable { drainPending() })
            }
        }
    }

    override fun clear() {
        synchronized(lock) {
            latestWrite = WriteOp(null)
            if (!flushScheduled) {
                flushScheduled = true
                backgroundExecutor(Runnable { drainPending() })
            }
        }
    }

    private fun drainPending() {
        while (true) {
            val op = synchronized(lock) {
                val pending = latestWrite
                if (pending == null) {
                    flushScheduled = false
                    return
                }
                pending
            }
            val descriptor = op.descriptor
            if (descriptor != null) {
                val encoded = runCatching { encode(descriptor) }
                    .onFailure { android.util.Log.w("PracticeSession", "无法保存练习进度", it) }.getOrNull()
                if (encoded != null) {
                    prefs.edit().putString(KEY_SESSION, encoded).apply()
                }
            } else {
                prefs.edit().remove(KEY_SESSION).apply()
            }
            synchronized(lock) {
                if (latestWrite === op) {
                    latestWrite = null
                    flushScheduled = false
                    return
                }
            }
        }
    }

    companion object {
        private const val FILE_NAME = "linti_practice_session"
        private const val KEY_SESSION = "last_session"
        private const val FORMAT_VERSION = 1

        private val defaultWriterExecutor = Executors.newSingleThreadExecutor { task ->
            Thread(task, "linti-practice-session-writer").apply { isDaemon = true }
        }

        fun encode(descriptor: PracticeSessionDescriptor): String = JSONObject()
            .put("version", FORMAT_VERSION)
            .put("mode", descriptor.mode.name)
            .put("bankId", descriptor.bankId ?: JSONObject.NULL)
            .put("bankName", descriptor.bankName)
            .put("paperId", descriptor.paperId ?: JSONObject.NULL)
            .put("questionIds", JSONArray(descriptor.questionIds))
            .put("currentIndex", descriptor.currentIndex)
            .put("updatedAt", descriptor.updatedAt)
            .put("seed", descriptor.shuffleSeed)
            .put("currentId", descriptor.currentId)
            .put("round", descriptor.roundStartedAt)
            .put("answers", JSONObject(descriptor.answers.mapKeys { it.key.toString() }))
            .put("versions", JSONObject(descriptor.versions.mapKeys { it.key.toString() }))
            .put("committed", JSONArray(descriptor.committedIds))
            .put("viewed", JSONArray(descriptor.viewedIds))
            .put("flags", JSONArray(descriptor.flaggedIds))
            .put("eliminated", JSONObject().apply {
                descriptor.eliminated.forEach { (id, keys) -> put(id.toString(), JSONArray(keys)) }
            })
            .toString()

        fun decode(raw: String): PracticeSessionDescriptor {
            val json = JSONObject(raw)
            val version = json.optInt("version", 0)
            require(version == FORMAT_VERSION) { "不支持的练习会话版本：$version" }
            val mode = PracticeMode.valueOf(json.getString("mode"))
            require(mode != PracticeMode.EXAM && mode != PracticeMode.FLASHCARD) {
                "不支持的练习模式：$mode"
            }
            val ids = json.getJSONArray("questionIds")
            val questionIds = List(ids.length()) { ids.getLong(it) }
            val currentIndex = json.getInt("currentIndex")
            if (mode == PracticeMode.SEQUENCE) {
                require(currentIndex >= 0) { "顺序练习会话位置越界：$currentIndex" }
                if (questionIds.isNotEmpty()) {
                    require(currentIndex in questionIds.indices) { "练习会话位置越界：$currentIndex" }
                }
            } else {
                require(questionIds.isNotEmpty()) { "练习会话题目列表为空" }
                require(currentIndex in questionIds.indices) { "练习会话位置越界：$currentIndex" }
            }
            fun idSet(key: String): Set<Long> {
                val array = json.optJSONArray(key) ?: return emptySet()
                return List(array.length()) { array.getLong(it) }.toSet()
            }
            fun <T> values(key: String, read: (JSONObject, String) -> T): Map<Long, T> {
                val obj = json.optJSONObject(key) ?: return emptyMap()
                return obj.keys().asSequence().associate { it.toLong() to read(obj, it) }
            }
            return PracticeSessionDescriptor(
                shuffleSeed = if (json.isNull("seed")) null else json.getLong("seed"),
                currentId = if (json.isNull("currentId")) null else json.getLong("currentId"),
                roundStartedAt = json.optLong("round"),
                answers = values("answers") { obj, key -> obj.getString(key) },
                versions = values("versions") { obj, key -> obj.getInt(key) },
                committedIds = idSet("committed"),
                viewedIds = idSet("viewed"),
                flaggedIds = idSet("flags"),
                eliminated = values("eliminated") { obj, key ->
                    val array = obj.getJSONArray(key)
                    List(array.length()) { array.getString(it) }.toSet()
                },
                mode = mode,
                bankId = if (json.isNull("bankId")) null else json.getLong("bankId"),
                bankName = json.getString("bankName"),
                paperId = if (json.isNull("paperId")) null else json.getLong("paperId"),
                questionIds = questionIds,
                currentIndex = currentIndex,
                updatedAt = json.getLong("updatedAt"),
            )
        }
    }
}