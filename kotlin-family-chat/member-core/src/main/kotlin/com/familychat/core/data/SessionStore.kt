package com.familychat.core.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.familychat.core.security.AuthSecurity
import com.familychat.shared.HearthProtocol
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.dataStore by preferencesDataStore(name = "hearth_member_session")

private object LocalKeystoreBox {
    private const val KEY_ALIAS = "hearth_member_session_aes_key"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val PREFIX = "ENC1:"

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun resetAndGenerateKey(): SecretKey {
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(KEY_ALIAS)) {
                ks.deleteEntry(KEY_ALIAS)
            }
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return runCatching {
            val key = try {
                getOrCreateKey()
            } catch (_: KeyPermanentlyInvalidatedException) {
                resetAndGenerateKey()
            }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            try {
                cipher.init(Cipher.ENCRYPT_MODE, key)
            } catch (_: KeyPermanentlyInvalidatedException) {
                cipher.init(Cipher.ENCRYPT_MODE, resetAndGenerateKey())
            }
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(1 + iv.size + encrypted.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
            PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrElse { err ->
            throw IllegalStateException("本机安全密钥库不可用，拒绝明文保存会话凭证", err)
        }
    }

    fun decrypt(stored: String?): String {
        if (stored.isNullOrEmpty()) return ""
        if (!stored.startsWith(PREFIX)) return stored
        return runCatching {
            val raw = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            val ivLen = raw[0].toInt() and 0xFF
            val iv = raw.copyOfRange(1, 1 + ivLen)
            val ciphertext = raw.copyOfRange(1 + ivLen, raw.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        }.getOrElse { "" }
    }
}

@Serializable
data class SavedFamilyAccount(
    val accountKey: String,
    val serverUrl: String = "",
    val fallbackDomains: List<String> = emptyList(),
    val tsnetTarget: String = "",
    val tsnetProfileId: String = "",
    val tsnetHostname: String = "",
    val tsnetControlUrl: String = "",
    val isLocalHost: Boolean = false,
    val expectedFamilyId: String = "",
    val familyName: String = "",
    val authorizedAccount: String = "",
    val familyPassphrase: String = "",
    val token: String = "",
    val userId: String = "",
    val displayName: String = "",
    val phone: String = "",
    val roleLabel: String = "",
    val isAdmin: Boolean = false,
    val lastActiveAt: Long = 0L
)

data class SavedSession(
    val serverUrl: String = "",
    val fallbackDomains: List<String> = emptyList(),
    val tsnetTarget: String = "",
    val tsnetProfileId: String = "",
    val tsnetHostname: String = "",
    val tsnetControlUrl: String = "",
    val isLocalHost: Boolean = false,
    val expectedFamilyId: String = "",
    val authorizedAccount: String = "",
    val familyPassphrase: String = "",
    val token: String = "",
    val userId: String = "",
    val displayName: String = "",
    val phone: String = "",
    val roleLabel: String = "",
    val isAdmin: Boolean = false,
    val activeAccountKey: String = "",
    val accounts: List<SavedFamilyAccount> = emptyList(),
    val hasAppLock: Boolean = false,
    val appLocked: Boolean = false,
    val memoryOnlyChat: Boolean = false,
    val localAutoCleanMinutes: Int = 0,
    val preferredNickname: String = ""
)

class SessionStore(private val context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val keyServerUrl = stringPreferencesKey("server_url")
    private val keyFallbackDomains = stringPreferencesKey("fallback_domains_vault")
    private val keyTsnetTarget = stringPreferencesKey("tsnet_target")
    private val keyTsnetProfileId = stringPreferencesKey("tsnet_profile_id")
    private val keyTsnetHostname = stringPreferencesKey("tsnet_hostname")
    private val keyTsnetControlUrl = stringPreferencesKey("tsnet_control_url")
    private val keyIsLocalHost = booleanPreferencesKey("is_local_host")
    private val keyExpectedFamilyId = stringPreferencesKey("expected_family_id")
    private val keyAuthorizedAccount = stringPreferencesKey("authorized_account")
    private val keyPassphrase = stringPreferencesKey("family_passphrase")
    private val keyToken = stringPreferencesKey("auth_token")
    private val keyUserId = stringPreferencesKey("user_id")
    private val keyDisplayName = stringPreferencesKey("display_name")
    private val keyPhone = stringPreferencesKey("member_phone")
    private val keyRoleLabel = stringPreferencesKey("role_label")
    private val keyIsAdmin = stringPreferencesKey("member_is_admin")
    private val keyActiveAccountKey = stringPreferencesKey("active_account_key")
    private val keyAccountsVault = stringPreferencesKey("saved_accounts_vault")
    private val keyAppLockHash = stringPreferencesKey("app_lock_hash")
    private val keyAppLockSalt = stringPreferencesKey("app_lock_salt")
    private val keyAppLocked = stringPreferencesKey("app_locked")
    private val keyMemoryOnlyChat = booleanPreferencesKey("memory_only_chat")
    private val keyLocalAutoCleanMinutes = intPreferencesKey("local_auto_clean_minutes")
    private val keyPreferredNickname = stringPreferencesKey("preferred_nickname")

    val sessionFlow: Flow<SavedSession> = context.dataStore.data.map { prefs ->
        val rawVault = LocalKeystoreBox.decrypt(prefs[keyAccountsVault])
        val accounts = if (rawVault.isBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<SavedFamilyAccount>>(rawVault) }
                .getOrDefault(emptyList())
        }
        val activeKey = prefs[keyActiveAccountKey] ?: ""
        val serverUrl = prefs[keyServerUrl] ?: ""
        val rawFallbacks = LocalKeystoreBox.decrypt(prefs[keyFallbackDomains])
        val storedFallbacks = if (rawFallbacks.isBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<String>>(rawFallbacks) }.getOrDefault(emptyList())
        }
        val tsnetTarget = prefs[keyTsnetTarget] ?: ""
        val tsnetProfileId = prefs[keyTsnetProfileId] ?: ""
        val tsnetHostname = prefs[keyTsnetHostname] ?: ""
        val tsnetControlUrl = prefs[keyTsnetControlUrl] ?: ""
        val isLocalHost = prefs[keyIsLocalHost] ?: false
        val passphrase = LocalKeystoreBox.decrypt(prefs[keyPassphrase])
        val token = LocalKeystoreBox.decrypt(prefs[keyToken])
        val userId = prefs[keyUserId] ?: ""
        val displayName = prefs[keyDisplayName] ?: ""
        val phone = prefs[keyPhone] ?: ""
        val roleLabel = prefs[keyRoleLabel] ?: ""
        val storedIsAdmin = prefs[keyIsAdmin] == "true"
        val expectedFamilyId = prefs[keyExpectedFamilyId] ?: ""
        val authorizedAccount = prefs[keyAuthorizedAccount] ?: ""

        val resolvedAccounts = accounts.sortedByDescending { it.lastActiveAt }
        val activeEntry = resolvedAccounts.firstOrNull { it.accountKey == activeKey }
        val mergedFallbacks = HearthProtocol.mergeDomains(
            primary = serverUrl,
            extra = storedFallbacks + activeEntry?.fallbackDomains.orEmpty()
        )

        val hasAppLock = LocalKeystoreBox.decrypt(prefs[keyAppLockHash]).isNotBlank() &&
            LocalKeystoreBox.decrypt(prefs[keyAppLockSalt]).isNotBlank()
        val appLocked = hasAppLock && (prefs[keyAppLocked] != "false")
        val memoryOnlyChat = prefs[keyMemoryOnlyChat] ?: false
        val localAutoCleanMinutes = (prefs[keyLocalAutoCleanMinutes] ?: 0).coerceAtLeast(0)
        val preferredNickname = prefs[keyPreferredNickname] ?: ""

        SavedSession(
            serverUrl = serverUrl,
            fallbackDomains = mergedFallbacks,
            tsnetTarget = tsnetTarget,
            tsnetProfileId = tsnetProfileId.ifBlank { activeEntry?.tsnetProfileId.orEmpty() },
            tsnetHostname = tsnetHostname.ifBlank { activeEntry?.tsnetHostname.orEmpty() },
            tsnetControlUrl = tsnetControlUrl.ifBlank { activeEntry?.tsnetControlUrl.orEmpty() },
            isLocalHost = isLocalHost || (activeEntry?.isLocalHost == true) ||
                serverUrl.startsWith("http://127.0.0.1"),
            expectedFamilyId = expectedFamilyId,
            authorizedAccount = authorizedAccount,
            familyPassphrase = passphrase,
            token = token,
            userId = userId,
            displayName = displayName,
            phone = phone,
            roleLabel = roleLabel,
            isAdmin = storedIsAdmin,
            activeAccountKey = activeKey.ifBlank { resolvedAccounts.firstOrNull()?.accountKey.orEmpty() },
            accounts = resolvedAccounts,
            hasAppLock = hasAppLock,
            appLocked = appLocked,
            memoryOnlyChat = memoryOnlyChat,
            localAutoCleanMinutes = localAutoCleanMinutes,
            preferredNickname = preferredNickname
        )
    }

