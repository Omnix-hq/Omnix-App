package app.omux.android;

import android.content.SharedPreferences;

final class PushStorage {
    private PushStorage() {}

    static PushRegistration.Storage from(SharedPreferences preferences) {
        return new PushRegistration.Storage() {
            // Existing installations stored "updated" with putLong(). Reading
            // the untyped map handles both Long and legacy String values, while
            // setLong() preserves Long storage for backward compatibility.
            @Override public Object get(String key) {
                return preferences.getAll().get(key);
            }

            @Override public void set(String key, String value) {
                preferences.edit().putString(key, value).apply();
            }

            @Override public void setLong(String key, long value) {
                preferences.edit().putLong(key, value).apply();
            }

            @Override public void remove(String key) {
                preferences.edit().remove(key).apply();
            }
        };
    }
}
