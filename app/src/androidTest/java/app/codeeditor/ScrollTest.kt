package app.codeeditor

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ScrollTest {
    private fun editor(view: View): CodeEditText? {
        if (view is CodeEditText) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            editor(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    @Test fun scrollPastEmbeddedDataAndSave() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val file = File.createTempFile("scroll", ".html", ctx.cacheDir)
        val block = "<p>Test</p>\n".repeat(800)
        val raw = block + "<img src=\"data:image/png;base64," + "A".repeat(300000) + "\">\n" + block
        file.writeText(raw)
        val activity = inst.startActivitySync(Intent(ctx, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.fromFile(file)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        try {
            val deadline = SystemClock.uptimeMillis() + 10000
            var loaded = false
            while (!loaded && SystemClock.uptimeMillis() < deadline) {
                inst.waitForIdleSync()
                inst.runOnMainSync { loaded = editor(activity.window.decorView)?.length() == raw.length }
                if (!loaded) SystemClock.sleep(30)
            }
            assertTrue(loaded)
            for (line in listOf(790, 805, 790, 810)) {
                inst.runOnMainSync {
                    val ed = editor(activity.window.decorView)!!
                    assertTrue(ed.wrap)
                    ed.scrollTo(0, ed.layout.getLineTop(line))
                    assertEquals(802 to 1, ed.lineCol(raw.length - block.length))
                }
                inst.waitForIdleSync()
            }
            inst.runOnMainSync {
                val ed = editor(activity.window.decorView)!!
                ed.replaceRaw(0, 0, "<!-- edited -->\n")
                activity.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_S, 0, KeyEvent.META_CTRL_ON))
            }
            val expected = "<!-- edited -->\n" + raw
            val saveDeadline = SystemClock.uptimeMillis() + 5000
            while (file.length() != expected.length.toLong() && SystemClock.uptimeMillis() < saveDeadline) {
                SystemClock.sleep(30)
            }
            assertTrue("Saved HTML must preserve the full embedded data", file.readText() == expected)
        } finally {
            inst.runOnMainSync { activity.finish() }
            file.delete()
        }
    }

    @Test fun checkpointsOnEitherSideOfNewlines() {
        val raw = "a".repeat(4095) + "\n" + "b".repeat(4096) + "\n\n" + "c".repeat(9000)
        val index = LineIndex()
        assertEquals(4, index.prepare(raw))
        for (offset in listOf(8193, 4096, 8192, raw.length, 4095, 0, 8194)) {
            val prefix = raw.take(offset)
            val expected = LineIndex.Position(1 + prefix.count { it == '\n' }, prefix.lastIndexOf('\n') + 1)
            assertEquals(expected, index.positionAt(raw, offset))
        }
    }

    @Test fun wrapFallbackHandlesEmbeddedDataAndMinifiedLines() {
        fun needsWrap(s: String) = Fold.needsWrap(s, Fold.find(s))
        assertFalse(needsWrap("short line\n".repeat(10000)))
        assertFalse(needsWrap("A".repeat(2048)))
        assertTrue(needsWrap("A".repeat(100000)))
        assertTrue(needsWrap(("A".repeat(4096) + "\n").repeat(20)))
        assertTrue(needsWrap("x = 1; ".repeat(1000)))
    }

    @Test fun foldedTextSurvivesLoadingEditingAndTabSwitches() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val head = "<body>\n"
        val raw = head + "<img src=\"data:image/png;base64," + "A".repeat(1500000) + "\">\n</body>"
        val folds = Fold.find(raw)
        val index = LineIndex()
        assertEquals(3, index.prepare(raw))
        inst.runOnMainSync {
            val ed = CodeEditText(inst.targetContext)
            ed.loadText(head, index)
            ed.setSelection(2)
            ed.appendLoaded(Fold.apply(raw, folds, head.length, raw.length))
            assertEquals(2, ed.selectionStart)
            assertEquals(raw, ed.text.toString())
            assertArrayEquals(folds.single(), ed.folds().single())
            assertEquals(3 to 8, ed.lineCol(ed.length()))
            ed.replaceRaw(0, 0, "\n")
            assertEquals(4 to 8, ed.lineCol(ed.length()))
            val saved = ed.text.toString()
            val ranges = ed.folds()
            ed.loadText("other", LineIndex())
            assertEquals(1 to 6, ed.lineCol(5))
            ed.loadText(Fold.apply(saved, ranges, 0, saved.length), index)
            assertEquals("\n" + raw, ed.text.toString())
            assertEquals(4 to 8, ed.lineCol(ed.length()))
            ed.replaceRaw(0, 1, "")
            assertEquals(3 to 8, ed.lineCol(ed.length()))
        }
    }
}
