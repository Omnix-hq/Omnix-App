package app.omux.android;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;

final class TerminalNotifications {
    private static final int LIMIT = 100;

    record Event(String id, String device, String terminal, String title, String detail, long time, boolean read) {}

    private TerminalNotifications() {}

    static String reason(String activity, String action, boolean needsMac) {
        if (needsMac) {
            return "auth".equals(action) ? "Sign-in is needed on your Mac."
                    : "Review this permission request on your Mac.";
        }
        return switch (activity) {
            case "blocked" -> switch (action) {
                case "question" -> "The coding agent is waiting for your answer.";
                case "permission" -> "The coding agent is waiting for permission.";
                case "auth" -> "The coding agent needs you to sign in.";
                default -> "The terminal is waiting for input. Open it to review the prompt.";
            };
            case "done" -> "The task finished. Open the terminal to review its output.";
            case "error" -> "The task reported an error. Open the terminal to see what failed.";
            default -> null;
        };
    }

    static Event fromTerminal(String device, TerminalClient.Terminal terminal) {
        if (!terminal.inInbox() || terminal.attentionId().isEmpty()) return null;
        String reason = reason(terminal.activity(), terminal.codexAction(), terminal.requiresMacReview());
        String title = terminal.title().trim();
        if (title.codePointCount(0, title.length()) > 96) {
            title = title.substring(0, title.offsetByCodePoints(0, 95)) + "…";
        }
        return new Event(terminal.attentionId(), device, terminal.id(), title, reason, System.currentTimeMillis(), false);
    }

    static synchronized boolean remember(Context context, String owner, List<Event> incoming) {
        return rememberIf(context, owner, incoming, () -> true);
    }

    static synchronized boolean rememberIf(Context context, String owner, List<Event> incoming, BooleanSupplier allowed) {
        if (owner == null || owner.isEmpty() || incoming.isEmpty() || !allowed.getAsBoolean()) return false;
        var events = load(context, owner);
        var deleted = deleted(context, owner);
        boolean changed = false;
        for (Event item : incoming) {
            if (item == null || item.detail() == null || deleted.contains(key(item.id()))) continue;
            Event prior = events.get(key(item.id()));
            if (prior != null && (item.title().isEmpty() || item.title().equals(prior.title())
                    && item.detail().equals(prior.detail()) && item.device().equalsIgnoreCase(prior.device()))) continue;
            Event saved = prior == null ? item : new Event(item.id(), item.device(), item.terminal(), item.title(),
                    item.detail(), prior.time(), prior.read());
            events.put(key(item.id()), saved);
            changed = true;
        }
        if (changed) save(context, owner, events, null);
        return changed;
    }

    static synchronized List<Event> history(Context context, String owner) {
        if (owner == null || owner.isEmpty()) return List.of();
        return load(context, owner).values().stream()
                .sorted(java.util.Comparator.comparingLong(Event::time).reversed()).collect(java.util.stream.Collectors.toList());
    }

    // Only a successful snapshot of this computer can resolve its prior requests.
    static synchronized boolean reconcile(Context context, String owner, String device,
                                          List<TerminalClient.Terminal> sessions) {
        if (owner == null || owner.isEmpty() || device == null || device.isEmpty()) return false;
        var events = load(context, owner);
        if (events.isEmpty()) return false;
        var live = new LinkedHashSet<String>();
        for (var session : sessions) {
            if (session.inInbox() && !session.attentionId().isEmpty()) live.add(key(session.attentionId()));
        }
        var resolved = new LinkedHashSet<String>();
        events.replaceAll((id, event) -> {
            if (event.read() || !device.equalsIgnoreCase(event.device()) || live.contains(id)) return event;
            resolved.add(id);
            return new Event(event.id(), event.device(), event.terminal(), event.title(), event.detail(), event.time(), true);
        });
        if (resolved.isEmpty()) return false;
        save(context, owner, events, null);
        dismiss(context, resolved);
        return true;
    }

    static synchronized void markRead(Context context, String owner, String id) {
        if (owner == null || owner.isEmpty()) return;
        var events = load(context, owner);
        var dismissed = new LinkedHashSet<String>();
        boolean changed = false;
        for (Event item : events.values()) {
            if (id == null || id.equalsIgnoreCase(item.id())) {
                dismissed.add(key(item.id()));
                if (!item.read()) {
                    events.put(key(item.id()), new Event(item.id(), item.device(), item.terminal(), item.title(),
                            item.detail(), item.time(), true));
                    changed = true;
                }
            }
        }
        if (changed) save(context, owner, events, null);
        dismiss(context, dismissed);
    }

