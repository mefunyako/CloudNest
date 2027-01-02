package com.cloudnest.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlin.coroutines.resumeWithException

class DriveError(val code: String, message: String) : IOException(message)

internal data class DownloadSource(val url: HttpUrl, val located: Boolean = false)

internal data class ExportedDownloadLinks(val urls: List<HttpUrl?>, val userAgent: String)

private val pan = "https://pan.baidu.com".toHttpUrl()
private val pcs = "https://pcs.baidu.com".toHttpUrl()
private const val WEB_APP = "250528"
private const val PCS_APP = "266719"
private const val PAGE_SIZE = 100
private const val STATISTICS_PAGE_SIZE = 1_000
private const val USER_AGENT = "pan.baidu.com"
private const val WEB_AGENT = "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36"
private const val NETDISK_AGENT = "netdisk;P2SP;3.0.0.8;netdisk;11.12.3;ANG-AN00;android-android;10.0;JSbridge4.4.0;jointBridge;1.1.0;"
private const val OFFLINE_REQUEST_TIMEOUT_MS = 18_000L
private const val MAGNET_INFO_TIMEOUT_MS = 6_000L

private fun HttpUrl.endpoint(path: String, vararg pairs: Pair<String, String>): HttpUrl =
    newBuilder().encodedPath(path).apply { pairs.forEach { (key, value) -> addQueryParameter(key, value) } }.build()

private fun form(vararg pairs: Pair<String, String>) = FormBody.Builder().apply {
    pairs.forEach { (name, value) -> add(name, value) }
}.build()

private fun multipart(vararg pairs: Pair<String, String>) = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
    pairs.forEach { (name, value) -> addFormDataPart(name, value) }
}.build()

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(IOException("连接百度网盘失败，请检查网络后重试"))
        }
        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response) { _, value, _ -> value.close() }
        }
    })
}

private fun JSONObject.checked(): JSONObject {
    val code = listOf("errno", "error_code", "error").map { optString(it) }
        .firstOrNull { it.isNotBlank() && it != "0" && it != "null" } ?: return this
    val message = when (code) {
        "110", "111", "-6", "31045", "invalid_grant" -> "登录已过期，请重新登录"
        "-9", "13003" -> "请检查分享提取码"
        "8001", "9019" -> "百度要求额外验证，暂时无法读取此分享"
        "31061", "-8", "-30" -> "目标位置已有同名文件"
        "31066", "-7", "13001" -> "文件或分享链接已失效"
        "31064" -> "网盘空间不足"
        "36019" -> "离线任务正在处理中，请稍后重试"
        else -> listOf("show_msg", "errmsg", "error_msg")
            .map { optString(it).take(120) }
            .firstOrNull { it.any { c -> c in '\u4e00'..'\u9fff' } && !it.contains("://") }
            ?: "百度网盘请求失败，请检查账号或应用权限"
    }
    throw DriveError(code, "$message（$code）")
}

private fun JSONObject.payload() = optJSONObject("data") ?: this

private fun JSONObject.hasMore(fallback: Boolean): Boolean =
    if (has("has_more")) optBoolean("has_more") || optInt("has_more") == 1 else fallback

// Search may return the entire result set. Parse paths and thumbnail URLs off the main thread.
private suspend fun JSONObject.driveFiles(): List<DriveFile> = withContext(Dispatchers.Default) {
    jsonObjects(optJSONArray("list")).map(DriveFile::from)
}

internal suspend fun JSONObject.directoryStatisticsPage(): DrivePage {
    val count = optJSONArray("list")?.length() ?: throw IOException("百度网盘未返回目录列表")
    return DrivePage(driveFiles(), count >= STATISTICS_PAGE_SIZE || hasMore(false))
}

internal suspend fun enrichFileMetadata(files: List<DriveFile>, fetch: suspend () -> List<JSONObject>): List<DriveFile> {
    fun key(file: DriveFile) = file.path.takeIf(String::isNotBlank)
    val records = try {
        fetch()
    } catch (_: IOException) {
        // The browser already has enough metadata to show the selection when this API is unavailable.
        return files
    }
    val details = records.mapNotNull { record ->
        try {
            val detail = DriveFile.from(record.checked())
            key(detail)?.let { it to (detail to record) }
        } catch (_: DriveError) {
            null
        }
    }.toMap()
    return files.map { file ->
        details[key(file)]?.let { (detail, record) ->
            detail.copy(
                id = detail.id.takeIf { it > 0 } ?: file.id,
                path = detail.path.ifBlank { file.path },
                name = detail.name.ifBlank { file.name },
                directory = if (record.has("isdir") && !record.isNull("isdir")) detail.directory else file.directory,
                bytes = detail.bytes.takeIf { detail.hasKnownSize } ?: file.bytes,
                modified = detail.modified.takeIf { it > 0 } ?: file.modified,
                thumbnail = detail.thumbnail ?: file.thumbnail,
                storedAt = detail.storedAt.takeIf { it > 0 } ?: file.storedAt,
                alternateThumbnails = if (detail.thumbnail == null) file.alternateThumbnails else detail.alternateThumbnails,
                md5 = detail.md5 ?: file.md5,
                hasKnownSize = detail.hasKnownSize || file.hasKnownSize,
            )
        } ?: file
    }
}

internal fun verifiedShareCookie(cookies: List<Cookie>, randsk: String): String? {
    val transfer = pan.endpoint("/share/transfer")
    return cookies.lastOrNull {
        it.name == "BDCLND" && it.value.isNotBlank() && it.expiresAt > System.currentTimeMillis() && it.matches(transfer)
    }?.value ?: randsk.takeIf(String::isNotBlank)?.let { java.net.URLEncoder.encode(it, "UTF-8") }
}

private fun DriveSession.cookieForShare(verified: String): String =
    if (verified.isEmpty()) cookie else "$cookie; BDCLND=$verified"

private fun HttpUrl.trustedBaidu(): Boolean =
    isHttps && port == 443 && username.isEmpty() && password.isEmpty() &&
        (host == "baidu.com" || host.endsWith(".baidu.com") ||
            host == "baidupcs.com" || host.endsWith(".baidupcs.com"))

internal fun baiduThumbnailUrl(raw: String): HttpUrl? {
    val address = raw.trim()
    val url = (if (address.startsWith("//")) "https:$address" else address).toHttpUrlOrNull() ?: return null
    val https = if (!url.isHttps && url.port == 80) url.newBuilder().scheme("https").port(443).build() else url
    return https.takeIf { it.trustedBaidu() }
}

