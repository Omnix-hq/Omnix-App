package app.omux.android;

import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.regex.Pattern;

final class PushRegistration {
    static final long DAY = 24 * 60 * 60 * 1000L;
    private static final String OWNER = "owner";
    private static final String TOKEN = "token";
    private static final String UPDATED = "updated";
    private static final String DEVICE = "device";
    private static final String TERMINAL = "terminal";
    private static final String EVENT = "event";
    private static final Pattern UUID = Pattern.compile("(?i)[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}");

    record IncomingPush(String owner, String device, String terminal, String event, String status, String title) {}

    interface Storage {
        Object get(String key);

        void set(String key, String value);

        default void setLong(String key, long value) {
            set(key, Long.toString(value));
        }

        void remove(String key);
    }

    interface Tokens {
        String current() throws Exception;
    }

    interface Endpoint {
        void register(String token, String owner) throws Exception;

        void unregister(String token, String owner) throws Exception;
    }

    private final Storage storage;
    private final Tokens tokens;
    private final Endpoint endpoint;
    private final LongSupplier clock;

    PushRegistration(Storage storage) {
        this(storage, null, null, System::currentTimeMillis);
    }

    PushRegistration(Storage storage, Tokens tokens, Endpoint endpoint, LongSupplier clock) {
        this.storage = storage;
        this.tokens = tokens;
        this.endpoint = endpoint;
        this.clock = clock;
    }

    boolean enabled(String owner) {
        return owner != null && !owner.isEmpty() && owner.equalsIgnoreCase(stored(OWNER, ""));
    }

    boolean due(String owner) {
        if (!enabled(owner)) return false;
        long updated;
        try {
            updated = Long.parseLong(stored(UPDATED, "0"));
        } catch (NumberFormatException invalid) {
            updated = 0;
        }
        return clock.getAsLong() - updated > DAY;
    }

    String register(String owner) throws Exception {
        if (owner == null || owner.isEmpty()) throw new IllegalArgumentException("A push session is required.");
        String token = tokens.current();
        endpoint.register(token, owner);
        storage.set(OWNER, owner);
        storage.set(TOKEN, token);
        storage.setLong(UPDATED, clock.getAsLong());
        return token;
    }

    String disable() {
        String token = stored(TOKEN, "");
        storage.remove(OWNER);
        storage.remove(TOKEN);
        storage.remove(UPDATED);
        return token;
    }

    void unregister(String token, String owner) throws Exception {
        if (token == null || token.isEmpty()) return;
        endpoint.unregister(token, owner);
    }

    void onNewToken(String token) {
        if (!token.equals(stored(TOKEN, ""))) storage.remove(UPDATED);
    }

    IncomingPush acceptIncoming(Map<String, String> data, Predicate<String> isWatching) {
        if (data == null) return null;
        String owner = data.get(OWNER);
        String device = data.get(DEVICE);
        String terminal = data.get(TERMINAL);
        String event = data.get(EVENT);
        String status = data.get("status");
        if (!validID(owner) || !validID(device) || !validID(terminal) || !validID(event) || status == null
                || !enabled(owner) || isWatching.test(device.toLowerCase(Locale.ROOT))) return null;
        String title = switch (status) {
            case "blocked" -> switch (data.getOrDefault("codexAction", "")) {
                case "question" -> "Codex has a question";
                case "permission" -> "Codex needs permission";
                case "auth" -> "Codex needs sign-in";
                default -> "A Mac terminal needs input";
            };
            case "done" -> "A Mac terminal finished";
            case "error" -> "A Mac terminal reported an error";
            default -> null;
        };
        if (title == null) return null;
        return new IncomingPush(owner, device, terminal, event, status, title);
    }

    private static boolean validID(String value) {
        return value != null && UUID.matcher(value).matches();
    }

    private String stored(String key, String fallback) {
        Object value = storage.get(key);
        return value == null ? fallback : String.valueOf(value);
    }
}
