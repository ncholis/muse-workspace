package id.ncholis.muse

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Image
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import java.net.URL
import java.time.LocalDate
import javax.net.ssl.HttpsURLConnection

private const val STORE = "https://lynk.id/nrcois"
private const val SOURCE = "https://raw.githubusercontent.com/ncholis/muse-workspace/main/produk.json"
private data class Product(val name: String, val kind: String, val details: String, val url: String, val added: LocalDate?,
    val price: String, val sample: String, val platforms: String) {
    val fresh = added != null && added in LocalDate.now().minusDays(13)..LocalDate.now()
}

fun validProduct(url: String) = Regex("https://lynk[.]id/nrcois/[a-zA-Z0-9_-]+/?").matches(url)

private fun catalog(text: String): List<Product> {
    val items = JSONArray(text)
    return (0 until items.length()).mapNotNull { i ->
        val p = items.optJSONObject(i) ?: return@mapNotNull null
        val url = p.optString("url")
        val title = p.optString("name").trim()
        if (!validProduct(url) || title.isEmpty()) return@mapNotNull null
        val date = runCatching { LocalDate.parse(p.optString("added")) }.getOrNull()
        Product(title, p.optString("type").trim().ifBlank { "Produk" }, p.optString("description"), url,
            date, p.optString("price"), p.optString("example"), p.optString("platforms").ifBlank { "Windows dan Android" })
    }.sortedByDescending { it.fresh }
}

internal fun matchesProduct(kind: String, name: String, details: String, category: String, query: String) =
    (category == "Semua" || kind == category) && listOf(name, kind, details).any { it.contains(query.trim(), ignoreCase = true) }

