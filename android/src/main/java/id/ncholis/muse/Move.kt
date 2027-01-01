package id.ncholis.muse

import android.content.SharedPreferences
import android.webkit.CookieManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.webkit.CookieManagerCompat
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Berkas salinan akun untuk Windows. Formatnya dibaca `core/src/backup.rs`; contoh bersamanya ada di `core/testdata`. */
data class MovedCookie(val name: String, val value: String, val domain: String, val path: String,
                       val secure: Boolean, val httpOnly: Boolean, val expires: Long?)
data class MovedAccount(val id: String, val name: String, val tags: String, val pinned: Boolean, val cookies: List<MovedCookie>)
data class MovedGroup(val id: String, val name: String, val members: List<String>, val roles: Map<String, String>)

/** Membaca satu baris `getCookieInfo`, misalnya `sid=1; domain=muse.ai; path=/; secure; httponly`. */
fun movedCookie(line: String): MovedCookie? {
    val parts = line.split(";").map { it.trim() }
    val (name, value) = parts.first().split("=", limit = 2).takeIf { it.size == 2 && it[0].isNotEmpty() } ?: return null
    val fields = parts.drop(1).associate { it.substringBefore("=").lowercase() to it.substringAfter("=", "") }
    return MovedCookie(name, value, fields["domain"]?.ifEmpty { null } ?: "muse.ai", fields["path"]?.ifEmpty { null } ?: "/",
        "secure" in fields, "httponly" in fields, fields["expires"]?.let {
            runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond() }.getOrNull()
        })
}

fun moveJson(accounts: List<MovedAccount>, groups: List<MovedGroup>): JSONObject = JSONObject()
    .put("accounts", JSONArray(accounts.map { a ->
        JSONObject().put("id", a.id).put("alias", a.name).put("pinned", a.pinned)
            .put("tags", JSONArray(a.tags.split(",").map { it.trim() }.filter { it.isNotEmpty() }))
    }))
    .put("skills", JSONArray()).put("prompts", JSONArray())
    .put("groups", JSONArray(groups.map { g ->
        JSONObject().put("id", g.id).put("name", g.name).put("mode", "network")
            .put("members", JSONArray(g.members)).put("roles", JSONObject(g.roles))
    }))
    .put("cookies", JSONObject().apply {
        accounts.filter { it.cookies.isNotEmpty() }.forEach { a ->
            put(a.id, JSONArray(a.cookies.map { c ->
                JSONObject().put("name", c.name).put("value", c.value).put("domain", c.domain).put("path", c.path)
                    .put("secure", c.secure).put("http_only", c.httpOnly).put("expires", c.expires ?: JSONObject.NULL)
            }))
        }
    })

fun sealMove(plain: ByteArray, password: CharArray, salt: ByteArray = random(16), nonce: ByteArray = random(12)): ByteArray {
    require(password.size >= 12)
    val spec = PBEKeySpec(password, salt, 600_000, 256)
    val key = try {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    } finally { spec.clearPassword() }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce)) }
    key.fill(0)
    return "MWB2\n".toByteArray() + salt + nonce + cipher.doFinal(plain)
}

private fun random(size: Int) = ByteArray(size).also(SecureRandom()::nextBytes)

private fun movedCookies(id: String): List<MovedCookie> {
    val manager = if (id == "default") CookieManager.getInstance()
        else ProfileStore.getInstance().getProfile(id)?.cookieManager ?: return emptyList()
    return CookieManagerCompat.getCookieInfo(manager, "https://muse.ai/").mapNotNull(::movedCookie)
}

/** Hanya grup yang semua anggotanya ikut disalin. */
private fun SharedPreferences.movedGroups(ids: Set<String>) = all.mapNotNull { (key, raw) ->
    if (!key.startsWith("group-") || raw !is String) return@mapNotNull null
    val row = JSONArray(raw)
    val members = (1 until row.length()).map { row.getString(it) }
    if (!ids.containsAll(members)) return@mapNotNull null
    val roles = JSONObject(getString("roles-$key", null) ?: "{}")
    MovedGroup(key, row.getString(0), members, members.filter { roles.optString(it).isNotEmpty() }.associateWith { roles.optString(it) })
}

@Composable
fun MoveToWindows(prefs: SharedPreferences) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val supported = remember { WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO) }
    fun forget() { password = ""; confirm = "" }
    val save = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
        val key = password.toCharArray()
        val ids = picked
        forget()
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            status = try {
                require(uri.scheme == "content" && key.size >= 12 && ids.isNotEmpty())
                // Cookie hanya boleh dibaca dari utas utama bila memakai profil WebView.
                val accounts = ids.map { id ->
                    val a = prefs.account(id)
                    MovedAccount(id, a.name, a.tags, a.pinned, if (a.login) emptyList() else movedCookies(id))
                }
                val groups = prefs.movedGroups(ids)
                withContext(Dispatchers.IO) {
                    val bytes = sealMove(moveJson(accounts, groups).toString().toByteArray(), key)
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                }
                val missing = accounts.filter { it.cookies.isEmpty() }.joinToString { it.name }
                "Berkas tersimpan: ${accounts.size} akun, ${groups.size} grup. Salin ke laptop lewat USB, lalu hapus setelah dipulihkan di Windows." +
                    if (missing.isEmpty()) "" else " Perlu login ulang di Windows: $missing."
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { "Berkas gagal dibuat. Periksa ruang penyimpanan, lalu ulangi." }
            finally { key.fill(' '); busy = false }
        }
    }
    OutlinedButton({ picked = emptySet(); forget(); choosing = true }, enabled = supported && !busy) { Text("Salin ke Windows") }
    Text(if (supported) "Menyalin akun beserta sesi loginnya ke aplikasi Windows. Akun di HP tetap ada."
        else "Salin ke Windows memerlukan Android System WebView yang lebih baru.", style = MaterialTheme.typography.bodySmall)
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (status.isNotEmpty()) Text(status, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
    if (!choosing) return
    val accounts = remember { prefs.getStringSet("ids", emptySet()).orEmpty().map { prefs.account(it) }.sortedBy { it.name.lowercase() } }
    AlertDialog({ choosing = false; forget() }, title = { Text("Salin ke Windows") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Siapa pun yang punya berkas dan kata sandinya bisa masuk ke akun Muse Anda. Jangan kirim lewat chat, dan hapus setelah dipakai.",
                color = MaterialTheme.colorScheme.error)
            Text("VPN dan proxy tidak ikut. Atur jalurnya di Windows sebelum memulihkan.")
            accounts.forEach { a ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(a.id in picked, role = Role.Checkbox) {
                    picked = if (it) picked + a.id else picked - a.id
                }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(a.id in picked, null, Modifier.padding(end = 10.dp))
                    Text(a.name + if (a.login) " · perlu login ulang" else "")
                }
            }
            val options = KeyboardOptions(keyboardType = KeyboardType.Password)
            OutlinedTextField(password, { password = it }, singleLine = true, keyboardOptions = options,
                visualTransformation = PasswordVisualTransformation(), label = { Text("Kata sandi, minimal 12 karakter") })
            OutlinedTextField(confirm, { confirm = it }, singleLine = true, keyboardOptions = options,
                visualTransformation = PasswordVisualTransformation(), label = { Text("Ulangi kata sandi") })
        }
    }, dismissButton = { TextButton({ choosing = false; forget() }) { Text("Batal") } },
        confirmButton = { Button({ choosing = false; save.launch("Muse-ke-Windows.mwb") },
            enabled = picked.isNotEmpty() && password.length >= 12 && password == confirm) { Text("Buat berkas") } })
}
