package app.omux.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class PushRegistrationTest {
    private static final String ACCOUNT_A = "11111111-1111-1111-1111-111111111111";
    private static final String ACCOUNT_B = "22222222-2222-2222-2222-222222222222";
    private static final String DEVICE_ID = "33333333-3333-3333-3333-333333333333";
    private static final String TERMINAL_ID = "44444444-4444-4444-4444-444444444444";
    private static final String EVENT_A = "55555555-5555-5555-5555-555555555555";
    private static final String EVENT_B = "66666666-6666-6666-6666-666666666666";

    private static final class MemoryStorage implements PushRegistration.Storage {
        private final Map<String, Object> values = new HashMap<>();

        @Override public Object get(String key) {
            return values.get(key);
        }

        @Override public void set(String key, String value) {
            values.put(key, value);
        }

        @Override public void setLong(String key, long value) {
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

    // Mimics Android SharedPreferences type behaviour: a typed getter throws
    // ClassCastException when the stored value has a different type, while
    // getAll() returns the raw values.
    private static final class FakeSharedPreferences implements SharedPreferences {
        private final Map<String, Object> values = new HashMap<>();

        @Override public Map<String, Object> getAll() {
            return new HashMap<>(values);
        }

        @Override public String getString(String key, String defValue) {
            Object value = values.get(key);
            if (value == null) return defValue;
            if (!(value instanceof String)) throw new ClassCastException(key + " is not a String");
            return (String) value;
        }

        @SuppressWarnings("unchecked")
        @Override public Set<String> getStringSet(String key, Set<String> defValue) {
            Object value = values.get(key);
            if (value == null) return defValue;
            if (!(value instanceof Set)) throw new ClassCastException(key + " is not a Set");
            return (Set<String>) value;
        }

        @Override public int getInt(String key, int defValue) {
            Object value = values.get(key);
            if (value == null) return defValue;
            return (Integer) value;
        }

        @Override public long getLong(String key, long defValue) {
            Object value = values.get(key);
            if (value == null) return defValue;
            return (Long) value;
        }

        @Override public float getFloat(String key, float defValue) {
            Object value = values.get(key);
            if (value == null) return defValue;
            return (Float) value;
        }

        @Override public boolean getBoolean(String key, boolean defValue) {
            Object value = values.get(key);
            if (value == null) return defValue;
            return (Boolean) value;
        }

        @Override public boolean contains(String key) {
            return values.containsKey(key);
        }

        @Override public Editor edit() {
            return new Editor();
        }

        @Override public void registerOnSharedPreferenceChangeListener(
                OnSharedPreferenceChangeListener listener) {}

        @Override public void unregisterOnSharedPreferenceChangeListener(
                OnSharedPreferenceChangeListener listener) {}

        private final class Editor implements SharedPreferences.Editor {
            private final Map<String, Object> pending = new HashMap<>();
            private final Set<String> removals = new HashSet<>();
            private boolean cleared;

            @Override public Editor putString(String key, String value) {
                pending.put(key, value);
                removals.remove(key);
                return this;
            }

            @Override public Editor putStringSet(String key, Set<String> value) {
                pending.put(key, value == null ? null : new HashSet<>(value));
                removals.remove(key);
                return this;
            }

            @Override public Editor putInt(String key, int value) {
                pending.put(key, value);
                removals.remove(key);
                return this;
            }

            @Override public Editor putLong(String key, long value) {
                pending.put(key, value);
                removals.remove(key);
                return this;
            }

            @Override public Editor putFloat(String key, float value) {
                pending.put(key, value);
                removals.remove(key);
                return this;
            }

            @Override public Editor putBoolean(String key, boolean value) {
                pending.put(key, value);
                removals.remove(key);
                return this;
            }

            @Override public Editor remove(String key) {
                pending.remove(key);
                removals.add(key);
                return this;
            }

            @Override public Editor clear() {
                cleared = true;
                return this;
            }

            @Override public boolean commit() {
                flush();
                return true;
            }

            @Override public void apply() {
                flush();
            }

            private void flush() {
                if (cleared) values.clear();
                values.keySet().removeAll(removals);
                for (Map.Entry<String, Object> entry : pending.entrySet()) {
                    if (entry.getValue() == null) values.remove(entry.getKey());
                    else values.put(entry.getKey(), entry.getValue());
                }
            }
        }
    }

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

    private static final class AndroidHarness {
        private final FakeSharedPreferences preferences;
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
        private final PushRegistration push;

        AndroidHarness() {
            this.preferences = new FakeSharedPreferences();
            this.push = new PushRegistration(PushStorage.from(preferences), () -> token, endpoint, () -> now);
        }

        void registerAccount(String account) throws Exception {
            push.register(account);
        }

        void setToken(String newToken) {
            token = newToken;
            push.onNewToken(token);
        }

        void signOut() throws Exception {
            String token = push.disable();
            push.unregister(token, ACCOUNT_A);
        }

        PushRegistration.IncomingPush deliverEvent(Map<String, String> data, boolean watchingDevice) {
            // Re-reads from production PushStorage just like OmuxPush.onMessageReceived.
            return new PushRegistration(PushStorage.from(preferences))
                    .acceptIncoming(data, ignored -> watchingDevice);
        }

        boolean isEnabled(String account) {
            return push.enabled(account);
        }

        boolean isDue(String account) {
            return push.due(account);
        }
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

    @Test
    public void upgradedInstallationReadsPutLongUpdatedThroughSharedPreferencesAdapter()
            throws Exception {
        FakeSharedPreferences preferences = new FakeSharedPreferences();
        preferences.edit()
                .putString("owner", ACCOUNT_A)
                .putString("token", "synthetic-fcm-token-1")
                .putLong("updated", 1_000_000_000L)
                .apply();
        // The pre-upgrade adapter read "updated" with getString(), which
        // crashes on the legacy Long entry written by putLong().
        assertThrows(ClassCastException.class, () -> preferences.getString("updated", null));

        List<Call> calls = new ArrayList<>();
        long[] now = {1_000_000_000L};
        PushRegistration push = new PushRegistration(PushStorage.from(preferences),
                () -> "synthetic-fcm-token-1",
                new PushRegistration.Endpoint() {
                    @Override public void register(String token, String owner) {
                        calls.add(new Call("register", token, owner));
                    }

                    @Override public void unregister(String token, String owner) {
                        calls.add(new Call("unregister", token, owner));
                    }
                }, () -> now[0]);

        assertTrue(push.enabled(ACCOUNT_A));
        assertFalse(push.due(ACCOUNT_A));
        now[0] += PushRegistration.DAY + 1;
        assertTrue(push.due(ACCOUNT_A));

        push.register(ACCOUNT_A);
        assertEquals(List.of(new Call("register", "synthetic-fcm-token-1", ACCOUNT_A)), calls);
        // Re-registering preserves Long storage for backward compatibility with getLong().
        assertEquals(now[0], preferences.getLong("updated", 0L));
        assertFalse(push.due(ACCOUNT_A));

        // Legacy String values are also accepted and normalized back to Long on renewal.
        preferences.edit().putString("updated", Long.toString(now[0])).apply();
        assertFalse(push.due(ACCOUNT_A));
        now[0] += PushRegistration.DAY + 1;
        assertTrue(push.due(ACCOUNT_A));
        push.register(ACCOUNT_A);
        assertEquals(now[0], preferences.getLong("updated", 0L));
    }

    @Test
    public void changedTokenRegistersTheOptedInAccountOnTheNextResumeUsingProductionStorage() throws Exception {
        AndroidHarness harness = new AndroidHarness();
        assertFalse(harness.isEnabled(ACCOUNT_A));
        harness.registerAccount(ACCOUNT_A);
        assertEquals(List.of(new Call("register", "synthetic-fcm-token-1", ACCOUNT_A)), harness.calls);
        assertTrue(harness.isEnabled(ACCOUNT_A));
        assertFalse(harness.isDue(ACCOUNT_A));

        harness.setToken("synthetic-fcm-token-2");
        assertTrue(harness.isDue(ACCOUNT_A));
        harness.registerAccount(ACCOUNT_A);
        assertEquals(new Call("register", "synthetic-fcm-token-2", ACCOUNT_A), harness.calls.get(1));
        assertTrue(harness.isEnabled(ACCOUNT_A));
        assertFalse(harness.isDue(ACCOUNT_A));
    }

    @Test
    public void signingOutUnregistersTheRefreshedTokenAndClearsTheAccountUsingProductionStorage() throws Exception {
        AndroidHarness harness = new AndroidHarness();
        harness.registerAccount(ACCOUNT_A);
        harness.setToken("synthetic-fcm-token-2");
        harness.push.onNewToken("synthetic-fcm-token-2");
        harness.registerAccount(ACCOUNT_A);
        harness.signOut();
        assertEquals(new Call("unregister", "synthetic-fcm-token-2", ACCOUNT_A), harness.calls.get(2));
        assertFalse(harness.isEnabled(ACCOUNT_A));
        assertFalse(harness.isDue(ACCOUNT_A));
    }

    @Test
    public void switchingAccountsStaysOptedOutUntilTheNextAccountRegistersUsingProductionStorage() throws Exception {
        AndroidHarness harness = new AndroidHarness();
        harness.registerAccount(ACCOUNT_A);
        harness.signOut();
        assertFalse(harness.isEnabled(ACCOUNT_B));
        assertFalse(harness.isEnabled(ACCOUNT_A));
        harness.registerAccount(ACCOUNT_B);
        assertTrue(harness.isEnabled(ACCOUNT_B));
        assertFalse(harness.isEnabled(ACCOUNT_A));
        assertEquals(new Call("register", "synthetic-fcm-token-1", ACCOUNT_B), harness.calls.get(2));
    }

    private static Map<String, String> syntheticEvent(String owner, String eventId, String status) {
        Map<String, String> data = new HashMap<>();
        data.put("owner", owner);
        data.put("device", DEVICE_ID);
        data.put("terminal", TERMINAL_ID);
        data.put("event", eventId);
        data.put("status", status);
        return data;
    }

    @Test
    public void delayedEventsThroughNotificationFilterOnlyAcceptTheOptedInAccountAfterSwitch() throws Exception {
        AndroidHarness harness = new AndroidHarness();
        Map<String, String> eventForA = syntheticEvent(ACCOUNT_A, EVENT_A, "done");
        Map<String, String> eventForB = syntheticEvent(ACCOUNT_B, EVENT_B, "done");

        // Account A opts in: only A's event is accepted.
        harness.registerAccount(ACCOUNT_A);
        PushRegistration.IncomingPush acceptedA = harness.deliverEvent(eventForA, false);
        assertNotNull(acceptedA);
        assertEquals(ACCOUNT_A, acceptedA.owner());
        assertEquals("A Mac terminal finished", acceptedA.title());
        assertNull(harness.deliverEvent(eventForB, false));

        // After A signs out and before B opts in: delayed event for A and event for B are both rejected.
        harness.signOut();
        assertNull(harness.deliverEvent(eventForA, false));
        assertNull(harness.deliverEvent(eventForB, false));

        // After B opts in: delayed event for A stays rejected while B's event is accepted.
        harness.registerAccount(ACCOUNT_B);
        assertNull(harness.deliverEvent(eventForA, false));
        PushRegistration.IncomingPush acceptedB = harness.deliverEvent(eventForB, false);
        assertNotNull(acceptedB);
        assertEquals(ACCOUNT_B, acceptedB.owner());
        assertEquals(EVENT_B, acceptedB.event());
        assertEquals("A Mac terminal finished", acceptedB.title());
    }

    @Test
    public void notificationFilterRejectsWatchedDeviceInvalidIdsAndUnknownStatus() throws Exception {
        AndroidHarness harness = new AndroidHarness();
        harness.registerAccount(ACCOUNT_B);

        Map<String, String> blocked = syntheticEvent(ACCOUNT_B, EVENT_B, "blocked");
        blocked.put("codexAction", "question");

        // Actively watching the device suppresses the push.
        assertNull(harness.deliverEvent(blocked, true));

        // Not watching accepts and maps the codexAction title.
        PushRegistration.IncomingPush accepted = harness.deliverEvent(blocked, false);
        assertNotNull(accepted);
        assertEquals("Codex has a question", accepted.title());

        // Malformed IDs and unknown status are rejected.
        Map<String, String> badOwner = syntheticEvent("not-a-uuid", EVENT_B, "done");
        assertNull(harness.deliverEvent(badOwner, false));
        Map<String, String> badStatus = syntheticEvent(ACCOUNT_B, EVENT_B, "unknown");
        assertNull(harness.deliverEvent(badStatus, false));
    }
}
