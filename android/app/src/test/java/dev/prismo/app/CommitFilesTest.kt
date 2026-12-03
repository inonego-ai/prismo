package dev.prismo.app

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Test

class CommitFilesTest {
    private val gson = Gson()

    @Test
    fun commitFileMetadataIncludesBodyAndChangeKinds() {
        val data = gson.fromJson(
            """{"body":"Why","changes":[{"path":"removed.png","kind":"deleted"},""" +
                """{"path":"after.png","previousPath":"before.png","kind":"renamed"}]}""",
            CommitFiles::class.java
        )
        assertEquals("Why", data.body)
        assertEquals(listOf("deleted", "renamed"), data.changes.map { it.kind })
        assertEquals("before.png", data.changes.last().previousPath)
    }
}
