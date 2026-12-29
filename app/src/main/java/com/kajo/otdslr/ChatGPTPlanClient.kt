package com.kajo.otdslr

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.math.BigInteger

data class ChatGptAnalysis(
    val scene: String,
    val look: String,
    val reason: String,
    val prompt: String
)

/**
 * Open-source Sign in with ChatGPT client for OTDSLR.
 * Uses the documented OAuth/PKCE + Responses API plan-sharing flow.
 * It never accesses ChatGPT conversations or controls the ChatGPT app.
 */
object ChatGPTPlanClient {
    private const val AUTH_URL = "https://auth.openai.com/api/accounts/authorize"
    private const val TOKEN_URL = "https://auth.openai.com/api/accounts/oauth/token"
    private const val JWKS_URL = "https://auth.openai.com/.well-known/jwks.json"
    private const val API = "https://api.openai.com/v1"
    private const val ISSUER = "https://auth.openai.com"
    private const val RESOURCE = "https://api.openai.com/v1"
    private const val PREFS = "otdslr_chatgpt_secure"
    private const val KEY_ALIAS = "otdslr_chatgpt_tokens_v1"
    private const val REQUIRED_SCOPE = "chatgpt.tokens.use.direct"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                    android.security.keystore.KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun saveSecure(context: Context, value: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(value.toString().toByteArray(StandardCharsets.UTF_8))
        val packed = cipher.iv + encrypted
        prefs(context).edit { putString("credential_blob", Base64.encodeToString(packed, Base64.NO_WRAP)) }
    }

    private fun readSecure(context: Context): JSONObject? = runCatching {
        val packed = Base64.decode(prefs(context).getString("credential_blob", null), Base64.NO_WRAP)
        require(packed.size > 12)
        val iv = packed.copyOfRange(0, 12)
        val ciphertext = packed.copyOfRange(12, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        JSONObject(String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8))
    }.getOrNull()

    fun isConnected(context: Context): Boolean {
        val data = readSecure(context) ?: return false
        val scopes = data.optString("scope").split(" ").toSet()
        return data.optString("access_token").isNotBlank() &&
            data.optString("client_id").isNotBlank() && REQUIRED_SCOPE in scopes
    }

    fun accountLabel(context: Context): String =
        readSecure(context)?.optString("email")?.takeIf { it.isNotBlank() } ?: "ChatGPT connected"

    fun disconnect(context: Context) {
        prefs(context).edit {
            remove("credential_blob")
            remove("registered_client_id")
        }
    }

