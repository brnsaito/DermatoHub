package br.com.saitovet.dermatohub.export

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class TranscriptExportTest {
    @Test fun preservesUnicodeAndWhitespace() {
        val raw = "  Não\r\nPele e orelha.\n"
        assertArrayEquals(byteArrayOf(32, 32, 78, -61, -93, 111, 13, 10, 80, 101, 108, 101,
            32, 101, 32, 111, 114, 101, 108, 104, 97, 46, 10), TranscriptExport.bytes(raw))
    }

    @Test fun emptyResultExportsEmptyFile() {
        assertArrayEquals(byteArrayOf(), TranscriptExport.bytes(""))
    }
}