    fun buildAccountKey(endpoint: String, identity: String = "", familyId: String = ""): String {
        val normalizedFamily = familyId.trim().lowercase()
        val normalizedScope = normalizedFamily.ifBlank { endpoint.trim().removeSuffix("/").lowercase() }
        val normalizedId = identity.trim().lowercase().ifBlank { "pending" }
        return "$normalizedScope::$normalizedId"
    }

    private fun readVault(stored: String?): MutableList<SavedFamilyAccount> {
        val raw = LocalKeystoreBox.decrypt(stored)
        if (raw.isBlank()) return mutableListOf()
        return runCatching { json.decodeFromString<List<SavedFamilyAccount>>(raw).toMutableList() }
            .getOrElse { mutableListOf() }
    }

    private fun writeVault(accounts: List<SavedFamilyAccount>): String {
        return LocalKeystoreBox.encrypt(json.encodeToString(accounts))
    }

    private fun readFallbacks(stored: String?): List<String> {
        val raw = LocalKeystoreBox.decrypt(stored)
        if (raw.isBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
    }

    private fun writeFallbacks(domains: List<String>): String {
        return LocalKeystoreBox.encrypt(json.encodeToString(domains))
    }

    suspend fun saveConnection(
        serverUrl: String = "",
        fallbackDomains: List<String> = emptyList(),
        tsnetTarget: String = "",
        tsnetProfileId: String = "",
        tsnetHostname: String = "",
        tsnetControlUrl: String = "",
        isLocalHost: Boolean = false,
        passphrase: String = "",
        expectedFamilyId: String = "",
        familyName: String = "",
        authorizedAccount: String = ""
    ) {
        val normalizedUrl = serverUrl.trim().removeSuffix("/")
        val cleanTs = tsnetTarget.trim()
        val cleanProfileId = tsnetProfileId.trim()
        val cleanHostname = tsnetHostname.trim()
        val cleanControlUrl = tsnetControlUrl.trim()
        val cleanFamilyId = expectedFamilyId.trim()
        val keySeed = normalizedUrl.ifBlank { cleanTs }
        val resolvedLocalHost = isLocalHost || normalizedUrl.startsWith("http://127.0.0.1")
        context.dataStore.edit { prefs ->
            prefs[keyServerUrl] = normalizedUrl
            prefs[keyTsnetTarget] = cleanTs
            prefs[keyTsnetProfileId] = cleanProfileId
            prefs[keyTsnetHostname] = cleanHostname
            prefs[keyTsnetControlUrl] = cleanControlUrl
            prefs[keyIsLocalHost] = resolvedLocalHost
            if (passphrase.isNotBlank()) {
                prefs[keyPassphrase] = LocalKeystoreBox.encrypt(passphrase)
            }
            prefs[keyExpectedFamilyId] = cleanFamilyId
            if (authorizedAccount.isNotBlank()) {
                prefs[keyAuthorizedAccount] = authorizedAccount
            } else {
                prefs.remove(keyAuthorizedAccount)
            }

            prefs.remove(keyToken)
            prefs.remove(keyUserId)
            prefs.remove(keyDisplayName)
            prefs.remove(keyPhone)
            prefs.remove(keyRoleLabel)
            prefs.remove(keyIsAdmin)

            val vault = readVault(prefs[keyAccountsVault])
            val pendingKey = buildAccountKey(keySeed, "pending", cleanFamilyId)
            val existingSameServer = vault.firstOrNull {
                val sameFamily = cleanFamilyId.isNotBlank() &&
                    it.expectedFamilyId.equals(cleanFamilyId, ignoreCase = true)
                val curSeed = it.serverUrl.ifBlank { it.tsnetTarget }.trim().removeSuffix("/")
                val sameEndpoint = keySeed.isNotBlank() && curSeed.equals(keySeed, ignoreCase = true)
                (sameFamily || sameEndpoint) && it.token.isBlank()
            }
            val mergedDomains = HearthProtocol.mergeDomains(
                primary = normalizedUrl,
                extra = fallbackDomains + existingSameServer?.fallbackDomains.orEmpty()
            )
            prefs[keyFallbackDomains] = writeFallbacks(mergedDomains)

            val targetKey = existingSameServer?.accountKey ?: pendingKey
            val updatedEntry = SavedFamilyAccount(
                accountKey = targetKey,
                serverUrl = normalizedUrl,
                fallbackDomains = mergedDomains,
                tsnetTarget = cleanTs,
                tsnetProfileId = cleanProfileId.ifBlank { existingSameServer?.tsnetProfileId.orEmpty() },
                tsnetHostname = cleanHostname.ifBlank { existingSameServer?.tsnetHostname.orEmpty() },
                tsnetControlUrl = cleanControlUrl.ifBlank { existingSameServer?.tsnetControlUrl.orEmpty() },
                isLocalHost = resolvedLocalHost,
                expectedFamilyId = cleanFamilyId,
                familyName = familyName.ifBlank { cleanFamilyId },
                authorizedAccount = authorizedAccount,
                familyPassphrase = passphrase.ifBlank { existingSameServer?.familyPassphrase.orEmpty() },
                token = "",
                userId = "",
                displayName = "",
                roleLabel = "",
                isAdmin = false,
                lastActiveAt = System.currentTimeMillis()
            )
            vault.removeAll { it.accountKey == targetKey || it.accountKey == pendingKey }
            vault.add(0, updatedEntry)
            prefs[keyActiveAccountKey] = targetKey
            prefs[keyAccountsVault] = writeVault(vault)
        }
    }

    suspend fun saveAuth(
        token: String,
        userId: String,
        displayName: String,
        roleLabel: String,
        phone: String = "",
        isAdmin: Boolean = false,
        familyName: String = "",
        familyCipherKey: String = "",
        expectedFamilyId: String = "",
        tsnetTarget: String = "",
        tsnetProfileId: String = "",
        tsnetHostname: String = "",
        tsnetControlUrl: String = "",
        isLocalHost: Boolean? = null,
        fallbackDomains: List<String> = emptyList()
    ) {
        context.dataStore.edit { prefs ->
            prefs[keyToken] = LocalKeystoreBox.encrypt(token)
            prefs[keyUserId] = userId
            prefs[keyDisplayName] = displayName
            prefs[keyPhone] = phone
            prefs[keyRoleLabel] = roleLabel
            prefs[keyIsAdmin] = isAdmin.toString()
            if (familyCipherKey.isNotBlank()) {
                prefs[keyPassphrase] = LocalKeystoreBox.encrypt(familyCipherKey)
            }
            if (tsnetTarget.isNotBlank()) {
                prefs[keyTsnetTarget] = tsnetTarget.trim()
            }
            if (expectedFamilyId.isNotBlank()) {
                prefs[keyExpectedFamilyId] = expectedFamilyId.trim()
            }
            if (tsnetProfileId.isNotBlank()) {
                prefs[keyTsnetProfileId] = tsnetProfileId.trim()
            }
            if (tsnetHostname.isNotBlank()) {
                prefs[keyTsnetHostname] = tsnetHostname.trim()
            }
            if (tsnetControlUrl.isNotBlank()) {
                prefs[keyTsnetControlUrl] = tsnetControlUrl.trim()
            }

            val serverUrl = (prefs[keyServerUrl] ?: "").trim().removeSuffix("/")
            val tsTarget = tsnetTarget.trim().ifBlank { (prefs[keyTsnetTarget] ?: "").trim() }
            val resolvedLocalHost = isLocalHost ?: (
                (prefs[keyIsLocalHost] == true) || serverUrl.startsWith("http://127.0.0.1")
            )
            prefs[keyIsLocalHost] = resolvedLocalHost
            val keySeed = serverUrl.ifBlank { tsTarget }.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
            val vault = readVault(prefs[keyAccountsVault])
            val previousActiveKey = prefs[keyActiveAccountKey] ?: ""
            val resolvedFamilyId = expectedFamilyId.trim().ifBlank {
                prefs[keyExpectedFamilyId] ?: ""
            }
            val pendingKey = buildAccountKey(keySeed, "pending", resolvedFamilyId)
            val finalKey = buildAccountKey(keySeed, userId.ifBlank { displayName }, resolvedFamilyId)
            val baseEntry = vault.firstOrNull {
                it.accountKey == finalKey ||
                    it.accountKey == pendingKey ||
                    (resolvedFamilyId.isNotBlank() && it.expectedFamilyId.equals(resolvedFamilyId, ignoreCase = true)) ||
                    (previousActiveKey.isNotBlank() && it.accountKey == previousActiveKey && it.token.isBlank())
            }
            val finalFamilyId = resolvedFamilyId.ifBlank { baseEntry?.expectedFamilyId.orEmpty() }
            val resolvedCipherKey = familyCipherKey.ifBlank {
                LocalKeystoreBox.decrypt(prefs[keyPassphrase]).ifBlank {
                    baseEntry?.familyPassphrase.orEmpty()
                }
            }
            val resolvedProfileId = tsnetProfileId.trim().ifBlank {
                (prefs[keyTsnetProfileId] ?: "").trim().ifBlank { baseEntry?.tsnetProfileId.orEmpty() }
            }
            val resolvedHostname = tsnetHostname.trim().ifBlank {
                (prefs[keyTsnetHostname] ?: "").trim().ifBlank { baseEntry?.tsnetHostname.orEmpty() }
            }
            val resolvedControlUrl = tsnetControlUrl.trim().ifBlank {
                (prefs[keyTsnetControlUrl] ?: "").trim().ifBlank { baseEntry?.tsnetControlUrl.orEmpty() }
            }
            val existingDomains = readFallbacks(prefs[keyFallbackDomains])
            val mergedDomains = HearthProtocol.mergeDomains(
                primary = serverUrl,
                extra = fallbackDomains + existingDomains + baseEntry?.fallbackDomains.orEmpty()
            )
            prefs[keyFallbackDomains] = writeFallbacks(mergedDomains)

            val resolvedEntry = SavedFamilyAccount(
                accountKey = finalKey,
                serverUrl = serverUrl,
                fallbackDomains = mergedDomains,
                tsnetTarget = tsTarget,
                tsnetProfileId = resolvedProfileId,
                tsnetHostname = resolvedHostname,
                tsnetControlUrl = resolvedControlUrl,
                isLocalHost = resolvedLocalHost,
                expectedFamilyId = finalFamilyId,
                familyName = familyName.ifBlank { baseEntry?.familyName.orEmpty() },
                authorizedAccount = prefs[keyAuthorizedAccount] ?: baseEntry?.authorizedAccount.orEmpty(),
                familyPassphrase = resolvedCipherKey,
                token = token,
                userId = userId,
                displayName = displayName,
                phone = phone,
                roleLabel = roleLabel,
                isAdmin = isAdmin,
                lastActiveAt = System.currentTimeMillis()
            )
            vault.removeAll {
                it.accountKey == finalKey ||
                    it.accountKey == pendingKey ||
                    (finalFamilyId.isNotBlank() && it.expectedFamilyId.equals(finalFamilyId, ignoreCase = true)) ||
                    (previousActiveKey.isNotBlank() && it.accountKey == previousActiveKey && it.token.isBlank())
            }
            vault.add(0, resolvedEntry)
            prefs[keyActiveAccountKey] = finalKey
            prefs[keyAccountsVault] = writeVault(vault)
        }
    }

    suspend fun saveFallbackDomains(
        primaryDomain: String = "",
        domains: List<String>,
        replaceAll: Boolean = false
    ) {
        context.dataStore.edit { prefs ->
            val currentUrl = (prefs[keyServerUrl] ?: "").trim().removeSuffix("/")
            val existing = if (replaceAll) emptyList() else readFallbacks(prefs[keyFallbackDomains])
            val merged = HearthProtocol.mergeDomains(
                primary = primaryDomain.ifBlank { currentUrl },
                extra = domains + existing
            )
            prefs[keyFallbackDomains] = writeFallbacks(merged)

            val activeKey = prefs[keyActiveAccountKey] ?: ""
            if (activeKey.isNotBlank()) {
                val vault = readVault(prefs[keyAccountsVault])
                val idx = vault.indexOfFirst { it.accountKey == activeKey }
                if (idx >= 0) {
                    vault[idx] = vault[idx].copy(fallbackDomains = merged)
                    prefs[keyAccountsVault] = writeVault(vault)
                }
            }
        }
    }

    suspend fun promoteFallbackDomain(targetDomain: String) {
        val normalized = HearthProtocol.resolveHttpsUrl(targetDomain)
        if (normalized.isBlank()) return
        context.dataStore.edit { prefs ->
            val oldUrl = (prefs[keyServerUrl] ?: "").trim().removeSuffix("/")
            val existing = readFallbacks(prefs[keyFallbackDomains])
            val merged = HearthProtocol.mergeDomains(
                primary = normalized,
                extra = listOfNotNull(oldUrl.takeIf { it.isNotBlank() }) + existing
            )
            prefs[keyServerUrl] = normalized
            prefs[keyFallbackDomains] = writeFallbacks(merged)

            val activeKey = prefs[keyActiveAccountKey] ?: ""
            if (activeKey.isNotBlank()) {
                val vault = readVault(prefs[keyAccountsVault])
                val idx = vault.indexOfFirst { it.accountKey == activeKey }
                if (idx >= 0) {
                    vault[idx] = vault[idx].copy(
                        serverUrl = normalized,
                        fallbackDomains = merged,
                        lastActiveAt = System.currentTimeMillis()
                    )
                    prefs[keyAccountsVault] = writeVault(vault)
                }
            }
        }
    }

    suspend fun switchToAccount(accountKey: String): SavedFamilyAccount? {
        var selected: SavedFamilyAccount? = null
        context.dataStore.edit { prefs ->
            val vault = readVault(prefs[keyAccountsVault])
            val idx = vault.indexOfFirst { it.accountKey == accountKey }
            if (idx >= 0) {
                val target = vault[idx].copy(lastActiveAt = System.currentTimeMillis())
                vault[idx] = target
                selected = target

                prefs[keyActiveAccountKey] = target.accountKey
                prefs[keyServerUrl] = target.serverUrl
                prefs[keyFallbackDomains] = writeFallbacks(
                    HearthProtocol.mergeDomains(target.serverUrl, target.fallbackDomains)
                )
                prefs[keyTsnetTarget] = target.tsnetTarget
                prefs[keyTsnetProfileId] = target.tsnetProfileId
                prefs[keyTsnetHostname] = target.tsnetHostname
                prefs[keyTsnetControlUrl] = target.tsnetControlUrl
                prefs[keyIsLocalHost] = target.isLocalHost || target.serverUrl.startsWith("http://127.0.0.1")
                prefs[keyExpectedFamilyId] = target.expectedFamilyId
                prefs[keyPassphrase] = LocalKeystoreBox.encrypt(target.familyPassphrase)
                if (target.authorizedAccount.isNotBlank()) {
                    prefs[keyAuthorizedAccount] = target.authorizedAccount
                } else {
                    prefs.remove(keyAuthorizedAccount)
                }
                if (target.token.isNotBlank()) {
                    prefs[keyToken] = LocalKeystoreBox.encrypt(target.token)
                    prefs[keyUserId] = target.userId
                    prefs[keyDisplayName] = target.displayName
                    prefs[keyPhone] = target.phone
                    prefs[keyRoleLabel] = target.roleLabel
                    prefs[keyIsAdmin] = target.isAdmin.toString()
                } else {
                    prefs.remove(keyToken)
                    prefs.remove(keyUserId)
                    prefs.remove(keyDisplayName)
                    prefs.remove(keyPhone)
                    prefs.remove(keyRoleLabel)
                    prefs.remove(keyIsAdmin)
                }
                prefs[keyAccountsVault] = writeVault(vault)
            }
        }
        return selected
    }

    suspend fun setAppLockPin(pin: String) {
        val salt = AuthSecurity.generateSalt()
        val hash = AuthSecurity.hashPin(pin, salt)
        context.dataStore.edit { prefs ->
            prefs[keyAppLockSalt] = LocalKeystoreBox.encrypt(salt)
            prefs[keyAppLockHash] = LocalKeystoreBox.encrypt(hash)
            prefs[keyAppLocked] = "false"
        }
    }

    suspend fun verifyAndUnlockAppLock(pin: String): Boolean {
        var verified = false
        context.dataStore.edit { prefs ->
            val salt = LocalKeystoreBox.decrypt(prefs[keyAppLockSalt])
            val hash = LocalKeystoreBox.decrypt(prefs[keyAppLockHash])
            if (salt.isNotBlank() && hash.isNotBlank() && AuthSecurity.verifyPin(pin, salt, hash)) {
                prefs[keyAppLocked] = "false"
                verified = true
            }
        }
        return verified
    }

    suspend fun lockApp() {
        context.dataStore.edit { prefs ->
            val hash = LocalKeystoreBox.decrypt(prefs[keyAppLockHash])
            if (hash.isNotBlank()) {
                prefs[keyAppLocked] = "true"
            }
        }
    }

    suspend fun clearAppLock() {
        context.dataStore.edit { prefs ->
            prefs.remove(keyAppLockSalt)
            prefs.remove(keyAppLockHash)
            prefs.remove(keyAppLocked)
        }
    }

    suspend fun setMemoryOnlyChat(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[keyMemoryOnlyChat] = enabled
        }
    }

