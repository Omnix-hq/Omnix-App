package app.omux.android;

import android.content.SharedPreferences;

final class PushStorage {
    private PushStorage() {}

    static PushRegistration.Storage from(SharedPreferences preferences) {
        return new PushRegistration.Storage() {
            // Existing installations stored "updated" with putLong(), so
            // getString() would throw ClassCastException for that entry.
            // Reading the untyped map lets PushRegistration handle both the
            // legacy Long form and the String form written by set() below.
            @Override public Object get(String key) {
                return preferences.getAll().get(key);
            }

            @Override public void set(String key, String value) {
                preferences.edit().putString(key, value).apply();
            }

            @Override public void remove(String key) {
                preferences.edit().remove(key).apply();
            }
        };
    }
}