@Composable
fun Products(reading: Boolean, error: String, choose: (Boolean) -> Unit) {
    val context = LocalContext.current
    val cache = remember { context.getSharedPreferences("catalog", 0) }
    var products by remember {
        mutableStateOf(cache.getString("data", null)?.let { catalog(it) }
            ?: context.assets.open("produk.json").bufferedReader().use { catalog(it.readText()) })
    }
    var retry by remember { mutableIntStateOf(0) }
    var handledRetry by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    LaunchedEffect(retry, Routes.general) {
        if (!Routes.general) {
            status = "Sambungkan VPN untuk memperbarui katalog."
            return@LaunchedEffect
        }
        val manual = retry != handledRetry
        val age = System.currentTimeMillis() - cache.getLong("at", 0)
        status = ""
        if (!manual && age in 0L until 21600000L) return@LaunchedEffect
        refreshing = true
        try {
            products = withContext(Dispatchers.IO) {
                val source = if (manual) "$SOURCE?refresh=${System.currentTimeMillis()}" else SOURCE
                val connection = URL(source).openConnection() as HttpsURLConnection
                try {
                    connection.connectTimeout = 6000
                    connection.readTimeout = 6000
                    connection.instanceFollowRedirects = false
                    if (manual) {
                        connection.useCaches = false
                        connection.setRequestProperty("Cache-Control", "no-cache")
                    }
                    check(connection.responseCode == 200)
                    val text = connection.inputStream.bufferedReader().use { reader ->
                        val out = StringBuilder()
                        val buf = CharArray(4096)
                        while (true) {
                            val n = reader.read(buf)
                            if (n < 0) break
                            check(out.length + n <= 524288)
                            out.append(buf, 0, n)
                        }
                        out.toString()
                    }
                    val list = catalog(text)
                    check(list.isNotEmpty() || JSONArray(text).length() == 0)
                    cache.edit().putString("data", text).putLong("at", System.currentTimeMillis()).apply()
                    list
                } finally { connection.disconnect() }
            }
            handledRetry = retry
            if (manual) status = "Katalog sudah diperbarui."
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            handledRetry = retry
            status = "Katalog gagal diperbarui. Daftar tersimpan tetap ditampilkan."
        } finally { refreshing = false }
    }
    fun visit(url: String) {
        if (url != STORE && !validProduct(url)) return
        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(context, "Browser tidak tersedia.", Toast.LENGTH_SHORT).show()
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("Semua") }
    var detail by remember { mutableStateOf<Product?>(null) }
    var importing by remember { mutableStateOf(false) }
    val categories = (listOf("Semua") + products.map { it.kind }).distinct()
    val active = category.takeIf { it in categories } ?: "Semua"
    val shown = products.filter { matchesProduct(it.kind, it.name, it.details, active, query) }
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Muse Store", Modifier.weight(1f), style = type.headlineSmall)
                TextButton({ retry++ }, enabled = !refreshing && Routes.general) {
                    Text(if (refreshing) "Memperbarui…" else "Perbarui katalog")
                }
            }
            if (status.isNotEmpty()) Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = type.bodySmall)
        }
        item {
            Surface(shape = MaterialTheme.shapes.large, color = Color(0xFF0B594E), contentColor = Color.White) {
                Box(Modifier.fillMaxWidth()) {
                    Image(painterResource(R.drawable.store_hills), null,
                        Modifier.align(Alignment.BottomEnd).fillMaxWidth(.72f))
                    Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                        .45f to Color(0xFF0B594E), .78f to Color.Transparent)))
                    Column(Modifier.padding(16.dp)) {
                        Text("Tambah koleksi", style = type.titleLarge)
                        Text("Impor skill atau prompt dari Lynk.id.", Modifier.fillMaxWidth(.62f).padding(vertical = 8.dp),
                            style = type.bodyMedium)
                        Button({ importing = true }, enabled = !reading, colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFE1F6BD), contentColor = Color(0xFF103E30))) {
                            Text(if (reading) "Membaca…" else "Impor produk")
                        }
                    }
                }
            }
            if (error.isNotEmpty()) Text(error, color = colors.error)
        }
        item {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Cari produk") }, shape = MaterialTheme.shapes.medium)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(categories) { kind ->
                    FilterChip(active == kind, { category = kind }, { Text(kind) })
                }
            }
            Text("${shown.size} produk", style = type.titleMedium)
        }
        items(shown) { p ->
            Surface(onClick = { detail = p }, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(shape = MaterialTheme.shapes.medium, color = colors.primaryContainer) {
                        Icon(tabIcons[if (p.kind == "Prompt") 1 else 3], null, Modifier.padding(12.dp).size(24.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(p.name, style = type.titleMedium)
                        if (p.details.isNotBlank()) Text(p.details, style = type.bodyMedium, maxLines = 3,
                            overflow = TextOverflow.Ellipsis)
                        Text(listOf(p.kind, if (p.fresh) "Baru" else "", p.price).filter { it.isNotBlank() }.joinToString(" · "),
                            style = type.labelMedium, color = colors.primary)
                    }
                    Text("›", style = type.headlineSmall)
                }
            }
        }
        item {
            if (shown.isEmpty()) Text(if (products.isEmpty()) "Belum ada produk." else "Tidak ada produk yang cocok.")
            TextButton({ visit(STORE) }) { Text("Kunjungi toko di Lynk.id ↗") }
        }
    }
    detail?.let { p ->
        AlertDialog({ detail = null }, title = { Text(p.name) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(p.kind + " · " + p.platforms, style = type.labelLarge)
                if (p.details.isNotBlank()) Text(p.details)
                if (p.sample.isNotBlank()) {
                    Text("Contoh hasil", style = type.titleSmall)
                    Text(p.sample)
                }
                if (p.price.isNotBlank()) Text(p.price, style = type.titleMedium)
                Text("Periksa harga dan isi produk di Lynk.id sebelum membeli.", style = type.bodySmall)
            }
        }, confirmButton = { Button({ visit(p.url) }) { Text("Lihat di Lynk.id ↗") } },
            dismissButton = { TextButton({ detail = null }) { Text("Tutup") } })
    }
    if (importing) AlertDialog({ importing = false }, title = { Text("Impor produk") }, text = {
        Text("Pilih jenis berkas .md atau .txt. Periksa isinya sebelum menyimpan ke koleksi Skills.")
    }, confirmButton = {
        Button({ importing = false; choose(true) }) { Text("Skill") }
    }, dismissButton = {
        OutlinedButton({ importing = false; choose(false) }) { Text("Prompt cepat") }
    })
}
