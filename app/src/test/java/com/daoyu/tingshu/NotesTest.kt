package com.daoyu.tingshu

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.daoyu.tingshu.data.AppDatabase
import com.daoyu.tingshu.data.BookNote
import com.daoyu.tingshu.reader.Marks
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 划线 / 想法：选句、合并、命中，以及 3 → 4 数据库迁移不丢旧数据。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotesTest {
    private fun sentence(body: String, at: String): String {
        val r = Marks.sentenceAt(body, body.indexOf(at))
        return body.substring(r.first, r.last + 1)
    }

    @Test fun sentenceSelection() {
        val body = "我之所以这么做，跟我之前的工作经历有很大关系。我曾做过5年知乎制作人，接触过成百上千位作者。“你来了？”他问。\n　　遗憾的是，我见过太多作者。"
        assertEquals("我之所以这么做，跟我之前的工作经历有很大关系。", sentence(body, "工作"))
        assertEquals("我曾做过5年知乎制作人，接触过成百上千位作者。", sentence(body, "知乎"))
        assertEquals("“你来了？”", sentence(body, "你来"))
        assertEquals("他问。", sentence(body, "他问"))
        assertEquals("遗憾的是，我见过太多作者。", sentence(body, "遗憾"))
        // no sentence end at all: whole paragraph up to the length cap
        assertEquals("没有标点的一段话", sentence("没有标点的一段话", "标点"))
        val long = "长".repeat(1000)
        val r = Marks.sentenceAt(long, 500)
        assertEquals(240, r.last + 1 - r.first)
    }

    private fun n(id: Long, s: Int, e: Int, note: String = "", ch: Int = 0) =
        BookNote(id = id, bookId = 1, chapter = ch, startOff = s, endOff = e, text = "", note = note)

    @Test fun mergeAndHit() {
        val marks = listOf(n(1, 10, 20), n(2, 18, 30), n(3, 40, 50), n(4, 25, 28, "想法"), n(5, 0, 100, ch = 1))
        // overlaps 1, which chains to 2; notes and other chapters stay separate
        val (s, e, absorbed) = Marks.mergeUnderline(marks, 0, 5, 12)
        assertEquals(5, s); assertEquals(30, e); assertEquals(listOf(1L, 2L), absorbed.sorted())
        // touching ranges merge too
        assertEquals(Triple(35, 50, listOf(3L)), Marks.mergeUnderline(marks, 0, 35, 40))
        assertEquals(4L, Marks.markAt(marks, 0, 26)?.id)   // note wins over the underline around it
        assertEquals(1L, Marks.markAt(marks, 0, 12)?.id)
        assertNull(Marks.markAt(marks, 0, 30))             // end is exclusive
        assertNull(Marks.markAt(marks, 0, 35))
    }

    @Test fun migrate3to4KeepsData() = runBlocking {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val name = "migrate_test.db"
        ctx.deleteDatabase(name)
        SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }, null).use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS `books` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `author` TEXT NOT NULL, `format` TEXT NOT NULL, `sourceName` TEXT NOT NULL, `fileSize` INTEGER NOT NULL, `coverPath` TEXT, `chapterCount` INTEGER NOT NULL, `totalChars` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, `lastReadAt` INTEGER NOT NULL, `readChapter` INTEGER NOT NULL, `readOffset` INTEGER NOT NULL, `progress` REAL NOT NULL, `ttsEngine` TEXT, `ready` INTEGER NOT NULL, `dramaMode` INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `chapters` (`bookId` INTEGER NOT NULL, `idx` INTEGER NOT NULL, `title` TEXT NOT NULL, `charCount` INTEGER NOT NULL, `startChar` INTEGER NOT NULL, PRIMARY KEY(`bookId`, `idx`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `bookId` INTEGER NOT NULL, `chapter` INTEGER NOT NULL, `offset` INTEGER NOT NULL, `chapterTitle` TEXT NOT NULL, `snippet` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_bookId` ON `bookmarks` (`bookId`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `tts_usage` (`month` TEXT NOT NULL, `engine` TEXT NOT NULL, `chars` INTEGER NOT NULL, `requests` INTEGER NOT NULL, `audioTokens` INTEGER NOT NULL, `billedChars` INTEGER NOT NULL, PRIMARY KEY(`month`, `engine`))")
            db.execSQL("INSERT INTO books VALUES (7, '旧书', '', 'txt', 'a.txt', 10, NULL, 1, 10, 0, 0, 0, 3, 0.5, NULL, 1, 1)")
            db.execSQL("INSERT INTO bookmarks VALUES (1, 7, 0, 3, '第一章', '片段', 0)")
            db.version = 3
        }
        val room = Room.databaseBuilder(ctx, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_3_4).allowMainThreadQueries().build()
        assertEquals("旧书", room.books().get(7)?.title)
        assertEquals(true, room.books().get(7)?.dramaMode)
        assertEquals(1, room.bookmarks().observe(7).first().size)
        val id = room.notes().insert(BookNote(bookId = 7, chapter = 0, startOff = 2, endOff = 6, text = "abcd", note = "好"))
        assertEquals("好", room.notes().get(id)?.note)
        assertEquals(1, room.notes().observe(7).first().size)
        room.close()
    }
}

/** Edge 的 Sec-MS-GEC v2：格式固定，5 分钟内不变，跨 5 分钟才变。 */
class EdgeTokenTest {
    @Test fun tokenShape() {
        val t0 = com.daoyu.tingshu.tts.EdgeDrm.token(1_790_000_100L, "6A5AA1D4EAFF4E9FB37E23D68491D6F4")
        org.junit.Assert.assertTrue(t0, Regex("[0-9A-F]{16}-[0-9A-F]{64}").matches(t0))
        assertEquals(t0, com.daoyu.tingshu.tts.EdgeDrm.token(1_790_000_100L + 150, "6A5AA1D4EAFF4E9FB37E23D68491D6F4"))
        org.junit.Assert.assertNotEquals(t0, com.daoyu.tingshu.tts.EdgeDrm.token(1_790_000_100L + 300, "6A5AA1D4EAFF4E9FB37E23D68491D6F4"))
    }
}
