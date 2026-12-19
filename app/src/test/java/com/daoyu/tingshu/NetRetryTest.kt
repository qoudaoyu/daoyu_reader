package com.daoyu.tingshu

import com.daoyu.tingshu.data.BookImporter
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** 多角色模式下网络瞬断：不暂停，自动重连后接着读。离线（旁白走 Edge，网络失败是模拟的）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NetRetryTest {
    @OptIn(DelicateCoroutinesApi::class)
    @Test fun networkBlipDoesNotPause() {
        val app = App.instance
        app.tts.skipPlaybackForTest = true
        app.tts.freeVoicesForTest = true
        app.tts.clearCache()
        val text = "第一章 雨夜\n江南的雨总是来得没有道理。前一刻还是满天碎金，后一刻檐角便挂满了水帘。\n沈砚之撑着一把旧伞，站在渡口的老槐树下。\n"
        val book = runBlocking { (app.importer.import("断网测试.txt", text.toByteArray().inputStream()) as BookImporter.Result.Ok).book }
        runBlocking { app.db.books().setDramaMode(book.id, true) }
        val msgs = java.util.Collections.synchronizedList(ArrayList<String>())
        val played = java.util.Collections.synchronizedList(ArrayList<Int>())
        app.tts.onPlay = { seg, _ -> played.add(seg.start) }
        val job = GlobalScope.launch(Dispatchers.Unconfined) { app.tts.messages.collect { msgs.add(it) } }
        val statuses = java.util.Collections.synchronizedList(ArrayList<String>())
        val job2 = GlobalScope.launch(Dispatchers.Unconfined) { app.tts.state.collect { if (it.status.isNotEmpty()) statuses.add(it.status) } }
        // one synth call tries 3 times: 8 failures = the prefetch fails, the immediate retry fails, the next one after a wait works
        app.tts.netFailuresForTest = 8
        app.tts.start(runBlocking { app.db.books().get(book.id)!! }, 0, 0)
        val t = System.currentTimeMillis()
        var last = ""
        while (msgs.isEmpty() && System.currentTimeMillis() - t < 90_000) {
            // retry waits are delay()s on the main looper: let Robolectric's clock run them
            ShadowLooper.idleMainLooper(500, java.util.concurrent.TimeUnit.MILLISECONDS); Thread.sleep(50)
            val st = app.tts.state.value.toString(); if (st != last) { println("NETRETRY state $st"); last = st }
        }
        job.cancel(); job2.cancel()
        println("NETRETRY msgs=$msgs played=$played statuses=${statuses.distinct()}")
        app.tts.stop()
        assertEquals(listOf("全书已读完"), msgs.toList())
        assertTrue(played.isNotEmpty() && played.first() == 0)
        assertEquals(0, app.tts.netFailuresForTest)                     // every simulated failure was hit
        assertTrue(statuses.any { it.startsWith("网络不稳定") })          // and it reconnected instead of pausing
    }

    /** 息屏时一直断网：不暂停，等网络回来后自己接着读，并提示是系统后台断网。 */
    @OptIn(DelicateCoroutinesApi::class)
    @Test fun screenOffCutWaitsAndResumes() {
        val app = App.instance
        val watch = com.daoyu.tingshu.tts.BackgroundWatch
        app.tts.skipPlaybackForTest = true
        app.tts.freeVoicesForTest = true
        app.tts.clearCache()
        val text = "第一章 雨夜\n江南的雨总是来得没有道理。前一刻还是满天碎金。\n"
        val book = runBlocking { (app.importer.import("息屏断网.txt", text.toByteArray().inputStream()) as BookImporter.Result.Ok).book }
        runBlocking { app.db.books().setDramaMode(book.id, true) }
        val msgs = java.util.Collections.synchronizedList(ArrayList<String>())
        val job = GlobalScope.launch(Dispatchers.Unconfined) { app.tts.messages.collect { msgs.add(it) } }
        watch.screenForTest(false)
        app.tts.netFailuresForTest = 18   // prefetch (3) + quick retries (5 x 3) all fail, the first wait-for-network try works
        app.tts.start(runBlocking { app.db.books().get(book.id)!! }, 0, 0)
        val t = System.currentTimeMillis()
        while (msgs.isEmpty() && System.currentTimeMillis() - t < 120_000) {
            ShadowLooper.idleMainLooper(1000, java.util.concurrent.TimeUnit.MILLISECONDS); Thread.sleep(30)
        }
        job.cancel()
        watch.screenForTest(true)
        println("NETRETRY2 msgs=$msgs log=${watch.recent().take(12)} st=${app.tts.state.value.status}")
        app.tts.stop()
        assertEquals(listOf("全书已读完"), msgs.toList())
        assertTrue(watch.cutOff.value)
        watch.clearCutOff()
    }
}
