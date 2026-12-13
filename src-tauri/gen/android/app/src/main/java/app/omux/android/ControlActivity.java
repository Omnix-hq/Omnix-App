package app.omux.android;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.Switch;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.browser.auth.AuthTabIntent;
import androidx.browser.customtabs.CustomTabsClient;
import androidx.core.view.WindowCompat;
import in.co.omnix.workspace.R;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;

import com.google.zxing.client.android.Intents;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanIntentResult;
import com.journeyapps.barcodescanner.ScanOptions;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ControlActivity extends ComponentActivity {
    private static final String LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK";
    private record WorkspaceLaunch(String context, WorkspaceSource source, Runnable revealWorkspace) {}
    public interface WorkspaceSource { void refresh(java.util.function.Consumer<String> result); }
    private static final java.util.concurrent.atomic.AtomicReference<WorkspaceLaunch> workspaceLaunch =
            new java.util.concurrent.atomic.AtomicReference<>();
    private static DraftKey terminalToResume;
    private record Palette(int background, int surface, int text, int secondary, int outline,
                           int action, int onAction, int avatar, int ripple) {
        private static final Palette LIGHT = new Palette(0xffffffff, 0xfff6f8fa, 0xff172333,
                0xff4e5e70, 0xffdbe2ea, 0xff28496e, 0xffffffff, 0xffe4ebf4, 0x2228496e);
        private static final Palette DARK = new Palette(0xff1d2735, 0xff253344, 0xffe4edf5,
                0xffbdcad9, 0xff41546a, 0xffcddff3, 0xff1d2735, 0xff2b4260, 0x33cddff3);
    }
    private Palette colors = Palette.LIGHT;
    private boolean usesWorkspace;
    private boolean reduceMotion;
    private boolean refreshingWorkspace;
    private WorkspaceSource workspaceSource;
    private WorkspaceLaunch currentLaunch;
    private static final int TERMINAL_TEXT = 0xffe7edf4;
    private static final int TERMINAL_BACKGROUND = 0xff172333;

    private enum Panel { DEVICES, ADD_DEVICE, ACCOUNT, NOTIFICATIONS, TERMINAL_PREFERENCES }
    private record WorkspaceProfile(String id, OmnixAccount.Session session, String name, String photo) {}
    private Panel panel = Panel.DEVICES;
    private int terminalTextSize = 14;
    private boolean followOutput = true;
    private String terminalQuery = "";

    private final java.util.Map<DraftAddress, String> drafts = new java.util.HashMap<>();
    private String deviceID;
    private String connectingName;
    private record DraftKey(String account, String device, String session) {}
    private record DraftAddress(DraftKey terminal, String attention) {}
    private record PendingReply(String attention, String id, String draft) {}
    private final java.util.Map<DraftKey, PendingReply> pendingReplies = new java.util.HashMap<>();
    private List<Pairing> connectedRoutes = Collections.emptyList();
    private boolean inbox;
    private String replyAttention;
    private String nativeAction = "";
    private boolean reviewingOnMac;
    private boolean replied;
    private String openedAttention;
    private boolean replyFromNotification;
    private boolean openNotificationAfterRefresh;
    private boolean pushUpdating;
    private boolean pushRenewed;

    private final ActivityResultLauncher<String> pushPermission = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) enablePush(false);
                else pushToast("Allow notifications to receive Mac activity alerts.");
            });

    private final ActivityResultLauncher<String> notificationPermission = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.RequestPermission(), granted -> {
                if (granted && this.connected) startWatch();
                else if (this.connected) {
                    android.widget.Toast.makeText(this, "Allow notifications to receive watch alerts.",
                            android.widget.Toast.LENGTH_LONG).show();
                }
            });

    private final ActivityResultLauncher<Intent> accountBrowser =
            AuthTabIntent.registerActivityResultLauncher(this, result -> {
                browserPending = false;
                if (result.resultCode == AuthTabIntent.RESULT_OK && result.resultUri != null) {
                    handleAuthCallback(result.resultUri);
                } else if (result.resultCode != AuthTabIntent.RESULT_CANCELED) {
                    accountError = "Couldn’t verify your Control account. Try again.";
                    showPairing();
                }
            });

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Runnable refresh = this::refresh;
    private final Runnable discover = this::discoverDevices;
    private final OnBackPressedCallback back = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            if (panel == Panel.TERMINAL_PREFERENCES) {
                showAccount();
            } else if (panel == Panel.ADD_DEVICE) {
                leaveAddDevice();
            } else if (panel != Panel.DEVICES) {
                if (connected) showTerminals();
                else showPairing();
            } else if (connected) goBackToTerminals();
            else disconnect(null);
        }
    };
    private final ActivityResultLauncher<ScanOptions> scanner =
            registerForActivityResult(new ScanContract(), this::handleScan);
    private final ActivityResultLauncher<String> localNetworkPermission = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.RequestPermission(), granted -> {
                if (isFinishing() || isDestroyed()) return;
                if (granted) connect();
                else showPairingError("Allow local network access in Android settings to connect to your Mac.");
            });
    private PairingStore store;
    private OmnixAccount account;
    private OmnixAccount.Session accountSession;
    private WorkspaceProfile workspaceProfile;
    private Bitmap profileBitmap;
    private ImageView profileImage;
    private android.widget.ImageButton notificationBell;
    private List<OmnixAccount.Mac> macs = Collections.emptyList();
    private boolean browserPending;
    private boolean accountConnecting;
    private boolean checkingAccount;
    private boolean directoryChecked;
    private boolean verifyingAccount;
    private boolean accountConnection;
    private String accountError;
    private TerminalClient client;
    private PreviewBridge browserPreview;
    private boolean connected;
    private boolean active;
    private boolean refreshing;
    private boolean sending;
    static final String CHOOSE_ATTACHMENT_TERMINAL = "app.omux.android.CHOOSE_ATTACHMENT_TERMINAL";
    private Uri sharedAttachment;
    private DraftKey attachmentTarget;
    private final ActivityResultLauncher<String> attachmentPicker = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.GetContent(), this::pickedAttachment);
    private DraftKey uploadTarget;
    private final ActivityResultLauncher<String[]> uploadFilePicker = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments(), this::pickedUploads);
    private final ActivityResultLauncher<androidx.activity.result.PickVisualMediaRequest> uploadPhotoPicker =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia(),
                    this::pickedUploads);
    private boolean remembered;
    private String pairingLink;
    private String savedPairingLink;
    private String currentId;
    private String connectionError;
    private List<TerminalClient.Terminal> terminals = Collections.emptyList();

    private LinearLayout content;
    private LinearLayout pairingProgress;
    private TextView pairingStatus;
    private TextView pairingCodeLabel;
    private TextView pairingError;
    private Button pairingNetworkSettings;
    private final List<View> pairingInputs = new ArrayList<>();
    private EditText linkField;
    private EditText input;
    private Button expandInput;
    private boolean inputExpanded;
    private TextView title;
    private TextView status;
    private TextView output;
    private TerminalFrame renderedFrame;
    private TerminalScrollView outputScroll;
    private Button send;
    private String pairingCode;
    private LinearLayout keys;

    public static void open(android.app.Activity workspace, String context, boolean showInbox,
                            WorkspaceSource source, Runnable revealWorkspace) {
        // The credential stays in memory and never enters the intent or saved UI state.
        workspaceLaunch.set(new WorkspaceLaunch(context, source, revealWorkspace));
        workspace.startActivity(new Intent(workspace, ControlActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra("showInbox", showInbox).putExtra("sharedWorkspace", true));
        if (Build.VERSION.SDK_INT < 34) workspace.overridePendingTransition(0, 0);
    }

    private static WorkspaceProfile workspaceProfile(JSONObject data) {
        String id = data.optString("user_id");
        if (!id.matches("[0-9a-fA-F-]{36}")) return null;
        String bearer = data.optString("access_token");
        long expiresAt = data.optLong("expires_at") * 1000;
        String name = data.optString("name");
        OmnixAccount.Session session = null;
        if (!bearer.isEmpty() && bearer.length() <= 8192 && expiresAt > System.currentTimeMillis()) {
            session = new OmnixAccount.Session(bearer, "", expiresAt, "", id);
        }
        return new WorkspaceProfile(id, session, name, data.optString("photo"));
    }

    private void applyWorkspaceContext(String json) {
        WorkspaceProfile previous = workspaceProfile;
        try {
            JSONObject data = json == null || json.equals("null") ? new JSONObject() : new JSONObject(json);
            String theme = data.optString("theme", getSharedPreferences("omux-display", MODE_PRIVATE)
                    .getString("workspace-theme", "light"));
            boolean dark = "dark".equals(theme);
            reduceMotion = data.optBoolean("reduce_motion", reduceMotion);
            colors = dark ? Palette.DARK : Palette.LIGHT;
            getSharedPreferences("omux-display", MODE_PRIVATE).edit().putString("workspace-theme", dark ? "dark" : "light").apply();
            workspaceProfile = workspaceProfile(data);
            if (usesWorkspace) accountSession = workspaceProfile == null ? null : workspaceProfile.session();
        } catch (JSONException ignored) {
            workspaceProfile = null;
            if (usesWorkspace) accountSession = null;
        }
        if (workspaceProfile == null || previous == null || !previous.id().equals(workspaceProfile.id())
                || !previous.photo().equals(workspaceProfile.photo())) {
            profileBitmap = null;
            if (profileImage != null) profileImage.setImageDrawable(null);
            if (workspaceProfile != null && !workspaceProfile.photo().isEmpty()) {
                loadProfilePhoto(workspaceProfile);
            }
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        usesWorkspace = getIntent().getBooleanExtra("sharedWorkspace", false);
        currentLaunch = usesWorkspace ? workspaceLaunch.get() : null;
        workspaceSource = currentLaunch == null ? null : currentLaunch.source();
        applyWorkspaceContext(currentLaunch == null ? null : currentLaunch.context());
        setTheme(colors == Palette.DARK ? com.google.android.material.R.style.Theme_MaterialComponents_NoActionBar
                : com.google.android.material.R.style.Theme_MaterialComponents_Light_NoActionBar);
        super.onCreate(state);
        TailscaleSession.install(this);
        if (state == null && currentLaunch != null && !reduceMotion) {
            ModeTransition.show(this, true, colors == Palette.DARK);
        }
        getOnBackPressedDispatcher().addCallback(this, back);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        var systemBars = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        systemBars.setAppearanceLightStatusBars(colors == Palette.LIGHT);
        systemBars.setAppearanceLightNavigationBars(colors == Palette.LIGHT);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        store = new PairingStore(this);
        var preferences = getSharedPreferences("omux-display", MODE_PRIVATE);
        terminalTextSize = Math.max(11, Math.min(22, preferences.getInt("font", 14)));
        followOutput = preferences.getBoolean("followOutput", true);
        savedPairingLink = store.load();
        pairingLink = savedPairingLink;
        remembered = !savedPairingLink.isEmpty();
        try {
            account = new OmnixAccount(this);
            if (!usesWorkspace) accountSession = account.restore();
        } catch (IOException | JSONException error) {
            accountError = "Omnix sign-in is unavailable.";
        }
        inbox = state == null ? getIntent().getBooleanExtra("showInbox", false) : state.getBoolean("showInbox");
        if (CHOOSE_ATTACHMENT_TERMINAL.equals(getIntent().getAction()) && getIntent().getClipData() != null) {
            sharedAttachment = getIntent().getClipData().getItemAt(0).getUri();
            if (sharedAttachment != null && !"content".equals(sharedAttachment.getScheme())) sharedAttachment = null;
            if (sharedAttachment != null) inbox = false;
        }
        if (openWatchEvent(getIntent()) || openPushEvent(getIntent())) return;
        if (state != null && state.getBoolean("guestConnected") && !pairingLink.isEmpty()) {
            currentId = sharedAttachment == null ? state.getString("terminal") : null;
            openedAttention = state.getString("attention");
            connect();
        } else if (!resumeTerminal()) {
            showPairing();
        }
    }

    private boolean resumeTerminal() {
        if (inbox || sharedAttachment != null || terminalToResume == null) return false;
        DraftKey target = terminalToResume;
        terminalToResume = null;
        if (!remembered || !target.account().equals(accountID()) || needsLocalNetworkPermission()) return false;
        try {
            if (!target.device().equals(pairingFingerprint(Pairing.parse(savedPairingLink)))) return false;
        } catch (IllegalArgumentException error) {
            return false;
        }
        currentId = target.session();
        connect();
        return true;
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("showInbox", inbox);
        state.putBoolean("guestConnected", connected && !accountConnection);
        state.putString("terminal", currentId);
        state.putString("attention", replyAttention);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!openWatchEvent(intent)) openPushEvent(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        active = true;
        if (panel == Panel.NOTIFICATIONS) showNotifications();
        else updateNotificationBell();
        pushRenewed = false;
        renewPushIfNeeded();
        if (connected) scheduleRefresh(0);
        else if (client == null && panel == Panel.DEVICES && remembered
                && isCurrentPairing(savedPairingLink) && !needsLocalNetworkPermission()) {
            pairingLink = savedPairingLink;
            connect();
        } else {
            scheduleDiscovery(0);
        }
    }

    @Override
    protected void onStop() {
        active = false;
        handler.removeCallbacks(refresh);
        handler.removeCallbacks(discover);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (isFinishing() && currentLaunch != null) workspaceLaunch.compareAndSet(currentLaunch, null);
        if (client != null) client.close();
        client = null;
        handler.removeCallbacksAndMessages(null);
        closeBrowserPreview();
        network.shutdownNow();
        super.onDestroy();
    }

    private void goBackToTerminals() {
        currentId = null;
        replyAttention = null;
        showTerminals();
    }

    private String notificationOwner() {
        String account = accountID();
        if (!account.isEmpty()) return account;
        try { return remembered ? pairingFingerprint(Pairing.parse(savedPairingLink)) : ""; }
        catch (IllegalArgumentException invalid) { return ""; }
    }

    private void captureNotifications(List<TerminalClient.Terminal> list) {
        if (deviceID == null) return;
        var events = list.stream().map(terminal -> TerminalNotifications.fromTerminal(deviceID, terminal))
                .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toList());
        if (TerminalNotifications.remember(this, notificationOwner(), events)) {
            if (panel == Panel.NOTIFICATIONS) showNotifications();
            else updateNotificationBell();
        }
    }

    private void updateNotificationBell() {
        if (notificationBell == null) return;
        long unread = TerminalNotifications.history(this, notificationOwner()).stream()
                .filter(event -> !event.read()).count();
        notificationBell.setColorFilter(unread == 0 ? colors.secondary() : colors.action());
        notificationBell.setContentDescription(unread == 0 ? "Omux notifications"
                : "Omux notifications, " + unread + " unread");
    }

    private void showNotifications() {
        panel = Panel.NOTIFICATIONS;
        page("", "Back", () -> {
            if (connected) goBackToTerminals();
            else showPairing();
        });
        LinearLayout list = scrollingContent();
        pageHeading(list, "Notifications", "Activity from your Omux terminals.");
        String owner = notificationOwner();
        List<TerminalNotifications.Event> history = TerminalNotifications.history(this, owner);
        if (!history.isEmpty()) {
            place(list, button("Clear all", false, () -> new android.app.AlertDialog.Builder(this)
                    .setTitle("Clear all Omux notifications?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Clear all", (dialog, choice) -> {
                        TerminalNotifications.delete(this, owner, null);
                        showNotifications();
                    }).show()), 16);
        }
        if (history.stream().anyMatch(event -> !event.read())) {
            place(list, button("Mark all as read", false, () -> {
                TerminalNotifications.markRead(this, owner, null);
                showNotifications();
            }), 16);
        }
        for (boolean read : new boolean[] { false, true }) {
            place(list, heading(read ? "Read" : "Unread", 18), 22);
            List<TerminalNotifications.Event> section = history.stream().filter(event -> event.read() == read).collect(java.util.stream.Collectors.toList());
            if (section.isEmpty()) {
                place(list, label(read ? "No read notifications." : "You’re all caught up.", 14, colors.secondary()), 8);
            }
            for (TerminalNotifications.Event event : section) {
                String name = event.title().isEmpty() ? "Mac terminal" : event.title();
                String time = android.text.format.DateUtils.getRelativeTimeSpanString(event.time()).toString();
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                View item = deviceRow(name, event.detail() + "\n" + time, () -> {
                    TerminalNotifications.markRead(this, owner, event.id());
                    if (connected && event.device().equalsIgnoreCase(deviceID)) {
                        for (TerminalClient.Terminal terminal : terminals) {
                            if (terminal.id().equalsIgnoreCase(event.terminal())) {
                                panel = Panel.DEVICES;
                                openTerminal(terminal);
                                return;
                            }
                        }
                    }
                    showNotifications();
                    new android.app.AlertDialog.Builder(this).setTitle(name)
                            .setMessage(event.detail()).setPositiveButton("Done", null).show();
                });
                row.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
                Button delete = button("Delete", false, () -> {
                    TerminalNotifications.delete(this, owner, event.id());
                    showNotifications();
                });
                delete.setContentDescription("Delete notification from " + name);
                row.addView(delete);
                place(list, row, 8);
            }
        }
    }

    private String accountID() {
        if (usesWorkspace) return workspaceProfile == null ? "" : workspaceProfile.id();
        return accountSession == null ? "" : accountSession.userID();
    }

    private boolean openWatchEvent(Intent intent) {
        if (!AttentionWatch.OPEN_EVENT.equals(intent.getAction())) return false;
        AttentionWatch.Target target = AttentionWatch.target(intent.getStringExtra(AttentionWatch.WATCH_ID));
        if (target == null) return false;
        if (!accountID().isEmpty() && !target.account().equals(accountID())) return false;
        String event = intent.getStringExtra(AttentionWatch.ATTENTION_ID);
        if (event != null) TerminalNotifications.markRead(this, notificationOwner(), event);
        if (client != null && (!connected || !target.device().equals(deviceID))) disconnect(null);
        inbox = true;
        currentId = intent.getStringExtra(AttentionWatch.TERMINAL_ID);
        openedAttention = intent.getStringExtra(AttentionWatch.ATTENTION_ID);
        replyFromNotification = intent.getBooleanExtra(TerminalNotificationActions.REPLY, false);
        if (connected) {
            openNotificationAfterRefresh = true;
            scheduleRefresh(0);
        } else {
            connectingName = target.name();
            connectCandidate(target.routes(), 0, target.guest(), target.device());
        }
        intent.setAction(null);
        return true;
    }

    private boolean openPushEvent(Intent intent) {
        if (!OmuxPush.OPEN.equals(intent.getAction())) return false;
        intent.setAction(null);
        String owner = intent.getStringExtra(OmuxPush.OWNER);
        String remote = intent.getStringExtra(OmuxPush.DEVICE);
        if (!accountID().equalsIgnoreCase(owner) || !OmuxPush.enabled(this, accountID()) || remote == null) return false;
        boolean reply = intent.getBooleanExtra(TerminalNotificationActions.REPLY, false);
        if (client != null && (!connected || (!reply && (!accountConnection || !remote.equalsIgnoreCase(deviceID))))) disconnect(null);
        inbox = true;
        currentId = intent.getStringExtra(OmuxPush.TERMINAL);
        openedAttention = intent.getStringExtra(OmuxPush.EVENT);
        replyFromNotification = reply;
        if (openedAttention != null) TerminalNotifications.markRead(this, notificationOwner(), openedAttention);
        if (connected) {
            openNotificationAfterRefresh = true;
            scheduleRefresh(0);
        } else if (reply && remembered) {
            pairingLink = savedPairingLink;
            connect();
        } else {
            currentId = null;
            openedAttention = null;
            replyFromNotification = false;
            showNotifications();
        }
        return true;
    }

    private void openSelectedOrList() {
        TerminalClient.Terminal terminal = selectedTerminal();
        boolean fromNotification = openedAttention != null;
        String expected = openedAttention;
        openedAttention = null;
        boolean reply = replyFromNotification;
        replyFromNotification = false;
        boolean checkingReply = terminal != null && pendingReplies.containsKey(draftKey(terminal.id()));
        if (terminal == null || (fromNotification && (reply || !checkingReply) && !expected.equalsIgnoreCase(terminal.attentionId()))) {
            currentId = null;
            if (reply) {
                showNotifications();
                pushToast("This request is no longer available on the connected Mac.");
            } else {
                showTerminals();
            }
        } else if (reply && "permission".equals(terminal.codexAction())) {
            currentId = null;
            showNotifications();
            showCommandPermission(terminal);
        } else {
            openTerminal(terminal);
            if (reply && input.isShown() && input.isEnabled()) {
                EditText composer = input;
                composer.requestFocus();
                composer.post(() -> getSystemService(InputMethodManager.class)
                        .showSoftInput(composer, InputMethodManager.SHOW_IMPLICIT));
            }
        }
    }

    private void showCommandPermission(TerminalClient.Terminal terminal) {
        TerminalClient attempt = client;
        TerminalClient.PermissionReview permission = terminal.permissionReview();
        android.app.AlertDialog.Builder dialog = new android.app.AlertDialog.Builder(this)
                .setTitle("Codex permission request");
        if (attempt == null || permission == null || !terminal.canApproveCodexPermission() || !canWrite(terminal)) {
            dialog.setMessage("Review this permission request in Omux on your Mac.").setPositiveButton("Done", null).show();
            return;
        }
        dialog.setMessage(permission.summary())
                .setNeutralButton("Cancel", null)
                .setNegativeButton("Disallow", (view, choice) -> decideCommandPermission(attempt, terminal, false))
                .setPositiveButton("Allow", (view, choice) -> decideCommandPermission(attempt, terminal, true)).show();
    }

    private void decideCommandPermission(TerminalClient attempt, TerminalClient.Terminal terminal, boolean approve) {
        if (client != attempt || sending) return;
        sending = true;
        network.execute(() -> {
            String message;
            try {
                attempt.decideCommandPermission(terminal, approve);
                message = approve ? "Permission allowed." : "Permission disallowed.";
            } catch (TerminalClient.Rejected rejected) {
                message = rejected.getMessage();
            } catch (IOException | JSONException interrupted) {
                message = "The Mac didn’t confirm the decision. Check the request on your Mac.";
            }
            String notice = message;
            runOnUiThread(() -> {
                if (client != attempt || isDestroyed()) return;
                sending = false;
                pushToast(notice);
                scheduleRefresh(0);
            });
        });
    }

    private void openTerminal(TerminalClient.Terminal terminal) {
        currentId = terminal.id();
        nativeAction = terminal.codexAction();
        reviewingOnMac = requiresMac(terminal);
        PendingReply pending = pendingReplies.get(draftKey(terminal.id()));
        replyAttention = pending != null ? pending.attention()
                : "blocked".equals(terminal.activity()) && !terminal.attentionId().isEmpty() ? terminal.attentionId() : null;
        replied = false;
        showTerminal();
        if (pending != null) verifyReceipt(terminal, pending);
        scheduleRefresh(0);
    }

    private void toggleWatch() {
        if (AttentionWatch.isWatching(deviceID)) {
            AttentionWatch.stop(this);
            showTerminals();
        } else if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS);
        } else {
            startWatch();
        }
    }

    private void startWatch() {
        if (!connected || connectedRoutes.isEmpty() || deviceID == null) return;
        try {
            AttentionWatch.start(this, deviceID, accountID(), connectingName, !accountConnection, connectedRoutes);
        } catch (RuntimeException unavailable) {
            android.widget.Toast.makeText(this, "Couldn’t start watching this Mac.", android.widget.Toast.LENGTH_LONG).show();
        }
        showTerminals();
    }

    private void togglePush() {
        if (pushUpdating) return;
        if (OmuxPush.enabled(this, accountID())) {
            var session = accountSession;
            String token = OmuxPush.disable(this);
            network.execute(() -> {
                try { OmuxPush.unregister(this, account, session, token); } catch (Exception ignored) {}
            });
            showTerminals();
        } else if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pushPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS);
        } else {
            enablePush(false);
        }
    }

    private void renewPushIfNeeded() {
        var session = accountSession;
        long now = System.currentTimeMillis();
        if (pushRenewed || pushUpdating || session == null || session.expiresAt() - now <= 60_000
                || !OmuxPush.configured(this) || !OmuxPush.due(this, account, session)) return;
        pushRenewed = true;
        enablePush(true);
    }

    private void enablePush(boolean renewal) {
        var session = accountSession;
        if (session == null || pushUpdating) return;
        pushUpdating = true;
        network.execute(() -> {
            String error = null;
            try {
                OmuxPush.register(this, account, session);
            } catch (Exception unavailable) {
                error = "Couldn’t enable Mac activity alerts. Check your sign-in and try again.";
            }
            String message = error;
            runOnUiThread(() -> {
                pushUpdating = false;
                if (isDestroyed() || accountSession == null || !session.userID().equalsIgnoreCase(accountID())) return;
                if (message != null && !renewal) pushToast(message);
                if (connected && currentId == null && panel == Panel.DEVICES) showTerminals();
            });
        });
    }

    private void pushToast(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
    }

    private void showPairing() {
        panel = Panel.DEVICES;
        page("", null, null);
        if (checkingAccount) content.setTag("discovery-pending");
        LinearLayout form = scrollingContent();
        pageHeading(form, "Devices", "Connect to a Mac running Omux.");
        addPairingFeedback(form);
        if (accountSession == null) {
            LinearLayout signIn = insetGroup();
            boolean signedIn = workspaceProfile != null;
            signIn.addView(heading(signedIn ? "Your Omnix account" : "Your Macs", 19));
            if (signedIn && !workspaceProfile.name().isBlank()) {
                place(signIn, label(workspaceProfile.name(), 15, colors.secondary()), 6);
            }
            place(signIn, label(signedIn
                    ? "Mac discovery is unavailable for this session. You can still pair with a QR code."
                    : "Sign in once in Omnix to see your Macs, or use a pairing invitation.", 15, colors.secondary()), 6);
            if (!usesWorkspace) {
                Button button = button("Sign in with Omnix", false, this::signIn);
                button.setEnabled(account != null && !accountConnecting);
                place(signIn, button, 18);
            }
            place(form, signIn, 24);
        } else {
            LinearLayout identity = insetGroup();
            identity.addView(heading("Signed in with Omnix", 15));
            if (workspaceProfile != null && !workspaceProfile.name().isBlank()) {
                place(identity, label(workspaceProfile.name(), 13, colors.secondary()), 3);
            }
            place(form, identity, 16);
            place(form, heading("Your Macs", 19), 24);
            if (!directoryChecked || checkingAccount) place(form, label("Checking for Macs…", 15, colors.secondary()), 8);
            if (verifyingAccount) place(form, button(usesWorkspace ? "Back to Omnix" : "Verify account", false, this::signIn), 8);
            if (directoryChecked && macs.isEmpty() && !checkingAccount && accountError == null) {
                place(form, label("Enable Mobile Access on a Mac signed in to this account.", 15, colors.secondary()), 8);
            }
            if (directoryChecked && !checkingAccount) {
                place(form, button("Refresh devices", false, () -> {
                    discoverDevices();
                    showPairing();
                }), 12);
            }
            for (OmnixAccount.Mac mac : macs) {
                View macRow = deviceRow(mac.name(), "Pair with this Mac", this::showAddDevice);
                pairingInputs.add(macRow);
                place(form, macRow, 8);
            }
        }
        if (remembered && !savedPairingLink.isEmpty()) {
            if (isCurrentPairing(savedPairingLink)) {
                View savedPairing = deviceRow("Saved pairing", "Reconnect to your Mac", () -> {
                    pairingLink = savedPairingLink;
                    connect();
                });
                pairingInputs.add(savedPairing);
                place(form, savedPairing, 16);
            } else {
                place(form, label("This saved pairing is from an older version. Update Omux on your Mac, then add it again.",
                        14, colors.secondary()), 16);
            }
        }
        if (accountError != null) place(form, label(accountError, 14, colors.secondary()), 12);
        Button addDevice = button("Add device", true, this::showAddDevice);
        pairingInputs.add(addDevice);
        place(form, addDevice, 18);
        place(form, button("Back to Omnix", false, this::returnToWorkspace), 8);
        updatePairingFeedback();
    }

    private static boolean isCurrentPairing(String link) {
        try { return !Pairing.parse(link).invitation(); }
        catch (IllegalArgumentException ignored) { return false; }
    }

    private void addPairingFeedback(LinearLayout form) {
        pairingProgress = column();
        pairingStatus = label("", 15, colors.secondary());
        pairingStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        place(pairingProgress, pairingStatus, 0);
        pairingCodeLabel = heading("", 28);
        place(pairingProgress, pairingCodeLabel, 6);
        place(pairingProgress, button("Cancel", false, () -> disconnect(null)), 8);
        place(form, pairingProgress, 24);

        pairingError = label("", 14, colors.secondary());
        pairingError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        place(form, pairingError, 12);
        pairingNetworkSettings = button("Open Android settings", false, this::openAppSettings);
        place(form, pairingNetworkSettings, 8);
    }

    private void updatePairingFeedback() {
        boolean connecting = client != null && !connected;
        back.setEnabled(panel == Panel.ADD_DEVICE || connecting);
        for (View control : pairingInputs) control.setEnabled(!connecting);
        pairingError.setVisibility(connectionError == null ? View.GONE : View.VISIBLE);
        pairingError.setText(connectionError);
        pairingNetworkSettings.setVisibility(connectionError != null && needsLocalNetworkPermission()
                ? View.VISIBLE : View.GONE);
        pairingProgress.setVisibility(connecting ? View.VISIBLE : View.GONE);
        pairingCodeLabel.setVisibility(connecting && pairingCode != null ? View.VISIBLE : View.GONE);
        pairingCodeLabel.setText(pairingCode);
        pairingCodeLabel.setContentDescription(pairingCode == null ? null : String.join(" ", pairingCode.split("")));
        if (connecting) {
            pairingStatus.setText(pairingCode == null ? "Connecting to " + connectingName + "…"
                    : "Enter this code in Mobile Access on your Mac.");
        }
    }

    private void showPairingError(String message) {
        connectionError = message;
        if (pairingProgress == null) showPairing();
        else updatePairingFeedback();
    }

    private void leaveAddDevice() {
        if (client != null) disconnect(null);
        connectionError = null;
        showPairing();
    }

    private void showAddDevice() {
        panel = Panel.ADD_DEVICE;
        connectionError = null;
        page("Devices", "Back", this::leaveAddDevice);
        LinearLayout form = scrollingContent();
        pageHeading(form, "Add Device", "Open Mobile Access on your Mac and create a pairing invitation.");
        Button scan = button("Scan QR code", true, this::scan);
        place(form, scan, 24);
        place(form, heading("Pairing link", 18), 26);

        linkField = field("Pairing link", true);
        linkField.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(1024)});
        linkField.setImeOptions(EditorInfo.IME_ACTION_GO);
        linkField.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            if (client == null) connectFromField();
            return true;
        });
        place(form, linkField, 16);

        Button paste = button("Paste link", false, this::pasteLink);
        Button connect = button("Connect", true, this::connectFromField);
        pairingInputs.addAll(List.of(scan, linkField, paste, connect));
        LinearLayout actions = new LinearLayout(this);
        actions.addView(paste, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams connectSpace = new LinearLayout.LayoutParams(0, -2, 1);
        connectSpace.leftMargin = dp(8);
        actions.addView(connect, connectSpace);
        place(form, actions, 8);
        addPairingFeedback(form);

        if (remembered) {
            Button forget = button("Forget Mac", false, () -> new android.app.AlertDialog.Builder(this)
                    .setTitle("Forget saved Mac?")
                    .setMessage("You can pair with this Mac again from Mobile Access.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Forget", (dialog, which) -> {
                        if (!store.forget()) {
                            showPairingError("Couldn’t remove the saved Mac.");
                            return;
                        }
                        AttentionWatch.stop(this);
                        remembered = false;
                        savedPairingLink = "";
                        pairingLink = "";
                        drafts.clear();
                        pendingReplies.clear();
                        showAddDevice();
                    }).show());
            pairingInputs.add(forget);
            place(form, forget, 16);
        }
        updatePairingFeedback();
        content.setFocusableInTouchMode(true);
        content.requestFocus();
    }

    private void scan() {
        if (client != null) return;
        scanner.launch(new ScanOptions().setCaptureActivity(PairingScannerActivity.class)
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false));
    }

    private void handleScan(ScanIntentResult result) {
        if (panel != Panel.ADD_DEVICE || isFinishing()) return;
        if (result.getContents() != null) {
            pairingLink = result.getContents().trim();
            connect();
        } else if (result.getOriginalIntent() != null && result.getOriginalIntent()
                .getBooleanExtra(Intents.Scan.MISSING_CAMERA_PERMISSION, false)) {
            showPairingError("Allow camera access to scan, or paste the pairing link.");
        }
    }

    private void pasteLink() {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        ClipData clip = clipboard.getPrimaryClip();
        CharSequence value = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
        if (value == null) {
            showPairingError("Copy the pairing link from Mobile Access on your Mac first.");
        } else {
            linkField.setText(value.toString().trim());
            showPairingError(null);
        }
    }

    private void connectFromField() {
        pairingLink = linkField.getText().toString().trim();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(linkField.getWindowToken(), 0);
        connect();
    }

    private void connect() {
        connectingName = "paired Mac";
        if (client != null || accountConnecting) return;
        Pairing pairing;
        try {
            pairing = Pairing.parse(pairingLink);
        } catch (IllegalArgumentException error) {
            showPairingError(error.getMessage());
            return;
        }
        if (needsLocalNetworkPermission()) {
            localNetworkPermission.launch(LOCAL_NETWORK_PERMISSION);
            return;
        }
        connectionError = null;
        connectCandidate(List.of(pairing), 0, true, null);
    }

    private boolean needsLocalNetworkPermission() {
        return Build.VERSION.SDK_INT >= 37 &&
                checkSelfPermission(LOCAL_NETWORK_PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void openAppSettings() {
        Intent settings = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null));
        startActivity(settings);
    }

    private void connectCandidate(List<Pairing> candidates, int index, boolean remember, String selectedDevice) {
        TerminalClient attempt = new TerminalClient();
        pairingCode = null;
        client = attempt;
        if (pairingProgress == null) showPairing();
        else updatePairingFeedback();
        network.execute(() -> {
            try {
                Pairing credential = attempt.connect(candidates.get(index), code -> runOnUiThread(() -> {
                    if (client != attempt || isFinishing()) return;
                    pairingCode = code;
                    if (pairingProgress != null) updatePairingFeedback();
                }));
                List<TerminalClient.Terminal> list = attempt.sessions();
                runOnUiThread(() -> {
                    if (client != attempt) return;
                    if (remember) {
                        pairingLink = credential.link();
                        if (store.save(pairingLink)) {
                            savedPairingLink = pairingLink;
                            remembered = true;
                        } else {
                            android.widget.Toast.makeText(this, "This pairing could not be saved.", android.widget.Toast.LENGTH_LONG).show();
                        }
                    }
                    pairingCode = null;
                    terminals = list;
                    deviceID = selectedDevice == null ? pairingFingerprint(credential) : selectedDevice;
                    connectedRoutes = List.of(credential);
                    connected = true;
                    accountConnection = !remember;
                    captureNotifications(list);
                    openSelectedOrList();
                    scheduleRefresh(0);
                });
            } catch (IOException | JSONException error) {
                attempt.close();
                runOnUiThread(() -> {
                    if (client != attempt) return;
                    if (index + 1 < candidates.size()) {
                        connectCandidate(candidates, index + 1, remember, selectedDevice);
                    } else {
                        disconnect(pairingCode != null
                                ? "Pairing didn’t finish. Create a new invitation in Mobile Access and try again."
                                : "Couldn’t connect to your Mac. Keep Mobile Access open and use the same Wi-Fi or Tailscale.");
                    }
                });
            }
        });
    }

    private void showAccount() {
        panel = Panel.ACCOUNT;
        page("", "Back", connected ? this::showTerminals : this::showPairing);
        LinearLayout form = scrollingContent();
        pageHeading(form, "Account", "Manage your Omnix sign-in and remote access.");
        if (accountSession == null && workspaceProfile == null) {
            Button button = button(usesWorkspace ? "Back to Omnix" : accountConnecting ? "Signing in…" : "Sign in with Omnix", true, this::signIn);
            button.setEnabled(usesWorkspace || !accountConnecting && client == null && account != null);
            place(form, button, 24);
        } else {
            LinearLayout identity = insetGroup();
            identity.addView(heading("Omnix account", 18));
            String name = workspaceProfile != null ? workspaceProfile.name() : accountSession.email();
            place(identity, label(name.isBlank() ? "Signed in to Omnix" : name, 15, colors.secondary()), 6);
            if (usesWorkspace) {
                place(identity, button("Manage in Omnix", false, this::returnToWorkspace), 12);
            } else if (verifyingAccount) {
                place(identity, button("Verify account", true, this::signIn), 12);
            }
            place(form, identity, 24);
        }
        if (accountError != null) place(form, label(accountError, 14, colors.secondary()), 12);
        place(form, heading("Remote access", 18), 24);
        place(form, button("Open Tailscale", false, this::openTailscale), 8);
        Switch followTailscale = new Switch(this);
        followTailscale.setText("Connect Tailscale automatically");
        followTailscale.setMinHeight(dp(48));
        followTailscale.setChecked(TailscaleSession.enabled(this));
        followTailscale.setOnCheckedChangeListener((button, checked) -> TailscaleSession.setEnabled(this, checked));
        place(form, followTailscale, 12);
        place(form, label("Tailscale stays connected in the background. Open Tailscale to disconnect.",
                14, colors.secondary()), 4);
        place(form, button("Terminal preferences", false, this::showTerminalPreferences), 16);
        if (!usesWorkspace && accountSession != null && !accountSession.refresh().isEmpty()) {
            Button signOut = button("Sign out", false, this::signOut);
            signOut.setEnabled(!accountConnecting && !pushUpdating);
            place(form, signOut, 24);
        }
    }

    private void showTerminalPreferences() {
        panel = Panel.TERMINAL_PREFERENCES;
        page("Account", "Back", this::showAccount);
        LinearLayout form = scrollingContent();
        pageHeading(form, "Terminal preferences", null);
        TextView size = heading("Text size · " + terminalTextSize + " sp", 18);
        place(form, size, 24);
        LinearLayout controls = new LinearLayout(this);
        controls.addView(button("Smaller", false, () -> setTerminalTextSize(terminalTextSize - 1, size)),
                new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams larger = new LinearLayout.LayoutParams(0, -2, 1);
        larger.leftMargin = dp(8);
        controls.addView(button("Larger", false, () -> setTerminalTextSize(terminalTextSize + 1, size)), larger);
        place(form, controls, 8);
        Switch follow = new Switch(this);
        follow.setText("Follow new output");
        follow.setMinHeight(dp(48));
        follow.setChecked(followOutput);
        follow.setOnCheckedChangeListener((button, checked) -> {
            followOutput = checked;
            getSharedPreferences("omux-display", MODE_PRIVATE).edit().putBoolean("followOutput", checked).apply();
        });
        place(form, follow, 24);
    }

    private void setTerminalTextSize(int value, TextView size) {
        terminalTextSize = Math.max(11, Math.min(22, value));
        getSharedPreferences("omux-display", MODE_PRIVATE).edit().putInt("font", terminalTextSize).apply();
        if (size != null) size.setText("Text size · " + terminalTextSize + " sp");
        else if (output != null) output.setTextSize(terminalTextSize);
    }

    private void openTailscale() {
        Intent intent = getPackageManager().getLaunchIntentForPackage("com.tailscale.ipn");
        if (intent == null) {
            intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://tailscale.com/download/android"));
        }
        try {
            startActivity(intent);
        } catch (android.content.ActivityNotFoundException error) {
            accountError = "Open the Play Store to install Tailscale.";
            showPairing();
        }
    }

    private void signIn() {
        if (usesWorkspace) { returnToWorkspace(); return; }
        if (account == null || accountConnecting || browserPending) return;
        String chrome = "com.android.chrome";
        if (!CustomTabsClient.isAuthTabSupported(this, chrome)) {
            accountError = "Update Chrome to verify your Omnix account, or use a pairing link.";
            showPairing();
            return;
        }
        try {
            AuthTabIntent tab = new AuthTabIntent.Builder().build();
            tab.intent.setPackage(chrome);
            browserPending = true;
            tab.launch(accountBrowser, account.begin(), OmnixAccount.CALLBACK_SCHEME);
        } catch (IOException | JSONException | android.content.ActivityNotFoundException error) {
            browserPending = false;
            accountError = "Couldn’t open Omnix verification.";
            showPairing();
        }
    }

    private void handleAuthCallback(Uri callback) {
        if (account == null || accountConnecting || !account.accepts(callback)) return;
        if (client != null) disconnect(null);
        accountConnecting = true;
        accountError = null;
        showPairing();
        network.execute(() -> {
            try {
                OmnixAccount.Session session = account.finish(callback);
                account.save(session);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    drafts.clear();
                    accountSession = session;
                    directoryChecked = false;
                    accountConnecting = false;
                    verifyingAccount = false;
                    macs = Collections.emptyList();
                    showPairing();
                    scheduleDiscovery(0);
                });
            } catch (IOException | JSONException error) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    accountConnecting = false;
                    accountError = "Couldn’t complete Omnix sign-in. Try again.";
                    showPairing();
                    scheduleDiscovery(8000);
                });
            }
        });
    }

    private void signOut() {
        OmnixAccount.Session session = accountSession;
        if (session == null || accountConnecting || pushUpdating) return;
        AttentionWatch.stop(this);
        TerminalNotifications.clear(this, session.userID());
        String pushToken = OmuxPush.disable(this);
        try {
            account.forget();
        } catch (IOException error) {
            accountError = error.getMessage();
            showPairing();
            return;
        }
        accountSession = null;
        clearSharedAttachment();
        pendingReplies.clear();
        drafts.clear();
        macs = Collections.emptyList();
        accountError = null;
        verifyingAccount = false;
        store.forget();
        savedPairingLink = "";
        pairingLink = "";
        remembered = false;
        disconnect(null);
        network.execute(() -> {
            try { OmuxPush.unregister(this, account, session, pushToken); } catch (Exception ignored) {}
            try { account.revoke(session); } catch (IOException ignored) {}
        });
    }

    private void scheduleDiscovery(long delay) {
        handler.removeCallbacks(discover);
        if (active && accountSession != null && client == null && !checkingAccount && !accountConnecting) {
            handler.postDelayed(discover, delay);
        }
    }

    private void discoverDevices() {
        OmnixAccount.Session session = accountSession;
        if (session == null || !active || client != null || checkingAccount || accountConnecting) return;
        if (usesWorkspace && session.expiresAt() <= System.currentTimeMillis() && workspaceSource != null) {
            refreshWorkspace();
            return;
        }
        checkingAccount = true;
        network.execute(() -> {
            OmnixAccount.Session current = session;
            List<OmnixAccount.Mac> devices = null;
            String errorMessage = null;
            boolean reauthorize = false;
            try {
                if (!usesWorkspace && session.expiresAt() - System.currentTimeMillis() <= 60_000) {
                    current = account.refresh(session);
                }
                devices = account.devices(current);
            } catch (OmnixAccount.ResponseError error) {
                reauthorize = error.status == 401 || error.status == 403;
                errorMessage = reauthorize ? (usesWorkspace
                        ? "Open Omnix to refresh your account connection."
                        : "Account access needs to be verified again.")
                        : "Couldn’t check your devices. Your sign-in is saved.";
            } catch (IOException | JSONException error) {
                errorMessage = "Couldn’t check your devices. Your sign-in is saved.";
            }
            OmnixAccount.Session updated = current;
            List<OmnixAccount.Mac> found = devices;
            String message = errorMessage;
            boolean needsSignIn = reauthorize;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                checkingAccount = false;
                if (accountSession != session || accountConnecting) {
                    scheduleDiscovery(0);
                    return;
                }
                if (updated != session) {
                    try {
                        account.save(updated);
                        accountSession = updated;
                    } catch (IOException | JSONException ignored) {
                        // The refreshed session remains valid in memory.
                        accountSession = updated;
                    }
                }
                renewPushIfNeeded();
                boolean waitingLabelShown = !directoryChecked ||
                        content != null && "discovery-pending".equals(content.getTag());
                directoryChecked = true;
                boolean changed = !java.util.Objects.equals(accountError, message) ||
                        verifyingAccount != needsSignIn;
                accountError = message;
                verifyingAccount = needsSignIn;
                if (found != null || needsSignIn) {
                    List<OmnixAccount.Mac> available = found == null ? Collections.emptyList() : found;
                    changed |= !macs.equals(available);
                    macs = available;
                }
                if (active && client == null && panel == Panel.DEVICES && (waitingLabelShown || changed)) {
                    showPairing();
                }
                scheduleDiscovery(8000);
            });
        });
    }

    private void refreshWorkspace() {
        if (refreshingWorkspace || workspaceSource == null) return;
        refreshingWorkspace = true;
        workspaceSource.refresh(json -> {
            refreshingWorkspace = false;
            if (isFinishing() || isDestroyed()) return;
            applyWorkspaceContext(json);
            macs = Collections.emptyList();
            directoryChecked = false;
            verifyingAccount = false;
            accountError = null;
            if (panel == Panel.DEVICES && client == null) showPairing();
            scheduleDiscovery(0);
        });
    }

    private void disconnect(String error) {
        boolean inPairingForm = !connected && pairingProgress != null;
        closeBrowserPreview();
        handler.removeCallbacks(refresh);
        if (client != null) client.close();
        client = null;
        connected = false;
        accountConnection = false;
        refreshing = false;
        sending = false;
        currentId = null;
        terminals = Collections.emptyList();
        terminalQuery = "";
        deviceID = null;
        connectedRoutes = Collections.emptyList();
        replyAttention = null;
        openedAttention = null;
        replyFromNotification = false;
        openNotificationAfterRefresh = false;
        pairingCode = null;
        if (inPairingForm) showPairingError(error);
        else {
            connectionError = error;
            showPairing();
        }
        scheduleDiscovery(8000);
    }

    private void fail(TerminalClient attempt, String message) {
        runOnUiThread(() -> {
            if (client != attempt) return;
            if (!active || !connected || connectedRoutes.isEmpty()) {
                disconnect(message);
                return;
            }
            List<Pairing> routes = connectedRoutes;
            String device = deviceID;
            boolean guest = !accountConnection;
            openNotificationAfterRefresh = false;
            attempt.close();
            client = null;
            connected = false;
            sending = false;
            refreshing = false;
            handler.removeCallbacks(refresh);
            connectCandidate(routes, 0, guest, device);
        });
    }

    private void scheduleRefresh(long delay) {
        handler.removeCallbacks(refresh);
        if (active && connected && !refreshing) handler.postDelayed(refresh, delay);
    }

    private void refresh() {
        TerminalClient attempt = client;
        if (!active || !connected || attempt == null || refreshing) return;
        refreshing = true;
        String selectedId = currentId;
        network.execute(() -> {
            try {
                List<TerminalClient.Terminal> list = attempt.sessions();
                TerminalFrame snapshot = null;
                if (selectedId != null && list.stream().anyMatch(item -> selectedId.equals(item.id()))) {
                    try {
                        snapshot = attempt.screen(selectedId);
                    } catch (TerminalClient.Rejected ignored) {
                        // The terminal closed between the two requests.
                    }
                }
                TerminalFrame screen = snapshot;
                runOnUiThread(() -> {
                    if (client != attempt) return;
                    boolean changed = !terminals.equals(list);
                    terminals = list;
                    captureNotifications(list);
                    refreshing = false;
                    if (openNotificationAfterRefresh && java.util.Objects.equals(currentId, selectedId)) {
                        openNotificationAfterRefresh = false;
                        openSelectedOrList();
                    } else {
                        if (currentId == null && changed && panel == Panel.DEVICES) showTerminals();
                        if (currentId != null && currentId.equals(selectedId) && panel == Panel.DEVICES) {
                            var terminal = selectedTerminal();
                            if (terminal != null && (reviewingOnMac != requiresMac(terminal)
                                    || ((!terminal.codexAction().isEmpty() || !nativeAction.isEmpty())
                                        && (!nativeAction.equals(terminal.codexAction())
                                            || !java.util.Objects.equals(replyAttention,
                                                terminal.attentionId().isEmpty() ? null : terminal.attentionId()))))) {
                                openTerminal(terminal);
                            }
                            updateTerminal(screen);
                        }
                    }
                    scheduleRefresh(java.util.Objects.equals(currentId, selectedId) ? 750 : 0);
                });
            } catch (IOException | JSONException error) {
                fail(attempt, error instanceof SocketTimeoutException
                        ? "The Mac didn’t respond. Check the network, then reconnect."
                        : "Connection closed. Check Mobile Access on your Mac, then reconnect.");
            }
        });
    }

    private void showTerminals() {
        panel = Panel.DEVICES;
        page("", "Devices", () -> disconnect(null));
        LinearLayout list = scrollingContent();
        int waiting = (int) terminals.stream().filter(item -> "blocked".equals(item.activity()) && item.running()).count();
        pageHeading(list, inbox ? "Agent inbox" : "Terminals", inbox
                ? (waiting == 1 ? "1 terminal needs input" : waiting + " terminals need input")
                : (terminals.size() == 1 ? "1 terminal on your Mac" : terminals.size() + " terminals on your Mac"));
        place(list, button(inbox ? "All terminals" : "Agent inbox" + (waiting == 0 ? "" : " (" + waiting + ")"),
                !inbox, () -> { inbox = !inbox; terminalQuery = ""; showTerminals(); }), 12);
        if (inbox) {
            place(list, button(AttentionWatch.isWatching(deviceID) ? "Stop watching" : "Watch this Mac",
                    false, this::toggleWatch), 8);
            if (accountConnection && OmuxPush.configured(this)) {
                Button push = button(OmuxPush.enabled(this, accountID())
                        ? "Turn off push alerts" : "Turn on push alerts", false, this::togglePush);
                push.setEnabled(!pushUpdating);
                place(list, push, 8);
            }
        }
        if (sharedAttachment != null) {
            place(list, label("Choose a terminal for the shared file.", 15, colors.text()), 12);
            place(list, button("Cancel attachment", false, () -> {
                clearSharedAttachment();
                showTerminals();
            }), 8);
        }
        if (client != null && !client.isViewOnly()) place(list, button("Phone previews", false, this::choosePreview), 12);
        LinearLayout results = column();
        if (!inbox && terminals.size() > 1) {
            EditText search = field("Find a terminal", false);
            search.setText(terminalQuery);
            search.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                    terminalQuery = text.toString();
                    populateTerminals(results);
                }
                @Override public void afterTextChanged(Editable value) {}
            });
            place(list, search, 16);
        } else {
            terminalQuery = "";
        }
        place(list, results, 8);
        populateTerminals(results);
        content.setFocusableInTouchMode(true);
        content.requestFocus();
    }

    private void populateTerminals(LinearLayout list) {
        list.removeAllViews();
        if (terminals.isEmpty() && !inbox) {
            TextView empty = label("Open a terminal in omux on your Mac.", 16, colors.secondary());
            place(list, empty, 24);
        }
        String query = terminalQuery.trim().toLowerCase(java.util.Locale.ROOT);
        List<TerminalClient.Terminal> rows = inbox
                ? terminals.stream().filter(TerminalClient.Terminal::inInbox)
                       .sorted(java.util.Comparator.comparing(item -> !"blocked".equals(item.activity())))
                       .collect(java.util.stream.Collectors.toList())
                : terminals;
        for (TerminalClient.Terminal item : rows) {
            if (!item.title().toLowerCase(java.util.Locale.ROOT).contains(query)
                    && !item.directory().toLowerCase(java.util.Locale.ROOT).contains(query)) continue;
            LinearLayout row = column();
            row.setPadding(dp(16), dp(14), dp(16), dp(14));
            row.setBackground(background(colors.surface(), 12, true));
            row.setFocusable(true);
            row.setOnClickListener(view -> {
                if (sharedAttachment == null) openTerminal(item);
                else if (canWrite(item) && item.running() && item.supportsAttachments()) confirmSharedAttachment(item);
                else pushToast("This terminal can’t receive attachments.");
            });
            TextView name = label(item.title(), 17, colors.text());
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setTypeface(null, Typeface.BOLD);
            row.addView(name);
            TextView directory = label(item.directory(), 13, colors.secondary());
            directory.setMaxLines(1);
            directory.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            directory.setTypeface(Typeface.MONOSPACE);
            place(row, directory, 4);
            place(row, label(item.status(), 12, colors.secondary()), 6);
            place(list, row, 10);
        }
        if (list.getChildCount() == 0) {
            place(list, label(inbox ? "No agent updates on this Mac." : "No matching terminals.",
                    15, colors.secondary()), 16);
        }
    }

    private void showTerminal() {
        TerminalClient.Terminal terminal = selectedTerminal();
        panel = Panel.DEVICES;
        page(terminal == null ? "Terminal" : terminal.title(), "Back", this::goBackToTerminals);
        LinearLayout context = new LinearLayout(this);
        context.setGravity(Gravity.CENTER_VERTICAL);
        context.setPadding(dp(14), 0, dp(12), 0);
        TextView path = label(terminal == null ? "" : terminal.directory(), 12, colors.secondary());
        path.setTypeface(Typeface.MONOSPACE);
        path.setMaxLines(1);
        path.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        context.addView(path, new LinearLayout.LayoutParams(0, -2, 1));
        if (terminal != null && terminal.supportsWorkspaceUploads() && terminal.running() && canWrite(terminal)) {
            context.addView(button("Upload", false, this::pickWorkspaceUploads));
        }
        Button options = button("Options", false, () -> {});
        options.setOnClickListener(this::showTerminalOptions);
        context.addView(options);
        content.addView(context);
        divider(content);

        outputScroll = new TerminalScrollView(this);
        outputScroll.setFillViewport(true);
        outputScroll.setBackgroundColor(TERMINAL_BACKGROUND);
        content.addView(outputScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        HorizontalScrollView horizontal = new HorizontalScrollView(this);
        outputScroll.addView(horizontal);
        output = label("Loading terminal…", terminalTextSize, TERMINAL_TEXT);
        renderedFrame = null;
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextIsSelectable(true);
        output.setHorizontallyScrolling(true);
        output.setPadding(dp(16), dp(16), dp(16), dp(16));
        horizontal.addView(output);

        divider(content);
        LinearLayout composer = column();
        composer.setPadding(dp(12), dp(8), dp(12), dp(12));
        content.addView(composer);
        status = label("", 13, colors.secondary());
        status.setVisibility(View.GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        composer.addView(status);
        HorizontalScrollView toolbar = new HorizontalScrollView(this);
        toolbar.setHorizontalScrollBarEnabled(false);
        keys = new LinearLayout(this);
        toolbar.addView(keys);
        if (client != null && client.isViewOnly()) {
            place(composer, label("View-only access", 14, colors.secondary()), 4);
        } else if (requiresMac(terminal)) {
            place(composer, label("Review this request in Omux on your Mac.", 14, colors.secondary()), 4);
        } else if (!nativeAction.isEmpty()) {
            var guidance = label("question".equals(nativeAction)
                    ? "Open queued questions, then review Codex’s choices in the terminal."
                    : "Review the request in Codex. Use the arrow keys and Return to choose.", 14, colors.secondary());
            place(composer, guidance, 4);
        }
        if ("permission".equals(nativeAction)) {
            key("Up", "\u001b[A");
            key("Down", "\u001b[B");
            key("Return", "\r");
            key("Esc", "\u001b");
        } else {
            if ("question".equals(nativeAction)) key("Queued questions", "\u001b[1;2D");
            key("Return", "\r");
            key("Ctrl-C", "\u0003");
            key("Esc", "\u001b");
            key("Up", "\u001b[A");
            key("Down", "\u001b[B");
            key("Tab", "\t");
            if (!nativeAction.isEmpty()) key("Shift-Tab", "\u001b[Z");
            key("Left", "\u001b[D");
            key("Right", "\u001b[C");
            key("Ctrl-L", "\u000c");
        }
        composer.addView(toolbar);
        toolbar.setVisibility(canWrite(terminal) ? View.VISIBLE : View.GONE);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        input = field("question".equals(nativeAction) ? "Type a free-form answer"
                : replyAttention == null ? "Command or reply" : "Reply to the current prompt", false);
        DraftAddress key = new DraftAddress(draftKey(currentId), replyAttention);
        input.setText(drafts.getOrDefault(key, ""));
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            public void onTextChanged(CharSequence text, int start, int before, int count) {
                if (text.length() == 0) drafts.remove(key);
                else drafts.put(key, text.toString());
            }
            public void afterTextChanged(android.text.Editable text) {}
        });
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEND &&
                    (event == null || event.getKeyCode() != KeyEvent.KEYCODE_ENTER || event.getAction() != KeyEvent.ACTION_DOWN)) return false;
            sendCommand();
            return true;
        });
        row.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        inputExpanded = false;
        expandInput = button("↗", false, this::toggleExpandedInput);
        expandInput.setContentDescription("Expand command editor");
        row.addView(expandInput, new LinearLayout.LayoutParams(-2, -2));
        send = button("question".equals(nativeAction) ? "Type" : replyAttention == null ? "Send" : "Reply",
                true, this::sendCommand);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.leftMargin = dp(8);
        row.addView(send, params);
        if (!canWrite(terminal) || (!nativeAction.isEmpty() && !"question".equals(nativeAction))) row.setVisibility(View.GONE);
        place(composer, row, 8);
        content.setFocusableInTouchMode(true);
        content.requestFocus();
        updateTerminal(null);
    }

    private void updateTerminal(TerminalFrame screen) {
        TerminalClient.Terminal terminal = selectedTerminal();
        if (terminal == null) {
            output.setText("Terminal closed.");
            renderedFrame = null;
        } else if (requiresMac(terminal)) {
            output.setText("Review this permission or sign-in request on your Mac.");
            renderedFrame = null;
        } else {
            title.setText(terminal.title());
            if (screen != null && !screen.equals(renderedFrame)) {
                boolean follow = followOutput && !outputScroll.isTwoFingerScrolling()
                        && !outputScroll.canScrollVertically(1);
                renderedFrame = screen;
                output.setTextColor(screen.foreground() == 0 ? TERMINAL_TEXT : screen.foreground());
                outputScroll.setBackgroundColor(screen.background() == 0 ? TERMINAL_BACKGROUND : screen.background());
                output.setText(screen.styledText());
                if (follow) {
                    TerminalScrollView scroll = outputScroll;
                    TextView currentOutput = output;
                    scroll.post(() -> {
                        if (scroll.isAttachedToWindow() && !scroll.isTwoFingerScrolling()) {
                            scroll.scrollTo(scroll.getScrollX(), currentOutput.getHeight());
                        }
                    });
                }
            }
        }
        boolean running = terminal != null && terminal.running();
        boolean promptAvailable = replyAttention == null ||
                (!replied && running && replyAttention.equals(terminal.attentionId()));
        if (replyAttention != null && running && !promptAvailable && !replied && !sending) {
            showInputStatus("This prompt changed. Open the current request from the inbox.");
        }
        if (!running) showInputStatus(terminal == null ? "This terminal is no longer available." : "Shell exited.");
        boolean waitingForReceipt = terminal != null && pendingReplies.containsKey(draftKey(terminal.id()));
        send.setEnabled(canWrite(terminal) && running && !sending && promptAvailable && !waitingForReceipt);
        input.setEnabled(canWrite(terminal) && running && promptAvailable && !waitingForReceipt);
        expandInput.setEnabled(input.isEnabled());
        for (int index = 0; index < keys.getChildCount(); index++) {
            keys.getChildAt(index).setEnabled(canWrite(terminal) && running && !sending && promptAvailable
                    && !waitingForReceipt && hasCurrentApprovalScreen());
        }
    }

    private boolean canWrite(TerminalClient.Terminal terminal) {
        return client != null && !client.isViewOnly() && terminal != null && !requiresMac(terminal);
    }

    private boolean hasCurrentApprovalScreen() {
        return !"permission".equals(nativeAction) || (replyAttention != null && renderedFrame != null
                && replyAttention.equals(renderedFrame.approvalAttention()));
    }

    private static boolean requiresMac(TerminalClient.Terminal terminal) {
        return terminal != null && (terminal.requiresMacReview() || "auth".equals(terminal.codexAction())
                || ("permission".equals(terminal.codexAction()) && !terminal.canApproveCodexPermission()));
    }

    private void showInputStatus(String message) {
        status.setText(message);
        status.setVisibility(message == null ? View.GONE : View.VISIBLE);
    }

    private void toggleExpandedInput() {
        int start = input.getSelectionStart();
        int end = input.getSelectionEnd();
        inputExpanded = !inputExpanded;
        input.setSingleLine(!inputExpanded);
        input.setRawInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setHorizontallyScrolling(!inputExpanded);
        input.setMinLines(inputExpanded ? 4 : 1);
        input.setMaxLines(inputExpanded ? 8 : 1);
        input.setGravity(inputExpanded ? Gravity.TOP | Gravity.START : Gravity.CENTER_VERTICAL | Gravity.START);
        if (start >= 0 && end >= 0) input.setSelection(start, end);
        expandInput.setText(inputExpanded ? "↙" : "↗");
        expandInput.setContentDescription(inputExpanded ? "Collapse command editor" : "Expand command editor");
        input.requestFocus();
    }

    private void key(String name, String value) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.rightMargin = dp(6);
        keys.addView(button(name, false, () -> submit(value, null)), params);
    }

    private void sendCommand() {
        String draft = input.getText().toString();
        if (draft.isEmpty()) return;
        if ("question".equals(nativeAction)) {
            if (draft.codePoints().anyMatch(Character::isISOControl)) {
                showInputStatus("Type a single-line answer, then use Return in Codex.");
                return;
            }
            submit(draft, draft);
        } else if (nativeAction.isEmpty()) {
            submit(draft + "\r", draft);
        }
    }

    private void submit(String value, String draft) {
        TerminalClient attempt = client;
        TerminalClient.Terminal terminal = selectedTerminal();
        if (attempt == null || !canWrite(terminal) || !terminal.running() || sending || !hasCurrentApprovalScreen()) return;
        if (replyAttention != null && !replyAttention.equals(terminal.attentionId())) return;
        DraftKey key = draftKey(terminal.id());
        if (pendingReplies.containsKey(key)) return;
        DraftAddress draftAddress = new DraftAddress(key, replyAttention);
        String actionAttention = nativeAction.isEmpty() ? null : replyAttention;
        if (!nativeAction.isEmpty() && actionAttention == null) return;
        PendingReply reply = actionAttention == null && replyAttention != null && value.endsWith("\r")
                ? new PendingReply(replyAttention, java.util.UUID.randomUUID().toString(), draft) : null;
        if (reply != null) pendingReplies.put(key, reply);
        sending = true;
        showInputStatus(null);
        updateTerminal(null);
        network.execute(() -> {
            try {
                if (actionAttention != null) attempt.sendActionInput(terminal.id(), actionAttention, value);
                else if (reply == null) attempt.send(terminal.id(), value);
                else attempt.reply(terminal.id(), reply.attention(), reply.id(), value);
                runOnUiThread(() -> {
                    if (reply != null) pendingReplies.remove(key, reply);
                    if (client != attempt) return;
                    sending = false;
                    if (draft != null && draft.equals(drafts.get(draftAddress))) {
                        drafts.remove(draftAddress);
                        if (terminal.id().equals(currentId) && draft.contentEquals(input.getText())) input.setText("");
                    }
                    if (terminal.id().equals(currentId)) {
                        if (reply != null && reply.attention().equals(replyAttention)) {
                            replied = true;
                            showInputStatus("Reply accepted by your Mac.");
                        } else if (actionAttention != null && draft != null) {
                            showInputStatus("Text entered on your Mac. Review it in Codex before pressing Return.");
                        }
                        updateTerminal(null);
                    }
                    scheduleRefresh(0);
                });
            } catch (TerminalClient.Rejected error) {
                runOnUiThread(() -> {
                    if (reply != null) pendingReplies.remove(key, reply);
                    if (client != attempt) return;
                    sending = false;
                    if (terminal.id().equals(currentId)) {
                        showInputStatus(error.getMessage());
                        updateTerminal(null);
                    }
                });
            } catch (IOException | JSONException error) {
                fail(attempt, "Delivery couldn’t be confirmed. Reconnect and check the terminal before retrying.");
            }
        });
    }

    private void verifyReceipt(TerminalClient.Terminal terminal, PendingReply pending) {
        TerminalClient attempt = client;
        DraftKey key = draftKey(terminal.id());
        DraftAddress draftAddress = new DraftAddress(key, pending.attention());
        if (attempt == null) return;
        showInputStatus("Checking the previous reply…");
        network.execute(() -> {
            try {
                boolean accepted = attempt.wasAccepted(terminal.id(), pending.attention(), pending.id());
                runOnUiThread(() -> {
                    if (client != attempt || !pendingReplies.remove(key, pending)) return;
                    if (accepted && pending.draft() != null && pending.draft().equals(drafts.get(draftAddress))) {
                        drafts.remove(draftAddress);
                    }
                    if (!terminal.id().equals(currentId)) return;
                    replied = accepted;
                    if (accepted && pending.draft() != null && pending.draft().contentEquals(input.getText())) {
                        input.setText("");
                    }
                    updateTerminal(null);
                    showInputStatus(accepted ? "Reply accepted by your Mac."
                            : "The Mac has no receipt. Check the terminal before sending again.");
                });
            } catch (IOException | JSONException error) {
                fail(attempt, "Couldn’t check the reply. Reconnect to the same Mac to try again.");
            }
        });
    }

    private DraftKey draftKey(String id) {
        return new DraftKey(accountSession == null ? "" : accountSession.userID(), deviceID, id);
    }

    private static String pairingFingerprint(Pairing pairing) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(pairing.key());
            return java.util.Base64.getEncoder().encodeToString(digest);
        } catch (java.security.NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private TerminalClient.Terminal selectedTerminal() {
        for (TerminalClient.Terminal item : terminals) {
            if (item.id().equals(currentId)) return item;
        }
        return null;
    }

    private void page(String heading, String action, Runnable perform) {
        back.setEnabled(panel != Panel.DEVICES || (connected ? currentId != null : client != null));
        profileImage = null;
        notificationBell = null;
        pairingProgress = null;
        pairingInputs.clear();
        linkField = null;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(colors.background());
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets edges = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        content = column();
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), 0, dp(8), 0);
        Button mode = button("Omux", false, () -> {});
        mode.setContentDescription("Switch app mode, Omux selected");
        mode.setBackground(background(Color.TRANSPARENT, 8, true));
        mode.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_omux_mark, 0, R.drawable.ic_chevron_down, 0);
        mode.setTextSize(17);
        mode.setTypeface(null, Typeface.BOLD);
        mode.getCompoundDrawablesRelative()[0].mutate().setTint(colors.text());
        mode.getCompoundDrawablesRelative()[2].mutate().setTint(colors.secondary());
        mode.setCompoundDrawablePadding(dp(6));
        mode.setPadding(0, 0, dp(4), 0);
        mode.setOnClickListener(this::showModeSwitcher);
        bar.addView(mode);
        title = label(heading, 20, colors.text());
        title.setTypeface(null, Typeface.BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        LinearLayout.LayoutParams titleSpace = new LinearLayout.LayoutParams(0, -2, 1);
        titleSpace.leftMargin = dp(10);
        titleSpace.rightMargin = dp(8);
        bar.addView(title, titleSpace);
        if (action != null) bar.addView(button(action, false, perform));
        boolean modeHome = panel == Panel.DEVICES && currentId == null;
        if (modeHome) {
            notificationBell = new android.widget.ImageButton(this);
            notificationBell.setImageResource(R.drawable.ic_terminal_notifications);
            notificationBell.setBackground(background(Color.TRANSPARENT, 24, true));
            notificationBell.setTooltipText("Omux notifications");
            notificationBell.setOnClickListener(view -> showNotifications());
            bar.addView(notificationBell, new LinearLayout.LayoutParams(dp(48), dp(48)));
            updateNotificationBell();
        }
        if (action == null || modeHome) bar.addView(accountAvatar());
        // Omnix counts the divider within its 52 dp header.
        content.addView(bar, new LinearLayout.LayoutParams(-1, dp(52) - dp(1)));
        divider(content);
        setContentView(root);
        root.requestApplyInsets();
    }

    private View accountAvatar() {
        FrameLayout button = new FrameLayout(this);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        button.setContentDescription("Account");
        button.setFocusable(true);
        button.setOnClickListener(view -> showAccount());
        button.setBackground(background(Color.TRANSPARENT, 24, true));
        FrameLayout circle = new FrameLayout(this);
        circle.setBackground(background(colors.avatar(), 16, false));
        circle.setClipToOutline(true);
        button.addView(circle, new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
        boolean hasProfile = workspaceProfile != null && accountID().equals(workspaceProfile.id());
        String name = hasProfile ? workspaceProfile.name() : accountSession == null ? "" : accountSession.email();
        StringBuilder initials = new StringBuilder();
        for (String word : name.trim().split("\\s+", 3)) {
            if (!word.isEmpty() && initials.length() < 2) initials.appendCodePoint(word.codePointAt(0));
        }
        TextView fallback = label(initials.length() == 0 ? "O" : initials.toString().toUpperCase(java.util.Locale.getDefault()), 13, colors.action());
        fallback.setGravity(Gravity.CENTER);
        fallback.setTypeface(null, Typeface.BOLD);
        circle.addView(fallback, new FrameLayout.LayoutParams(-1, -1));
        profileImage = new ImageView(this);
        profileImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (hasProfile) profileImage.setImageBitmap(profileBitmap);
        circle.addView(profileImage, new FrameLayout.LayoutParams(-1, -1));
        return button;
    }

    private void loadProfilePhoto(WorkspaceProfile profile) {
        String source = profile.photo();
        if (source.length() > 1_000_000) return;
        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try {
                byte[] bytes;
                if (source.matches("(?s)data:image/(png|jpeg|webp);base64,.+")) {
                    bytes = android.util.Base64.decode(source.substring(source.indexOf(',') + 1), android.util.Base64.DEFAULT);
                } else if (source.startsWith("https://")) {
                    var request = (javax.net.ssl.HttpsURLConnection) URI.create(source).toURL().openConnection();
                    request.setConnectTimeout(3000);
                    request.setReadTimeout(3000);
                    request.setInstanceFollowRedirects(false);
                    try (InputStream stream = request.getInputStream(); ByteArrayOutputStream image = new ByteArrayOutputStream()) {
                        byte[] buffer = new byte[8192];
                        int length;
                        while ((length = stream.read(buffer)) != -1) {
                            if (image.size() + length > 1_000_000) return null;
                            image.write(buffer, 0, length);
                        }
                        bytes = image.toByteArray();
                    } finally {
                        request.disconnect();
                    }
                } else return null;
                if (bytes.length > 1_000_000) return null;
                var options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                options.inSampleSize = Math.max(1, Math.max(options.outWidth, options.outHeight) / 144);
                options.inJustDecodeBounds = false;
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            } catch (IOException | IllegalArgumentException error) {
                return null;
            }
        }).thenAccept(bitmap -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || workspaceProfile == null || !accountID().equals(profile.id())
                    || !workspaceProfile.photo().equals(source)) return;
            profileBitmap = bitmap;
            if (profileImage != null) profileImage.setImageBitmap(bitmap);
        }));
    }

    private void returnToWorkspace() {
        if (currentLaunch != null) {
            if (!reduceMotion) currentLaunch.revealWorkspace().run();
        } else if (isTaskRoot()) {
            Intent workspace = getPackageManager().getLaunchIntentForPackage(getPackageName());
            if (workspace != null) startActivity(workspace.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION));
        }
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0);
        finish();
        if (Build.VERSION.SDK_INT < 34) overridePendingTransition(0, 0);
    }

    private void showModeSwitcher(View anchor) {
        showModeMenu(anchor, true, colors == Palette.DARK, () -> {
            terminalToResume = currentId != null && selectedTerminal() != null && !accountConnection
                    ? draftKey(currentId) : null;
            returnToWorkspace();
        });
    }

    public static void showModeMenu(View anchor, boolean omuxSelected, boolean dark, Runnable switchMode) {
        int theme = dark ? com.google.android.material.R.style.Theme_MaterialComponents_NoActionBar
                : com.google.android.material.R.style.Theme_MaterialComponents_Light_NoActionBar;
        var context = new android.view.ContextThemeWrapper(anchor.getContext(), theme);
        PopupMenu menu = new PopupMenu(context, anchor, Gravity.START);
        int selected = omuxSelected ? 2 : 1;
        menu.getMenu().add(0, 1, 0, "Omnix");
        menu.getMenu().add(0, 2, 1, "Omux");
        menu.getMenu().setGroupCheckable(0, true, true);
        menu.getMenu().findItem(selected).setChecked(true);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() != selected) switchMode.run();
            return true;
        });
        menu.show();
    }

    private void showTerminalOptions(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        TerminalClient.Terminal terminal = selectedTerminal();
        menu.getMenu().add("Start Omnix CLI").setOnMenuItemClickListener(item -> {
            confirmOmnixCli(terminal.id());
            return true;
        }).setEnabled(canStartOmnixCli(terminal));
        menu.getMenu().add("Phone previews").setOnMenuItemClickListener(item -> {
            choosePreview();
            return true;
        });
        if (terminal != null && terminal.supportsAttachments()) {
            menu.getMenu().add("Attach file").setOnMenuItemClickListener(item -> {
                attachmentTarget = draftKey(terminal.id());
                try { attachmentPicker.launch("*/*"); }
                catch (android.content.ActivityNotFoundException unavailable) {
                    attachmentTarget = null;
                    showInputStatus("There’s no file picker available.");
                }
                return true;
            }).setEnabled(!sending);
        }
        menu.getMenu().add("Copy output").setOnMenuItemClickListener(item -> {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Terminal output", output.getText()));
            return true;
        });
        menu.getMenu().add("Jump to latest").setOnMenuItemClickListener(item -> {
            outputScroll.fullScroll(View.FOCUS_DOWN);
            return true;
        });
        menu.getMenu().add("Increase text size").setOnMenuItemClickListener(item -> {
            setTerminalTextSize(terminalTextSize + 1, null);
            return true;
        });
        menu.getMenu().add("Decrease text size").setOnMenuItemClickListener(item -> {
            setTerminalTextSize(terminalTextSize - 1, null);
            return true;
        });
        menu.show();
    }

    private boolean canStartOmnixCli(TerminalClient.Terminal terminal) {
        return canWrite(terminal) && terminal.running() && !sending && replyAttention == null
                && nativeAction.isEmpty() && !"working".equals(terminal.activity())
                && !"blocked".equals(terminal.activity()) && !pendingReplies.containsKey(draftKey(terminal.id()));
    }

    private void confirmOmnixCli(String terminalId) {
        new AlertDialog.Builder(this)
                .setTitle("Start Omnix CLI")
                .setMessage("Run omnix in this Mac terminal. Make sure it’s at a shell prompt.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Run omnix", (dialog, which) -> {
                    if (terminalId.equals(currentId) && canStartOmnixCli(selectedTerminal())) submit("omnix\r", null);
                    else if (terminalId.equals(currentId)) showInputStatus("This terminal can’t accept the command right now.");
                })
                .show();
    }

    private void choosePreview() {
        var attempt = client;
        if (!connected || attempt == null) return;
        network.execute(() -> {
            try {
                var ports = attempt.previewPorts();
                runOnUiThread(() -> {
                    if (client != attempt || isDestroyed() || isFinishing()) return;
                    var builder = new android.app.AlertDialog.Builder(this).setTitle("Phone previews")
                            .setNegativeButton("Close", null);
                    if (browserPreview != null) {
                        builder.setNeutralButton("Stop preview", (dialog, which) -> closeBrowserPreview());
                    }
                    if (ports.isEmpty()) {
                        builder.setMessage("Share a listening port from the workspace’s ports menu on your Mac.");
                    } else {
                        String[] entries = ports.stream().map(port -> "Mac port " + port).toArray(String[]::new);
                        builder.setItems(entries, (dialog, which) -> openPreview(ports.get(which)));
                    }
                    builder.show();
                });
            } catch (IOException | JSONException unavailable) {
                runOnUiThread(() -> pushToast("Couldn’t get the Mac’s shared previews."));
            }
        });
    }

    private void openPreview(int port) {
        closeBrowserPreview();
        try {
            browserPreview = new PreviewBridge(connectedRoutes, port);
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(browserPreview.url())));
        } catch (IOException | android.content.ActivityNotFoundException unavailable) {
            closeBrowserPreview();
            pushToast("Couldn’t open a browser for this preview.");
        }
    }

    private void closeBrowserPreview() {
        if (browserPreview == null) return;
        browserPreview.close();
        browserPreview = null;
    }

    private void pickedAttachment(Uri file) {
        DraftKey target = attachmentTarget;
        attachmentTarget = null;
        if (file != null && target != null && currentId != null && target.equals(draftKey(currentId))) {
            sendAttachment(file, selectedTerminal(), false);
        }
    }

    private void confirmSharedAttachment(TerminalClient.Terminal terminal) {
        if (!terminal.supportsAttachments() || !terminal.running()) {
            pushToast("Choose a running local terminal on an updated Omux Mac.");
            return;
        }
        Uri file = sharedAttachment;
        DraftKey target = draftKey(terminal.id());
        new android.app.AlertDialog.Builder(this)
                .setTitle("Attach to " + terminal.title() + "?")
                .setMessage("Omux will send the file to this Mac and paste its path into the terminal.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Attach", (dialog, button) -> {
                    if (file.equals(sharedAttachment) && target.equals(draftKey(terminal.id())) && connected) {
                        openTerminal(terminal);
                        sendAttachment(file, terminal, true);
                    }
                }).show();
    }

    private void clearSharedAttachment() {
        sharedAttachment = null;
        if (CHOOSE_ATTACHMENT_TERMINAL.equals(getIntent().getAction())) {
            getIntent().setAction(null);
            getIntent().setClipData(null);
        }
    }

    private void pickWorkspaceUploads() {
        TerminalClient.Terminal terminal = selectedTerminal();
        if (terminal == null || !terminal.supportsWorkspaceUploads() || !canWrite(terminal) || sending) return;
        DraftKey target = draftKey(terminal.id());
        new android.app.AlertDialog.Builder(this).setTitle("Upload to Mac")
                .setItems(new String[] {"Photos", "Files"}, (dialog, index) -> {
                    uploadTarget = target;
                    try {
                        if (index == 0) {
                            uploadPhotoPicker.launch(new androidx.activity.result.PickVisualMediaRequest.Builder()
                                    .setMediaType(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                                    .build());
                        } else {
                            uploadFilePicker.launch(new String[] {"*/*"});
                        }
                    } catch (android.content.ActivityNotFoundException unavailable) {
                        uploadTarget = null;
                        pushToast("There’s no picker available.");
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private void pickedUploads(List<Uri> files) {
        DraftKey target = uploadTarget;
        uploadTarget = null;
        TerminalClient.Terminal terminal = selectedTerminal();
        if (files.isEmpty() || target == null || terminal == null || !target.equals(draftKey(terminal.id()))) return;
        EditText folder = field("Subfolder (optional)", false);
        LinearLayout form = column();
        form.setPadding(dp(20), dp(8), dp(20), 0);
        form.addView(label("Destination on Mac\n" + terminal.directory(), 14, colors.text()));
        form.addView(folder);
        new android.app.AlertDialog.Builder(this).setTitle("Upload " + files.size() + (files.size() == 1 ? " file" : " files"))
                .setView(form).setNegativeButton("Cancel", null)
                .setPositiveButton("Upload", (dialog, button) ->
                        uploadNext(target, files, 0, folder.getText().toString(), "ask")).show();
    }

    private void uploadNext(DraftKey target, List<Uri> files, int index, String folder, String conflict) {
        TerminalClient.Terminal terminal = selectedTerminal();
        TerminalClient attempt = client;
        if (attempt == null || terminal == null || !target.equals(draftKey(terminal.id()))
                || !terminal.supportsWorkspaceUploads() || !terminal.running() || !canWrite(terminal) || sending) return;
        if (index >= files.size()) return;
        sending = true;
        String progressLabel = "Uploading " + (index + 1) + " of " + files.size();
        showInputStatus(progressLabel + "…");
        updateTerminal(null);
        network.execute(() -> {
            String name = "This file";
            String uploaded = null;
            String error = null;
            boolean uncertain = false;
            Uri file = files.get(index);
            try {
                name = attachmentName(file);
                try (var stream = getContentResolver().openInputStream(file)) {
                    if (stream == null) throw new java.io.FileNotFoundException();
                    uploaded = attempt.upload(terminal.id(), name, folder, conflict, stream, bytes -> runOnUiThread(() -> {
                        if (client == attempt && terminal.id().equals(currentId) && panel == Panel.DEVICES) {
                            showInputStatus(progressLabel + " · " + ((bytes + 1023) / 1024) + " KB sent");
                        }
                    }));
                }
            } catch (TerminalClient.Rejected rejected) {
                error = rejected.getMessage();
            } catch (java.io.FileNotFoundException | SecurityException unavailable) {
                error = "Your phone couldn’t open this file.";
            } catch (IOException | JSONException interrupted) {
                error = "Delivery couldn’t be confirmed. Check the folder on your Mac before retrying.";
                uncertain = true;
            }
            String fileName = name;
            String savedName = uploaded;
            String message = error;
            String retryConflict = uncertain ? "ask" : conflict;
            runOnUiThread(() -> {
                if (client != attempt) return;
                sending = false;
                if (!terminal.id().equals(currentId) || panel != Panel.DEVICES || isFinishing()) {
                    if (savedName != null) pushToast("Uploaded " + savedName);
                    return;
                }
                updateTerminal(null);
                Runnable next = () -> uploadNext(target, files, index + 1, folder, "ask");
                if (message != null) {
                    showInputStatus(message);
                    new android.app.AlertDialog.Builder(this).setTitle(fileName).setMessage(message)
                            .setNegativeButton("Skip", (dialog, button) -> next.run())
                            .setPositiveButton("Retry", (dialog, button) -> uploadNext(target, files, index, folder, retryConflict))
                            .show();
                } else if (savedName == null) {
                    new android.app.AlertDialog.Builder(this).setTitle("A file named " + fileName + " already exists")
                            .setItems(new String[] {"Keep both", "Replace", "Skip"}, (dialog, choice) -> {
                                if (choice == 2) next.run();
                                else uploadNext(target, files, index, folder, choice == 0 ? "keepBoth" : "replace");
                            }).show();
                } else {
                    showInputStatus("Uploaded " + savedName);
                    next.run();
                }
            });
        });
    }

    private void sendAttachment(Uri file, TerminalClient.Terminal terminal, boolean shared) {
        TerminalClient attempt = client;
        if (attempt == null || terminal == null || !terminal.running() || !terminal.supportsAttachments() || sending) return;
        sending = true;
        showInputStatus("Sending attachment…");
        updateTerminal(null);
        network.execute(() -> {
            String notice;
            boolean sent = false;
            try {
                String name = attachmentName(file);
                try (var stream = getContentResolver().openInputStream(file)) {
                    if (stream == null) throw new java.io.FileNotFoundException();
                    attempt.attach(terminal.id(), name, stream);
                }
                sent = true;
                notice = "Attached " + name + " on your Mac.";
            } catch (TerminalClient.Rejected error) {
                notice = error.getMessage();
            } catch (java.io.FileNotFoundException | SecurityException unavailable) {
                notice = "Couldn’t open this file. Choose it again.";
            } catch (IOException | JSONException interrupted) {
                notice = "Attachment delivery wasn’t confirmed. Check the Mac terminal before sending again.";
            }
            String message = notice;
            boolean delivered = sent;
            runOnUiThread(() -> {
                if (client != attempt) return;
                sending = false;
                if (delivered && shared && file.equals(sharedAttachment)) clearSharedAttachment();
                if (terminal.id().equals(currentId) && panel == Panel.DEVICES) {
                    showInputStatus(message);
                    updateTerminal(null);
                } else {
                    pushToast(message);
                }
                scheduleRefresh(0);
            });
        });
    }

    private String attachmentName(Uri file) throws TerminalClient.Rejected {
        String name = "Attachment";
        String column = android.provider.OpenableColumns.DISPLAY_NAME;
        try (var cursor = getContentResolver().query(file, new String[] {column}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) name = cursor.getString(0);
        } catch (IllegalArgumentException unsupported) {
            // A content provider can expose a file stream without display metadata.
        }
        if (name.isBlank() || ".".equals(name) || "..".equals(name)) name = "Attachment";
        if (name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 240) {
            throw new TerminalClient.Rejected("Choose a file with a shorter name.");
        }
        return name;
    }

    private LinearLayout scrollingContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout inner = column();
        inner.setPadding(dp(17), dp(20), dp(17), dp(24));
        scroll.addView(inner);
        return inner;
    }

    private void pageHeading(LinearLayout container, String title, String details) {
        TextView heading = heading(title, 28);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        container.addView(heading);
        if (details != null) place(container, label(details, 15, colors.secondary()), 6);
    }

    private TextView heading(String text, int size) {
        TextView heading = label(text, size, colors.text());
        heading.setTypeface(null, Typeface.BOLD);
        return heading;
    }

    private LinearLayout insetGroup() {
        LinearLayout group = column();
        group.setPadding(dp(16), dp(16), dp(16), dp(16));
        group.setBackground(background(colors.surface(), 14, false));
        return group;
    }

    private View deviceRow(String name, String detail, Runnable select) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        row.setBackground(background(colors.surface(), 12, true));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_desktop);
        icon.setImageTintList(ColorStateList.valueOf(colors.action()));
        icon.setPadding(dp(9), dp(9), dp(9), dp(9));
        icon.setBackground(background(colors.background(), 8, false));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(icon, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout text = column();
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, -2, 1);
        textParams.leftMargin = dp(12);
        row.addView(text, textParams);
        text.addView(heading(name, 17));
        place(text, label(detail, 13, colors.secondary()), 3);
        row.setFocusable(true);
        row.setOnClickListener(view -> select.run());
        return row;
    }

    private EditText field(String hint, boolean secret) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | (secret ? InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        field.setHint(hint);
        field.setTextColor(colors.text());
        field.setHintTextColor(colors.secondary());
        field.setTextSize(15);
        field.setMinHeight(dp(48));
        field.setPadding(dp(12), dp(8), dp(12), dp(8));
        field.setBackground(background(colors.surface(), 8, false));
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        return field;
    }

    private Button button(String text, boolean primary, Runnable action) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTextColor(new ColorStateList(new int[][] {new int[] {-android.R.attr.state_enabled}, new int[0]},
                new int[] {colors.secondary(), primary ? colors.onAction() : colors.text()}));
        button.setMinWidth(0);
        button.setMinimumWidth(dp(48));
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setStateListAnimator(null);
        button.setBackground(background(primary ? colors.action() : colors.surface(), 8, true));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private android.graphics.drawable.Drawable background(int color, int corner, boolean interactive) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(corner));
        return interactive ? new RippleDrawable(ColorStateList.valueOf(
                colors.ripple()), shape, null) : shape;
    }

    private void divider(LinearLayout parent) {
        View divider = new View(this);
        divider.setBackgroundColor(colors.outline());
        parent.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private void place(LinearLayout parent, View view, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        parent.addView(view, params);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView label(String text, int size, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(size);
        return view;
    }

    private int dp(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }
}
