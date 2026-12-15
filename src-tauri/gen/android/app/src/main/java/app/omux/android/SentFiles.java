package app.omux.android;

import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class SentFiles {
    record Entry(String path, long time, boolean temporary) {
        boolean expired() { return temporary && System.currentTimeMillis() - time >= 900_000L; }
        String quotedPath() { return "'" + path.replace("'", "'\\''") + "' "; }
    }

    private final SharedPreferences store;
    private final String prefix;

    SentFiles(SharedPreferences store, String account, String device) {
        this.store = store;
        prefix = account + ":" + device + ":";
    }

    boolean matches(String account, String device) { return prefix.equals(account + ":" + device + ":"); }

    static boolean windows(String path) {
        return path.length() > 3 && Character.isLetter(path.charAt(0)) && path.startsWith(":\\", 1);
    }

    void add(String path, boolean temporary) {
        if ((!path.startsWith("/") && !windows(path)) || path.codePoints().anyMatch(Character::isISOControl)) return;
        long now = System.currentTimeMillis();
        store.edit().putLong(prefix + path, temporary ? -now : now).apply();
        entries();
    }

    List<Entry> entries() {
        var files = new ArrayList<Entry>();
        var edit = store.edit();
        for (var value : store.getAll().entrySet()) {
            String key = value.getKey();
            if (!key.startsWith(prefix) || !(value.getValue() instanceof Long time)) continue;
            Entry file = new Entry(key.substring(prefix.length()), Math.abs(time), time < 0);
            if (file.expired()) edit.remove(key);
            else files.add(file);
        }
        files.sort(Comparator.comparingLong(Entry::time).reversed());
        while (files.size() > 200) edit.remove(prefix + files.remove(files.size() - 1).path());
        edit.apply();
        return files;
    }

    void clear() {
        var edit = store.edit();
        for (String key : store.getAll().keySet()) if (key.startsWith(prefix)) edit.remove(key);
        edit.apply();
    }
}
