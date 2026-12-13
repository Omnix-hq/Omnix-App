package app.omux.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import in.co.omnix.workspace.R;

public final class OmuxPush extends FirebaseMessagingService {
    static final String OPEN = "app.omux.android.OPEN_PUSH";
    static final String OWNER = "owner";
    static final String DEVICE = "device";
    static final String TERMINAL = "terminal";
    static final String EVENT = "event";
    private static final String CHANNEL = "omux-push";
    private static final Pattern UUID = Pattern.compile("(?i)[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}");

    static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("omux-push", Context.MODE_PRIVATE);
    }

    static boolean configured(Context context) {
        return !context.getString(R.string.google_app_id).isEmpty()
                && !context.getString(R.string.project_id).isEmpty()
                && !context.getString(R.string.gcm_defaultSenderId).isEmpty()
                && !context.getString(R.string.google_api_key).isEmpty();
    }

    static PushRegistration.Storage storage(Context context) {
        SharedPreferences preferences = settings(context);
        return new PushRegistration.Storage() {
            @Override public String get(String key) {
                return preferences.getString(key, null);
            }

            @Override public void set(String key, String value) {
                preferences.edit().putString(key, value).apply();
            }

            @Override public void remove(String key) {
                preferences.edit().remove(key).apply();
            }
        };
    }

    static PushRegistration registration(Context context, OmnixAccount account, OmnixAccount.Session session) {
        return new PushRegistration(storage(context),
                () -> Tasks.await(FirebaseMessaging.getInstance().getToken(), 12, TimeUnit.SECONDS),
                new PushRegistration.Endpoint() {
                    @Override public void register(String token, String owner) throws Exception {
                        account.pushRegistration(session, token, true);
                    }

                    @Override public void unregister(String token, String owner) throws Exception {
                        account.pushRegistration(session, token, false);
                    }
                }, System::currentTimeMillis);
    }

    static boolean enabled(Context context, String owner) {
        return new PushRegistration(storage(context)).enabled(owner);
    }

    static boolean due(Context context, OmnixAccount account, OmnixAccount.Session session) {
        return registration(context, account, session).due(session.userID());
    }

    static void register(Context context, OmnixAccount account, OmnixAccount.Session session) throws Exception {
        registration(context, account, session).register(session.userID());
    }

    static void unregister(Context context, OmnixAccount account, OmnixAccount.Session session, String token) throws Exception {
        registration(context, account, session).unregister(token, session.userID());
    }

    static String disable(Context context) {
        String token = new PushRegistration(storage(context)).disable();
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        for (var notification : manager.getActiveNotifications()) {
            if (CHANNEL.equals(notification.getNotification().getChannelId())) {
                manager.cancel(notification.getTag(), notification.getId());
            }
        }
        return token;
    }

    @Override public void onNewToken(String token) {
        // Refresh the account-scoped registration when Control next becomes active.
        new PushRegistration(storage(this)).onNewToken(token);
    }

    @Override public void onMessageReceived(RemoteMessage message) {
        var data = message.getData();
        String owner = data.get(OWNER);
        String device = data.get(DEVICE);
        String terminal = data.get(TERMINAL);
        String event = data.get(EVENT);
        String status = data.get("status");
        if (!validID(owner) || !validID(device) || !validID(terminal) || !validID(event) || status == null
                || !enabled(this, owner) || AttentionWatch.isWatching(device.toLowerCase(java.util.Locale.ROOT))) return;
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
        if (title == null) return;
        String detail = TerminalNotifications.reason(status, data.getOrDefault("codexAction", ""), false);
        TerminalNotifications.remember(this, owner, java.util.List.of(new TerminalNotifications.Event(
                event, device, terminal, "", detail, System.currentTimeMillis(), false)));
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Mac activity", NotificationManager.IMPORTANCE_HIGH));
        Intent target = new Intent(this, ControlActivity.class).setAction(OPEN)
                .setData(Uri.parse("omnix-control://push/" + event))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(OWNER, owner).putExtra(DEVICE, device).putExtra(TERMINAL, terminal).putExtra(EVENT, event);
        PendingIntent open = PendingIntent.getActivity(this, 0, target,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_more)
                .setContentTitle(title).setContentText(detail)
                .setStyle(new Notification.BigTextStyle().bigText(detail))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(open);
        if ("blocked".equals(status)) {
            Intent reply = new Intent(target).setData(Uri.parse("omnix-control://push/" + event + "/reply"))
                    .putExtra(TerminalNotificationActions.REPLY, true);
            notification.addAction(new Notification.Action.Builder(null, "Reply",
                    PendingIntent.getActivity(this, 0, reply, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)).build());
        }
        notification.addAction(TerminalNotificationActions.markRead(this, owner, event));
        TerminalNotifications.postIfUnread(this, owner, event, 1, notification.build());
    }

    private static boolean validID(String value) {
        return value != null && UUID.matcher(value).matches();
    }
}
