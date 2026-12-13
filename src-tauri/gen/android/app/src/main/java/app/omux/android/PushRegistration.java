package app.omux.android;

import java.util.function.LongSupplier;

final class PushRegistration {
    static final long DAY = 24 * 60 * 60 * 1000L;
    private static final String OWNER = "owner";
    private static final String TOKEN = "token";
    private static final String UPDATED = "updated";

    interface Storage {
        Object get(String key);

        void set(String key, String value);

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
        storage.set(UPDATED, Long.toString(clock.getAsLong()));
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

    private String stored(String key, String fallback) {
        Object value = storage.get(key);
        return value == null ? fallback : String.valueOf(value);
    }
}
