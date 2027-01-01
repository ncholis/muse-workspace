package id.ncholis.muse

import org.junit.Assert.*
import org.junit.Test

class CodesTest {
    @Test fun kodeDikenaliDariDaftarDanTeksAjakan() {
        assertEquals(listOf("ABC1DE", "abc1de", "XYZ9AB", "QRS2TU") to 0, parseCodes("ABC1DE\r\nabc1de\nABC1DE\n\nXYZ9AB, QRS2TU"))
        val invite = "Check out Muse, your personal AI agent. Redeem my code in Settings within 48 hours of joining.\n\nCode: GHI3JK\nhttps://muse.ai/join"
        assertEquals(listOf("GHI3JK") to 2, parseCodes(invite))
        assertEquals(emptyList<String>() to 2, parseCodes("ini bukan kode\n<b>x</b>"))
        assertEquals(emptyList<String>() to 1, parseCodes(",;"))
    }

    @Test fun csvMenjagaTandaKutipDanTidakMemuatRumus() {
        val csv = codesCsv(listOf(InviteCode("=HYPERLINK(\"x\")", "ABC1DE", used = 2, max = 30, left = 28), InviteCode("Daftar saya", "-XYZ9")))
        assertEquals("\uFEFFakun,kode,terpakai,maksimal,sisa\r\n\"'=HYPERLINK(\"\"x\"\")\",\"ABC1DE\",\"2\",\"30\",\"28\"\r\n\"Daftar saya\",\"'-XYZ9\",\"\",\"\",\"\"\r\n", csv)
    }

    @Test fun sisaTokenDibacaDariLabelMuse() {
        assertEquals("Sisa 2,5 miliar token tambahan", tokensLeft("5% used (2.5B tokens left)"))
        assertEquals("Sisa 900 token tambahan", tokensLeft("5% used (900 tokens left)"))
        assertEquals("", tokensLeft("5% used"))
    }

    @Test fun keteranganKode() {
        assertEquals("Kerja · terpakai 2 dari 30", InviteCode("Kerja", "ABC1DE", used = 2, max = 30, left = 28).note)
        assertEquals("Kerja · habis", InviteCode("Kerja", "ABC1DE", used = 30, max = 30, left = 0).note)
        assertEquals("Daftar saya", InviteCode("Daftar saya", "ABC1DE", own = true).note)
    }
}
