package app.omux.android;

import static org.junit.Assert.*;

import android.view.View;
import android.widget.HorizontalScrollView;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.qrcode.QRCodeWriter;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class WorkspaceMobileTest {
    @Test public void terminalPathsKeepReadableContrast() {
        for (int paper : new int[]{0xff141517, 0xffffffff, 0xff777777}) {
            int result = TerminalFrame.readable(0xff252627, paper);
            assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(result, paper) >= 4.5);
        }
        assertEquals(0xffb8dfff, TerminalFrame.readable(0xffb8dfff, 0xff141517));
    }

    @Test public void windowsReceiptsRecognizeDrivePaths() {
        assertTrue(SentFiles.windows("D:\\work\\agent's image.png"));
        assertFalse(SentFiles.windows("D:relative"));
        assertFalse(SentFiles.windows("/tmp/clip.mov"));
    }

    @Test public void pairedWindowsHost() throws Exception {
        String link = InstrumentationRegistry.getArguments().getString("windowsPairing");
        org.junit.Assume.assumeNotNull(link);
        try (TerminalClient client = new TerminalClient()) {
            client.connect(Pairing.parse(link));
            var terminal = client.sessions().get(0);
            assertEquals("Demo", terminal.title());
            assertEquals("Windows terminal", client.screen(terminal.id()).text());
            client.send(terminal.id(), "demo", null);
            var receipt = client.upload(terminal.id(), "photo.jpg", "", "keepBoth", false,
                    new java.io.ByteArrayInputStream(new byte[]{1,2,3}), 64, bytes -> {});
            assertTrue(receipt.path().endsWith("photo.jpg"));
            client.pasteReceived(terminal.id(), receipt.path());
            for (int i = 0; i < 20 && client.previewPorts().isEmpty(); i++) Thread.sleep(75);
            int port = client.previewPorts().get(0);
            client.openPreview(port);
            client.previewOutput().write("GET / HTTP/1.0\r\nHost: localhost\r\nConnection: close\r\n\r\n"
                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            client.previewOutput().flush();
            var reader = new java.io.BufferedReader(new java.io.InputStreamReader(client.previewInput()));
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) { }
            char[] body = new char[18];
            int count = 0;
            while (count < body.length) {
                int read = reader.read(body, count, body.length - count);
                if (read < 0) break;
                count += read;
            }
            assertEquals("Windows preview OK", new String(body));
        }
    }

    @Test public void sentFilesUseConfirmedPathsAndStayScoped() {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var prefs = context.getSharedPreferences("test-receipts", 0);
        prefs.edit().clear().commit();
        var first = new SentFiles(prefs, "me", "mac");
        var other = new SentFiles(prefs, "me", "other");
        first.add("/tmp/agent's file (1).png", false);
        first.add("partial.png", false);
        first.add("/tmp/unsafe\rinput", true);
        assertTrue(other.entries().isEmpty());
        assertTrue(new SentFiles(prefs, "different", "mac").entries().isEmpty());
        var restored = new SentFiles(prefs, "me", "mac").entries();
        assertEquals(1, restored.size());
        assertEquals("'/tmp/agent'\\''s file (1).png' ", restored.get(0).quotedPath());
        first.add("/tmp/agent's file (1).png", false);
        assertEquals(1, first.entries().size());
        other.add("/tmp/photo.png", true);
        first.clear();
        assertTrue(first.entries().isEmpty());
        assertTrue(other.entries().get(0).temporary());
        assertTrue(new SentFiles.Entry("/tmp/photo.png", 1, true).expired());
        other.clear();
    }

    private static void layout(View view) {
        view.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, 720, 800);
    }

    @Test public void readingAndJumpSurviveOutputReplacement() {
        var runner = InstrumentationRegistry.getInstrumentation();
        runner.runOnMainSync(() -> {
            var context = runner.getTargetContext();
            var scroll = new TerminalScrollView(context);
            var horizontal = new HorizontalScrollView(context);
            var output = new TerminalScrollView.Output(context);
            horizontal.addView(output);
            scroll.addView(horizontal);
            scroll.beforeFrame(true);
            output.setText("line\n".repeat(150));
            layout(scroll);
            assertTrue(scroll.getScrollY() > 1000);
            assertFalse(scroll.canScrollVertically(1));
            scroll.scrollTo(0, 515);
            scroll.beforeFrame(true);
            output.setText("new line\n".repeat(180));
            layout(scroll);
            assertEquals(515, scroll.getScrollY());
            scroll.latest();
            output.setText("more\n".repeat(200));
            layout(scroll);
            assertFalse(scroll.canScrollVertically(1));
            assertTrue(scroll.getScrollY() > 1000);
        });
    }

    @Test public void focusedOutputCannotPullLiveSessionToFirstLine() {
        var runner = InstrumentationRegistry.getInstrumentation();
        var target = new TerminalScrollView[1];
        runner.runOnMainSync(() -> {
            var context = runner.getTargetContext();
            var scroll = new TerminalScrollView(context);
            target[0] = scroll;
            scroll.setFillViewport(true);
            var horizontal = new HorizontalScrollView(context);
            var output = new TerminalScrollView.Output(context);
            horizontal.addView(output);
            scroll.addView(horizontal);
            output.setText("history\n".repeat(400) + "Idle");
            layout(scroll);
            assertTrue(output.requestFocusFromTouch());
            scroll.scrollTo(0, 515);
            scroll.beforeFrame(true);
            output.setText("history\n".repeat(400) + "Starting");
            layout(scroll);
            output.onPreDraw();
            assertEquals(515, scroll.getScrollY());
            scroll.fling(-6000);
            scroll.latest();
            layout(scroll);
            for (int i = 0; i < 4; i++) {
                scroll.beforeFrame(true);
                output.setText("history\n".repeat(401 + i) + "Working " + i);
                layout(scroll);
                output.onPreDraw();
                scroll.computeScroll();
                assertFalse("Frame " + i + " left the bottom", scroll.canScrollVertically(1));
            }
        });
        // A cursor request can start a smooth scroll after layout is complete.
        android.os.SystemClock.sleep(350);
        runner.runOnMainSync(() -> {
            target[0].computeScroll();
            assertFalse("A deferred scroll left the bottom", target[0].canScrollVertically(1));
        });
    }

    @Test public void namesAreNotShellTitlesAndOrderIsStable() throws Exception {
        var items = new JSONArray();
        for (String id : new String[] {"b","a"}) {
            items.put(new JSONObject().put("id",id).put("workspaceID", "project")
                    .put("title","an unrelated command").put("directory","/repo/path")
                    .put("workspaceName","Mobile").put("gitBranch","feat/test")
                    .put("isRunning",true).put("activity","idle").put("uploadLimitBytes",67108864));
        }
        items.put(new JSONObject().put("id","c").put("title","some command")
                .put("directory","/old/Docs").put("isRunning",false));
        var sessions = TerminalClient.decodeSessions(items);
        assertEquals("b", sessions.get(0).id());
        assertEquals("Mobile", sessions.get(0).title());
        assertEquals("Mobile · 2", sessions.get(1).title());
        assertEquals("Idle", sessions.get(1).status());
        assertEquals("feat/test", sessions.get(1).branch());
        assertEquals(64, sessions.get(1).limitMB());
        assertEquals("Docs", sessions.get(2).title());
        assertEquals(16, sessions.get(2).limitMB());
    }

    @Test public void invertedScreenshotWithSmallQrIsReadable() throws Exception {
        String code = new Pairing("example.com", 1234, new byte[32], true).link();
        var qr = new QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 360, 360);
        int[] pixels = new int[1080 * 2400];
        for (int y = 0; y < 360; y++) for (int x = 0; x < 360; x++)
            pixels[(y + 960) * 1080 + 450 + x] = qr.get(x,y) ? 0xffffffff : 0xff000000;
        assertEquals(code, PairingScannerActivity.decodePairingCode(new RGBLuminanceSource(1080, 2400, pixels)));
    }
}
