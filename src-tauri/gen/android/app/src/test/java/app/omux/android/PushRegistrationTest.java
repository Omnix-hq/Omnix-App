package app.omux.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class PushRegistrationTest {
    private static final String ACCOUNT_A = "11111111-1111-1111-1111-111111111111";
    private static final String ACCOUNT_B = "22222222-2222-2222-2222-222222222222";

    private static final class MemoryStorage implements PushRegistration.Storage {
        private final Map<String, Object> values = new HashMap<>();

        @Override public Object get(String key) {
            return values.get(key);
        }

        @Override public void set(String key, String value) {
            values.put(key, value);
        }

        @Override public void remove(String key) {
            values.remove(key);
        }

        void putLegacy(String key, Object value) {
            values.put(key, value);
        }
    }

    private record Call(String action, String token, String owner) {}

    private static final class Harness {
        private final MemoryStorage storage = new MemoryStorage();
        private final List<Call> calls = new ArrayList<>();
        private final PushRegistration.Endpoint endpoint = new PushRegistration.Endpoint() {
            @Override public void register(String token, String owner) {
                calls.add(new Call("register", token, owner));
            }

            @Override public void unregister(String token, String owner) {
                calls.add(new Call("unregister", token, owner));
            }
        };
        private String token = "synthetic-fcm-token-1";
        private long now = 1_000_000_000L;
        private final PushRegistration push = new PushRegistration(storage, () -> token, endpoint, () -> now);
    }

    @Test
    public void changedTokenRegistersTheOptedInAccountOnTheNextResume() throws Exception {
        Harness harness = new Harness();
        assertFalse(harness.push.enabled(ACCOUNT_A));
        harness.push.register(ACCOUNT_A);
        assertEquals(List.of(new Call("register", "synthetic-fcm-token-1", ACCOUNT_A)), harness.calls);
        assertTrue(harness.push.enabled(ACCOUNT_A));
        assertFalse(harness.push.due(ACCOUNT_A));

        harness.token = "synthetic-fcm-token-2";
        harness.push.onNewToken("synthetic-fcm-token-2");
        assertTrue(harness.push.due(ACCOUNT_A));
        harness.push.register(ACCOUNT_A);
        assertEquals(new Call("register", "synthetic-fcm-token-2", ACCOUNT_A), harness.calls.get(1));
        assertTrue(harness.push.enabled(ACCOUNT_A));
        assertFalse(harness.push.due(ACCOUNT_A));
    }

    @Test
    public void unchangedTokenKeepsTheRegistrationFreshUntilTheDailyRenewal() throws Exception {
        Harness harness = new Harness();
        harness.push.register(ACCOUNT_A);
        harness.now += PushRegistration.DAY / 2;
        harness.push.onNewToken("synthetic-fcm-token-1");
        assertFalse(harness.push.due(ACCOUNT_A));
        harness.now += PushRegistration.DAY;
        assertTrue(harness.push.due(ACCOUNT_A));
        assertFalse(harness.push.due(ACCOUNT_B));
    }

    @Test
    public void signingOutUnregistersTheRefreshedTokenAndClearsTheAccount() throws Exception {
        Harness harness = new Harness();
        harness.push.register(ACCOUNT_A);
        harness.token = "synthetic-fcm-token-2";
        harness.push.onNewToken("synthetic-fcm-token-2");
        harness.push.register(ACCOUNT_A);
        String token = harness.push.disable();
        assertEquals("synthetic-fcm-token-2", token);
        harness.push.unregister(token, ACCOUNT_A);
        assertEquals(new Call("unregister", "synthetic-fcm-token-2", ACCOUNT_A), harness.calls.get(2));
        assertFalse(harness.push.enabled(ACCOUNT_A));
        assertFalse(harness.push.due(ACCOUNT_A));
    }

    @Test
    public void switchingAccountsStaysOptedOutUntilTheNextAccountRegisters() throws Exception {
        Harness harness = new Harness();
        harness.push.register(ACCOUNT_A);
        harness.push.unregister(harness.push.disable(), ACCOUNT_A);
        assertFalse(harness.push.enabled(ACCOUNT_B));
        assertFalse(harness.push.enabled(ACCOUNT_A));
        harness.push.register(ACCOUNT_B);
        assertTrue(harness.push.enabled(ACCOUNT_B));
        assertFalse(harness.push.enabled(ACCOUNT_A));
        assertEquals(new Call("register", "synthetic-fcm-token-1", ACCOUNT_B), harness.calls.get(2));
    }

    @Test
    public void disabledRegistrationDoesNotCallTheEndpoint() throws Exception {
        Harness harness = new Harness();
        assertEquals("", harness.push.disable());
        harness.push.unregister("", ACCOUNT_A);
        assertTrue(harness.calls.isEmpty());
    }

    @Test
    public void upgradedInstallationReadsUpdatedStoredAsALong() throws Exception {
        Harness harness = new Harness();
        harness.push.register(ACCOUNT_A);
        harness.storage.putLegacy("updated", harness.now);
        assertTrue(harness.push.enabled(ACCOUNT_A));
        assertFalse(harness.push.due(ACCOUNT_A));
        harness.now += PushRegistration.DAY + 1;
        assertTrue(harness.push.due(ACCOUNT_A));
        harness.push.register(ACCOUNT_A);
        assertFalse(harness.push.due(ACCOUNT_A));
    }
}
