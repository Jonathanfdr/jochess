package br.com.jochess.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    private fun data(vararg r: Record) = BackupData(createdAt = 1, tables = mapOf("attempts" to r.toList()))

    @Test fun roundTrip() {
        val d = data(Record("a", 1, "{}"))
        val out = ByteArrayOutputStream()
        BackupCodec.write(d, out)
        assertEquals(d, BackupCodec.read(ByteArrayInputStream(out.toByteArray())))
    }

    @Test fun rejectsGarbageAndTruncation() {
        assertTrue(runCatching { BackupCodec.read(ByteArrayInputStream("hello".toByteArray())) }.exceptionOrNull() is BackupException)
        val out = ByteArrayOutputStream()
        BackupCodec.write(data(Record("a", 1, "x".repeat(5000))), out)
        val cut = out.toByteArray().copyOf(60)
        assertTrue(runCatching { BackupCodec.read(ByteArrayInputStream(cut)) }.exceptionOrNull() is BackupException)
    }

    @Test fun mergeIsUnionNewestWinsAndIdempotent() {
        val a = data(Record("1", 10, "old"), Record("2", 5, "only-a"))
        val b = data(Record("1", 20, "new"), Record("3", 1, "only-b"))
        val m = Merge.merge(a, b)
        assertEquals(listOf("new", "only-a", "only-b"), m.tables.getValue("attempts").map { it.body })
        assertEquals(m, Merge.merge(b, a))
        assertEquals(m, Merge.merge(m, b))
    }
}
