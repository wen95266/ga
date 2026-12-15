package com.familychat.core.network

import com.familychat.core.data.MemberEntity
import com.familychat.core.security.AuthSecurity
import com.familychat.shared.AuthResponse
import com.familychat.shared.ChangePinRequest
import com.familychat.shared.ErrorResponse
import com.familychat.shared.HearthProtocol
import com.familychat.shared.LoginRequest
import com.familychat.shared.PasscodeAuthRequest
import com.familychat.shared.TsnetJoinRequest
import com.familychat.shared.UpdateProfileRequest
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import java.util.UUID

internal fun Route.registerHearthAuthRoutes(engine: KtorChatEngine) {
    val db = engine.db

    // Apple iOS Safari & desktop Web Portal entry point
    get("/") {
        call.respondText(WebPortalAssets.INDEX_HTML, ContentType.Text.Html)
    }

    get("/api/health") {
        val configDao = db.configDao()
        val familyId = configDao.getValue(KtorChatEngine.KEY_FAMILY_ID) ?: ""
        val paired = configDao.getValue(KtorChatEngine.KEY_PAIRED) == "true"
        call.respond(
            mapOf(
                "ok" to "true",
                "paired" to paired.toString(),
                "familyId" to familyId,
                "tsnetAddress" to engine.tsnetAddressProvider()
            )
        )
    }

    get("/api/v1/info") {
        call.respond(engine.buildServerInfoDto())
    }

    post("/api/v1/auth/tsnet-join") {
        if (!isDirectTsnetBridge(call)) {
            call.respond(
                HttpStatusCode.Forbidden,
                ErrorResponse("此免口令入网接口仅限 tsnet 家庭专线直连调用，公网隧道访客请使用 16 位口令码")
            )
            return@post
        }

        val req = call.receive<TsnetJoinRequest>()
        val cleanKey = req.tsnetAuthKey.trim()
        val trimmedName = req.displayName.trim()
        val clientIp = resolveClientIp(call)
        val identity = "tsnet:${trimmedName.ifBlank { "unknown" }}"
        if (engine.authRateLimiter.isBlocked(clientIp, identity)) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("尝试过于频繁，请 5 分钟后再试"))
            return@post
        }
        if (!cleanKey.startsWith("tskey-auth-", ignoreCase = true) || cleanKey.length !in 12..256) {
            engine.authRateLimiter.recordFailure(clientIp, identity)
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("请提供管理端签发的一次性 tsnet 授权码 (tskey-auth-)"))
            return@post
        }

        val configDao = db.configDao()
        val isPaired = configDao.getValue(KtorChatEngine.KEY_PAIRED) == "true"
        val boundFamilyId = configDao.getValue(KtorChatEngine.KEY_FAMILY_ID) ?: ""
        if (!isPaired || boundFamilyId.isBlank()) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("当前管理端尚未初始化家庭空间"))
            return@post
        }
        if (req.expectedFamilyId.isNotBlank() &&
            !req.expectedFamilyId.equals(boundFamilyId, ignoreCase = true)
        ) {
            call.respond(
                HttpStatusCode.Forbidden,
                ErrorResponse("家庭编号不匹配（当前节点归属 $boundFamilyId），已阻止串连")
            )
            return@post
        }

        val authorizedAdmin = configDao.getValue(KtorChatEngine.KEY_AUTHORIZED_ADMIN) ?: ""
        val normalizedAdmin = HearthProtocol.normalizePhone(authorizedAdmin)
        val tsKeyTag = "tsnet:${sha256Hex(cleanKey).take(24)}"
        val familyCipherKey = engine.ensureFamilyCipherKey()
        val secret = engine.ensureServerSecret()

        val existingByKey = db.memberDao().findByPhone(tsKeyTag)
        if (existingByKey != null) {
            engine.authRateLimiter.clear(clientIp, identity)
            val token = AuthSecurity.issueToken(
                memberId = existingByKey.id,
                displayName = existingByKey.displayName,
                serverSecret = secret,
                tokenVersion = existingByKey.tokenVersion
            )
            call.respond(
                AuthResponse(
                    token = token,
                    user = existingByKey.copy(isAdmin = false).toDto(online = engine.connections.containsKey(existingByKey.id)),
                    familyId = boundFamilyId,
                    familyCipherKey = familyCipherKey
                )
            )
            return@post
        }

        val registrationLocked = configDao.getValue(KtorChatEngine.KEY_REGISTRATION_LOCKED) == "true"
        if (registrationLocked) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("管理员已锁定新成员名额，暂不允许新成员加入"))
            return@post
        }
        if (trimmedName.length < 2) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("请设置至少 2 个字的聊天昵称，让家人知道是谁"))
            return@post
        }
        if (trimmedName.equals(authorizedAdmin, ignoreCase = true) ||
            (normalizedAdmin.isNotBlank() && trimmedName.equals(normalizedAdmin, ignoreCase = true))
        ) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("不能使用管理员账号作为昵称，请设置个人昵称"))
            return@post
        }
        if (db.memberDao().count() >= HearthProtocol.MAX_FAMILY_SLOTS) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("已达 ${HearthProtocol.MAX_FAMILY_SLOTS} 个家庭名额上限"))
            return@post
        }

        engine.authRateLimiter.clear(clientIp, identity)
        val member = MemberEntity(
            id = UUID.randomUUID().toString(),
            displayName = trimmedName,
            roleLabel = req.roleLabel.trim().take(20).ifBlank { "成员" },
            pinHash = "",
            salt = "",
            createdAt = System.currentTimeMillis(),
            isAdmin = false,
            tokenVersion = 1,
            phone = tsKeyTag
        )
        db.memberDao().insert(member)
        engine.broadcastPresence()

        val token = AuthSecurity.issueToken(
            memberId = member.id,
            displayName = member.displayName,
            serverSecret = secret,
            tokenVersion = member.tokenVersion
        )
        call.respond(
            AuthResponse(
                token = token,
                user = member.toDto(online = false),
                familyId = boundFamilyId,
                familyCipherKey = familyCipherKey
            )
        )
    }

    post("/api/v1/auth/passcode-login") {
        val req = call.receive<PasscodeAuthRequest>()
        val cleanPhone = HearthProtocol.normalizePhone(req.phone)
        val cleanPasscode = HearthProtocol.normalizePasscode(req.passcode)
        val trimmedName = req.displayName.trim()
        val clientIp = resolveClientIp(call)
        val identity = cleanPhone.ifBlank { trimmedName }
        if (engine.authRateLimiter.isBlocked(clientIp, identity)) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("尝试过于频繁，请 5 分钟后再试"))
            return@post
        }

        val configDao = db.configDao()
        val isPaired = configDao.getValue(KtorChatEngine.KEY_PAIRED) == "true"
        val boundFamilyId = configDao.getValue(KtorChatEngine.KEY_FAMILY_ID) ?: ""
        if (!isPaired || boundFamilyId.isBlank()) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("当前节点尚未激活家庭空间，请先完成基础配置"))
            return@post
        }
        if (req.expectedFamilyId.isNotBlank() &&
            !req.expectedFamilyId.equals(boundFamilyId, ignoreCase = true)
        ) {
            call.respond(
                HttpStatusCode.Forbidden,
                ErrorResponse("家庭编号不匹配（当前节点归属 $boundFamilyId），已阻止串连")
            )
            return@post
        }

        val cleanPassword = req.password
        if (cleanPhone.length < 3 || cleanPasscode.isBlank()) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("请输入授权手机号（至少 3 位）与 16 位口令码"))
            return@post
        }
        if (cleanPassword.isNotBlank() && cleanPassword.length < 4) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("若设置登录密码，至少需要 4 位"))
            return@post
        }

        val authorizedAdmin = configDao.getValue(KtorChatEngine.KEY_AUTHORIZED_ADMIN) ?: ""
        val normalizedAdmin = HearthProtocol.normalizePhone(authorizedAdmin)
        val isAdminAttempt = normalizedAdmin.isNotBlank() &&
            cleanPhone.equals(normalizedAdmin, ignoreCase = true)

        val familyCipherKey = engine.ensureFamilyCipherKey()
        val secret = engine.ensureServerSecret()

        if (isAdminAttempt) {
            val adminPasscodeSalt = configDao.getValue(KtorChatEngine.KEY_ADMIN_PASSCODE_SALT).orEmpty()
            val adminPasscodeHash = configDao.getValue(KtorChatEngine.KEY_ADMIN_PASSCODE_HASH).orEmpty()
            if (adminPasscodeSalt.isBlank() ||
                adminPasscodeHash.isBlank() ||
                !AuthSecurity.verifyPin(cleanPasscode, adminPasscodeSalt, adminPasscodeHash)
            ) {
                engine.authRateLimiter.recordFailure(clientIp, identity)
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("管理员 16 位口令码校验失败"))
                return@post
            }

            val existingAdmin = db.memberDao().findByPhone(cleanPhone) ?: db.memberDao().findAdmin()
            val adminMember = if (existingAdmin != null) {
                if (cleanPassword.isNotBlank() &&
                    existingAdmin.salt.isNotBlank() &&
                    !AuthSecurity.verifyPin(cleanPassword, existingAdmin.salt, existingAdmin.pinHash)
                ) {
                    engine.authRateLimiter.recordFailure(clientIp, identity)
                    call.respond(HttpStatusCode.Unauthorized, ErrorResponse("管理员登录密码错误"))
                    return@post
                }
                if (!existingAdmin.isAdmin) {
                    db.memberDao().setOnlyAdminByAccount(cleanPhone)
                    existingAdmin.copy(isAdmin = true)
                } else {
                    existingAdmin
                }
            } else {
                val finalAdminName = trimmedName.ifBlank { cleanPhone }.take(24)
                val salt = AuthSecurity.generateSalt()
                val pinHash = AuthSecurity.hashPin(cleanPassword.ifBlank { cleanPasscode }, salt)
                val created = MemberEntity(
                    id = UUID.randomUUID().toString(),
                    displayName = finalAdminName,
                    roleLabel = "管理员",
                    pinHash = pinHash,
                    salt = salt,
                    createdAt = System.currentTimeMillis(),
                    isAdmin = true,
                    tokenVersion = 1,
                    phone = cleanPhone
                )
                db.memberDao().insert(created)
                created
            }

            engine.authRateLimiter.clear(clientIp, identity)
            val token = AuthSecurity.issueToken(
                memberId = adminMember.id,
                displayName = adminMember.displayName,
                serverSecret = secret,
                tokenVersion = adminMember.tokenVersion
            )
            call.respond(
                AuthResponse(
                    token = token,
                    user = adminMember.copy(isAdmin = true).toDto(online = engine.connections.containsKey(adminMember.id)),
                    familyId = boundFamilyId,
                    familyCipherKey = familyCipherKey
                )
            )
            return@post
        }

        val allowed = db.authorizedPhoneDao().findByPhone(cleanPhone)
        if (allowed == null ||
            allowed.passcodeSalt.isBlank() ||
            allowed.passcodeHash.isBlank() ||
            !AuthSecurity.verifyPin(cleanPasscode, allowed.passcodeSalt, allowed.passcodeHash)
        ) {
            engine.authRateLimiter.recordFailure(clientIp, identity)
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("手机号未获管理员授权或 16 位口令码不正确"))
            return@post
        }

        val existingMember = db.memberDao().findByPhone(cleanPhone)
        if (existingMember != null) {
            if (cleanPassword.isNotBlank() &&
                existingMember.salt.isNotBlank() &&
                !AuthSecurity.verifyPin(cleanPassword, existingMember.salt, existingMember.pinHash)
            ) {
                engine.authRateLimiter.recordFailure(clientIp, identity)
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("登录密码错误"))
                return@post
            }
            val effectiveMember = if (trimmedName.length in 2..24 &&
                trimmedName != existingMember.displayName &&
                !trimmedName.equals(authorizedAdmin, ignoreCase = true) &&
                !(normalizedAdmin.isNotBlank() && trimmedName.equals(normalizedAdmin, ignoreCase = true))
            ) {
                db.memberDao().updateDisplayName(existingMember.id, trimmedName)
                db.authorizedPhoneDao().markUsed(cleanPhone, existingMember.id, trimmedName)
                engine.broadcastPresence()
                existingMember.copy(displayName = trimmedName)
            } else {
                existingMember
            }
            engine.authRateLimiter.clear(clientIp, identity)
            val token = AuthSecurity.issueToken(
                memberId = effectiveMember.id,
                displayName = effectiveMember.displayName,
                serverSecret = secret,
                tokenVersion = effectiveMember.tokenVersion
            )
            call.respond(
                AuthResponse(
                    token = token,
                    user = effectiveMember.copy(isAdmin = false).toDto(online = engine.connections.containsKey(effectiveMember.id)),
                    familyId = boundFamilyId,
                    familyCipherKey = familyCipherKey
                )
            )
            return@post
        }

        val registrationLocked = configDao.getValue(KtorChatEngine.KEY_REGISTRATION_LOCKED) == "true"
        if (registrationLocked) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("管理员已锁定新成员名额，暂不允许新成员注册"))
            return@post
        }
        if (trimmedName.isNotBlank() && (
                trimmedName.equals(authorizedAdmin, ignoreCase = true) ||
                    (normalizedAdmin.isNotBlank() && trimmedName.equals(normalizedAdmin, ignoreCase = true))
                )
        ) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("不能使用管理员账号作为昵称，请设置个人昵称"))
            return@post
        }
        val finalName = trimmedName.ifBlank { allowed.note.trim() }.ifBlank { cleanPhone }.take(24)
        if (db.memberDao().count() >= HearthProtocol.MAX_FAMILY_SLOTS) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("已达 ${HearthProtocol.MAX_FAMILY_SLOTS} 个家庭名额上限"))
            return@post
        }

        engine.authRateLimiter.clear(clientIp, identity)
        val salt = AuthSecurity.generateSalt()
        val pinHash = AuthSecurity.hashPin(cleanPassword.ifBlank { cleanPasscode }, salt)
        val member = MemberEntity(
            id = UUID.randomUUID().toString(),
            displayName = finalName,
            roleLabel = req.roleLabel.trim().take(20).ifBlank { "成员" },
            pinHash = pinHash,
            salt = salt,
            createdAt = System.currentTimeMillis(),
            isAdmin = false,
            tokenVersion = 1,
            phone = cleanPhone
        )
        db.memberDao().insert(member)
        db.authorizedPhoneDao().markUsed(cleanPhone, member.id, member.displayName)
        engine.broadcastPresence()

        val token = AuthSecurity.issueToken(
            memberId = member.id,
            displayName = member.displayName,
            serverSecret = secret,
            tokenVersion = member.tokenVersion
        )
        call.respond(
            AuthResponse(
                token = token,
                user = member.toDto(online = false),
                familyId = boundFamilyId,
                familyCipherKey = familyCipherKey
            )
        )
    }

    post("/api/v1/auth/login") {
        val req = call.receive<LoginRequest>()
        val accountInput = req.account.ifBlank { req.displayName }.trim()
        val normalizedAccount = HearthProtocol.normalizePhone(accountInput)
        val clientIp = resolveClientIp(call)
        val identity = normalizedAccount.ifBlank { accountInput }
        if (engine.authRateLimiter.isBlocked(clientIp, identity)) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("密码尝试次数过多，请 5 分钟后再试"))
            return@post
        }

        val boundFamilyId = db.configDao().getValue(KtorChatEngine.KEY_FAMILY_ID) ?: ""
        if (req.expectedFamilyId.isNotBlank()) {
            if (boundFamilyId.isBlank()) {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("当前节点尚未完成初始化配置"))
                return@post
            }
            if (!req.expectedFamilyId.equals(boundFamilyId, ignoreCase = true)) {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("家庭编号不匹配，已阻止串连"))
                return@post
            }
        }

        val member = (if (normalizedAccount.isNotBlank()) {
            db.memberDao().findByPhone(normalizedAccount)
        } else null) ?: db.memberDao().findByPhoneOrName(accountInput)

        if (member == null || !AuthSecurity.verifyPin(req.pin, member.salt, member.pinHash)) {
            engine.authRateLimiter.recordFailure(clientIp, identity)
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("授权手机号或密码错误"))
            return@post
        }

        val authorizedAdmin = db.configDao().getValue(KtorChatEngine.KEY_AUTHORIZED_ADMIN) ?: ""
        val normalizedAdmin = HearthProtocol.normalizePhone(authorizedAdmin)
        val isAdmin = member.isAdmin || (normalizedAdmin.isNotBlank() &&
            HearthProtocol.normalizePhone(member.phone).equals(normalizedAdmin, ignoreCase = true))

        engine.authRateLimiter.clear(clientIp, identity)
        val secret = engine.ensureServerSecret()
        val familyCipherKey = engine.ensureFamilyCipherKey()
        val token = AuthSecurity.issueToken(
            memberId = member.id,
            displayName = member.displayName,
            serverSecret = secret,
            tokenVersion = member.tokenVersion
        )
        call.respond(
            AuthResponse(
                token = token,
                user = member.copy(isAdmin = isAdmin).toDto(online = engine.connections.containsKey(member.id)),
                familyId = boundFamilyId,
                familyCipherKey = familyCipherKey
            )
        )
    }

    post("/api/v1/auth/profile") {
        val member = engine.authenticate(call) ?: return@post
        val req = call.receive<UpdateProfileRequest>()
        val cleanName = req.displayName.trim()
        if (cleanName.length !in 2..24) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("聊天昵称需为 2~24 个字"))
            return@post
        }
        val authorizedAdmin = db.configDao().getValue(KtorChatEngine.KEY_AUTHORIZED_ADMIN) ?: ""
        val normalizedAdmin = HearthProtocol.normalizePhone(authorizedAdmin)
        if (!member.isAdmin && (
                cleanName.equals(authorizedAdmin, ignoreCase = true) ||
                    (normalizedAdmin.isNotBlank() && cleanName.equals(normalizedAdmin, ignoreCase = true))
                )
        ) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("不能使用管理员账号作为昵称"))
            return@post
        }
        db.memberDao().updateDisplayName(member.id, cleanName)
        if (!member.isAdmin && member.phone.isNotBlank()) {
            db.authorizedPhoneDao().markUsed(member.phone, member.id, cleanName)
        }
        val updated = db.memberDao().findById(member.id) ?: member.copy(displayName = cleanName)
        engine.broadcastPresence()
        call.respond(updated.toDto(online = engine.connections.containsKey(updated.id)))
    }

    post("/api/v1/auth/change-pin") {
        val member = engine.authenticate(call) ?: return@post
        val req = call.receive<ChangePinRequest>()
        if (!AuthSecurity.verifyPin(req.currentPin, member.salt, member.pinHash)) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("当前密码不正确"))
            return@post
        }
        if (req.newPin.length < 4) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("新密码至少 4 位"))
            return@post
        }

        val nextSalt = AuthSecurity.generateSalt()
        val nextHash = AuthSecurity.hashPin(req.newPin, nextSalt)
        db.memberDao().updatePinAndBumpVersion(member.id, nextHash, nextSalt)
        val updated = db.memberDao().findById(member.id) ?: member.copy(tokenVersion = member.tokenVersion + 1)
        val secret = engine.ensureServerSecret()
        val familyCipherKey = engine.ensureFamilyCipherKey()
        val nextToken = AuthSecurity.issueToken(
            memberId = updated.id,
            displayName = updated.displayName,
            serverSecret = secret,
            tokenVersion = updated.tokenVersion
        )
        val boundFamilyId = db.configDao().getValue(KtorChatEngine.KEY_FAMILY_ID) ?: ""
        call.respond(
            AuthResponse(
                token = nextToken,
                user = updated.toDto(online = engine.connections.containsKey(updated.id)),
                familyId = boundFamilyId,
                familyCipherKey = familyCipherKey
            )
        )
    }
}
