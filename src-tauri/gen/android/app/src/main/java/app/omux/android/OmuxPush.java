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

import in.co.omnix.workspace.R;

public final class OmuxPush extends FirebaseMessagingService {
    static final String OPEN = "app.omux.android.OPEN_PUSH";
    static final String OWNER = "owner";
    static final String DEVICE = "device";
    static final String TERMINAL = "terminal";
    static final String EVENT = "event";
    private static final String CHANNEL = "omux-push";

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
        return PushStorage.from(settings(context));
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
        synchronized (TerminalNotifications.class) {
            String token = new PushRegistration(storage(context)).disable();
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            for (var notification : manager.getActiveNotifications()) {
                if (CHANNEL.equals(notification.getNotification().getChannelId())) {
                    manager.cancel(notification.getTag(), notification.getId());
                }
            }
            return token;
        }
    }

    static String disableForSignOut(Context context, String owner) {
        synchronized (TerminalNotifications.class) {
            String token = disable(context);
            TerminalNotifications.clear(context, owner);
            return token;
        }
    }

    @Override public void onNewToken(String token) {
        // Refresh the account-scoped registration when Control next becomes active.
        new PushRegistration(storage(this)).onNewToken(token);
    }

    @Override public void onMessageReceived(RemoteMessage message) {
        var data = message.getData();
        PushRegistration.IncomingPush incoming = new PushRegistration(storage(this))
                .acceptIncoming(data, AttentionWatch::isWatching);
        if (incoming == null) return;
        String owner = incoming.owner();
        String device = incoming.device();
        String terminal = incoming.terminal();
        String event = incoming.event();
        String status = incoming.status();
        if (!"blocked".equals(status) && !"error".equals(status)) return;
        String title = incoming.title();
        String detail = TerminalNotifications.reason(status, data.getOrDefault("codexAction", ""), false);
        TerminalNotifications.rememberIf(this, owner, java.util.List.of(new TerminalNotifications.Event(
                event, device, terminal, "", detail, System.currentTimeMillis(), false)),
                () -> enabled(this, owner));
        if (!enabled(this, owner)) return;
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
        TerminalNotifications.postIfUnread(this, owner, event, 1, notification.build(),
                () -> enabled(this, owner));
    }
}
