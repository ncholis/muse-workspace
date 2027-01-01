package id.ncholis.muse

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class MoveTest {
    private fun sample(name: String) = File("../core/testdata/$name").readBytes()

    /** Isi JSON tanpa bergantung pada urutan kuncinya. */
    private fun plain(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { plain(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { plain(value.get(it)) }
        is Number -> value.toLong()
        else -> value
    }

    @Test fun berkasSamaDenganContohYangDibacaWindows() {
        val salt = ByteArray(16) { it.toByte() }
        val nonce = ByteArray(12) { (16 + it).toByte() }
        assertArrayEquals(sample("pindah-android.mwb"),
            sealMove(sample("pindah-android.json"), "kata sandi é panjang".toCharArray(), salt, nonce))
        assertThrows(IllegalArgumentException::class.java) { sealMove(ByteArray(1), "pendek".toCharArray()) }
    }

    @Test fun isiBerkasSesuaiContoh() {
        val cookie = MovedCookie("sid", "rahasia=1", "muse.ai", "/", true, true, 1893456000)
        val json = moveJson(listOf(MovedAccount("a1", "Kérja 😀", "uji, hp,", true, listOf(cookie))), emptyList())
        assertEquals(plain(JSONObject(sample("pindah-android.json").decodeToString())), plain(JSONObject(json.toString())))
    }

    @Test fun akunTanpaSesiDanGrupnyaTetapTertulis() {
        val accounts = listOf(MovedAccount("a", "A", "", false, emptyList()), MovedAccount("b", "B", "", false, emptyList()))
        val json = moveJson(accounts, listOf(MovedGroup("group-1", "Tim", listOf("a", "b"), mapOf("b" to "Penguji"))))
        assertEquals(0, json.getJSONObject("cookies").length())
        val group = json.getJSONArray("groups").getJSONObject(0)
        assertEquals("network", group.getString("mode"))
        assertEquals("Penguji", group.getJSONObject("roles").getString("b"))
    }

    @Test fun atributCookieTerbaca() {
        assertEquals(MovedCookie("sid", "a=b", ".muse.ai", "/x", true, true, 1893456000),
            movedCookie("sid=a=b; domain=.muse.ai; path=/x; expires=Tue, 01 Jan 2030 00:00:00 GMT; secure; httponly; samesite=lax"))
        assertEquals(MovedCookie("sid", "", "muse.ai", "/", false, false, null), movedCookie("sid="))
        assertNull(movedCookie("rusak"))
    }
}