    suspend fun signIn(activity: Activity) = withContext(Dispatchers.IO) {
        val saved = readSecure(activity)
        val hostId = prefs(activity).getString("host_id", null) ?: "urn:uuid:${UUID.randomUUID()}".also {
            prefs(activity).edit { putString("host_id", it) }
        }
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 10 * 60 * 1000
        val redirect = "http://127.0.0.1:${server.localPort}/auth/callback"
        val state = randomToken()
        val nonce = randomToken()
        val verifier = randomToken(48)
        val challenge = b64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII)))
        val clientId = saved?.optString("client_id")?.takeIf { it.isNotBlank() }
            ?: prefs(activity).getString("registered_client_id", null)
            ?: "dynamic_agent_client"
        val query = linkedMapOf(
            "client_id" to clientId,
            "redirect_uri" to redirect,
            "response_type" to "code",
            "scope" to "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct",
            "resource" to RESOURCE,
            "state" to state,
            "nonce" to nonce,
            "code_challenge_method" to "S256",
            "code_challenge" to challenge,
            "ext_agent_host_id" to hostId
        )
        if (clientId == "dynamic_agent_client") query["agent_name_hint"] = "OTDSLR"
        else saved?.optString("id_token")?.takeIf { it.isNotBlank() }?.let { query["id_token_hint"] = it }
        val authUri = Uri.parse(AUTH_URL).buildUpon().apply {
            query.forEach { (key, value) -> appendQueryParameter(key, value) }
        }.build()

        withContext(Dispatchers.Main) {
            activity.startActivity(Intent(Intent.ACTION_VIEW, authUri))
        }

        val callback = try {
            server.use { socket ->
                socket.accept().use { client ->
                    client.soTimeout = 30_000
                    val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8))
                    val requestLine = reader.readLine().orEmpty()
                    while (reader.readLine()?.isNotEmpty() == true) { }
                    val target = requestLine.split(" ").getOrNull(1).orEmpty()
                    val callbackUri = Uri.parse("http://127.0.0.1$target")
                    val response = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n<html><meta name='viewport' content='width=device-width'><body style='font-family:sans-serif;background:#101114;color:white;padding:32px'><h2>OTDSLR connected</h2><p>You can return to OTDSLR.</p></body></html>"
                    client.getOutputStream().use { it.write(response.toByteArray(StandardCharsets.UTF_8)); it.flush() }
                    callbackUri
                }
            }
        } catch (error: Exception) {
            server.close()
            throw IllegalStateException("ChatGPT sign-in timed out or was cancelled. Please try again.", error)
        }

        require(callback.host == "127.0.0.1" && callback.path == "/auth/callback") {
            "Unexpected ChatGPT sign-in callback."
        }
        require(callback.getQueryParameter("state") == state) { "Sign-in state validation failed." }
        val oauthError = callback.getQueryParameter("error")
        require(oauthError == null) { "ChatGPT authorization was not completed: ${oauthError ?: "cancelled"}" }
        val code = callback.getQueryParameter("code") ?: error("ChatGPT did not return an authorization code.")
        val issuedClientId = callback.getQueryParameter("client_id")
            ?: saved?.optString("client_id")?.takeIf { it.isNotBlank() }
            ?: error("OpenAI did not return the registered OTDSLR client ID.")
        if (clientId != "dynamic_agent_client" && issuedClientId != clientId) {
            error("The returned ChatGPT registration did not match this account.")
        }
        // Keep the issued registration ID even if code exchange must be retried.
        prefs(activity).edit { putString("registered_client_id", issuedClientId) }

        val token = postForm(TOKEN_URL, linkedMapOf(
            "grant_type" to "authorization_code",
            "client_id" to issuedClientId,
            "code" to code,
            "code_verifier" to verifier,
            "redirect_uri" to redirect,
            "resource" to RESOURCE
        ))
        val idToken = token.optString("id_token")
        require(idToken.isNotBlank()) { "ChatGPT did not return a verifiable identity token." }
        val identity = verifyIdToken(idToken, issuedClientId, nonce)
        val scopes = token.optString("scope").ifBlank { callback.getQueryParameter("scope").orEmpty() }
        require(REQUIRED_SCOPE in scopes.split(" ")) {
            "ChatGPT plan permission was not granted. Reconnect and approve plan usage."
        }
        val credential = JSONObject().apply {
            put("client_id", issuedClientId)
            put("id_token", idToken)
            put("access_token", token.getString("access_token"))
            put("refresh_token", token.optString("refresh_token"))
            put("token_type", token.optString("token_type", "Bearer"))
            put("expires_at", System.currentTimeMillis() + token.optLong("expires_in", 3600) * 1000L)
            put("scope", scopes)
            put("email", identity.optString("email"))
            put("subject", identity.getString("sub"))
        }
        saveSecure(activity, credential)
        credential.optString("email").ifBlank { "ChatGPT connected" }
    }

    suspend fun analyzePhoto(context: Context, bitmap: Bitmap, masterPrompt: String): ChatGptAnalysis =
        withContext(Dispatchers.IO) {
            val credential = readSecure(context) ?: error("Connect ChatGPT first to use Maximum AI Mode.")
            require(REQUIRED_SCOPE in credential.optString("scope").split(" ")) {
                "ChatGPT plan permission is not enabled for OTDSLR."
            }
            val token = validAccessToken(context, credential)
            val models = requestJson("$API/models", "GET", token, null)
            val modelArray = models.optJSONArray("models") ?: models.optJSONArray("data")
                ?: error("No model catalog was returned by ChatGPT.")
            val model = (0 until modelArray.length()).map { modelArray.getJSONObject(it) }
                .firstOrNull { it.optString("visibility") == "list" && it.optString("slug").startsWith("gpt-") }
                ?.optString("slug") ?: error("No eligible ChatGPT model is available for OTDSLR.")

            val image = bitmapToDataUrl(bitmap)
            val instructions = """
                You are OTDSLR's expert photographic scene analyst and editing director.
                Analyze the actual uploaded image, not assumptions. Choose exactly one camera character:
                SONY, CANON, LEICA, FUJIFILM, or AUTO. Evaluate subject, lighting direction,
                exposure, dynamic range, color palette, composition, depth cues, skin tones,
                and atmosphere. Camera names mean visual inspiration only, not official camera
                profiles. Preserve identity and all original objects. Never propose invented
                objects, face/body reshaping, plastic skin, fake blur, or changing time of day.
                Generate a detailed, practical edit prompt that matches this specific image.
                Base edit guidance: $masterPrompt
                Return ONLY valid JSON with keys scene, look, reason, prompt.
                look must be exactly one allowed value. Keep scene concise, reason under 30 words,
                and prompt detailed but focused. Do not claim you edited or generated the image.
            """.trimIndent()
            val request = JSONObject().apply {
                put("model", model)
                put("store", false)
                put("stream", true)
                put("instructions", instructions)
                put("input", JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("content", JSONArray()
                        .put(JSONObject().put("type", "input_text").put("text", "Inspect this photo and return the camera match and edit prompt as JSON."))
                        .put(JSONObject().put("type", "input_image").put("image_url", image)))
                }))
            }
            val responseText = streamResponse(token, request)
            val clean = responseText.substringAfter("{", "").let { "{$it" }.substringBeforeLast("}") + "}"
            val json = JSONObject(clean)
            val look = json.optString("look").uppercase()
            require(look in setOf("SONY", "CANON", "LEICA", "FUJIFILM", "AUTO")) {
                "ChatGPT returned an unsupported camera selection."
            }
            ChatGptAnalysis(
                scene = json.optString("scene").ifBlank { "Photo scene" }.take(64),
                look = look,
                reason = json.optString("reason").ifBlank { "Selected from the image's lighting, composition, and color." }.take(180),
                prompt = json.optString("prompt").ifBlank { masterPrompt }.take(6000)
            )
        }

    private suspend fun validAccessToken(context: Context, current: JSONObject): String {
        val expiry = current.optLong("expires_at", 0L)
        if (expiry > System.currentTimeMillis() + 60_000) return current.getString("access_token")
        val refresh = current.optString("refresh_token")
        require(refresh.isNotBlank()) { "ChatGPT session expired. Please reconnect your account." }
        val refreshed = postForm(TOKEN_URL, linkedMapOf(
            "grant_type" to "refresh_token",
            "client_id" to current.getString("client_id"),
            "refresh_token" to refresh,
            "resource" to RESOURCE
        ))
        val updated = JSONObject(current.toString()).apply {
            put("access_token", refreshed.getString("access_token"))
            if (refreshed.has("refresh_token")) put("refresh_token", refreshed.getString("refresh_token"))
            put("expires_at", System.currentTimeMillis() + refreshed.optLong("expires_in", 3600) * 1000L)
            if (refreshed.has("scope")) put("scope", refreshed.getString("scope"))
        }
        saveSecure(context, updated)
        return updated.getString("access_token")
    }

    private fun verifyIdToken(jwt: String, clientId: String, expectedNonce: String): JSONObject {
        val parts = jwt.split(".")
        require(parts.size == 3) { "Malformed identity token." }
        val header = JSONObject(String(Base64.decode(parts[0], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)))
        require(header.optString("alg") == "RS256") { "Unsupported identity token signature." }
        val kid = header.optString("kid")
        val jwks = requestJson(JWKS_URL, "GET", null, null).optJSONArray("keys")
            ?: error("Could not load OpenAI signing keys.")
        val jwk = (0 until jwks.length()).map { jwks.getJSONObject(it) }
            .firstOrNull { it.optString("kid") == kid } ?: error("Unknown OpenAI signing key.")
        require(jwk.optString("kty") == "RSA") { "Unexpected OpenAI signing key type." }
        require(jwk.optString("alg").let { it.isBlank() || it == "RS256" }) {
            "Unexpected OpenAI signing algorithm."
        }
        val modulus = BigInteger(1, Base64.decode(jwk.getString("n"), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
        val exponent = BigInteger(1, Base64.decode(jwk.getString("e"), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(modulus, exponent))
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(publicKey)
        verifier.update("${parts[0]}.${parts[1]}".toByteArray(StandardCharsets.US_ASCII))
        require(verifier.verify(Base64.decode(parts[2], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))) {
            "Identity token signature validation failed."
        }
        val claims = JSONObject(String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)))
        require(claims.optString("iss") == ISSUER) { "Unexpected identity issuer." }
        val audience = claims.opt("aud")
        val audienceMatches = if (audience is JSONArray) {
            (0 until audience.length()).any { audience.optString(it) == clientId }
        } else audience == clientId
        require(audienceMatches) { "Identity token audience mismatch." }
        require(claims.optLong("exp", 0L) > System.currentTimeMillis() / 1000L) { "Identity token expired." }
        require(claims.optString("nonce") == expectedNonce) { "Identity token nonce mismatch." }
        require(claims.optString("sub").isNotBlank()) { "Identity token has no account subject." }
        return claims
    }

    private fun bitmapToDataUrl(source: Bitmap): String {
        val scale = minOf(1f, 1280f / maxOf(source.width, source.height))
        val resized = if (scale < 1f) Bitmap.createScaledBitmap(
            source, (source.width * scale).toInt().coerceAtLeast(1),
            (source.height * scale).toInt().coerceAtLeast(1), true
        ) else source
        val output = java.io.ByteArrayOutputStream()
        resized.compress(Bitmap.CompressFormat.JPEG, 86, output)
        if (resized !== source) resized.recycle()
        return "data:image/jpeg;base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
    }

    private fun streamResponse(accessToken: String, body: JSONObject): String {
        val connection = URL("$API/responses").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 20_000
        connection.readTimeout = 120_000
        connection.doOutput = true
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "text/event-stream")
        connection.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
        val statusCode = connection.responseCode
        if (statusCode !in 200..299) {
            val errorBody = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            connection.disconnect()
            val apiError = runCatching {
                JSONObject(errorBody).optJSONObject("error")
            }.getOrNull()
            val code = apiError?.optString("code").orEmpty()
            val message = when (code) {
                "subscription_sharing_usage_limit_exceeded",
                "subscription_sharing_usage_unavailable" ->
                    "ChatGPT usage limit reached or unavailable. Check the usage controls in your ChatGPT account."
                else -> apiError?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: "ChatGPT analysis request failed (HTTP $statusCode)."
            }
            throw IllegalStateException(message)
        }
        val stream = connection.inputStream
        val reader = BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8))
        val result = StringBuilder()
        var completed = false
        reader.useLines { lines ->
            lines.filter { it.startsWith("data:") }.forEach { line ->
                val payload = line.removePrefix("data:").trim()
                if (payload.isBlank() || payload == "[DONE]") return@forEach
                val event = runCatching { JSONObject(payload) }.getOrNull() ?: return@forEach
                when (event.optString("type")) {
                    "response.output_text.delta" -> result.append(event.optString("delta"))
                    "response.completed" -> completed = true
                    "response.failed", "response.incomplete", "error" -> {
                        val error = event.optJSONObject("response")?.optJSONObject("error")
                            ?: event.optJSONObject("error")
                        throw IllegalStateException(
                            when (error?.optString("code")) {
                                "subscription_sharing_usage_limit_exceeded",
                                "subscription_sharing_usage_unavailable" ->
                                    "ChatGPT usage limit reached or unavailable. Check your ChatGPT app limits."
                                else -> error?.optString("message") ?: "ChatGPT analysis failed."
                            }
                        )
                    }
                }
            }
        }
        connection.disconnect()
        require(completed) { "ChatGPT response ended before completion. Please retry." }
        return result.toString().trim().also { require(it.isNotBlank()) { "ChatGPT returned an empty analysis." } }
    }

    private fun postForm(endpoint: String, fields: Map<String, String>): JSONObject {
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        val body = fields.entries.joinToString("&") {
            "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
        val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
        val response = stream.bufferedReader().use { it.readText() }
        if (connection.responseCode !in 200..299) {
            val error = runCatching { JSONObject(response).optString("error_description") }.getOrNull()
            throw IllegalStateException(error?.takeIf { it.isNotBlank() } ?: "ChatGPT sign-in request failed.")
        }
        connection.disconnect()
        return JSONObject(response)
    }

    private fun requestJson(endpoint: String, method: String, token: String?, body: JSONObject?): JSONObject {
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
        }
        val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
        val text = stream.bufferedReader().use { it.readText() }
        if (connection.responseCode !in 200..299) throw IllegalStateException("ChatGPT model discovery failed.")
        connection.disconnect()
        return JSONObject(text)
    }

    private fun randomToken(bytes: Int = 32): String {
        val data = ByteArray(bytes)
        SecureRandom().nextBytes(data)
        return b64Url(data)
    }

    private fun b64Url(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
}
