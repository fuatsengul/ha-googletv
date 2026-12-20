package org.hagoogletv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .connectTimeout(8,TimeUnit.SECONDS).readTimeout(20,TimeUnit.SECONDS)
    .pingInterval(20,TimeUnit.SECONDS).build()

class Denied : Exception()
// Redirects are never followed, so credentials cannot leave the configured origin.
class Redirected : Exception()

// Separate a refused sign-in from an unreachable or misconfigured server.
internal fun authStatus(code: Int) {
    when (code) {
        in 200..299 -> return
        in 300..399 -> throw Redirected()
        400, 401, 403 -> throw Denied()
        else -> throw java.io.IOException("HTTP $code")
    }
}

class Account(val server: String, val refresh: String, val personal: Boolean) {
    private val client get() = "$server/"
    private fun token(form: FormBody.Builder): JSONObject {
        val req = Request.Builder().url("$server/auth/token")
            .post(form.add("client_id",client).build()).build()
        return http.newCall(req).execute().use {
            authStatus(it.code)
            JSONObject(it.body.string())
        }
    }

    fun access() = if (personal) refresh else token(FormBody.Builder()
        .add("grant_type","refresh_token").add("refresh_token",refresh)).getString("access_token")

    // /auth/revoke is current. The /auth/token form is kept for older servers.
    fun revoke() {
        if (personal) return
        val current = Request.Builder().url("$server/auth/revoke")
            .post(FormBody.Builder().add("token",refresh).build()).build()
        val ok = http.newCall(current).execute().use { it.isSuccessful }
        if (ok) return
        val legacy = Request.Builder().url("$server/auth/token")
            .post(FormBody.Builder().add("token",refresh).add("action","revoke").build()).build()
        http.newCall(legacy).execute().use { check(it.isSuccessful) }
    }

    companion object {
        // HA's built-in local provider only. Use a personal token for SSO or MFA.
        fun login(server: String, user: String, password: String): Account {
            require(server == serverAddress(server) && password.isNotBlank())
            val account = if (user.isBlank()) Account(server,password.trim(),true) else {
                val client = "$server/"
                fun step(path: String, data: JSONObject): JSONObject {
                    val req = Request.Builder().url("$server/auth/login_flow$path")
                        .post(data.put("client_id",client).toString().toRequestBody("application/json".toMediaType())).build()
                    return http.newCall(req).execute().use {
                        authStatus(it.code)
                        JSONObject(it.body.string())
                    }
                }
                val start = step("",JSONObject().put("handler",org.json.JSONArray().put("homeassistant")
                    .put(JSONObject.NULL)).put("redirect_uri",client))
                if (start.string("type") != "form") throw Denied()
                val flow = step("/"+start.getString("flow_id"),JSONObject().put("username",user.trim()).put("password",password))
                if (flow.string("type") != "create_entry") throw Denied()
                val auth = Account(server,"",false).token(FormBody.Builder()
                    .add("grant_type","authorization_code").add("code",flow.getString("result")))
                Account(server,auth.getString("refresh_token"),false)
            }
            if (account.personal) {
                val req = Request.Builder().url("$server/api/").header("Authorization","Bearer ${account.refresh}").build()
                http.newCall(req).execute().use { authStatus(it.code) }
            }
            return account
        }
    }
}

// One profile per TV. Keep tokens, camera addresses and dashboard preferences encrypted together.
class Vault(context: Context) {
    private val prefs = context.getSharedPreferences("private",Context.MODE_PRIVATE)
    private val alias = "home-session-v1"
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias,null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    fun read(): JSONObject {
        val encoded = prefs.getString("session",null) ?: return JSONObject()
        val data = Base64.decode(encoded,Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data,0,12))
        return JSONObject(String(cipher.doFinal(data,12,data.size-12),Charsets.UTF_8))
    }
    fun save(value: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        val payload = cipher.iv + cipher.doFinal(value.toString().toByteArray())
        check(prefs.edit().putString("session",Base64.encodeToString(payload,Base64.NO_WRAP)).commit())
    }
    fun clear() { prefs.edit().clear().commit() }
}
