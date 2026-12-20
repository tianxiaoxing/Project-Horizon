package org.projecthorizon.sx

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import com.droiddeck.launcher.core.AddonPack
import com.droiddeck.launcher.session.SessionState
import com.nx.android.core.storage.AppPaths
import com.nx.android.data.Env
import com.nx.android.data.PortRunner
import com.nx.android.domain.PortEvents
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.UUID
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively

class SxBuildService : Service() {
    internal data class State(
        val running: Boolean = false,
        val text: String = "",
        val percent: Int? = null,
        val operation: String = "",
        val succeeded: Boolean = false,
        val receipt: SxTransfer.Receipt? = null,
    )

    companion object {
        internal val state = MutableStateFlow(State())
        const val EXPORT = "export-game"
        const val MOVE = "move-game"
        const val COMPACT = "compact-game"
        const val REMOVE = "remove-game"
        const val RESTORE = "restore-game"
        const val DELETE_XCI = "delete-original-xci"
        val extensions = setOf("xci", "nsp", "nsz", "xcz")
        private const val CHANNEL = "switch-builds"
        private const val NOTIFICATION = 3202
        const val PROFILE_FILE = "nx2arm-profiles-rolling-r1-cedaee93.zip"
        const val BUNDLED_PROFILES = "bundled-profiles"
        fun bundled(context: android.content.Context) =
            context.assets.list("horizon/sx-builds")?.contains(PROFILE_FILE) == true
        const val PROFILE_RELEASE = "https://github.com/zFitness/nx2arm/releases/tag/${Env.VERSION}"
        const val RESTORE_PROFILES = "restore-profiles"
        private val PROFILE_ASSET = Regex("nx2arm-profiles-rolling-r[0-9]+-[0-9a-f]{8,40}\\.zip")
        internal const val PROFILE_SHA256 = "1eeafa1a60038dcaebfdd2fc4fef3378dbc4e30cd322a13e31a4cb27244d0f6b"
        private const val MAX_FIRMWARE_BYTES = 2L * 1024 * 1024 * 1024
        private val SYSTEM_CONTENT_NAME = Regex("[0-9a-f]{32}(?:\\.cnmt)?\\.nca", RegexOption.IGNORE_CASE)
        private val PROFILE_VERSIONS = Regex("\\b(v[0-9]+) is not a version game profile [0-9a-fA-F]+ registers \\((v[0-9]+)")
    }

