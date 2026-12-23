package app.omux.android;

import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

record TerminalFrame(String text, int foreground, int background, List<Run> runs, String approvalAttention, String reviewToken, String command, String historyCursor) {
    record Run(int start, int length, int foreground, int background, int style) {}

    static TerminalFrame decode(JSONObject snapshot) throws JSONException {
        JSONObject session = snapshot.optJSONObject("session");
        String approvalAttention = session != null && session.optBoolean("canApproveCodexPermission")
                ? session.optString("attentionID", "") : "";
        JSONObject review = session == null ? null : session.optJSONObject("commandPermissionReview");
        String token = review == null || approvalAttention.isEmpty() ? "" : review.optString("token", "");
        String command = token.isEmpty() ? "" : commandRows(snapshot.optJSONArray("lines"));
        StringBuilder history = new StringBuilder();
        JSONArray previous = snapshot.optJSONArray("scrollback");
        if (previous != null) {
            for (int index = Math.max(0, previous.length() - 400); index < previous.length(); index++) {
                history.append(previous.getString(index)).append('\n');
            }
        }
        JSONObject appearance = snapshot.optJSONObject("appearance");
        if (appearance != null && appearance.has("text")) {
            String text = appearance.getString("text");
            JSONArray source = appearance.optJSONArray("runs");
            List<Run> runs = new ArrayList<>();
            if (source != null) {
                for (int index = 0; index < source.length(); index++) {
                    JSONObject item = source.optJSONObject(index);
                    if (item == null) continue;
                    int start = item.optInt("offset", -1);
                    int length = item.optInt("length", 0);
                    if (start < 0 || start > text.length() || length <= 0 || length > text.length() - start) continue;
                    runs.add(new Run(history.length() + start, length, rgb(item, "foreground", 0), rgb(item, "background", 0),
                            item.optInt("style", 0)));
                }
            }
            return new TerminalFrame(history.append(text).toString(), rgb(appearance, "foreground", 0), rgb(appearance, "background", 0),
                    java.util.Collections.unmodifiableList(runs), approvalAttention, token, command, snapshot.optString("historyCursor", ""));
        }
        JSONArray lines = snapshot.getJSONArray("lines");
        int end = lines.length();
        while (end > 0 && lines.getString(end - 1).isEmpty()) end--;
        StringBuilder text = history;
        for (int index = 0; index < end; index++) {
            if (index != 0) text.append('\n');
            text.append(lines.getString(index));
        }
        return new TerminalFrame(text.toString(), 0, 0, java.util.Collections.emptyList(), approvalAttention, token, command, snapshot.optString("historyCursor", ""));
    }

    // Only use the current viewport. History can contain unrelated older requests.
    private static String commandRows(JSONArray lines) throws JSONException {
        if (lines == null) return "";
        int heading = lines.length() - 1;
        while (heading >= 0 && !lines.getString(heading).trim()
                .equals("Would you like to run the following command?")) heading--;
        if (heading < 0) return "";
        StringBuilder result = new StringBuilder();
        for (int index = heading + 1; index < lines.length(); index++) {
            String row = lines.getString(index);
            if (row.trim().matches("^[›>]?\\s*\\d+\\. Yes, proceed \\(y\\)$")) {
                while (result.length() > 0 && result.charAt(result.length() - 1) == '\n')
                    result.setLength(result.length() - 1);
                return result.toString();
            }
            if (result.length() == 0) {
                if (row.trim().startsWith("$ ")) result.append(row.substring(row.indexOf("$ ") + 2));
            } else result.append('\n').append(row);
            if (result.length() > 65536) return "";
        }
        return "";
    }

    int canvasColor() { return background == 0 ? 0xff142239 : background; }
    int textColor() { return readable(foreground == 0 ? 0xffe7edf4 : foreground, canvasColor()); }

    // Preserve the agent's palette where possible, including reverse-video runs.
    static int readable(int ink, int paper) {
        if (androidx.core.graphics.ColorUtils.calculateContrast(ink, paper) >= 4.5) return ink;
        int target = android.graphics.Color.luminance(paper) > 0.179f ? 0xff000000 : 0xffffffff;
        for (int step = 1; step < 10; step++) {
            int adjusted = androidx.core.graphics.ColorUtils.blendARGB(ink, target, step / 10f);
            if (androidx.core.graphics.ColorUtils.calculateContrast(adjusted, paper) >= 4.5) return adjusted;
        }
        return target;
    }

    CharSequence styledText() {
        if (runs.isEmpty()) return text;
        SpannableString styled = new SpannableString(text);
        int base = textColor();
        for (Run run : runs) {
            int start = run.start();
            int end = start + run.length();
            int flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;
            int ink = readable(run.foreground() == 0 ? base : run.foreground(),
                    run.background() == 0 ? canvasColor() : run.background());
            if (ink != base) styled.setSpan(new ForegroundColorSpan(ink), start, end, flags);
            if (run.background() != 0) styled.setSpan(new BackgroundColorSpan(run.background()), start, end, flags);
            int face = ((run.style() & 1) != 0 ? Typeface.BOLD : 0) | ((run.style() & 64) != 0 ? Typeface.ITALIC : 0);
            if (face != 0) styled.setSpan(new StyleSpan(face), start, end, flags);
            if ((run.style() & 2) != 0) styled.setSpan(new UnderlineSpan(), start, end, flags);
            if ((run.style() & 128) != 0) styled.setSpan(new StrikethroughSpan(), start, end, flags);
        }
        return styled;
    }

    private static int rgb(JSONObject item, String key, int fallback) {
        int value = item.optInt(key, -1);
        return value >= 0 && value <= 0xffffff ? 0xff000000 | value : fallback;
    }
}