    static synchronized void clear(Context context, String owner) {
        if (owner == null || owner.isEmpty()) return;
        // Clear cached notification history while preserving deletion markers.
        save(context, owner, new LinkedHashMap<>(), null);
    }

    static synchronized void delete(Context context, String owner, String id) {
        if (owner == null || owner.isEmpty()) return;
        var events = load(context, owner);
        var deleted = deleted(context, owner);
        var dismissed = new LinkedHashSet<String>();
        events.values().removeIf(event -> {
            if (id != null && !id.equalsIgnoreCase(event.id())) return false;
            dismissed.add(key(event.id()));
            return true;
        });
        deleted.addAll(dismissed);
        while (deleted.size() > 500) deleted.remove(deleted.iterator().next());
        save(context, owner, events, deleted);
        dismiss(context, dismissed);
    }

    static synchronized void postIfUnread(Context context, String owner, String id, int notificationID,
                                          Notification notification) {
        postIfUnread(context, owner, id, notificationID, notification, () -> true);
    }

    static synchronized void postIfUnread(Context context, String owner, String id, int notificationID,
                                          Notification notification, BooleanSupplier allowed) {
        if (!allowed.getAsBoolean()) return;
        Event event = load(context, owner).get(key(id));
        if (event != null && !event.read()) {
            // A push and the background watcher may race, or the watcher may restart.
            var posted = storedIds(context, "posted:" + key(owner));
            if (!posted.add(key(id))) return;
            context.getSystemService(NotificationManager.class).notify(id, notificationID, notification);
            while (posted.size() > LIMIT) posted.remove(posted.iterator().next());
            preferences(context).edit().putString("posted:" + key(owner), new JSONArray(posted).toString()).apply();
        }
    }

    private static LinkedHashSet<String> deleted(Context context, String owner) {
        return storedIds(context, "deleted:" + key(owner));
    }

    private static LinkedHashSet<String> storedIds(Context context, String name) {
        var values = new LinkedHashSet<String>();
        try {
            JSONArray stored = new JSONArray(preferences(context).getString(name, "[]"));
            for (int index = 0; index < stored.length(); index++) values.add(stored.getString(index));
        } catch (JSONException ignored) {}
        return values;
    }

    private static void dismiss(Context context, Set<String> ids) {
        if (ids.isEmpty()) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        for (var notification : manager.getActiveNotifications()) {
            String channel = notification.getNotification().getChannelId();
            if (notification.getTag() != null && ids.contains(key(notification.getTag()))
                    && ("omux-push".equals(channel) || "control-inbox".equals(channel))) {
                manager.cancel(notification.getTag(), notification.getId());
            }
        }
    }

    private static LinkedHashMap<String, Event> load(Context context, String owner) {
        var events = new LinkedHashMap<String, Event>();
        try {
            JSONArray stored = new JSONArray(preferences(context).getString(key(owner), "[]"));
            for (int index = 0; index < stored.length(); index++) {
                JSONObject value = stored.getJSONObject(index);
                Event event = new Event(value.getString("id"), value.getString("device"), value.getString("terminal"),
                        value.getString("title"), value.getString("detail"), value.getLong("time"), value.getBoolean("read"));
                events.put(key(event.id()), event);
            }
        } catch (JSONException ignored) {
            events.clear();
        }
        return events;
    }

    private static void save(Context context, String owner, LinkedHashMap<String, Event> events, Set<String> deleted) {
        while (events.size() > LIMIT) events.remove(events.keySet().iterator().next());
        JSONArray output = new JSONArray();
        try {
            for (Event item : events.values()) {
                output.put(new JSONObject().put("id", item.id()).put("device", item.device())
                        .put("terminal", item.terminal()).put("title", item.title()).put("detail", item.detail())
                        .put("time", item.time()).put("read", item.read()));
            }
        } catch (JSONException ignored) {
            return;
        }
        SharedPreferences.Editor editor = preferences(context).edit().putString(key(owner), output.toString());
        if (deleted != null) editor.putString("deleted:" + key(owner), new JSONArray(deleted).toString());
        editor.apply();
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("omux-terminal-notifications", Context.MODE_PRIVATE);
    }

    private static String key(String owner) {
        return owner.toLowerCase(Locale.ROOT);
    }
}