internal fun locatedDownloadUrls(result: JSONObject): List<HttpUrl> = jsonObjects(result.optJSONArray("urls")).mapNotNull { entry ->
    val url = entry.optString("url").toHttpUrlOrNull() ?: return@mapNotNull null
    if (entry.optInt("encrypt", -1) != 0 || url.host.startsWith("nb.cache")) return@mapNotNull null
    val https = if (!url.isHttps && url.port == 80) url.newBuilder().scheme("https").port(443).build() else url
    https.takeIf { it.trustedBaidu() }
}.distinct()

internal fun HttpUrl.canExport(): Boolean {
    val credentials = setOf("access_token", "bduss", "stoken", "ptoken")
    return queryParameterNames.none { it.lowercase() in credentials }
}

internal fun OkHttpClient.baiduMediaClient(session: DriveSession, agent: String = USER_AGENT,
    boundedRange: Boolean = false, thumbnail: Boolean = false,
    referer: String = pan.toString(), verifiedShareCookie: String = "",
): OkHttpClient = newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .apply { if (boundedRange) readTimeout(15, TimeUnit.SECONDS) }
        .addInterceptor { chain ->
            var request = chain.request()
            repeat(6) {
                val url = request.url
                if (!url.trustedBaidu()) throw IOException("百度网盘返回了不受支持的媒体地址")
                val userAgent = when {
                    thumbnail -> WEB_AGENT
                    request.tag(DownloadSource::class.java)?.located == true -> NETDISK_AGENT
                    else -> agent
                }
                val headers = request.newBuilder().removeHeader("Cookie").header("User-Agent", userAgent)
                headers.header("Referer", referer)
                if (url.host == "pan.baidu.com" || url.host == "pcs.baidu.com" ||
                        url.host.endsWith(".pcs.baidu.com") || (thumbnail && url.host == "pcsdata.baidu.com")) {
                    headers.header("Cookie", if (url.host == pan.host) session.cookieForShare(verifiedShareCookie) else session.cookie)
                }
                val response = chain.proceed(headers.build())
                if (!response.isRedirect) return@addInterceptor response
                val next = response.header("Location")?.let(url::resolve)
                response.close()
                if (next == null) throw IOException("百度网盘下载地址无效")
                request = request.newBuilder().url(next).build()
            }
            throw IOException("百度网盘重定向次数过多")
        }.build()