    suspend fun setLocalAutoCleanMinutes(minutes: Int) {
        context.dataStore.edit { prefs ->
            prefs[keyLocalAutoCleanMinutes] = minutes.coerceAtLeast(0)
        }
    }

    suspend fun setPreferredNickname(nickname: String) {
        context.dataStore.edit { prefs ->
            prefs[keyPreferredNickname] = nickname.trim()
        }
    }

    suspend fun updateCurrentDisplayName(displayName: String) {
        val clean = displayName.trim()
        if (clean.isBlank()) return
        context.dataStore.edit { prefs ->
            prefs[keyDisplayName] = clean
            prefs[keyPreferredNickname] = clean
            val activeKey = prefs[keyActiveAccountKey] ?: ""
            if (activeKey.isNotBlank()) {
                val vault = readVault(prefs[keyAccountsVault])
                val idx = vault.indexOfFirst { it.accountKey == activeKey }
                if (idx >= 0) {
                    vault[idx] = vault[idx].copy(displayName = clean)
                    prefs[keyAccountsVault] = writeVault(vault)
                }
            }
        }
    }

    suspend fun clearAuth() {
        context.dataStore.edit { prefs ->
            val activeKey = prefs[keyActiveAccountKey] ?: ""
            prefs.remove(keyToken)
            val hash = LocalKeystoreBox.decrypt(prefs[keyAppLockHash])
            if (hash.isNotBlank()) {
                prefs[keyAppLocked] = "false"
            }
            if (activeKey.isNotBlank()) {
                val vault = readVault(prefs[keyAccountsVault])
                val idx = vault.indexOfFirst { it.accountKey == activeKey }
                if (idx >= 0) {
                    vault[idx] = vault[idx].copy(token = "")
                    prefs[keyAccountsVault] = writeVault(vault)
                }
            }
        }
    }
}
