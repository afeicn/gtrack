package com.gtrack.map.auth

import android.content.Context
import android.util.Base64
import com.gtrack.map.db.Db
import java.security.MessageDigest
import java.security.SecureRandom

data class Session(val userId: Long, val username: String)

/**
 * MVP 本地账号：注册/登录态存 SharedPreferences。
 * 上线公共版时替换为服务端 API（接口形态保持一致）。
 */
object Auth {
    private const val PREF = "gtrack_auth"

    fun register(ctx: Context, username: String, password: String): String? {
        val u = username.trim()
        if (u.length < 3) return "用户名至少 3 个字符"
        if (password.length < 6) return "密码至少 6 位"
        if (Db.findUser(u) != null) return "用户名已存在"
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
            .let { Base64.encodeToString(it, Base64.NO_WRAP) }
        val id = Db.insertUser(u, hash(password, salt), salt)
        if (id < 0) return "注册失败"
        saveSession(ctx, id, u)
        return null
    }

    fun login(ctx: Context, username: String, password: String): String? {
        val u = username.trim()
        val row = Db.findUser(u) ?: return "用户不存在"
        if (hash(password, row["salt"]!!) != row["pass_hash"]) return "密码错误"
        saveSession(ctx, row["id"]!!.toLong(), u)
        return null
    }

    fun currentUser(ctx: Context): Session? {
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val id = p.getLong("user_id", -1L)
        val name = p.getString("username", null)
        return if (id > 0 && name != null) Session(id, name) else null
    }

    fun logout(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun saveSession(ctx: Context, id: Long, username: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putLong("user_id", id).putString("username", username).apply()
    }

    private fun hash(pw: String, salt: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest((salt + pw).toByteArray())
        return Base64.encodeToString(digest, Base64.NO_WRAP)
    }
}