class BaiduApi private constructor(private val store: SessionStore, private val client: OkHttpClient) {
    constructor(store: SessionStore) : this(store, OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 16 })
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build())

    internal fun withNetwork(sockets: SocketFactory, dns: Dns): BaiduApi =
        BaiduApi(store, client.newBuilder().socketFactory(sockets).dns(dns).build())

    fun mediaClient(session: DriveSession): OkHttpClient = client.baiduMediaClient(session)

    internal fun thumbnailClient(session: DriveSession): OkHttpClient = client.baiduMediaClient(session, thumbnail = true)
        .newBuilder().callTimeout(8, TimeUnit.SECONDS).build()

    internal fun shareThumbnailClient(session: DriveSession, link: ShareLink, access: WebShareAccess): OkHttpClient =
        client.baiduMediaClient(session, thumbnail = true,
            referer = pan.endpoint("/s/1${link.shortCode}").toString(), verifiedShareCookie = access.verifiedCookie)
            .newBuilder().callTimeout(8, TimeUnit.SECONDS).build()

    private val offlineClient by lazy {
        client.newBuilder().callTimeout(OFFLINE_REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()
    }
    private val offlineAddClient by lazy { offlineClient.newBuilder().retryOnConnectionFailure(false).build() }
    private val magnetInfoClient by lazy {
        offlineClient.newBuilder().callTimeout(MAGNET_INFO_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()
    }

    private suspend fun json(
        url: HttpUrl,
        body: RequestBody? = null,
        cookie: String = "",
        referer: String? = null,
        userAgent: String = if (cookie.isEmpty()) USER_AGENT else WEB_AGENT,
        requestClient: OkHttpClient = client,
        onCookies: ((List<Cookie>) -> Unit)? = null,
    ): JSONObject = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", userAgent)
        if (cookie.isNotEmpty()) {
            require(url.trustedBaidu())
            request.header("Cookie", cookie)
        }
        referer?.let { request.header("Referer", it) }
        body?.let { request.post(it) }
        requestClient.newCall(request.build()).await().use { response ->
            val result = try {
                JSONObject(response.body.string())
            } catch (_: org.json.JSONException) {
                throw DriveError(response.code.toString(), "百度网盘返回了无法识别的响应（HTTP ${response.code}）")
            }
            result.checked()
            if (!response.isSuccessful) throw IOException("百度网盘请求失败（HTTP ${response.code}）")
            onCookies?.invoke(Cookie.parseAll(url, response.headers))
            result
        }
    }

    suspend fun active(expectedId: String): DriveSession = withContext(Dispatchers.IO) {
        store.session(expectedId) ?: throw IOException("请先登录此百度网盘账号")
    }

    private fun cleanCookie(raw: String): String {
        val clean = raw.trim().removePrefix("Cookie:").trim()
        require(clean.length in 8..16000 && clean.none { it.isISOControl() || it.code > 126 }) { "请粘贴有效的单行 Cookie" }
        val values = clean.split(';').map(String::trim).filter(String::isNotEmpty)
            .filterNot { it.startsWith("BDCLND=") }
        require(values.all { it.indexOf('=') > 0 } && values.any { it.startsWith("BDUSS=") && it.length > 6 }) {
            "Cookie 必须包含当前百度账号的 BDUSS"
        }
        return values.joinToString("; ")
    }

    fun signInCookie(raw: String): DriveSession = DriveSession(UUID.randomUUID().toString(), cookie = cleanCookie(raw))

    internal suspend fun saveAccount(session: DriveSession, profile: DriveProfile, loginMethod: AccountLoginMethod): List<SavedAccount> =
        withContext(Dispatchers.IO) { store.addAccount(session, profile, loginMethod) }

    internal suspend fun signOut(id: String): List<SavedAccount> =
        withContext(Dispatchers.IO) { store.removeAccount(id) }

    private suspend fun web(session: DriveSession, api: String, vararg args: Pair<String, String>,
        body: RequestBody? = null, referer: String = "https://pan.baidu.com/disk/main"): JSONObject =
        json(pan.endpoint(api, "app_id" to WEB_APP, "web" to "1", "channel" to "chunlei", "clienttype" to "0", *args),
            body, session.cookie, referer)

    private suspend fun pcsApi(cookie: String, api: String, method: String, vararg args: Pair<String, String>,
        body: RequestBody? = null): JSONObject =
        json(pcs.endpoint("/rest/2.0/pcs/$api", "method" to method, "app_id" to PCS_APP, *args),
            body, cookie, userAgent = "")

    private suspend fun pcsBatch(cookie: String, method: String, entries: List<JSONObject>): JSONObject =
        pcsApi(cookie, "file", method, body = multipart("param" to JSONObject().put("list", JSONArray(entries)).toString()))

    suspend fun profile(session: DriveSession): DriveProfile {
        val reply = json(pan.endpoint("/api/user/getinfo", "need_selfinfo" to "1"),
            cookie = session.cookie, userAgent = "")
        val data = reply.optJSONObject("user_info") ?: reply.optJSONObject("self_info")
            ?: reply.optJSONArray("records")?.optJSONObject(0) ?: reply.payload()
        val id = data.optString("uk").toLongOrNull() ?: data.optString("user_id").toLongOrNull() ?: 0L
        val name = sequenceOf("netdisk_name", "baidu_name", "uname", "username", "display_name")
            .map(data::optString).firstOrNull(String::isNotBlank)
        if (id == 0L && name == null) throw IOException("无法确认 Cookie 所属的百度账号，请检查 Cookie")
        val avatar = sequenceOf("avatar_url", "avatar", "portrait").map(data::optString)
            .firstOrNull { it.toHttpUrlOrNull()?.isHttps == true }
        val vip = data.optString("vip_type").toIntOrNull() ?: when {
            data.optInt("is_svip") == 1 || data.optBoolean("is_svip") -> 2
            data.optInt("is_vip") == 1 || data.optBoolean("is_vip") -> 1
            data.has("is_vip") -> 0
            else -> null
        }
        val level = data.optString("vip_level").toIntOrNull()?.takeIf { it > 0 }
        return DriveProfile(id, name ?: "百度网盘用户", avatar, vip, level)
    }

    internal suspend fun membershipLevel(session: DriveSession, profile: DriveProfile): Int? {
        if (profile.vipLevel != null || (profile.vip != 1 && profile.vip != 2) || profile.id <= 0) return null
        return try {
            val result = web(session, "/api/user/getinfo", "user_list" to "[${profile.id}]",
                "need_relation" to "0", "need_secret_info" to "1")
            result.payload().optJSONArray("records")?.optJSONObject(0)?.optString("vip_level")
                ?.toIntOrNull()?.takeIf { it > 0 }
        } catch (_: IOException) {
            null
        }
    }

    suspend fun quota(session: DriveSession): DriveQuota = DriveQuota.from(pcsApi(session.cookie, "quota", "info"))

    suspend fun list(session: DriveSession, path: String, page: Int, order: String, desc: Boolean,
        folders: Boolean = false, bdstoken: String? = null): DrivePage {
        val common = arrayOf("dir" to path, "order" to order, "desc" to if (desc) "1" else "0")
        val pageArgs = arrayOf("num" to PAGE_SIZE.toString(), "page" to page.toString())
        val data = if (bdstoken != null) {
            web(session, "/api/list", *common, "bdstoken" to bdstoken, *pageArgs)
        } else try {
            // The web listing includes Baidu's generated thumbnails.
            web(session, "/api/list", *common, *pageArgs)
        } catch (_: DriveError) {
            netdiskDirectoryListing(session, *common, *pageArgs)
        }
        val files = data.driveFiles()
        val visible = if (folders) files.filter(DriveFile::directory) else files
        return DrivePage(visible, files.size >= PAGE_SIZE)
    }

    internal suspend fun listForStatistics(session: DriveSession, path: String, page: Int): DrivePage =
        netdiskDirectoryListing(session, "dir" to path, "order" to "name", "desc" to "0",
            "num" to STATISTICS_PAGE_SIZE.toString(), "page" to page.toString()).directoryStatisticsPage()

    private suspend fun netdiskDirectoryListing(session: DriveSession, vararg args: Pair<String, String>): JSONObject =
        json(pan.endpoint("/api/list", *args, "clienttype" to "0"), cookie = session.cookie, userAgent = NETDISK_AGENT)

    suspend fun search(session: DriveSession, query: String): DrivePage {
        val data = pcsApi(session.cookie, "file", "search", "path" to "/", "wd" to query, "re" to "1")
        return DrivePage(data.driveFiles(), false)
    }

    suspend fun mkdir(session: DriveSession, path: String) {
        pcsApi(session.cookie, "file", "mkdir", "path" to path, body = ByteArray(0).toRequestBody())
    }

    suspend fun manage(session: DriveSession, operation: String, files: List<DriveFile>, target: String = "") {
        require(operation in setOf("delete", "move", "copy") && files.isNotEmpty())
        if (operation != "delete") {
            require(files.none { it.directory && (target == it.path || target.startsWith(it.path.trimEnd('/') + "/")) }) {
                "请选择源文件夹以外的位置"
            }
            require(files.none { parentPath(it.path) == target }) { "请选择不同的目标文件夹" }
        }
        val entries = files.map { file -> when (operation) {
            "delete" -> JSONObject().put("path", file.path)
            else -> JSONObject().put("from", file.path).put("to", childPath(target, file.name))
        } }
        val data = pcsBatch(session.cookie, operation, entries)
        jsonObjects(data.optJSONObject("extra")?.optJSONArray("list")).forEach { it.checked() }
    }

    internal suspend fun rename(session: DriveSession, changes: List<Pair<DriveFile, String>>) {
        val targets = changes.map { (file, name) -> file.path to childPath(parentPath(file.path), name) }
            .filter { (from, to) -> from != to }
        if (targets.isEmpty()) return
        val sources = targets.mapTo(hashSetOf()) { it.first }
        require(targets.map { it.second }.distinct().size == targets.size && targets.none { it.second in sources }) {
            "新名称与其他选中项目冲突"
        }
        val entries = targets.map { (from, to) -> JSONObject().put("from", from).put("to", to) }
        val data = pcsBatch(session.cookie, "move", entries)
        jsonObjects(data.optJSONObject("extra")?.optJSONArray("list")).forEach { it.checked() }
    }

    internal suspend fun moveStagedShareItem(session: DriveSession, bdstoken: String, path: String,
        target: String, name: String, overwrite: Boolean,
    ) {
        val entry = JSONObject().put("path", path).put("dest", target).put("newname", name)
            .put("ondup", if (overwrite) "overwrite" else "fail")
        val result = json(pan.endpoint("/api/filemanager", "opera" to "move", "async" to "2", "onnest" to "fail",
            "bdstoken" to bdstoken, "newVerify" to "1", "clienttype" to "0", "app_id" to WEB_APP, "web" to "1"),
            form("filelist" to JSONArray(listOf(entry)).toString()), session.cookie, referer = "https://pan.baidu.com/disk/main")
        checkShareOperationItems(result)
        val task = shareTransferTaskId(result) ?: return
        awaitShareOperation("暂存文件移动") {
            json(pan.endpoint("/share/taskquery", "taskid" to task, "clienttype" to "0", "app_id" to WEB_APP, "web" to "1"),
                cookie = session.cookie, referer = "https://pan.baidu.com/disk/main")
        }
    }

    suspend fun fileMetadata(session: DriveSession, files: List<DriveFile>): List<DriveFile> {
        return files.chunked(PAGE_SIZE).flatMap { batch ->
            enrichFileMetadata(batch) {
                val data = pcsBatch(session.cookie, "meta", batch.map { JSONObject().put("path", it.path) })
                jsonObjects(data.optJSONArray("list"))
            }
        }
    }

    fun downloadUrl(file: DriveFile) = pcs.endpoint("/rest/2.0/pcs/file", "method" to "download",
        "app_id" to WEB_APP, "path" to file.path)

    internal fun downloadSource(file: DriveFile) = DownloadSource(downloadUrl(file))

    internal suspend fun downloadLinks(session: DriveSession, files: List<DriveFile>): ExportedDownloadLinks {
        require(files.none(DriveFile::directory))
        val identity = try {
            pcsDownloadIdentity(session)
        } catch (_: IOException) {
            null
        }
        val urls = files.chunked(6).flatMap { group ->
            coroutineScope {
                group.map { file -> async {
                    try {
                        exportPcsDownloadLink(session, file, identity)
                    } catch (_: IOException) {
                        null
                    }
                } }.awaitAll()
            }
        }
        return ExportedDownloadLinks(urls, NETDISK_AGENT)
    }

    private suspend fun exportPcsDownloadLink(session: DriveSession, file: DriveFile, identity: PcsDownloadIdentity?): HttpUrl? {
        val located = try {
            identity?.let { requestLocatedDownloads(session, file, it).firstOrNull()?.url }
        } catch (_: IOException) {
            null
        }
        return located?.takeIf { it.canExport() } ?: exportDownloadRedirect(session, downloadUrl(file))
    }

    private suspend fun exportDownloadRedirect(session: DriveSession, source: HttpUrl): HttpUrl? = withTimeoutOrNull(8_000) {
        var url = source
        repeat(5) { hop ->
            val request = Request.Builder().url(url).header("User-Agent", NETDISK_AGENT)
                .header("Range", "bytes=0-0").apply {
                    if (hop == 0) {
                        header("Cookie", session.cookie)
                        header("Referer", "https://pan.baidu.com/")
                    }
                }.build()
            url = client.newCall(request).await().use { response ->
                val range = response.header("Content-Range")
                val servesFile = (response.code == 206 && range?.startsWith("bytes ") == true) ||
                    (response.code == 416 && range == "bytes */0") ||
                    (response.isSuccessful && response.header("Content-Disposition") != null)
                if (hop > 0 && servesFile && url.canExport()) return@withTimeoutOrNull url
                if (response.isRedirect) response.header("Location")?.let(url::resolve) else null
            }?.takeIf { it.trustedBaidu() } ?: return@withTimeoutOrNull null
        }
        null
    }

    private data class PcsDownloadIdentity(val bduss: String, val uk: Long)

    private suspend fun netdiskUk(session: DriveSession): Long? {
        val saved = withContext(Dispatchers.IO) { store.accounts().firstOrNull { it.session.id == session.id }?.profile?.id }
        return saved?.takeIf { it > 0 } ?: profile(session).id.takeIf { it > 0 }
    }

    private suspend fun pcsDownloadIdentity(session: DriveSession): PcsDownloadIdentity {
        val bduss = session.cookie.split(';').map(String::trim).firstOrNull { it.startsWith("BDUSS=") }
            ?.substringAfter('=')?.takeIf(String::isNotEmpty) ?: throw IOException("百度网盘登录信息缺少 BDUSS")
        val uk = netdiskUk(session) ?: throw IOException("百度网盘未返回账号标识")
        return PcsDownloadIdentity(bduss, uk)
    }

    internal suspend fun locateDownloadSource(session: DriveSession, file: DriveFile): DownloadSource? =
        locateDownloadSources(session, file).firstOrNull()

    internal suspend fun locateDownloadSources(session: DriveSession, file: DriveFile): List<DownloadSource> =
        try {
            requestLocatedDownloads(session, file, pcsDownloadIdentity(session))
        } catch (_: IOException) {
            emptyList()
        }

    private suspend fun requestLocatedDownloads(session: DriveSession, file: DriveFile, identity: PcsDownloadIdentity): List<DownloadSource> {
        val time = System.currentTimeMillis() / 1000
        // PCS locate protocol used by BaiduPCS-Go's netdisksign package.
        val device = md5(identity.bduss.toByteArray()).uppercase() + "|0"
        val sha1 = MessageDigest.getInstance("SHA-1")
        val sessionHash = sha1.digest(identity.bduss.toByteArray()).hex()
        val signature = sha1.digest((sessionHash + identity.uk + "ebrcUYiuxaZv2XGu7KIYKxUrqfnOfpDF" + time + device)
            .toByteArray()).hex()
        val url = pcs.endpoint("/rest/2.0/pcs/file", "method" to "locatedownload", "app_id" to WEB_APP,
            "path" to file.path, "ver" to "4.0", "clienttype" to "17", "channel" to "0", "ant" to "1",
            "check_blue" to "1", "es" to "1", "esl" to "1", "apn_id" to "1_0", "freeisp" to "0",
            "queryfree" to "0", "use" to "0", "time" to time.toString(), "rand" to signature,
            "devuid" to device, "cuid" to device)
        val result = withTimeoutOrNull(8_000) { json(url, form(), session.cookie, userAgent = NETDISK_AGENT) } ?: return emptyList()
        return locatedDownloadUrls(result).map { DownloadSource(it, located = true) }
    }

    internal suspend fun <T> download(session: DriveSession, source: DownloadSource, offset: Long, ifRange: String?,
        end: Long? = null,
        read: suspend (Response) -> T): T = coroutineScope {
        val request = Request.Builder().url(source.url).tag(DownloadSource::class.java, source)
            .header("Accept-Encoding", "identity").apply {
            if (offset > 0 || end != null) {
                header("Range", "bytes=$offset-${end ?: ""}")
                ifRange?.let { header("If-Range", it) }
            }
        }
        val call = client.baiduMediaClient(session, boundedRange = end != null).newCall(request.build())
        val stop = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try { call.await().use { read(it) } } finally { stop.cancel() }
    }

    internal suspend fun upload(session: DriveSession, file: File, path: String, checksums: UploadChecksums,
        progress: suspend (Long, Long) -> Unit,
    ) {
        val prepareFields = uploadFields(path, checksums) + arrayOf("autoinit" to "1",
            "content-md5" to checksums.contentMd5, "slice-md5" to checksums.sliceMd5)
        val reply = pcsPrecreate(session, file, path, checksums, prepareFields)
        val plan = UploadPlan.from(reply, path, checksums.blocks.size)
        if (plan == null) {
            progress(checksums.size, checksums.size)
            return
        }
        val host = pcsUploadHost(session)
        val retained = checksums.size - plan.parts.sumOf { checksums.length(it).toLong() }
        transferWithProgress(retained, checksums.size, progress) { sent ->
            uploadParts(plan.parts, checksums.size) { index ->
                val offset = checksums.offset(index)
                val length = checksums.length(index)
                val url = host.endpoint("/rest/2.0/pcs/superfile2", "method" to "upload", "type" to "tmpfile",
                    "path" to plan.path, "uploadid" to plan.id, "partseq" to index.toString(),
                    "app_id" to PCS_APP, "partoffset" to offset.toString(), "vip" to "1")
                val part = uploadBlockBody(file, offset, length) { sent.addAndGet(it.toLong()) }
                val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
                    addFormDataPart("uploadedfile", "", part)
                }.build()
                val result = retryUploadPart {
                    json(url, body, session.cookie, userAgent = "")
                }
                if (!result.optString("md5").equals(checksums.blocks[index], ignoreCase = true)) {
                    throw IOException("上传分片校验失败")
                }
            }
        }
        val createFields = uploadFields(plan.path, checksums) + ("uploadid" to plan.id)
        json(pan.endpoint("/api/create"), form(*createFields, "target_path" to parentPath(plan.path)),
            session.cookie, userAgent = NETDISK_AGENT)
        progress(checksums.size, checksums.size)
    }

    private fun uploadFields(path: String, checksums: UploadChecksums) = arrayOf("path" to path,
        "size" to checksums.size.toString(), "isdir" to "0", "rtype" to "1", "block_list" to checksums.blockList)

    private suspend fun pcsPrecreate(session: DriveSession, file: File, path: String, checksums: UploadChecksums,
        fields: Array<Pair<String, String>>,
    ): JSONObject {
        val uk = netdiskUk(session) ?: return web(session, "/api/precreate", body = form(*fields))
        val time = System.currentTimeMillis() / 1000
        val sample = pcsRapidSample(file, checksums, uk, time)
        val folder = parentPath(path).trimEnd('/') + "/"
        return json(pan.endpoint("/api/precreate"), form(*fields, *sample,
            "target_path" to folder, "local_mtime" to time.toString(), "local_ctime" to time.toString(),
            "checkexist" to "0", "mode" to "1"), session.cookie, userAgent = NETDISK_AGENT)
    }

    private suspend fun pcsUploadHost(session: DriveSession): HttpUrl = try {
        val result = json(pcs.endpoint("/rest/2.0/pcs/file", "method" to "locateupload", "app_id" to WEB_APP,
            "upload_version" to "2.0"), cookie = session.cookie, userAgent = "")
        uploadHosts(result).firstOrNull { it.host.endsWith(".baidu.com") } ?: pcs
    } catch (_: IOException) {
        pcs
    }

    private fun uploadHosts(result: JSONObject): Sequence<HttpUrl> {
        val legacy = result.optJSONArray("server")?.let { entries -> (0 until entries.length()).map(entries::optString) }.orEmpty()
        val hosts = listOf(result.optString("host")) +
            listOf("servers", "bak_servers").flatMap { key -> jsonObjects(result.optJSONArray(key)).map { it.optString("server") } } + legacy
        return hosts.asSequence().filter(String::isNotBlank).mapNotNull { value ->
            val url = (if ("://" in value) value else "https://$value").toHttpUrlOrNull() ?: return@mapNotNull null
            val https = if (!url.isHttps && url.port == 80) url.newBuilder().scheme("https").port(443).build() else url
            https.takeIf {
                val uploadHost = it.host == pcs.host || it.host.endsWith(".pcs.baidu.com") || it.host.endsWith(".baidupcs.com")
                uploadHost && it.trustedBaidu() && it.encodedPath == "/" && it.query == null && it.fragment == null
            }
        }
    }

    private suspend fun offlineRequest(session: DriveSession, method: String, vararg args: Pair<String, String>): JSONObject {
        val path = "/rest/2.0/services/cloud_dl"
        val fields = arrayOf("method" to method, "app_id" to WEB_APP, *args)
        val magnetInfo = method == "query_magnetinfo"
        val url = if (magnetInfo) pan.endpoint(path) else pan.endpoint(path, *fields)
        val body = when (method) {
            "query_magnetinfo" -> form(*fields)
            "query_task" -> null
            else -> "".toRequestBody()
        }
        val requestClient = when (method) {
            "query_magnetinfo" -> magnetInfoClient
            "add_task" -> offlineAddClient
            else -> offlineClient
        }
        val timeout = if (magnetInfo) MAGNET_INFO_TIMEOUT_MS else OFFLINE_REQUEST_TIMEOUT_MS
        // The coroutine also bounds time spent waiting in the shared OkHttp dispatcher.
        return withTimeoutOrNull(timeout) {
            json(url, body, session.cookie, requestClient = requestClient).payload().checked()
        } ?: throw IOException("连接百度网盘超时，请重试")
    }

    internal suspend fun offlineTasks(primary: DriveSession, start: Int): OfflinePage = OfflinePage.from(
        offlineRequest(primary, "list_task", "start" to start.toString(), "limit" to OFFLINE_PAGE_SIZE.toString(),
            "status" to "255", "need_task_info" to "1"), start)

    internal suspend fun offlineTaskDetails(session: DriveSession, ids: List<Long>): Map<Long, OfflineTask> {
        if (ids.isEmpty()) return emptyMap()
        val records = offlineRequest(session, "query_task", "op_type" to "1", "task_ids" to ids.joinToString(","))
        return OfflinePage.from(records, 0).tasks.associateBy(OfflineTask::id)
    }

    internal suspend fun offlineFolders(primary: DriveSession, path: String, page: Int): DrivePage =
        list(primary, path, page, "name", false, folders = true)

    internal suspend fun addOfflineTask(primary: DriveSession, input: String, folder: String): OfflineTask {
        val source = normalizeOfflineSource(input) ?: throw IOException("离线下载链接无效")
        val magnetFiles = if (source.startsWith("magnet:")) {
            try {
                offlineRequest(primary, "query_magnetinfo", "source_url" to source, "save_path" to folder,
                    "type" to "4").optJSONArray("magnet_info")
            } catch (e: DriveError) {
                // Some resources can be added before the cloud service has returned their metadata.
                if (e.code in setOf("-6", "110", "111", "31045", "36004")) throw e
                null
            } catch (_: IOException) {
                null
            }
        } else null
        val indices = (1..(magnetFiles?.length() ?: 0)).joinToString(",")
        val id = try {
            offlineRequest(primary, "add_task", "task_from" to "0", "source_url" to source,
                "save_path" to folder, "selected_idx" to indices).offlineTaskId()
        } catch (e: DriveError) {
            throw e
        } catch (e: IOException) {
            throw OfflineSubmissionUnconfirmed(e)
        } ?: throw OfflineSubmissionUnconfirmed()
        return OfflineTask(id, "", folder, status = 1,
            size = magnetFiles?.offlineMagnetSize() ?: source.offlineEd2kSize()?.takeIf { it > 0 } ?: -1L,
            finished = 0, sourceUrl = source, createdAt = 0)
    }

    internal suspend fun deleteOfflineTask(session: DriveSession, task: OfflineTask, deleteFiles: Boolean) {
        suspend fun refreshTask(base: OfflineTask): OfflineTask =
            offlineTaskDetails(session, listOf(task.id))[task.id]?.let(base::withUpdate) ?: base

        val latest = if (deleteFiles) refreshTask(task) else task
        removeOfflineTask(latest.running, beforeDelete = {
            if (deleteFiles) {
                val outputTask = if (latest.running) refreshTask(latest) else latest
                deleteOfflineOutputs(session, outputTask)
            }
        }) { method ->
            offlineRequest(session, method, "task_id" to task.id.toString())
        }
    }

    private suspend fun deleteOfflineOutputs(session: DriveSession, task: OfflineTask) {
        val outputs = task.outputPaths()
        val files = outputs.keys.chunked(PAGE_SIZE).flatMap { offlineOutputMetadata(session, it) }.map { record ->
            val file = DriveFile.from(record)
            val output = outputs[file.path] ?: throw OfflineFilesUnavailable()
            if (record.optString("isdir") !in setOf("0", "false") ||
                (output.id == null && record.optString("size").toLongOrNull() == null) || !task.matchesOutput(output, file)) {
                throw OfflineFilesUnavailable()
            }
            file
        }.distinctBy(DriveFile::path)
        files.chunked(PAGE_SIZE).forEach { manage(session, "delete", it) }
    }

    private suspend fun offlineOutputMetadata(session: DriveSession, paths: List<String>): List<JSONObject> {
        val data = try {
            pcsBatch(session.cookie, "meta", paths.map { JSONObject().put("path", it) })
        } catch (e: DriveError) {
            if (e.code != "31066") throw e
            if (paths.size == 1) return emptyList()
            // PCS may reject the whole batch when a file has already been removed.
            return paths.chunked((paths.size + 1) / 2).flatMap { offlineOutputMetadata(session, it) }
        }
        val records = data.optJSONArray("list") ?: throw OfflineFilesUnavailable()
        return jsonObjects(records).mapNotNull { record ->
            try {
                record.checked()
            } catch (e: DriveError) {
                if (e.code != "31066") throw e
                null
            }
        }
    }

    private suspend fun shareRecords(session: DriveSession, page: Int): Pair<List<JSONObject>, Boolean> {
        val reply = json(pan.endpoint("/share/record", "page" to page.toString(), "order" to "time", "desc" to "1"),
            cookie = session.cookie, referer = "https://pan.baidu.com/disk/main").payload()
        val records = jsonObjects(reply.optJSONArray("list"))
        return records to reply.hasMore(records.isNotEmpty())
    }

    internal suspend fun myShares(session: DriveSession, page: Int): ShareRecordPage {
        val (records, more) = shareRecords(session, page)
        val now = System.currentTimeMillis()
        return ShareRecordPage(records.mapNotNull { ShareRecord.remote(it, now) }, more)
    }

    internal suspend fun ownedShareExpiry(session: DriveSession, link: ShareLink, shareId: String): ShareExpiry? {
        val seen = hashSetOf<Pair<String, String>>()
        var page = 1
        while (true) {
            val (records, more) = shareRecords(session, page++)
            val match = records.firstOrNull { it.matchesShareRecord(link, shareId) }
            if (match != null) return readShareRecordExpiry(match)
            if (!more || !seen.addAll(records.map { it.optString("shareId") to it.optString("shortlink") })) return null
        }
    }

    internal suspend fun cancelShares(session: DriveSession, ids: List<Long>) {
        require(ids.isNotEmpty() && ids.all { it > 0 })
        json(pan.endpoint("/share/cancel"), form("shareid_list" to JSONArray(ids).toString()),
            cookie = session.cookie, referer = "https://pan.baidu.com/disk/main")
    }

    internal suspend fun recycleList(session: DriveSession, page: Int): DrivePage = withContext(Dispatchers.Default) {
        val reply = web(session, "/api/recycle/list", "num" to PAGE_SIZE.toString(), "page" to page.toString()).payload()
        val raw = jsonObjects(reply.optJSONArray("list"))
        val more = reply.hasMore(raw.size >= PAGE_SIZE)
        val entries = raw.map { DriveFile.from(it).copy(bytes = it.optLong("size", -1)) }.filter { it.id > 0 }
        DrivePage(entries, more)
    }

    internal suspend fun restoreRecycled(session: DriveSession, ids: List<Long>) {
        require(ids.isNotEmpty() && ids.all { it > 0 })
        val entries = ids.map { JSONObject().put("fs_id", it) }
        val reply = pcsBatch(session.cookie, "restore", entries)
        val restored = reply.optJSONObject("extra")?.optJSONArray("list")
        if (restored != null && restored.length() != ids.size) throw IOException("部分项目未能恢复，请刷新回收站查看")
    }

    internal suspend fun deleteRecycled(session: DriveSession, ids: List<Long>) {
        require(ids.isNotEmpty() && ids.all { it > 0 })
        web(session, "/api/recycle/delete", body = form("fidlist" to JSONArray(ids).toString()))
    }

    suspend fun shareTargets(session: DriveSession, path: String, page: Int, access: WebShareAccess?): DrivePage {
        val token = access?.bdstoken ?: accountWebToken(session)
        return try {
            list(session, path, page, "name", false, folders = true, bdstoken = token)
        } catch (e: DriveError) {
            if (e.code != "-6") throw e
            throw DriveError(e.code, "百度未接受目录列表请求，请重试（-6）")
        }
    }

    internal suspend fun reshareSources(session: DriveSession, record: ShareRecord): List<ShareSource> {
        val requested = record.sources.distinctBy(ShareSource::id)
        require(requested.isNotEmpty() && requested.all { it.id > 0 }) {
            "这条分享缺少原文件信息，请在首页重新选择文件"
        }
        val remaining = requested.mapTo(mutableSetOf(), ShareSource::id)
        val located = mutableMapOf<Long, String>()
        fun capture(files: List<DriveFile>) {
            files.forEach { file ->
                if (file.path.startsWith('/') && remaining.remove(file.id)) located[file.id] = file.path
            }
        }
        val hints = (requested.map(ShareSource::path) + record.sourceHint)
            .filter { it.startsWith('/') && it != "/" }.distinct()
        for (dir in hints.map(::parentPath).distinct()) {
            if (remaining.isEmpty()) break
            var page = 1
            var previous = emptyList<DriveFile>()
            do {
                val result = try {
                    list(session, dir, page++, "name", false)
                } catch (e: DriveError) {
                    if (e.code !in setOf("-7", "-9", "31062", "31066")) throw e
                    break
                }
                capture(result.files)
                if (result.files == previous) break
                previous = result.files
            } while (result.more && remaining.isNotEmpty())
        }
        for (name in hints.map { it.trimEnd('/').substringAfterLast('/') }.distinct()) {
            if (remaining.isEmpty()) break
            capture(search(session, name).files)
        }
        if (remaining.isNotEmpty()) throw IOException("无法确认全部原文件，请在首页重新选择文件分享")
        return requested.map { ShareSource(it.id, located.getValue(it.id)) }
    }

    internal suspend fun createShare(session: DriveSession, files: List<ShareSource>, period: Int,
        password: String = generateShareCode(),
    ): CreatedShare {
        require(files.isNotEmpty()) { "请选择要分享的文件" }
        require(period in 0..365) { "分享有效期无效" }
        require(shareCodePattern.matches(password)) { "分享提取码无效" }
        val data = json(pan.endpoint("/share/pset"), form(
            "path_list" to JSONArray(files.map(ShareSource::path)).toString(), "schannel" to "4", "channel_list" to "[]",
            "period" to period.toString(), "pwd" to password, "share_type" to "9"),
            cookie = session.cookie, referer = "https://pan.baidu.com/disk/main")
        val returned = data.optString("link").replaceFirst("http://pan.baidu.com/", "https://pan.baidu.com/")
        val link = ShareLink.parse(returned) ?: data.optString("short_url").takeUnless { data.isNull("short_url") }
            ?.let { ShareLink.parse(pan.endpoint("/netdisk/share", "surl" to it).toString()) }
            ?: throw IOException("百度网盘未返回有效的分享链接")
        val id = sequenceOf(data.optString("shareid"), data.optString("share_id"))
            .firstOrNull { it.toLongOrNull()?.let { number -> number > 0 } == true }.orEmpty()
        val actual = data.optString("pwd").takeIf { !data.isNull("pwd") && shareCodePattern.matches(it) }
            ?: link.code.ifBlank { password }
        return CreatedShare(id, link.outputUrlWithCode(actual))
    }

    internal suspend fun shared(session: DriveSession, link: ShareLink, dir: String, page: Int,
        previous: SharedFolder? = null): SharedFolder {
        val access = previous?.webAccess
        val token = access?.bdstoken ?: accountWebToken(session)
        val verified = access?.verifiedCookie ?: verifyWebShare(session, link, token)
        suspend fun listShare(webVersion: String, vararg location: Pair<String, String>) =
            json(pan.endpoint("/share/list", "app_id" to WEB_APP, "channel" to "chunlei", "web" to webVersion,
                "bdstoken" to token, *location, "page" to page.toString(), "num" to PAGE_SIZE.toString(),
                "order" to "name", "desc" to "0"), cookie = session.cookieForShare(verified), referer = link.url.toString())
        val reply = try {
            listShare("5", "shorturl" to link.shortCode, *webShareListLocation(dir))
        } catch (e: DriveError) {
            if (dir != "/" && e.code in setOf("2", "-9") && access != null &&
                access.owner.isNotBlank() && access.shareId.isNotBlank()) {
                listShare("1", "uk" to access.owner, "shareid" to access.shareId, "dir" to dir,
                    "showempty" to "0", "view_mode" to "1", "clienttype" to "0")
            } else {
                if (link.code.isBlank() && e.code in setOf("9019", "-9")) {
                    throw DriveError(e.code, "输入四位提取码后可重试打开分享（${e.code}）")
                }
                if (e.code == "2") throw DriveError(e.code, "百度未接受分享列表请求，请检查链接后重试（2）")
                throw e
            }
        }
        val data = reply.payload()
        val files = data.driveFiles()
        val more = data.hasMore(files.size >= PAGE_SIZE)
        val title = if (dir == "/") data.optString("title").trimEnd('/').substringAfterLast('/')
            .takeIf { it.isNotBlank() && it != "null" } ?: previous?.title else previous?.title
        val existing = previous?.metadata ?: ShareMetadata()
        val metadata = if (dir == "/") existing.fillingMissing(readShareMetadata(data))
            .let { if (reply === data) it else it.fillingMissing(readShareMetadata(reply)) } else existing
        val pageAccess = readWebShareAccess(data, token, verified, access)
        return SharedFolder(files, more, readWebShareAccess(reply, token, verified, pageAccess), title, metadata)
    }

    internal suspend fun shareOwner(session: DriveSession, link: ShareLink, access: WebShareAccess): ShareMetadata {
        if (access.owner.isBlank()) return ShareMetadata()
        val auth = session.copy(cookie = session.cookieForShare(access.verifiedCookie))
        val reply = web(auth, "/pcloud/user/getinfo", "method" to "userinfo", "query_uk" to access.owner,
            referer = link.url.toString())
        return readShareOwner(reply, access.owner)
    }

    internal suspend fun shareLinkMetadata(session: DriveSession, link: ShareLink, access: WebShareAccess): ShareMetadata {
        val auth = session.copy(cookie = session.cookieForShare(access.verifiedCookie))
        val url = link.displayUrl.toHttpUrl()
        val reply = web(auth, "/api/shorturlinfo", "shorturl" to url.pathSegments.last(),
            "requestSource" to "share", "bdstoken" to access.bdstoken, referer = url.toString())
        val data = reply.payload()
        val returned = readWebShareAccess(reply, access.bdstoken, access.verifiedCookie,
            readWebShareAccess(data, access.bdstoken, access.verifiedCookie, null))
        if (access.shareId.isNotBlank() && returned.shareId != access.shareId) return ShareMetadata()
        return readShareMetadata(data).let { if (reply === data) it else it.fillingMissing(readShareMetadata(reply)) }
    }

    internal suspend fun sharePageMetadata(session: DriveSession, link: ShareLink, access: WebShareAccess): ShareMetadata =
        withContext(Dispatchers.IO) {
            var url = link.outputUrl.toHttpUrl()
            var referer = "https://pan.baidu.com/disk/main"
            val cookie = session.cookieForShare(access.verifiedCookie)
            repeat(4) {
                val request = Request.Builder().url(url)
                    .header("User-Agent", WEB_AGENT).header("Referer", referer).header("Cookie", cookie).build()
                val next = client.newCall(request).await().use { response ->
                    if (response.isSuccessful) return@withContext readSharePageMetadata(
                        response.peekBody(2_097_152L).string(), access.shareId, link.shortCode)
                    if (!response.isRedirect) return@withContext ShareMetadata()
                    response.header("Location")?.let(url::resolve)
                }
                if (next == null || !next.isHttps || next.host != pan.host || next.port != pan.port) return@withContext ShareMetadata()
                referer = url.toString()
                url = next
            }
            ShareMetadata()
        }

    private suspend fun accountWebToken(session: DriveSession): String {
        val params = web(session, "/api/gettemplatevariable", "fields" to "[\"bdstoken\"]")
        return (params.optJSONObject("result") ?: params.payload()).optString("bdstoken").takeIf(String::isNotBlank)
            ?: throw IOException("百度未返回网页会话校验值，请检查网盘 Cookie 是否包含当前账号的 STOKEN")
    }

    suspend fun saveShare(session: DriveSession, link: ShareLink, folder: SharedFolder, files: List<DriveFile>, target: String) {
        val ids = files.map(DriveFile::id)
        require(ids.isNotEmpty() && ids.all { it > 0 }) { "分享文件编号无效" }
        val access = folder.webAccess.takeIf { it.owner.isNotBlank() && it.shareId.isNotBlank() }
            ?: throw IOException("百度未提供转存所需的分享编号，请重新打开分享后重试")
        val bdstoken = access.bdstoken
        val auth = session.copy(cookie = session.cookieForShare(access.verifiedCookie))
        val result = web(auth, "/share/transfer", "shareid" to access.shareId, "from" to access.owner, "bdstoken" to bdstoken,
            referer = link.url.toString(), body = form("fsidlist" to JSONArray(ids).toString(), "path" to target))
        checkShareOperationItems(result)
        if ((result.optJSONObject("extra")?.optJSONArray("list")?.length() ?: 0) > 0) return
        val task = shareTransferTaskId(result) ?: return
        awaitShareOperation("分享转存") {
            web(auth, "/share/taskquery", "taskid" to task, "shareid" to access.shareId,
                "from" to access.owner, "bdstoken" to bdstoken, referer = link.url.toString())
        }
    }

    private fun checkShareOperationItems(result: JSONObject) {
        for (items in listOf(result.optJSONArray("info"), result.optJSONArray("list"), result.optJSONObject("extra")?.optJSONArray("list"))) {
            jsonObjects(items).forEach { it.checked() }
        }
    }

    private suspend fun awaitShareOperation(operation: String, query: suspend () -> JSONObject) {
        repeat(30) {
            delay(1500)
            val status = query()
            checkShareOperationItems(status)
            val taskError = status.optString("task_errno")
            if (taskError.isNotBlank() && taskError != "0" && taskError != "null") {
                throw DriveError(taskError, "${operation}失败（$taskError）")
            }
            when (status.optString("status")) {
                "success" -> return
                "failed", "fail" -> throw IOException("${operation}失败")
            }
        }
        throw IOException("百度网盘仍在处理${operation}，请稍后刷新目标文件夹")
    }

    private suspend fun verifyWebShare(session: DriveSession, link: ShareLink, bdstoken: String): String {
        val code = link.code
        if (code.isBlank()) return ""
        var cookies = emptyList<Cookie>()
        val reply = json(pan.endpoint("/share/verify", "app_id" to WEB_APP, "channel" to "chunlei",
            "web" to "1", "clienttype" to "0", "surl" to link.shortCode,
            "t" to System.currentTimeMillis().toString(), "bdstoken" to bdstoken),
            form("pwd" to code, "vcode" to "", "vcode_str" to ""),
            cookie = session.cookie, referer = pan.endpoint("/share/init", "surl" to link.shortCode).toString(),
            onCookies = { cookies = it })
        return verifiedShareCookie(cookies, reply.optString("randsk"))
            ?: throw IOException("百度未下发分享会话，请重新打开分享后重试")
    }
}
