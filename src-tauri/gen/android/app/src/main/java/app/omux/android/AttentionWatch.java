package app.omux.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A user-started watch using the same encrypted connection as Control. */
public final class AttentionWatch extends Service {
    static final String OPEN_EVENT = "app.omux.android.OPEN_WATCH_EVENT";
    static final String WATCH_ID = "watchID";
    static final String TERMINAL_ID = "terminalID";
    static final String ATTENTION_ID = "attentionID";
    private static final String STOP = "app.omux.android.STOP_WATCH";
    private static final String WATCH_CHANNEL = "control-watch";
    private static final String ALERT_CHANNEL = "control-inbox";
    private static final int WATCH_NOTIFICATION = 5140;
    private static volatile Target requested;

    record Target(String id, String device, String account, String name, boolean guest, List<Pairing> routes) {}

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Set<String> seen = new HashSet<>();
    private final Set<String> unread = new HashSet<>();
    private volatile Target running;
    private volatile TerminalClient connection;

    static boolean isWatching(String device) {
        Target target = requested;
        return target != null && target.device().equals(device);
    }

    static Target target(String id) {
        Target target = requested;
        return target != null && target.id().equals(id) ? target : null;
    }

    static void start(Context context, String device, String account, String name, boolean guest, List<Pairing> routes) {
        Target target = new Target(UUID.randomUUID().toString(), device, account, name, guest, List.copyOf(routes));
        requested = target;
        try {
            context.startForegroundService(new Intent(context, AttentionWatch.class).putExtra(WATCH_ID, target.id()));
        } catch (RuntimeException error) {
            if (requested == target) requested = null;
            throw error;
        }
    }

    static void stop(Context context) {
        requested = null;
        context.stopService(new Intent(context, AttentionWatch.class));
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            if (target(intent.getStringExtra(WATCH_ID)) != null) {
                requested = null;
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        Target next = intent == null ? null : target(intent.getStringExtra(WATCH_ID));
        if (next == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(WATCH_CHANNEL, "Mac watch", NotificationManager.IMPORTANCE_LOW));
        notifications.createNotificationChannel(new NotificationChannel(ALERT_CHANNEL, "Agent inbox", NotificationManager.IMPORTANCE_HIGH));
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, AttentionWatch.class).setAction(STOP).putExtra(WATCH_ID, next.id()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        startForeground(WATCH_NOTIFICATION, new Notification.Builder(this, WATCH_CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Watching your Mac")
                .setContentText("Omnix will alert you when a terminal needs attention.")
                .setContentIntent(open(next, null, false))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Stop watching", stop).build()).build());
        running = next;
        TerminalClient previous = connection;
        if (previous != null) previous.close();
        worker.execute(() -> watch(next));
        return START_NOT_STICKY;
    }

    private void watch(Target target) {
        seen.clear();
        clearAlerts();
        int preferred = 0;
        while (running == target && requested == target && !Thread.currentThread().isInterrupted()) {
            List<Pairing> routes = target.routes();
            boolean reached = false;
            for (int offset = 0; offset < routes.size() && running == target && requested == target; offset++) {
                int index = (preferred + offset) % routes.size();
                try (TerminalClient attempt = new TerminalClient()) {
                    connection = attempt;
                    attempt.connect(routes.get(index));
                    preferred = index;
                    reached = true;
                    while (running == target && requested == target) {
                        List<TerminalClient.Terminal> sessions = attempt.sessions();
                        if (running != target || requested != target) break;
                        showAlerts(target, sessions);
                        Thread.sleep(5_000);
                    }
                } catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (java.io.IOException | org.json.JSONException disconnected) {
                    // The watch tries the other authenticated route after a network change.
                } finally {
                    connection = null;
                }
            }
            try { Thread.sleep(reached ? 2_000 : 8_000); }
            catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); return; }
        }
    }

    private synchronized void showAlerts(Target target, List<TerminalClient.Terminal> sessions) {
        if (running != target || requested != target) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        Set<String> current = new HashSet<>();
        String owner = target.account().isEmpty() ? target.device() : target.account();
        TerminalNotifications.reconcile(this, owner, target.device(), sessions);
        for (TerminalClient.Terminal terminal : sessions) {
            TerminalNotifications.Event event = TerminalNotifications.fromTerminal(target.device(), terminal);
            if (event == null) continue;
            TerminalNotifications.remember(this, owner, List.of(event));
            String token = event.id();
            current.add(token);
            if (!seen.add(token)) continue;
            unread.add(token);
            Notification.Builder notification = new Notification.Builder(this, ALERT_CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_notify_more)
                    .setContentTitle(event.title())
                    .setContentText(event.detail())
                    .setStyle(new Notification.BigTextStyle().bigText(event.detail()))
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setAutoCancel(true)
                    .setContentIntent(open(target, terminal, false));
            if ("blocked".equals(terminal.activity())) {
                notification.addAction(new Notification.Action.Builder(null, "Reply", open(target, terminal, true)).build());
            }
            notification.addAction(TerminalNotificationActions.markRead(this, owner, token));
            TerminalNotifications.postIfUnread(this, owner, token, WATCH_NOTIFICATION, notification.build());
        }
        unread.removeIf(token -> {
            if (current.contains(token)) return false;
            manager.cancel(token, WATCH_NOTIFICATION);
            return true;
        });
        seen.retainAll(current);
    }

    private PendingIntent open(Target target, TerminalClient.Terminal terminal, boolean reply) {
        Intent intent = new Intent(this, ControlActivity.class).setAction(OPEN_EVENT)
                .setData(android.net.Uri.parse("omnix-control://watch/" + target.id() + "/" +
                        (terminal == null ? "inbox" : terminal.attentionId()) + (reply ? "/reply" : "")))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(WATCH_ID, target.id()).putExtra(TerminalNotificationActions.REPLY, reply);
        if (terminal != null) intent.putExtra(TERMINAL_ID, terminal.id()).putExtra(ATTENTION_ID, terminal.attentionId());
        return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private synchronized void clearAlerts() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        for (String token : unread) manager.cancel(token, WATCH_NOTIFICATION);
        unread.clear();
    }

    @Override public void onTimeout(int startId, int type) { stopSelf(); }

    @Override public void onDestroy() {
        if (running == requested) requested = null;
        running = null;
        TerminalClient active = connection;
        if (active != null) active.close();
        worker.shutdownNow();
        clearAlerts();
        super.onDestroy();
    }
}
