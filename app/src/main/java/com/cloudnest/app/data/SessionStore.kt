package com.cloudnest.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.StringRes
import com.cloudnest.app.R
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal enum class AccountLoginMethod(@get:StringRes val label: Int) {
    Password(R.string.account_login_password),
    Cookie(R.string.account_login_cookie);

    companion object {
        fun fromStored(name: String?): AccountLoginMethod =
            entries.firstOrNull { it.name == name } ?: Cookie
    }
}

internal data class SavedAccount(
    val session: DriveSession,
    val profile: DriveProfile? = null,
    val loginMethod: AccountLoginMethod = AccountLoginMethod.Cookie,
)

class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("cloudnest_secrets", Context.MODE_PRIVATE)
    private val alias = "cloudnest_session_aes"

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }

    private fun get(name: String): JSONObject? {
        val saved = prefs.getString(name, null) ?: return null
        return runCatching {
            val (iv, data) = saved.split(':', limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            cipher.updateAAD(name.toByteArray())
            JSONObject(cipher.doFinal(data).decodeToString())
        }.getOrNull()
    }

    private fun put(name: String, data: JSONObject, vararg remove: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        cipher.updateAAD(name.toByteArray())
        val encrypted = listOf(cipher.iv, cipher.doFinal(data.toString().toByteArray()))
            .joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }
        val editor = prefs.edit().putString(name, encrypted)
        remove.forEach { editor.remove(it) }
        check(editor.commit()) { "无法保存登录信息" }
    }

    private fun readSession(data: JSONObject): DriveSession? {
        val cookie = data.optString("cookie").ifBlank { data.optString("shareCookie") }
            .takeIf(String::isNotBlank) ?: return null
        val id = data.optString("id").takeIf(String::isNotBlank) ?: return null
        return DriveSession(id, cookie)
    }

    private fun savedEntries(): List<JSONObject> {
        if (!prefs.contains("accounts")) {
            return get("session")?.let { listOf(JSONObject().put("session", it)) }.orEmpty()
        }
        return jsonObjects(checkNotNull(get("accounts")) { "无法读取已保存的登录信息" }.optJSONArray("entries"))
    }

    // The first usable entry is the active account. Keep only supported session fields.
    private fun readAccounts(): List<SavedAccount> {
        val hadAccounts = prefs.contains("accounts")
        val entries = savedEntries()
        val accounts = entries.mapNotNull { entry ->
            val data = entry.optJSONObject("session") ?: return@mapNotNull null
            val session = readSession(data) ?: return@mapNotNull null
            val profile = entry.optJSONObject("profile")?.let {
                DriveProfile(it.optLong("id"), it.getString("name"), it.optString("avatar").ifBlank { null },
                    it.optString("vip").toIntOrNull(), it.optString("vip_level").toIntOrNull())
            }
            val method = if (data.optString("cookie").isBlank()) AccountLoginMethod.Cookie
                else AccountLoginMethod.fromStored(entry.optString("loginMethod"))
            SavedAccount(session, profile, method)
        }

        val cleanupNeeded = !hadAccounts || prefs.contains("authorization_config") ||
            entries.size != accounts.size || entries.zip(accounts).any { (entry, account) ->
                val data = entry.optJSONObject("session")
                data == null || data.keys().asSequence().toSet() != setOf("id", "cookie") ||
                    data.optString("cookie") != account.session.cookie ||
                    entry.optString("loginMethod") != account.loginMethod.name
            }
        if (cleanupNeeded) writeAccounts(accounts)
        return accounts
    }

    private fun writeAccounts(accounts: List<SavedAccount>) {
        val entries = accounts.map { entry ->
            val json = JSONObject()
                .put("session", JSONObject().put("id", entry.session.id).put("cookie", entry.session.cookie))
                .put("loginMethod", entry.loginMethod.name)
            entry.profile?.let {
                json.put("profile", JSONObject().put("id", it.id).put("name", it.name)
                    .put("avatar", it.avatar).put("vip", it.vip).put("vip_level", it.vipLevel))
            }
            json
        }
        put("accounts", JSONObject().put("entries", JSONArray(entries)), "session", "authorization_config")
    }

    @Synchronized
    internal fun accounts(): List<SavedAccount> = readAccounts()

    @Synchronized
    internal fun session(id: String): DriveSession? = readAccounts().firstOrNull { it.session.id == id }?.session

    @Synchronized
    internal fun addAccount(session: DriveSession, profile: DriveProfile, loginMethod: AccountLoginMethod): List<SavedAccount> {
        val accounts = readAccounts()
        val previous = accounts.firstOrNull { profile.id > 0 && it.profile?.id == profile.id }
        val updated = previous?.session?.id?.let { session.copy(id = it) } ?: session
        return (listOf(SavedAccount(updated, profile.retainingVipLevel(previous?.profile), loginMethod)) +
            accounts.filterNot { it.session.id == updated.id })
            .also(::writeAccounts)
    }

    @Synchronized
    internal fun selectAccount(id: String): List<SavedAccount> {
        val accounts = readAccounts()
        val selected = accounts.firstOrNull { it.session.id == id } ?: error("找不到此账号")
        return (listOf(selected) + accounts.filterNot { it.session.id == id }).also(::writeAccounts)
    }

    @Synchronized
    internal fun removeAccount(id: String): List<SavedAccount> =
        readAccounts().filterNot { it.session.id == id }.also(::writeAccounts)

    @Synchronized
    internal fun updateProfile(id: String, profile: DriveProfile): List<SavedAccount> {
        val accounts = readAccounts()
        val account = accounts.firstOrNull { it.session.id == id } ?: return accounts
        val updated = profile.retainingVipLevel(account.profile)
        if (updated == account.profile) return accounts
        return accounts.map { if (it.session.id == id) it.copy(profile = updated) else it }.also(::writeAccounts)
    }

    @Synchronized
    internal fun incomingShareHistory(account: String): IncomingShareHistory {
        val data = get("incoming-shares:$account")
        val hidden = data?.optJSONObject("hiddenOpened")
        return IncomingShareHistory(
            jsonObjects(data?.optJSONArray("opened")).mapNotNull(OpenedShare::read),
            jsonObjects(data?.optJSONArray("transfers")).mapNotNull(ShareTransferRecord::read),
            hidden?.keys()?.asSequence()?.associateWith { hidden.optLong(it) }.orEmpty(),
        )
    }

    @Synchronized
    internal fun addOpenedShare(account: String, share: OpenedShare) {
        val history = incomingShareHistory(account)
        val previous = history.opened.firstOrNull { it.link.shortCode == share.link.shortCode }
        val entry = if (previous != null && share.status == OpenedShareStatus.Expired) share.copy(name = previous.name) else share
        val remaining = history.opened.filterNot { it.link.shortCode == share.link.shortCode }
        val opened = (listOf(entry) + remaining).take(50)
        val hidden = opened.mapNotNull { current ->
            val code = current.link.shortCode
            history.hiddenOpened[code]?.takeIf { it >= current.time }?.let { code to it }
        }.toMap()
        writeIncomingShareHistory(account, history.copy(opened = opened, hiddenOpened = hidden))
    }

    @Synchronized
    internal fun addShareTransfer(account: String, record: ShareTransferRecord) {
        val history = incomingShareHistory(account)
        writeIncomingShareHistory(account, history.copy(transfers = (listOf(record) + history.transfers).take(200)))
    }

    @Synchronized
    internal fun updateOpenedShareExpiry(account: String, link: ShareLink, expiresAt: Long): Boolean {
        val history = incomingShareHistory(account)
        val previous = history.opened.find { it.link.shortCode == link.shortCode && it.link.code == link.code &&
            it.status == OpenedShareStatus.Available } ?: return false
        if (previous.expiresAt == expiresAt) return false
        writeIncomingShareHistory(account, history.copy(opened = history.opened.map {
            if (it == previous) previous.copy(expiresAt = expiresAt) else it
        }))
        return true
    }

    @Synchronized
    internal fun clearOpenedShares(account: String) {
        val history = incomingShareHistory(account)
        writeIncomingShareHistory(account, history.copy(opened = history.opened.map { it.copy(recent = false) }))
    }

    @Synchronized
    internal fun deleteTransferHistory(account: String, items: List<TransferHistoryItem>) {
        writeIncomingShareHistory(account, incomingShareHistory(account).removing(items))
    }

    private fun writeIncomingShareHistory(account: String, history: IncomingShareHistory) {
        put("incoming-shares:$account", JSONObject().put("opened", JSONArray(history.opened.map(OpenedShare::json)))
            .put("transfers", JSONArray(history.transfers.map(ShareTransferRecord::json)))
            .put("hiddenOpened", JSONObject(history.hiddenOpened)))
    }

    private fun shareHistory(account: String): ShareHistory {
        val saved = get("shares:$account")
        val removed = saved?.optJSONArray("removed")?.let { values ->
            (0 until values.length()).mapTo(mutableSetOf(), values::optString)
        } ?: mutableSetOf()
        val records = jsonObjects(saved?.optJSONArray("records")).mapNotNull { json ->
            val entry = runCatching { ShareRecord.local(json) }.getOrNull() ?: return@mapNotNull null
            if (json.optBoolean("cancelled")) {
                removed += entry.keys
                null
            } else entry
        }
        return ShareHistory(records, removed)
    }

    private fun writeShareHistory(account: String, history: ShareHistory) {
        put("shares:$account", JSONObject().put("records", JSONArray(history.records.map(ShareRecord::json)))
            .put("removed", JSONArray(history.removed.toList())))
    }

    @Synchronized
    internal fun shares(accounts: List<String>): ShareHistory {
        val histories = accounts.map(::shareHistory)
        return ShareHistory(histories.flatMap(ShareHistory::records), histories.flatMap(ShareHistory::removed).toSet())
    }

    @Synchronized
    internal fun addShare(account: String, record: ShareRecord) {
        val history = shareHistory(account)
        writeShareHistory(account, history.copy(records = listOf(record) + history.records))
    }

    @Synchronized
    internal fun cancelShares(accounts: List<String>, revoked: List<ShareRecord>) {
        val keys = revoked.flatMap(ShareRecord::keys).toSet()
        accounts.forEach { account ->
            val history = shareHistory(account)
            val removed = history.removed + keys
            val remaining = history.records.filter { entry -> entry.keys.none { it in keys } }
            writeShareHistory(account, ShareHistory(remaining, removed))
        }
    }
}