    @Volatile private var cancel = false
    @Volatile private var runner: PortRunner? = null
    @Volatile private var diagnosis: Process? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "cancel") {
            if (state.value.running && state.value.operation in setOf(REMOVE, COMPACT)) return START_NOT_STICKY
            cancel = true
            runner?.cancel()
            diagnosis?.destroyForcibly()
            if (!state.value.running) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (state.value.running) return START_NOT_STICKY
        if (SessionState.running || SxSessionState.saving || SxSessionState.playing(this)) {
            state.value = State(text = "请先结束当前运行会话")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val game = intent?.let { IntentCompat.getParcelableExtra(it, "game", Uri::class.java) }
        val keys = intent?.let { IntentCompat.getParcelableExtra(it, "keys", Uri::class.java) }
        val profiles = intent?.let { IntentCompat.getParcelableExtra(it, "profiles", Uri::class.java) }
        val firmware = intent?.let { IntentCompat.getParcelableExtra(it, "firmware", Uri::class.java) }
        val ext = intent?.getStringExtra("extension")
        val prepare = intent?.action == "prepare"
        val operation = when {
            intent?.action == EXPORT -> EXPORT
            intent?.action == MOVE -> MOVE
            intent?.action == COMPACT -> COMPACT
            intent?.action == REMOVE -> REMOVE
            intent?.action == RESTORE -> RESTORE
            intent?.action == DELETE_XCI -> DELETE_XCI
            intent?.action == RESTORE_PROFILES -> RESTORE_PROFILES
            intent?.action == BUNDLED_PROFILES -> BUNDLED_PROFILES
            profiles != null -> "profiles"
            prepare -> "prepare"
            else -> "build"
        }
        if (operation == "build" && (game == null || keys == null || ext !in extensions)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        cancel = false
        val edge = intent?.getBooleanExtra("edge", false) == true
        val experiment = intent?.getBooleanExtra("experiment", false) == true
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Switch 转换", NotificationManager.IMPORTANCE_LOW),
        )
        val previous = state.value.receipt?.takeIf { operation == DELETE_XCI && it.hash == intent?.getStringExtra("receipt") }
        state.value = State(true, "正在准备任务", operation = operation)
        try {
            startForeground(NOTIFICATION, notification(state.value))
        } catch (_: IllegalStateException) {
            state.value = State(text = "Android 当前不允许启动后台转换", operation = operation)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        SxSessionState.converting = true
        Thread({ build(game, keys, ext, profiles, firmware, experiment, edge, operation, intent, previous) }, "HorizonSwitchPort").start()
        return START_NOT_STICKY
    }

    private fun notification(value: State): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, SxBuildActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 0, Intent(this, SxBuildService::class.java).setAction("cancel"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Project Horizon · Switch")
            .setContentText(value.text.take(120))
            .setContentIntent(open)
            .setProgress(100, value.percent ?: 0, value.percent == null)
            .apply { if (value.operation !in setOf(REMOVE, COMPACT)) addAction(Notification.Action.Builder(null, "取消", stop).build()) }
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun update(text: String, percent: Int? = null) {
        state.value = state.value.copy(text = text.take(250), percent = percent)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(state.value))
    }

    private fun copy(uri: Uri, file: File, maxSize: Long = Long.MAX_VALUE, digest: MessageDigest? = null,
                     onBytes: (Long) -> Unit = {}) {
        require(uri.scheme == "content") { "所选文件不支持 Android 文档访问" }
        val buffer = ByteArray(1024 * 1024)
        val source = contentResolver.openInputStream(uri) ?: throw IOException("无法打开所选文件")
        source.use { input ->
            file.outputStream().use { output ->
                var bytes = 0L
                while (true) {
                    check(!cancel) { "任务已取消" }
                    val count = input.read(buffer)
                    if (count < 0) break
                    bytes += count
                    check(bytes <= maxSize) { "所选授权文件超出大小限制" }
                    output.write(buffer, 0, count)
                    digest?.update(buffer, 0, count)
                    onBytes(bytes)
                }
                check(bytes > 0) { "所选文件是空文件" }
            }
        }
    }

    private fun documentSize(uri: Uri): Long = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L
        } ?: 0L
    }.getOrDefault(0L)

    private fun prepareFirmware(uri: Uri, inputs: File): File {
        val archive = File(inputs, "firmware.zip")
        val contents = File(inputs, "system-content").apply { check(mkdir()) }
        update("读取本地固件 ZIP")
        copy(uri, archive, MAX_FIRMWARE_BYTES)
        update("整理固件系统内容")
        var actual = 0L
        var count = 0
        val buffer = ByteArray(1024 * 1024)
        ZipFile(archive).use { zip ->
            check(zip.size() <= 4096) { "固件 ZIP 条目过多" }
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val path = entry.name
                if (entry.isDirectory || path.startsWith('/') || '\\' in path || path.split('/').any { it == ".." }) continue
                val name = path.substringAfterLast('/')
                if (!SYSTEM_CONTENT_NAME.matches(name)) continue
                val target = File(contents, name.lowercase())
                check(entry.size in 1..(MAX_FIRMWARE_BYTES - actual) && target.createNewFile()) {
                    "固件 ZIP 文件大小异常或存在重复条目"
                }
                var written = 0L
                zip.getInputStream(entry).use { input ->
                    target.outputStream().use { out ->
                        while (true) {
                            check(!cancel) { "任务已取消" }
                            val read = input.read(buffer)
                            if (read < 0) break
                            written += read
                            actual += read
                            check(written <= entry.size && actual <= MAX_FIRMWARE_BYTES) { "固件 ZIP 解压大小异常" }
                            out.write(buffer, 0, read)
                        }
                    }
                }
                check(written == entry.size) { "固件 ZIP 条目不完整" }
                count++
            }
        }
        check(count > 0) { "固件 ZIP 中没有系统内容 NCA" }
        return contents
    }

    private fun porterFailure(line: String): String? {
        val lower = line.lowercase()
        return when {
            "not enough disk space" in lower || "no space left on device" in lower -> "可用空间不足。"
            "no game profile" in lower || "has a game profile but is not ported to android" in lower -> "固定上游缺少此游戏的 Android Profile。"
            "could not read" in lower && "nca" in lower || "failed to decrypt" in lower || "missing master key" in lower ->
                "上游无法读取游戏内容。请核对本地授权文件与游戏版本。"
            "no master_key_" in lower || "no master keys" in lower || "no prod.keys" in lower -> "上游未识别所选授权文件。"
            "not found" in lower && ("glslc" in lower || "clang" in lower || "dotnet" in lower) ->
                "平板内转换工具链有缺失。"
            "text file busy" in lower || "permission denied" in lower -> "平板拒绝执行某个转换工具或打开文件。"
            "no module named" in lower -> "平板内转换环境缺少 Python 组件。"
            else -> null
        }
    }

    private fun verifyPortTools(env: Env, keys: File? = null) {
        update("检查平板内转换工具")
        val args = listOf("-m", PortRunner.MODULE, "doctor", "--json") +
            (keys?.let { listOf("-k", it.path) } ?: emptyList())
        val command = env.guest(args, emptyMap())
        diagnosis = command
        if (cancel) command.destroyForcibly()
        val output = command.inputStream.bufferedReader().use { it.readText() }
        command.waitFor()
        diagnosis = null
        check(!cancel) { "任务已取消" }
        val json = output.lineSequence().filterNot { line ->
            if (!line.startsWith("proot warning:")) return@filterNot false
            android.util.Log.w("SxBuildService", line)
            true
        }.joinToString("\n").trim()
        val checks = runCatching { JSONArray(json) }.getOrNull()
            ?: error("无法读取内置 porter 的工具检查结果")
        val labels = mapOf("Python" to "Python", "Python modules" to "Python 组件",
            "Android NDK" to "Android NDK", ".NET" to ".NET", "prod.keys" to "本地授权文件")
        val required = if (keys == null) labels.keys - "prod.keys" else labels.keys
        val observed = mutableSetOf<String>()
        val missing = mutableListOf<String>()
        for (i in 0 until checks.length()) {
            val row = checks.getJSONObject(i)
            val name = row.optString("name")
            if (name in required) {
                observed += name
                if (!row.optBoolean("ok")) missing += labels.getValue(name)
            }
        }
        check(observed.containsAll(required)) { "内置 porter 工具检查结果不完整" }
        check(missing.isEmpty()) { "转换前检查失败 · ${missing.joinToString("、")}" }
    }

    private fun verifiedProfile(bytes: Long, sha256: String): Boolean {
        if (sha256 == PROFILE_SHA256) return true
        val url = URL("https://api.github.com/repos/zFitness/nx2arm/releases/tags/${Env.VERSION}")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 12_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Project-Horizon")
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("无法验证 nx2Arm 官方兼容配置，请使用本版内置校验的官方 ZIP")
            val release = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
            if (release.optString("tag_name") != Env.VERSION) return false
            val assets = release.getJSONArray("assets")
            return (0 until assets.length()).any { index ->
                val asset = assets.getJSONObject(index)
                PROFILE_ASSET.matches(asset.optString("name")) && asset.optString("state") == "uploaded" &&
                    asset.optLong("size") == bytes && asset.optString("digest") == "sha256:$sha256"
            }
        } finally {
            connection.disconnect()
        }
    }

    @OptIn(ExperimentalPathApi::class)
    private fun build(
        game: Uri?, keys: Uri?, ext: String?, profiles: Uri?, firmware: Uri?, experimental: Boolean, edge: Boolean, operation: String,
        request: Intent?, previous: SxTransfer.Receipt?,
    ) {
        var input: File? = null
        var summary = "Switch 移植任务已中断"
        var succeeded = false
        var receipt: SxTransfer.Receipt? = null
        val transfer = SxTransfer(this, { cancel }) { update(it) }
        val wake = if (operation in setOf(MOVE, RESTORE, EXPORT, REMOVE, "build"))
            getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Horizon:SwitchFiles")
        else null
        try {
            wake?.apply {
                setReferenceCounted(false)
                acquire(60L * 60 * 1000)
            }
            when (operation) {
                REMOVE, COMPACT -> {
                    val task = requireNotNull(request)
                    val port = SxLibrary.resolve(this, task.getStringExtra("pack").orEmpty(),
                        task.getStringExtra("id").orEmpty()) ?: error("已转换的游戏不存在")
                    summary = if (operation == REMOVE) {
                        SxRemoval.remove(this, port, task.getBooleanExtra("keepSave", true),
                            task.getBooleanExtra("keepSettings", true), task.getBooleanExtra("removeFiles", false)) { update(it) }
                    } else {
                        check(SxDirect.readable(port)) { "请检查固定目录与权限" }
                        update("正在核对直读索引与重复文件")
                        val bytes = SxCompact.enable(port)
                        if (bytes == 0L) "没有可回收的重复文件" else "已释放 " + (bytes / 1048576) + " MiB · 存档和配置保留"
                    }
                    succeeded = true
                    return
                }
                EXPORT, MOVE -> {
                    val port = SxLibrary.resolve(this, request?.getStringExtra("pack").orEmpty(),
                        request?.getStringExtra("id").orEmpty()) ?: error("已转换的游戏不存在")
                    receipt = if (operation == MOVE) transfer.move(port) else transfer.export(port)
                    summary = (if (operation == MOVE) "已移到固定目录 · " else "备份已验证 · ") + receipt.name
                    succeeded = true
                    return
                }
                RESTORE -> {
                    summary = transfer.restore(requireNotNull(game), request?.getStringExtra("code").orEmpty(),
                        request?.getBooleanExtra("fromIndex", false) == true,
                        copyIfPresent = request?.getBooleanExtra("copyIfPresent", false) == true,
                        toDirectory = request?.getBooleanExtra("toDirectory", false) == true)
                    succeeded = true
                    return
                }
                DELETE_XCI -> {
                    transfer.deleteOriginal(requireNotNull(previous) { "确认已过期，请重新导出" })
                    receipt = previous.copy(source = null)
                    summary = "已删除原 XCI，已转换的游戏仍保留"
                    succeeded = true
                    return
                }
            }
            val scope = SxGuest.scope(this)
            val paths = AppPaths(this)
            val profileSlots = SxProfileSlots(paths.nxHome)
            if (operation == RESTORE_PROFILES) {
                profileSlots.restore()
                summary = "已切回上一份兼容配置"
                succeeded = true
                return
            }
            profileSlots.recover()
            val jobs = File(scope, "jobs").apply { mkdirs() }
            check(jobs.canonicalFile == jobs) { "任务目录校验失败" }
            jobs.listFiles().orEmpty().filter { it.canonicalFile.parentFile == jobs }.forEach { old ->
                val stale = File(old, "input")
                if (stale.canonicalFile == stale) stale.deleteRecursively()
            }
            check(AddonPack.PROOT.await(this, { !cancel })) { "无法准备移植进程所需的 PRoot" }
            val env = Env(this, paths)
            env.unpack {
                check(!cancel) { "任务已取消" }
                update("准备环境 · $it")
            }
            check(!cancel) { "任务已取消" }
            if (profiles != null || operation == BUNDLED_PROFILES) {
                scope.listFiles().orEmpty().filter {
                    it.name.startsWith("profile-import-") && it.canonicalFile == it
                }.forEach { it.toPath().deleteRecursively() }
                val staging = Files.createTempDirectory(scope.toPath(), "profile-import-").toFile()
                val zip = File(staging, PROFILE_FILE)
                try {
                    update("校验 nx2Arm 官方兼容配置包")
                    val digest = MessageDigest.getInstance("SHA-256")
                    if (operation == BUNDLED_PROFILES) {
                        assets.open("horizon/sx-builds/$PROFILE_FILE").use { src ->
                            java.security.DigestInputStream(src, digest).use { input ->
                                zip.outputStream().use { out ->
                                    val buffer = ByteArray(1024 * 1024)
                                    while (true) {
                                        check(!cancel) { "任务已取消" }
                                        val n = input.read(buffer)
                                        if (n < 0) break
                                        out.write(buffer, 0, n)
                                    }
                                }
                            }
                        }
                    } else copy(requireNotNull(profiles), zip, 1024L * 1024 * 1024, digest)
                    val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
                    check(verifiedProfile(zip.length(), sha256)) { "请选择 nx2Arm ${Env.VERSION} 发布页上的官方兼容配置 ZIP" }
                    check(!cancel) { "任务已取消" }
                    if (profileSlots.usesDigest(sha256)) {
                        summary = "这份兼容配置已启用"
                        succeeded = true
                        return
                    }
                    update("导入上游 Profile")
                    val active = PortRunner(env, env) {}
                    runner = active
                    var code = -1
                    active.importProfiles(zip.path, staging) { code = it }.join()
                    check(!cancel && code == 0) { "上游 Profile 未能导入（退出码 $code）" }
                    profileSlots.install(File(staging, "profiles"))
                    summary = "兼容配置已启用 · 可切回上一份"
                    succeeded = true
                } finally {
                    staging.toPath().deleteRecursively()
                }
                return
            }
            if (game == null || keys == null || ext == null) {
                verifyPortTools(env)
                summary = "内置 porter 工具检查通过 · nx2Arm ${Env.VERSION} · ${env.lastCheck}"
                succeeded = true
                return
            }
            val job = File(jobs, UUID.randomUUID().toString()).apply { check(mkdir()) }
            val inputs = File(job, "input").apply { check(mkdir()) }
            input = inputs
            val configs = if (edge) {
                update("正在校验 nx2Arm Edge")
                assets.open("horizon/sx-builds/edge.zip").use { SxEdge.unpack(it, inputs) }
            } else null
            val gameFile = File(inputs, "game.$ext")
            val keyFile = File(inputs, "local.keys")
            copy(keys, keyFile, 1024 * 1024)
            verifyPortTools(env, keyFile)
            update("读取选定的游戏文件")
            val size = documentSize(game)
            val sourceDigest = if (ext == "xci") MessageDigest.getInstance("SHA-256") else null
            copy(game, gameFile, digest = sourceDigest) { bytes ->
                if (size > 0) {
                    val progress = (100.0 * bytes / size).toInt().coerceIn(0, 99)
                    if (state.value.percent != progress) update("读取选定的游戏文件", progress)
                }
            }
            if (sourceDigest != null) {
                val hash = SxArchive.hex(sourceDigest.digest())
                File(job, "xci.json").writeText(JSONObject().put("uri", game.toString())
                    .put("name", request?.getStringExtra("sourceName").orEmpty()).put("hash", hash).toString())
            }
            val systemContents = firmware?.let { prepareFirmware(it, inputs) }
            val ports = File(job, "ports").apply { check(mkdir()) }
            val source = File(job, "work").apply { check(mkdir()) }
            val runtimes = File(job, "runtimes").apply { check(mkdir()) }
            var rc = -1
            var result = ""
            var phase = "porter 启动"
            var failure: String? = null
            var versionNote: String? = null
            val trace = File(job, "build.log")
            val active = PortRunner(env, env, statusFile = File(job, "status.txt")) { line ->
                val event = PortEvents.parse(line)
                val message = event?.message?.takeIf(String::isNotBlank) ?: line
                PROFILE_VERSIONS.find(message)?.let {
                    versionNote = "输入版本 ${it.groupValues[1]}，固定 Profile 验证版本 ${it.groupValues[2]}。"
                }
                porterFailure(message)?.let { failure = it }
                if (event == null) return@PortRunner
                when (event.kind) {
                    "stage" -> {
                        phase = "阶段 ${event.stage}/${event.stages}"
                        trace.appendText("$phase\n")
                        update(phase)
                    }
                    "progress" -> if (event.frac.isFinite() && event.frac in 0f..1f) {
                        val percent = (event.frac * 100).toInt()
                        if (state.value.percent != percent) update(phase, percent)
                    }
                    "result" -> result = event.data
                }
            }
            runner = active
            check(!cancel) { "任务已取消" }
            active.port(
                gameFile.path, keyFile.path, touch = true, fps60 = false,
                experimental = experimental, aliasHeadroom = -1,
                firmware = systemContents?.path.orEmpty(),
                edgeConfigs = configs,
                packDir = ports.path, workDir = source.path, runtimeDir = runtimes.path,
                onExit = { rc = it }, onEnd = {},
            ).join()
            check(!cancel) { "任务已取消" }
            if (rc != 0) {
                val details = listOfNotNull(failure, versionNote).distinct().joinToString(" ")
                trace.appendText("exit=$rc $details\n")
                error("$phase 未完成（porter 退出码 $rc）。$details")
            }
            val port = SxLibrary.resultPack(job, result)
                ?: throw IOException("porter 未返回可登记的数据包")
            check(port.edge == edge) { "nx2Arm 生成的环境与选项不符，未登记本次转换" }
            val host = SxLibrary.host(this, port)
                ?: throw IOException("数据包已生成，原生宿主身份或版本校验未通过")
            check(host.canRead() && host.setReadOnly()) { "无法保护已生成的原生宿主" }
            SxRemoval.applySettings(scope, port)
            val marker = File(job, "completed.pending").apply { writeText(port.pack.canonicalPath) }
            check(marker.renameTo(File(job, "completed"))) { "无法登记游戏数据包" }
            summary = "已登记 ${port.name} · nx2Arm " + if (edge) "Edge" else "基础版"
            succeeded = true
            inputs.deleteRecursively()
            if (SxTransfer.directory(this) != null) {
                val direct = SxTransfer.direct(this)
                try {
                    receipt = if (direct) transfer.move(port) else transfer.export(port)
                    summary = (if (direct) "转换完成，已切换目录直读 · " else "转换完成，备份已验证 · ") + receipt.name
                } catch (e: Exception) {
                    summary = "转换完成，原文件已保留。" + (if (direct) "目录直读" else "备份") +
                        "未完成 · " + (e.message ?: "写入失败")
                }
            }
        } catch (e: Exception) {
            if (operation == DELETE_XCI) receipt = previous
            summary = if (operation == REMOVE) ("删除未完成，请检查剩余文件 · " + (e.message ?: "无法写入")).take(200)
                else if (cancel) "任务已取消" else (e.message ?: "文件处理未完成，请检查游戏目录").take(200)
        } finally {
            diagnosis = null
            if (wake?.isHeld == true) wake.release()
            runner = null
            input?.deleteRecursively()
            SxSessionState.converting = false
            state.value = State(text = summary, operation = operation, succeeded = succeeded, receipt = receipt)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }
}
