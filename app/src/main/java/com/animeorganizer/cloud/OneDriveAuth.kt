package com.animeorganizer.cloud

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Inicio de sesión de Microsoft para OneDrive (OAuth con PKCE, sin contraseñas en la app).
 * Se abre la página de Microsoft en el navegador; al aceptar, Microsoft vuelve a la app por
 * [REDIRECT] ([AuthRedirectActivity]) y se guarda un permiso renovable.
 */
object OneDriveAuth {
    /**
     * ID de la aplicación registrada en Microsoft Entra (no es secreto). Vacío: OneDrive
     * todavía no está configurado y la opción avisa.
     */
    const val CLIENT_ID = ""
    const val REDIRECT = "com.animeorganizer://onedrive"
    private const val SCOPES = "Files.ReadWrite offline_access"
    private const val BASE = "https://login.microsoftonline.com/common/oauth2/v2.0"

    val configured: Boolean get() = CLIENT_ID.isNotEmpty()

    private val _logins = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)
    /** true: se inició sesión; false: se canceló o falló. */
    val logins: SharedFlow<Boolean> = _logins.asSharedFlow()

    private fun prefs(context: Context) = context.getSharedPreferences("onedrive", Context.MODE_PRIVATE)

    fun signedIn(context: Context) = prefs(context).getString("refresh", null) != null

    fun signOut(context: Context) = prefs(context).edit().clear().apply()

    /** La página de Microsoft para iniciar sesión. */
    fun loginIntent(context: Context): Intent {
        val random = SecureRandom()
        fun token(n: Int) = Base64.encodeToString(ByteArray(n).also(random::nextBytes), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val verifier = token(48)
        val state = token(16)
        prefs(context).edit().putString("verifier", verifier).putString("state", state).apply()
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()),
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP,
        )
        val url = "$BASE/authorize?client_id=$CLIENT_ID&response_type=code&response_mode=query" +
            "&redirect_uri=${enc(REDIRECT)}&scope=${enc(SCOPES)}&state=$state" +
            "&code_challenge=$challenge&code_challenge_method=S256&prompt=select_account"
        return Intent(Intent.ACTION_VIEW, Uri.parse(url))
    }

    /** Microsoft volvió a la app: se cambia el código por el permiso. */
    suspend fun complete(context: Context, uri: Uri?) {
        val p = prefs(context)
        val ok = runCatching {
            val code = uri?.getQueryParameter("code") ?: error(uri?.getQueryParameter("error_description") ?: "cancelado")
            require(uri.getQueryParameter("state") == p.getString("state", null)) { "respuesta inesperada" }
            val verifier = p.getString("verifier", null) ?: error("sin verificador")
            save(context, post("grant_type=authorization_code&code=${enc(code)}&code_verifier=${enc(verifier)}"))
        }.isSuccess
        p.edit().remove("verifier").remove("state").apply()
        _logins.tryEmit(ok)
    }

    /** Permiso para subir, renovado si venció. null: hay que volver a iniciar sesión. */
    suspend fun accessToken(context: Context): String? {
        val p = prefs(context)
        val access = p.getString("access", null)
        if (access != null && System.currentTimeMillis() < p.getLong("expires", 0) - 60_000) return access
        val refresh = p.getString("refresh", null) ?: return null
        return runCatching { save(context, post("grant_type=refresh_token&refresh_token=${enc(refresh)}")) }
            .getOrElse {
                if (it is java.io.IOException) throw it // Sin internet: no se borra la sesión.
                signOut(context)
                null
            }
    }

    private fun save(context: Context, json: JSONObject): String {
        val access = json.getString("access_token")
        prefs(context).edit()
            .putString("access", access)
            .putString("refresh", json.optString("refresh_token").ifEmpty { prefs(context).getString("refresh", null) })
            .putLong("expires", System.currentTimeMillis() + json.optLong("expires_in", 3600) * 1000)
            .apply()
        return access
    }

    private suspend fun post(body: String): JSONObject = withContext(Dispatchers.IO) {
        val conn = (URL("$BASE/token").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 30_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        try {
            conn.outputStream.use {
                it.write("client_id=$CLIENT_ID&redirect_uri=${enc(REDIRECT)}&scope=${enc(SCOPES)}&$body".toByteArray())
            }
            val code = conn.responseCode
            val text = (if (code < 400) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code >= 400) throw IllegalStateException("Microsoft respondió $code")
            JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
