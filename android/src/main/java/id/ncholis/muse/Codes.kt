package id.ncholis.muse

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.view.View
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.*

data class InviteCode(val from: String, val code: String, val text: String = "", val used: Int? = null,
                      val max: Int? = null, val left: Int? = null, val own: Boolean = false) {
    val note = listOfNotNull(from, when {
        left == 0 -> "habis"
        used != null -> "terpakai $used" + if (max != null) " dari $max" else ""
        else -> null
    }).joinToString(" · ")
}

private val label = Regex("""\b(?:code|kode)\s*:\s*([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
private val shape = Regex("[A-Za-z0-9_-]{4,200}")

/** Kode yang dikenali dan banyaknya baris yang dilewati. Aturannya sama dengan `parseCodes` di web. */
fun parseCodes(text: String): Pair<List<String>, Int> {
    val codes = linkedSetOf<String>()
    var skipped = 0
    for (line in text.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
        val words = label.find(line)?.let { listOf(it.groupValues[1]) }
            ?: line.split(Regex("""[,;\s]+""")).filter { it.isNotEmpty() }
        val plausible = words.isNotEmpty() && words.all { w -> shape.matches(w) && (words.size == 1 || w.none { it in 'a'..'z' }) }
        if (plausible) codes += words else skipped++
    }
    return codes.toList() to skipped
}

fun codesCsv(rows: List<InviteCode>): String {
    // Nama yang diawali tanda rumus diberi petik agar tidak dijalankan oleh aplikasi spreadsheet.
    fun cell(value: Any?): String {
        val text = value?.toString().orEmpty()
        return "\"" + (if (text.firstOrNull() in listOf('=', '+', '-', '@', '\t', '\r')) "'" else "") + text.replace("\"", "\"\"") + "\""
    }
    return "\uFEFFakun,kode,terpakai,maksimal,sisa\r\n" +
        rows.joinToString("") { r -> listOf(r.from, r.code, r.used, r.max, r.left).joinToString(",", transform = ::cell) + "\r\n" }
}

/** Sisa token tambahan dari label Muse, misalnya `0% used (3B tokens left)`. Kosong bila tidak disebut. */
fun tokensLeft(extra: String): String {
    val (amount, unit) = Regex("""\(([\d.,]+)\s*([KMBT]?) tokens left\)""", RegexOption.IGNORE_CASE)
        .find(extra)?.destructured ?: return ""
    val word = mapOf("K" to " ribu", "M" to " juta", "B" to " miliar", "T" to " triliun")[unit.uppercase()].orEmpty()
    return "Sisa ${amount.replace('.', ',')}$word token tambahan"
}

private fun SharedPreferences.ownCodes() = getString("codes", "").orEmpty().lines().filter { it.isNotEmpty() }

@Composable
fun CodesDialog(accounts: List<Account>, prefs: SharedPreferences, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = MaterialTheme.colorScheme
    val t = MaterialTheme.typography
    val found = remember { mutableStateMapOf<String, InviteCode>() }
    var own by remember { mutableStateOf(prefs.ownCodes()) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var queue by remember { mutableStateOf(emptyList<Account>()) }
    var failed by remember { mutableStateOf(emptyList<String>()) }
    var empty by remember { mutableStateOf(emptyList<String>()) }
    var spent by remember { mutableStateOf(emptyList<String>()) }
    var typed by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    val mine = accounts.mapNotNull { found[it.id] }
    val rows = mine + own.filter { code -> mine.none { it.code == code } }.map { InviteCode("Daftar saya", it, own = true) }
    val chosen = rows.filter { it.code in picked }

    fun save(codes: List<String>) {
        own = codes
        prefs.edit().putString("codes", codes.joinToString("\n")).apply()
    }
    fun add(text: String): Boolean {
        val (codes, skipped) = parseCodes(text)
        if (codes.isEmpty()) { status = "Tidak ada kode yang dikenali."; return false }
        val all = (own + codes).distinct()
        if (all.size > 1000) { status = "Daftar kode maksimal 1.000."; return false }
        save(all)
        picked = picked + codes
        status = "${codes.size} kode ditambahkan." + if (skipped > 0) " $skipped baris dilewati karena bukan kode." else ""
        return true
    }
    fun copy(text: String, done: String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Kode undangan Muse", text))
        status = done
    }
    fun finish(done: Set<Account>) {
        queue = queue.filter { it !in done }
        if (queue.isEmpty()) status = listOfNotNull("${accounts.size - failed.size} dari ${accounts.size} akun terbaca.",
            failed.takeIf { it.isNotEmpty() }?.let { "Gagal: ${it.joinToString()}." },
            spent.takeIf { it.isNotEmpty() }?.let { "Undangan habis: ${it.joinToString()}." },
            empty.takeIf { it.isNotEmpty() }?.let { "Belum punya kode: ${it.joinToString()}." }).joinToString(" ")
    }
    val import = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = try {
                withContext(Dispatchers.IO) {
                    require(uri.scheme == "content")
                    val limit = 256 * 1024
                    val bytes = requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (out.size() <= limit) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                        }
                        out.toByteArray()
                    }
                    require(bytes.size <= limit)
                    bytes.decodeToString(throwOnInvalidSequence = true)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
            if (text == null) status = "Berkas tidak bisa dibaca. Pilih .txt UTF-8, maksimal 256 KB." else add(text)
        }
    }
    var exporting by remember { mutableStateOf(emptyList<InviteCode>()) }
    val export = rememberLauncherForActivityResult(CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = try {
                withContext(Dispatchers.IO) {
                    require(uri.scheme == "content")
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(codesCsv(exporting)) }
                }
                "${exporting.size} kode diekspor."
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { "Ekspor gagal. Coba lagi." }
        }
    }

    AlertDialog(close, title = { Text("Kode undangan") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Bagikan kode ke teman yang baru bergabung. Penukarannya dilakukan sendiri di Muse.")
            OutlinedButton({
                if (queue.isNotEmpty()) { queue = emptyList(); status = "Dihentikan." } else {
                    failed = emptyList()
                    empty = emptyList()
                    spent = emptyList()
                    queue = byRoute(accounts, Routes.active) { Routes.effective(it.id) }
                }
            }, enabled = accounts.isNotEmpty()) { Text(if (queue.isEmpty()) "Ambil dari semua akun" else "Hentikan") }
            queue.firstOrNull()?.let { a ->
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Membaca ${a.name}, tersisa ${queue.size}…", style = t.bodySmall)
                key(a.id) {
                    ReadInvite(a, unreachable = {
                        // Akun lain di jalur yang sama akan gagal juga, jadi tidak ditunggu satu per satu.
                        val dead = Routes.effective(a.id).let { route -> queue.filter { Routes.effective(it.id) == route } }
                        failed = failed + dead.map { it.name }
                        finish(dead.toSet())
                    }) { code ->
                        when {
                            code == null -> failed = failed + a.name
                            // Muse menyembunyikan kode yang jatahnya habis.
                            code.code.isEmpty() && code.left == 0 -> spent = spent + a.name
                            code.code.isEmpty() -> empty = empty + a.name
                            else -> {
                                found[a.id] = code
                                if (code.left != 0) picked = picked + code.code
                            }
                        }
                        finish(setOf(a))
                    }
                }
            }
            if (status.isNotEmpty() && queue.isEmpty()) Text(status, style = t.bodySmall, color = c.primary)
            if (rows.isEmpty()) Text("Belum ada kode. Ambil dari akun Muse, atau tambahkan sendiri.", color = c.onSurfaceVariant)
            rows.forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).heightIn(min = 48.dp).toggleable(r.code in picked, role = Role.Checkbox) {
                        picked = if (it) picked + r.code else picked - r.code
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(r.code in picked, null, Modifier.padding(end = 10.dp))
                        Column {
                            Text(r.code, style = t.titleSmall)
                            Text(r.note, style = t.bodySmall, color = c.onSurfaceVariant)
                        }
                    }
                    if (r.own) IconButton({ save(own - r.code) }) { Icon(Icons.Default.Close, "Hapus ${r.code} dari daftar") }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ copy(chosen.joinToString("\n\n") { it.text.ifEmpty { it.code } }, "${chosen.size} ajakan tersalin.") },
                    enabled = chosen.isNotEmpty()) { Text("Salin ajakan") }
                OutlinedButton({ exporting = chosen; export.launch("kode-undangan.csv") }, enabled = chosen.isNotEmpty()) { Text("Ekspor CSV") }
            }
            OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), minLines = 2, maxLines = 5,
                label = { Text("Tambah kode sendiri") }, supportingText = { Text("Satu kode per baris, atau tempel teks ajakan Muse") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ if (add(typed)) typed = "" }, enabled = typed.isNotBlank()) { Text("Tambahkan") }
                OutlinedButton({ import.launch(arrayOf("text/plain")) }) { Text("Impor .txt") }
            }
        }
    }, dismissButton = { TextButton(close) { Text("Tutup") } },
        confirmButton = { Button({
            copy(chosen.joinToString("\n") { it.code }, "${chosen.size} kode tersalin.")
            Toast.makeText(context, status, Toast.LENGTH_SHORT).show()
        }, enabled = chosen.isNotEmpty()) { Text("Salin kode") } })
}

/** Mengambil dan menyalin kode satu akun langsung dari menunya. */
@Composable
internal fun CopyInvite(account: Account, close: () -> Unit) {
    val context = LocalContext.current
    fun finish(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        close()
    }
    LaunchedEffect(Unit) { Toast.makeText(context, "Mengambil kode ${account.name}…", Toast.LENGTH_SHORT).show() }
    ReadInvite(account, { finish("Jalur ${account.name} tidak tersambung.") }) { found ->
        finish(when {
            found == null -> "Kode ${account.name} tidak terbaca. Coba lagi."
            found.code.isNotEmpty() -> {
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("Kode undangan Muse", found.code))
                "Kode ${account.name} tersalin: ${found.code}"
            }
            found.left == 0 -> "Undangan ${account.name} sudah habis."
            else -> "${account.name} belum punya kode undangan."
        })
    }
}

/** Membuka satu akun tersembunyi, membaca kodenya, lalu menutupnya lagi. */
@Composable
internal fun ReadInvite(account: Account, unreachable: () -> Unit, done: (InviteCode?) -> Unit) {
    val context: Context = LocalContext.current
    if (!Routes.allowed(account.id)) {
        LaunchedEffect(Unit) { if (Routes.use(account.id) != null) unreachable() }
        return
    }
    val session = remember { Session(context, account.id) {} }
    AndroidView({ session.page }, Modifier.size(1.dp), onRelease = { it.stopLoading(); it.destroy() },
        update = { it.visibility = View.INVISIBLE })
    LaunchedEffect(session) { done(session.invite()?.let { v ->
        fun count(key: String) = if (v.isNull(key)) null else v.optInt(key)
        InviteCode(account.name, v.optString("code"), v.optString("text"), count("used"), count("max"), count("left"))
    }) }
}
