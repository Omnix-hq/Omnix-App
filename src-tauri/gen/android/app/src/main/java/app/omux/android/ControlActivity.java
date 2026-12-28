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
import android.net.ConnectivityManager;
import android.net.Network;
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

import org.json.JSONArray;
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
    private record WorkspaceLaunch(String context, WorkspaceSource source) {}
    public interface WorkspaceSource { void refresh(java.util.function.Consumer<String> result); }
    private static final java.util.concurrent.atomic.AtomicReference<WorkspaceLaunch> workspaceLaunch =
            new java.util.concurrent.atomic.AtomicReference<>();
    private static DraftKey terminalToResume;
    private record Palette(int background, int surface, int text, int secondary, int outline,
                           int action, int onAction, int avatar, int ripple) {
        private static final Palette LIGHT = new Palette(0xffffffff, 0xfff5f5f6, 0xff202124,
                0xff62656b, 0xffe5e5e7, 0xff202124, 0xffffffff, 0xffedf3ff, 0x22202124);
        private static final Palette DARK = new Palette(0xff19191b, 0xff27272a, 0xfff4f4f5,
                0xffceced6, 0xff494950, 0xffefeff2, 0xff19191b, 0xff223555, 0x33cddff3);
    }
    private Palette colors = Palette.LIGHT;

    private enum Section {
        DEVICES("Devices", R.drawable.ic_desktop, 0xff2458bb, 0xffa9c8ff),
        PAIRING("Pair by link", R.drawable.ic_omux_link, 0xff006d65, 0xff86e1cf),
        WORKSPACES("Workspaces", R.drawable.ic_omux_panes, 0xff5241b1, 0xffc5b9ff),
        INBOX("Inbox", R.drawable.ic_omux_inbox, 0xff974900, 0xffffc181),
        NOTIFICATIONS("Notifications", R.drawable.ic_terminal_notifications, 0xff9f3261, 0xffffb2d2),
        ACCOUNT("Account", R.drawable.ic_omux_account, 0xff12636e, 0xff93deea),
        TERMINAL("Terminal preferences", R.drawable.ic_omux_type, 0xff17634a, 0xff90e1bc);

        final String title;
        final int icon, light, dark;

        Section(String title, int icon, int light, int dark) {
            this.title = title;
            this.icon = icon;
            this.light = light;
            this.dark = dark;
        }
    }

    private int accent(Section section) {
        return colors == Palette.DARK ? section.dark : section.light;
    }

    private int tint(Section section) {
        return androidx.core.graphics.ColorUtils.blendARGB(colors.background(), accent(section),
                colors == Palette.DARK ? 0.16f : 0.10f);
    }
    private boolean usesWorkspace;
    private boolean refreshingWorkspace;
    private WorkspaceSource workspaceSource;
    private WorkspaceLaunch currentLaunch;
    private static final int TERMINAL_TEXT = 0xffe7edf4;
    private static final int TERMINAL_BACKGROUND = 0xff142239;

    private enum Panel { DEVICES, CONNECTED_DEVICES, ADD_DEVICE, ACCOUNT, NOTIFICATIONS, TERMINAL_PREFERENCES }
    private record WorkspaceProfile(String id, OmnixAccount.Session session, String name, String photo,
                                    OmnixWorkspaceDirectory.Session workspaceSession) {}
    private final OmnixWorkspaceDirectory workspaceDirectory = new OmnixWorkspaceDirectory();
    private Panel panel = Panel.DEVICES;
    private int terminalTextSize = 14;
    private boolean followOutput = true;
    private String terminalQuery = "";
    private LinearLayout terminalResults;
    private TextView sessionSummary;
    private Button inboxTab;

    private final java.util.Map<DraftAddress, String> drafts = new java.util.HashMap<>();
    private final java.util.Map<String, Long> lastSuccessfulReviewAt = new java.util.HashMap<>();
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
    // Discovery must not queue manual pairing or terminal I/O behind the account API.
    private final ExecutorService discovery = Executors.newSingleThreadExecutor();
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Runnable refresh = this::refresh;
    private final SavedReconnect reconnect = new SavedReconnect();
    private boolean manuallyDisconnected;
    private final Runnable retrySaved = this::retrySaved;
    private ConnectivityManager.NetworkCallback networkCallback;

    private void retrySaved() {
        if (!active || !reconnect.waiting() || panel != Panel.DEVICES || client != null
                || accountConnecting || !remembered || needsLocalNetworkPermission()) return;
        pairingLink = savedPairingLink;
        connect();
    }

    private void watchNetwork() {
        var manager = getSystemService(ConnectivityManager.class);
        if (manager == null) return;
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) {
                if (this != networkCallback || !active || !reconnect.waiting() || client != null) return;
                handler.removeCallbacks(retrySaved);
                handler.postDelayed(retrySaved, 500);
            }
        };
        manager.registerDefaultNetworkCallback(networkCallback, handler);
    }

    private void cancelRetries() {
        handler.removeCallbacks(retrySaved);
        reconnect.reset();
    }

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
                else showPairingError("Allow local network access in Android settings to connect to your computer.");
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
    private EmbeddedNetwork embedded;
    private Runnable networkChanged;
    private TerminalClient client;
    private PreviewBridge browserPreview;
    private boolean connected;
    private boolean active;
    private boolean refreshing;
    private boolean sending;
    private final PhoneApprovalSession phoneApproval = new PhoneApprovalSession();
    private android.os.CancellationSignal verifying;
    private static long approvalClock() { return android.os.SystemClock.elapsedRealtime(); }

    private void verifyPhone(TerminalClient source, String grant, Runnable afterVerification) {
        if (!active || verifying != null || source != client) return;
        if (Build.VERSION.SDK_INT < 30) {
            pushToast("Omux control needs Android 11 or later and strong biometrics.");
            return;
        }
        String account = accountID();
        var signal = new android.os.CancellationSignal();
        verifying = signal;
        network.execute(() -> {
            try {
                var challenge = PhoneBiometric.prepare(grant == null ? "approval" : grant);
                runOnUiThread(() -> {
                    if (verifying != signal) return;
                    try {
                        promptBiometric(signal, challenge, () -> {
                            if (!active || source != client || !account.equals(accountID())
                                    || !java.util.Objects.equals(grant, source.trustedSession())) return;
                            phoneApproval.unlock(source, grant, approvalClock());
                            afterVerification.run();
                        });
                    } catch (RuntimeException error) { unlockFailed(signal); }
                });
            } catch (java.security.GeneralSecurityException | IOException | RuntimeException error) {
                runOnUiThread(() -> unlockFailed(signal));
            }
        });
    }

    private void unlockFailed(android.os.CancellationSignal signal) {
        if (verifying != signal) return;
        verifying = null;
        pushToast("Phone locked. Verify with an enrolled fingerprint or strong face unlock.");
    }

    @androidx.annotation.RequiresApi(30)
    private void promptBiometric(android.os.CancellationSignal signal, PhoneBiometric.Challenge challenge, Runnable verified) {
        var prompt = new android.hardware.biometrics.BiometricPrompt.Builder(this)
                .setTitle("Unlock Omux control")
                .setSubtitle("Verify to send input, files or agent decisions.")
                .setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButton("Cancel", getMainExecutor(), (dialog, which) -> {
                    if (verifying == signal) verifying = null;
                }).build();
        prompt.authenticate(new android.hardware.biometrics.BiometricPrompt.CryptoObject(challenge.signer()),
                signal, getMainExecutor(), new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(
                            android.hardware.biometrics.BiometricPrompt.AuthenticationResult result) {
                        if (verifying != signal) return;
                        var crypto = result.getCryptoObject();
                        network.execute(() -> {
                            try {
                                boolean valid = challenge.finish(crypto == null ? null : crypto.getSignature());
                                runOnUiThread(() -> {
                                    if (!valid) { unlockFailed(signal); return; }
                                    if (verifying != signal) return;
                                    verifying = null;
                                    verified.run();
                                });
                            } catch (java.security.GeneralSecurityException | RuntimeException error) {
                                runOnUiThread(() -> unlockFailed(signal));
                            }
                        });
                    }

                    @Override public void onAuthenticationError(int code, CharSequence reason) { unlockFailed(signal); }
                });
    }

    private boolean needsUnlock(TerminalClient attempt, String grant, Runnable retry) {
        if (grant == null || phoneApproval.isUnlocked(attempt, grant, approvalClock())) return false;
        verifyPhone(attempt, grant, retry);
        return true;
    }

    private void checkUnlock(TerminalClient attempt, String grant) throws TerminalClient.Rejected {
        if (attempt.isViewOnly() || !java.util.Objects.equals(grant, attempt.trustedSession())
                || (grant != null && !phoneApproval.use(attempt, grant, approvalClock()))) {
            throw new TerminalClient.Rejected("Phone locked. Verify again to continue.");
        }
    }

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
    private String savedComputerName;
    private String currentId;
    private String connectionError;
    private List<TerminalClient.Terminal> terminals = Collections.emptyList();

    private LinearLayout content;
    private LinearLayout pairingProgress;
    private TextView pairingStatus;
    private TextView pairingCodeLabel;
    private TextView pairingError;
    private Button pairingNetworkSettings;
    private Button stopRetrying;
    private final List<View> pairingInputs = new ArrayList<>();
    private EditText linkField;
    private EditText input;
    private Button expandInput;
    private boolean inputExpanded;
    private TextView title;
    private TextView status;
    private TextView output;
    private TerminalFrame renderedFrame;
    private android.app.AlertDialog commandReviewDialog;
    private ApprovalChoices approvalChoices;
    private TextView choiceLabel;
    private Button reviewButton;
    private String historyCursor = "";
    private boolean loadingHistory;
    private int historyGeneration;
    private TerminalScrollView outputScroll;
    private HorizontalScrollView outputWidth;
    private boolean wrapTerminal;
    private static final int TERMINAL_CONTROL = 0xff293d58;
    private static final int TERMINAL_MUTED = 0xffb5c8e1;
    private Button send;
    private String pairingCode;
    private LinearLayout keys;

    public static void open(android.app.Activity workspace, String context, boolean showInbox,
                            WorkspaceSource source) {
        // The credential stays in memory and never enters the intent or saved UI state.
        workspaceLaunch.set(new WorkspaceLaunch(context, source));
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
        String workspaceToken = data.optString("workspace_access_token");
        long workspaceExpiry = data.optLong("workspace_expires_at");
        var workspaceSession = !workspaceToken.isEmpty() && workspaceToken.length() <= 8192
                && workspaceExpiry > System.currentTimeMillis() / 1000 && workspaceExpiry <= Long.MAX_VALUE / 1000
                ? new OmnixWorkspaceDirectory.Session(workspaceToken, workspaceExpiry * 1000) : null;
        return new WorkspaceProfile(id, session, name, data.optString("photo"), workspaceSession);
    }

    private void applyWorkspaceContext(String json) {
        WorkspaceProfile previous = workspaceProfile;
        try {
            JSONObject data = json == null || json.equals("null") ? new JSONObject() : new JSONObject(json);
            String theme = data.optString("theme", getSharedPreferences("omux-display", MODE_PRIVATE)
                    .getString("workspace-theme", "light"));
            boolean dark = "dark".equals(theme);
            colors = dark ? Palette.DARK : Palette.LIGHT;
            getSharedPreferences("omux-display", MODE_PRIVATE).edit().putString("workspace-theme", dark ? "dark" : "light").apply();
            workspaceProfile = workspaceProfile(data);
            if (usesWorkspace) accountSession = workspaceProfile == null ? null : workspaceProfile.session();
        } catch (JSONException ignored) {
            workspaceProfile = null;
            if (usesWorkspace) accountSession = null;
        }
        if (!java.util.Objects.equals(previous == null ? null : previous.id(),
                workspaceProfile == null ? null : workspaceProfile.id())) phoneApproval.lock();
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
        if (Build.VERSION.SDK_INT >= 29) getWindow().getDecorView().setForceDarkAllowed(false);
        embedded = EmbeddedNetwork.install(getApplication());
        networkChanged = () -> {
            if (active && !isFinishing() && !isDestroyed() && panel == Panel.ACCOUNT) showAccount();
        };
        embedded.observe(networkChanged);
        getOnBackPressedDispatcher().addCallback(this, back);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        if (Build.VERSION.SDK_INT < 35) {
            getWindow().setStatusBarColor(colors.background());
            getWindow().setNavigationBarColor(colors.background());
        }
        var systemBars = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        systemBars.setAppearanceLightStatusBars(colors == Palette.LIGHT);
        systemBars.setAppearanceLightNavigationBars(colors == Palette.LIGHT);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        store = new PairingStore(this);
        var preferences = getSharedPreferences("omux-display", MODE_PRIVATE);
        terminalTextSize = Math.max(11, Math.min(22, preferences.getInt("font", 14)));
        followOutput = preferences.getBoolean("followOutput", true);
        savedPairingLink = store.load();
        savedComputerName = store.computerName();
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
        watchNetwork();
        if (panel == Panel.NOTIFICATIONS) showNotifications();
        else if (panel == Panel.ACCOUNT) showAccount();
        else updateNotificationBell();
        pushRenewed = false;
        renewPushIfNeeded();
        if (connected) scheduleRefresh(0);
        else if (client == null && panel == Panel.DEVICES && remembered && !manuallyDisconnected
                && (connectionError == null || reconnect.waiting())
                && isSavedCredential(savedPairingLink) && !needsLocalNetworkPermission()) {
            pairingLink = savedPairingLink;
            connect();
        } else {
            scheduleDiscovery(0);
        }
    }

    @Override
    protected void onStop() {
        active = false;
        handler.removeCallbacks(retrySaved);
        if (networkCallback != null) {
            getSystemService(ConnectivityManager.class).unregisterNetworkCallback(networkCallback);
            networkCallback = null;
        }
        dismissCommandReview();
        phoneApproval.lock();
        if (verifying != null) verifying.cancel();
        verifying = null;
        handler.removeCallbacks(refresh);
        handler.removeCallbacks(discover);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (isFinishing() && currentLaunch != null) workspaceLaunch.compareAndSet(currentLaunch, null);
        phoneApproval.lock();
        if (client != null) client.close();
        client = null;
        handler.removeCallbacksAndMessages(null);
        closeBrowserPreview();
        discovery.shutdownNow();
        network.shutdownNow();
        if (embedded != null) embedded.removeObserver(networkChanged);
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
        String owner = notificationOwner();
        boolean resolved = TerminalNotifications.reconcile(this, owner, deviceID, list);
        if (TerminalNotifications.remember(this, owner, events) || resolved) {
            if (panel == Panel.NOTIFICATIONS) showNotifications();
            else updateNotificationBell();
        }
    }

    private void updateNotificationBell() {
        if (notificationBell == null) return;
        long unread = TerminalNotifications.history(this, notificationOwner()).stream()
                .filter(event -> !event.read()).count();
        unreadBadge.setVisibility(unread > 0 ? View.VISIBLE : View.GONE);
        unreadBadge.setText(unread > 99 ? "99+" : String.valueOf(unread));
        notificationBell.setColorFilter(unread == 0 ? colors.secondary() : colors.action());
        notificationBell.setContentDescription(unread == 0 ? "Omux notifications"
                : "Omux notifications, " + unread + " unread");
    }

    private boolean unreadOnly;
    private TextView unreadBadge;

    private void showNotifications() {
        boolean returning = panel == Panel.NOTIFICATIONS;
        if (!returning) unreadOnly = false;
        panel = Panel.NOTIFICATIONS;
        page("", "Back", () -> {
            if (connected) goBackToTerminals();
            else showPairing();
        });
        String owner = notificationOwner();
        List<TerminalNotifications.Event> history = TerminalNotifications.history(this, owner);
        int unread = (int) history.stream().filter(event -> !event.read()).count();
        LinearLayout header = column();
        header.setPadding(dp(17), dp(16), dp(17), dp(4));
        pageHeading(header, Section.NOTIFICATIONS, null);
        content.addView(header);
        LinearLayout filters = new LinearLayout(this);
        filters.setPadding(dp(16), dp(12), dp(16), dp(8));
        for (boolean onlyNew : new boolean[] {false, true}) {
            Button tab = button(onlyNew ? "Unread  " + unread : "All  " + history.size(), unreadOnly == onlyNew, () -> {
                if (onlyNew != unreadOnly) {
                    unreadOnly = onlyNew;
                    showNotifications();
                }
            });
            tab.setSelected(onlyNew == unreadOnly);
            if (tab.isSelected()) tab.setBackground(background(accent(Section.NOTIFICATIONS), 14, true));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, 1);
            if (onlyNew) size.setMarginStart(dp(8));
            filters.addView(tab, size);
        }
        content.addView(filters);
        LinearLayout list = scrollingContent();
        if (history.isEmpty() || (unreadOnly && unread == 0)) {
            list.setGravity(Gravity.CENTER);
            ImageView bell = new ImageView(this);
            bell.setImageResource(R.drawable.ic_terminal_notifications);
            bell.setColorFilter(accent(Section.NOTIFICATIONS));
            bell.setPadding(dp(18), dp(18), dp(18), dp(18));
            bell.setBackground(background(tint(Section.NOTIFICATIONS), 24, false));
            bell.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            list.addView(bell, new LinearLayout.LayoutParams(dp(68), dp(68)));
            TextView message = heading(unreadOnly ? "You’re caught up" : "No notifications yet", 20);
            message.setGravity(Gravity.CENTER);
            place(list, message, 18);
            TextView help = label(unreadOnly ? "Switch to All to see earlier updates."
                    : "Updates from your computer will appear here when a terminal needs input, finishes or reports an error.", 15, colors.secondary());
            help.setGravity(Gravity.CENTER);
            help.setLineSpacing(dp(3), 1);
            help.setPadding(dp(14), 0, dp(14), dp(54));
            place(list, help, 8);
            return;
        }

        var today = java.time.LocalDate.now();
        var zone = java.time.ZoneId.systemDefault();
        String previous = "";
        for (TerminalNotifications.Event event : history) {
            if (unreadOnly && event.read()) continue;
            var day = java.time.Instant.ofEpochMilli(event.time()).atZone(zone).toLocalDate();
            String section = day.equals(today) ? "Today" : day.equals(today.minusDays(1)) ? "Yesterday" : "Earlier";
            if (!section.equals(previous)) {
                TextView group = heading(section, 16);
                if (Build.VERSION.SDK_INT >= 28) group.setAccessibilityHeading(true);
                place(list, group, previous.isEmpty() ? 0 : 20);
                previous = section;
            } else divider(list);
            notificationRow(list, owner, event, day.equals(today));
        }
    }

    private void notificationRow(LinearLayout list, String owner, TerminalNotifications.Event event, boolean today) {
        String name = event.title().isBlank() ? "desktop terminal" : event.title();
        String time = android.text.format.DateUtils.formatDateTime(this, event.time(),
                today ? android.text.format.DateUtils.FORMAT_SHOW_TIME
                        : android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_ABBREV_MONTH);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout item = column();
        item.setFocusable(true);
        item.setBackground(background(colors.background(), 12, true));
        item.setPadding(0, dp(15), 0, dp(15));
        item.setContentDescription((event.read() ? "" : "Unread, ") + name + ", " + time + ". " + event.detail());
        LinearLayout meta = new LinearLayout(this);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        if (!event.read()) {
            View dot = new View(this);
            dot.setBackground(background(accent(Section.NOTIFICATIONS), 4, false));
            var dotSize = new LinearLayout.LayoutParams(dp(8), dp(8));
            dotSize.setMarginEnd(dp(8));
            meta.addView(dot, dotSize);
        }
        TextView title = event.read() ? label(name, 16, colors.text()) : heading(name, 16);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView stamp = label(time, 12, colors.secondary());
        stamp.setPadding(dp(6), 0, 0, 0);
        meta.addView(stamp);
        item.addView(meta);
        TextView detail = label(event.detail(), 14, colors.secondary());
        detail.setLineSpacing(dp(2), 1);
        place(item, detail, 5);
        item.setOnClickListener(view -> {
            if (!owner.equals(notificationOwner())) return;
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
            new AlertDialog.Builder(this).setTitle(name)
                    .setMessage(event.detail()).setPositiveButton("Done", null).show();
        });
        row.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(notificationMenu("Options for " + name, menu -> {
            if (!event.read()) menu.add("Mark as read").setOnMenuItemClickListener(choice -> {
                TerminalNotifications.markRead(this, owner, event.id());
                showNotifications();
                return true;
            });
            menu.add("Delete").setOnMenuItemClickListener(choice -> {
                TerminalNotifications.delete(this, owner, event.id());
                showNotifications();
                return true;
            });
        }));
        list.addView(row);
    }

    private Button notificationMenu(String description, java.util.function.Consumer<android.view.Menu> populate) {
        Button more = button("•••", false, () -> {});
        more.setPadding(0, 0, 0, 0);
        more.setBackground(background(Color.TRANSPARENT, 24, true));
        more.setContentDescription(description);
        more.setOnClickListener(anchor -> {
            var popup = new android.widget.PopupMenu(this, anchor);
            populate.accept(popup.getMenu());
            popup.show();
        });
        return more;
    }

    private void notificationOptions(android.view.Menu menu) {
        String owner = notificationOwner();
        var history = TerminalNotifications.history(this, owner);
        if (history.stream().anyMatch(event -> !event.read())) {
            menu.add("Mark all as read").setOnMenuItemClickListener(choice -> {
                TerminalNotifications.markRead(this, owner, null);
                showNotifications();
                return true;
            });
        }
        if (connected && deviceID != null) {
            menu.add(AttentionWatch.isWatching(deviceID) ? "Stop watching" : "Watch this Mac")
                    .setOnMenuItemClickListener(choice -> {
                        if (connected && owner.equals(notificationOwner())) toggleWatch();
                        return true;
                    });
            if (accountConnection && OmuxPush.configured(this)) {
                menu.add(OmuxPush.enabled(this, accountID()) ? "Turn off push alerts" : "Turn on push alerts")
                        .setEnabled(!pushUpdating).setOnMenuItemClickListener(choice -> {
                            if (connected && accountConnection && owner.equals(notificationOwner())) togglePush();
                            return true;
                        });
            }
        }
        menu.add("Notification settings").setOnMenuItemClickListener(choice -> {
            Intent settings = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
            if (settings.resolveActivity(getPackageManager()) != null) startActivity(settings);
            else pushToast("Open Android settings to manage notifications.");
            return true;
        });
        if (!history.isEmpty()) menu.add("Clear all").setOnMenuItemClickListener(choice -> {
            new AlertDialog.Builder(this).setTitle("Clear all Omux notifications?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Clear all", (dialog, which) -> {
                        TerminalNotifications.delete(this, owner, null);
                        showNotifications();
                    }).show();
            return true;
        });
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
        if (attempt == null || permission == null || !terminal.canApproveCodexPermission() || !canWrite(terminal)
                || !terminal.id().equals(currentId) || !hasCurrentApprovalScreen()) {
            dialog.setMessage("Review this permission request in Omux on your computer.").setPositiveButton("Done", null).show();
            return;
        }
        if (!matchesReview(terminal)) {
            pushToast("The prompt changed. Wait for the current request to load.");
            return;
        }
        var choice = approvalChoices == null ? null : approvalChoices.current();
        if (choice == ApprovalChoices.Choice.DESKTOP) {
            dialog.setMessage("To allow future commands, choose this option in Codex on your computer.")
                    .setPositiveButton("Done", null).show();
            return;
        }
        LinearLayout body = column();
        body.setPadding(dp(22), dp(12), dp(22), dp(12));
        body.setBackgroundColor(colors.background());
        TextView summary = label(permission.summary(), 16, colors.text());
        summary.setTextIsSelectable(true);
        body.addView(summary);
        if (!renderedFrame.command().isEmpty()) {
            TextView command = label(renderedFrame.command(), 14, colors.text());
            command.setTypeface(android.graphics.Typeface.MONOSPACE);
            command.setTextIsSelectable(true);
            command.setTextDirection(View.TEXT_DIRECTION_LTR);
            command.setVisibility(View.GONE);
            Button details = button("Show command", false, () -> {});
            details.setOnClickListener(view -> {
                boolean expand = command.getVisibility() != View.VISIBLE;
                command.setVisibility(expand ? View.VISIBLE : View.GONE);
                details.setText(expand ? "Hide command" : "Show command");
            });
            place(body, details, 12);
            place(body, command, 10);
        }
        place(body, label(attempt.trustedSession() == null
                ? "This session requires confirmation on your computer."
                : "Check the original prompt before allowing. Lines may wrap in the terminal.", 13, colors.secondary()), 12);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(body);
        dismissCommandReview();
        dialog.setView(scroll).setNeutralButton("Cancel", null);
        if (choice != ApprovalChoices.Choice.ALLOW)
            dialog.setNegativeButton("Disallow", (view, which) -> decideCommandPermission(attempt, terminal, false));
        if (choice != ApprovalChoices.Choice.DENY)
            dialog.setPositiveButton("Allow once", (view, which) -> decideCommandPermission(attempt, terminal, true));
        commandReviewDialog = dialog.show();
    }

    private void dismissCommandReview() {
        if (commandReviewDialog != null) commandReviewDialog.dismiss();
        commandReviewDialog = null;
    }

    private boolean matchesReview(TerminalClient.Terminal terminal) {
        return renderedFrame != null && terminal.attentionId().equals(renderedFrame.approvalAttention())
                && (renderedFrame.reviewToken().isEmpty() // Legacy hosts still verify the token on submit.
                    || renderedFrame.reviewToken().equals(terminal.permissionReview().token()));
    }

    private void decideCommandPermission(TerminalClient attempt, TerminalClient.Terminal terminal, boolean approve) {
        if (client != attempt || sending || !active || !terminal.id().equals(currentId)
                || !hasCurrentApprovalScreen()) return;
        TerminalClient.Terminal latest = terminals.stream().filter(item -> item.id().equals(terminal.id()))
                .findFirst().orElse(null);
        if (latest == null || !latest.running() || !latest.canApproveCodexPermission() || !canWrite(latest)
                || !matchesReview(terminal) || !latest.attentionId().equals(terminal.attentionId())
                || !java.util.Objects.equals(latest.permissionReview(), terminal.permissionReview())) {
            pushToast("This request changed. Open the current request from the inbox.");
            return;
        }
        String grant = attempt.trustedSession();
        if ((approve || grant != null) && !phoneApproval.isUnlocked(attempt, grant, approvalClock())) {
            verifyPhone(attempt, grant, () -> decideCommandPermission(attempt, terminal, approve));
            return;
        }
        sending = true;
        network.execute(() -> {
            String message;
            try {
                if ((approve || grant != null) && (!java.util.Objects.equals(grant, attempt.trustedSession())
                        || !phoneApproval.use(attempt, grant, approvalClock()))) {
                    throw new TerminalClient.Rejected("Phone locked. Open the request and verify again.");
                }
                attempt.decideCommandPermission(latest, approve, grant);
                message = approve ? "Permission allowed." : "Permission disallowed.";
            } catch (TerminalClient.Rejected rejected) {
                message = rejected.getMessage();
            } catch (IOException | JSONException interrupted) {
                message = "The Mac didn’t confirm the decision. Check the request on your computer.";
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
        dismissCommandReview();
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
            if (panel == Panel.NOTIFICATIONS) showNotifications();
            else if (panel == Panel.DEVICES && currentId == null) showTerminals();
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
        if (panel == Panel.NOTIFICATIONS) showNotifications();
        else if (panel == Panel.DEVICES && currentId == null) showTerminals();
    }

    private void togglePush() {
        if (pushUpdating) return;
        if (OmuxPush.enabled(this, accountID())) {
            var session = accountSession;
            String token = OmuxPush.disable(this);
            network.execute(() -> {
                try { OmuxPush.unregister(this, account, session, token); } catch (Exception ignored) {}
            });
            if (panel == Panel.NOTIFICATIONS) showNotifications();
            else if (panel == Panel.DEVICES && currentId == null) showTerminals();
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
        if (connected) {
            panel = Panel.CONNECTED_DEVICES;
            page("", "Back", this::showTerminals);
            LinearLayout form = scrollingContent();
            pageHeading(form, Section.DEVICES, null);
            LinearLayout card = insetGroup();
            card.addView(heading(connectingName, 19));
            String route = connectedRoutes.isEmpty() ? "Omux"
                    : TailscaleSession.isRemote(connectedRoutes.get(0).host()) ? "Tailscale" : "Local network";
            TextView connectedVia = label("Connected · " + route, 15, accent(Section.TERMINAL));
            connectedVia.setTypeface(null, Typeface.BOLD);
            place(card, connectedVia, 8);
            place(card, button("View workspaces", true, () -> { inbox = false; showTerminals(); }), 18);
            place(card, button("Disconnect", false, () -> disconnect(null)), 12);
            place(form, card, 18);
            return;
        }
        panel = Panel.DEVICES;
        page("", null, null);
        if (checkingAccount) content.setTag("discovery-pending");
        LinearLayout form = scrollingContent();
        pageHeading(form, Section.DEVICES, "Connect over local Wi-Fi or Tailscale.");
        addPairingFeedback(form);
        boolean saved = remembered && !savedPairingLink.isEmpty() && isSavedCredential(savedPairingLink);
        if (saved || !macs.isEmpty()) {
            place(form, heading("Your computers", 17), 22);
            if (saved) {
                Pairing credential = Pairing.parse(savedPairingLink);
                String name = savedComputerName.isBlank() ? credential.host() : savedComputerName;
                String route = TailscaleSession.isRemote(credential.host()) ? "Tailscale" : "Local network";
                View savedRow = deviceRow(name, route + " · Tap to reconnect", () -> {
                    cancelRetries();
                    pairingLink = savedPairingLink;
                    connect();
                });
                pairingInputs.add(savedRow);
                place(form, savedRow, 10);
            }
            for (OmnixAccount.Mac mac : macs) {
                View row = deviceRow(mac.name(), "Pair from Mobile Access on this computer", this::showAddDevice);
                pairingInputs.add(row);
                place(form, row, 10);
            }
        }
        LinearLayout pairing = insetGroup();
        pairing.setBackground(background(tint(Section.DEVICES), 20, false));
        pairing.addView(heading("Pair a computer", 20));
        place(pairing, label("Open Omux → Mobile Access on your computer and create a pairing invitation.",
                15, colors.secondary()), 6);
        Button scan = button("Scan QR code", true, () -> beginPairing(false));
        Button photos = button("Choose QR from Photos", false, () -> beginPairing(true));
        Button link = button("Use a pairing link", false, this::showAddDevice);
        scan.setBackground(background(accent(Section.DEVICES), 14, true));
        photos.setBackground(background(colors.background(), 14, true));
        link.setBackground(background(Color.TRANSPARENT, 14, true));
        link.setTextColor(accent(Section.DEVICES));
        pairingInputs.addAll(List.of(scan, photos, link));
        place(pairing, scan, 14);
        place(pairing, photos, 8);
        place(pairing, link, 8);
        place(form, pairing, 22);
        if (remembered && !saved) {
            place(form, label("Update Omux on your computer, then pair it again.", 14, colors.secondary()), 12);
        }
        if (accountSession != null) {
            if (!directoryChecked || checkingAccount) {
                place(form, label("Looking for computers…", 14, colors.secondary()), 18);
            } else if (!verifyingAccount) {
                Button refresh = button("Refresh devices", false, () -> {
                    discoverDevices();
                    showPairing();
                });
                refresh.setBackground(background(Color.TRANSPARENT, 16, true));
                pairingInputs.add(refresh);
                place(form, refresh, 10);
            }
        }
        if (accountError != null) place(form, label(accountError, 14, colors.secondary()), 12);
        if (verifyingAccount || (accountSession == null && !usesWorkspace)) {
            Button signIn = button(usesWorkspace ? "Back to Omnix" : "Sign in with Omnix", false, this::signIn);
            signIn.setEnabled(usesWorkspace || account != null && !accountConnecting);
            place(form, signIn, 16);
        }
        updatePairingFeedback();
    }

    private static boolean isSavedCredential(String link) {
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
        stopRetrying = button("Stop retrying", false, () -> disconnect(null));
        place(form, stopRetrying, 8);
    }

    private void updatePairingFeedback() {
        boolean connecting = client != null && !connected;
        back.setEnabled(panel == Panel.ADD_DEVICE || connecting);
        for (View control : pairingInputs) control.setEnabled(!connecting);
        pairingError.setVisibility(connectionError == null ? View.GONE : View.VISIBLE);
        pairingError.setText(connectionError);
        pairingNetworkSettings.setVisibility(connectionError != null && needsLocalNetworkPermission()
                ? View.VISIBLE : View.GONE);
        stopRetrying.setVisibility(!connecting && reconnect.waiting() ? View.VISIBLE : View.GONE);
        pairingProgress.setVisibility(connecting ? View.VISIBLE : View.GONE);
        pairingCodeLabel.setVisibility(connecting && pairingCode != null ? View.VISIBLE : View.GONE);
        pairingCodeLabel.setText(pairingCode);
        pairingCodeLabel.setContentDescription(pairingCode == null ? null : String.join(" ", pairingCode.split("")));
        if (connecting) {
            pairingStatus.setText(pairingCode == null ? "Connecting to " + connectingName + "…"
                    : "Enter this code in Mobile Access on your computer.");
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
        cancelRetries();
        panel = Panel.ADD_DEVICE;
        connectionError = null;
        page("Devices", "Back", this::leaveAddDevice);
        LinearLayout form = scrollingContent();
        pageHeading(form, Section.PAIRING, "Copy an invitation from Mobile Access in Omux on your computer, then paste it here.");
        Button scan = button("Scan QR code instead", false, () -> scan(false));

        linkField = field("Pairing link", true);
        linkField.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(1024)});
        linkField.setImeOptions(EditorInfo.IME_ACTION_GO);
        linkField.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            if (client == null) connectFromField();
            return true;
        });
        linkField.setBackground(background(tint(Section.PAIRING), 14, false));
        place(form, linkField, 20);

        Button paste = button("Paste link", false, this::pasteLink);
        Button connect = button("Connect", true, this::connectFromField);
        connect.setBackground(background(accent(Section.PAIRING), 14, true));
        pairingInputs.addAll(List.of(scan, linkField, paste, connect));
        LinearLayout actions = new LinearLayout(this);
        actions.addView(paste, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams connectSpace = new LinearLayout.LayoutParams(0, -2, 1);
        connectSpace.leftMargin = dp(8);
        actions.addView(connect, connectSpace);
        place(form, actions, 8);
        addPairingFeedback(form);
        place(form, scan, 20);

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

    private void beginPairing(boolean fromPhotos) {
        showAddDevice();
        scan(fromPhotos);
    }

    private void scan(boolean fromPhotos) {
        if (client != null) return;
        scanner.launch(new ScanOptions().setCaptureActivity(PairingScannerActivity.class)
                .addExtra(PairingScannerActivity.OPEN_PHOTOS, fromPhotos)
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
            showPairingError("Copy the pairing link from Mobile Access on your computer first.");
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
        if (client != null || accountConnecting) return;
        Pairing pairing;
        try {
            pairing = Pairing.parse(pairingLink);
        } catch (IllegalArgumentException error) {
            showPairingError(error.getMessage());
            return;
        }
        connectingName = pairingLink.equals(savedPairingLink) && !savedComputerName.isBlank()
                ? savedComputerName : pairing.host();
        if (needsLocalNetworkPermission()) {
            localNetworkPermission.launch(LOCAL_NETWORK_PERMISSION);
            return;
        }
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

    private void connectCandidate(List<Pairing> routes, int index, boolean remember, String selectedDevice) {
        List<Pairing> candidates = index == 0 ? new java.util.ArrayList<>(routes) : routes;
        if (index == 0) candidates.sort(java.util.Comparator.comparing(route -> TailscaleSession.isRemote(route.host())));
        handler.removeCallbacks(retrySaved);
        manuallyDisconnected = false;
        connectionError = null;
        TerminalClient attempt = new TerminalClient();
        pairingCode = null;
        client = attempt;
        if (pairingProgress == null) showPairing();
        else updatePairingFeedback();
        network.execute(() -> {
            try {
                embedded.prepare(attempt, candidates.get(index));
                Pairing credential = attempt.connect(candidates.get(index), code -> runOnUiThread(() -> {
                    if (client != attempt || isFinishing()) return;
                    pairingCode = code;
                    if (pairingProgress != null) updatePairingFeedback();
                }));
                // Save the authenticated credential even if the first workspace request fails.
                // An invitation is single-use and cannot be redeemed a second time.
                runOnUiThread(() -> {
                    if (client != attempt) return;
                    String name = attempt.computerName();
                    connectingName = name.isEmpty() ? credential.host() : name;
                    if (remember) {
                        pairingLink = credential.link();
                        if (store.save(pairingLink, name)) {
                            savedComputerName = name;
                            savedPairingLink = pairingLink;
                            remembered = true;
                        } else {
                            android.widget.Toast.makeText(this, "This pairing could not be saved.", android.widget.Toast.LENGTH_LONG).show();
                        }
                    }
                    pairingCode = null;
                });
                List<TerminalClient.Terminal> list = attempt.sessions();
                runOnUiThread(() -> {
                    if (client != attempt) return;
                    cancelRetries();
                    terminals = list;
                    deviceID = selectedDevice == null ? pairingFingerprint(credential) : selectedDevice;
                    connectedRoutes = List.of(credential);
                    connected = true;
                    accountConnection = !remember;
                    captureNotifications(list);
                    syncProjectLabels(attempt, list);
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
                        Pairing route = candidates.get(index);
                        ConnectionFailure failure = ConnectionFailure.classify(
                                attempt.stage(), error, route.invitation(), pairingCode != null);
                        boolean saved = remember && !route.invitation() && route.link().equals(savedPairingLink);
                        long delay = reconnect.afterFailure(failure, saved);
                        String message = failure.message(TailscaleSession.isRemote(route.host()));
                        if (active && delay > 0 && panel == Panel.DEVICES) {
                            message += " Retrying in " + (delay / 1000) + " seconds.";
                            handler.postDelayed(retrySaved, delay);
                        } else if (reconnect.waiting()) {
                            message += " Omux will retry when the network changes.";
                        }
                        disconnect(message, failure == ConnectionFailure.WORKSPACES);
                    }
                });
            }
        });
    }

    private void showAccount() {
        if (reconnect.waiting()) {
            cancelRetries();
            connectionError = null;
            manuallyDisconnected = true;
        }
        panel = Panel.ACCOUNT;
        page("", "Back", connected ? this::showTerminals : this::showPairing);
        LinearLayout form = scrollingContent();
        pageHeading(form, Section.ACCOUNT, null);
        if (accountSession == null && workspaceProfile == null) {
            Button button = button(usesWorkspace ? "Back to Omnix" : accountConnecting ? "Signing in…" : "Sign in with Omnix", true, this::signIn);
            button.setEnabled(usesWorkspace || !accountConnecting && client == null && account != null);
            place(form, button, 24);
        } else {
            LinearLayout identity = insetGroup();
            identity.setBackground(background(tint(Section.ACCOUNT), 18, false));
            identity.addView(label("Omnix account", 14, accent(Section.ACCOUNT)));
            String name = workspaceProfile != null ? workspaceProfile.name() : accountSession.email();
            place(identity, heading(name.isBlank() ? "Signed in to Omnix" : name, 19), 4);
            if (usesWorkspace) {
                place(identity, button("Manage in Omnix", false, this::returnToWorkspace), 12);
            } else if (verifyingAccount) {
                place(identity, button("Verify account", true, this::signIn), 12);
            }
            place(form, identity, 24);
        }
        if (accountError != null) place(form, label(accountError, 14, colors.secondary()), 12);
        place(form, heading("Remote access", 18), 24);
        place(form, label("Use Tailscale when your phone and computer are on different networks.", 14, colors.secondary()), 6);
        if (embedded.available()) {
            Switch auto = new Switch(this);
            auto.setText("Built-in Tailscale while Omnix is open");
            auto.setMinHeight(dp(48));
            auto.setChecked(embedded.automatic());
            auto.setOnCheckedChangeListener((v, checked) -> {
                boolean usingBridge = client != null && client.embedded != null;
                if (checked) TailscaleSession.setEnabled(this, false);
                embedded.setAutomatic(checked);
                if (!checked && usingBridge) disconnect(null);
            });
            place(form, auto, 12);
            place(form, label("Only Omux uses this connection. It stops when you leave the app. Your VPN stays as you set it.", 14, colors.secondary()), 4);
            place(form, label(embedded.status(), 14, colors.secondary()), 8);
            if (embedded.needsLogin()) {
                place(form, button("Sign in to Tailscale", true, () -> embedded.signIn(this)), 8);
            }
            if (embedded.running()) {
                place(form, button("Disconnect built-in Tailscale", false, () -> {
                    boolean usingBridge = client != null && client.embedded != null;
                    embedded.setAutomatic(false);
                    embedded.stop();
                    if (usingBridge) disconnect(null);
                    showAccount();
                }), 8);
            } else {
                place(form, button("Connect built-in Tailscale", false, () -> embedded.confirm(this)), 8);
            }
        }
        if (!embedded.running() && !embedded.automatic()) {
            place(form, button("Open Tailscale", false, this::openTailscale), 8);
            Switch followTailscale = new Switch(this);
            followTailscale.setText("Connect Tailscale for remote Macs");
            followTailscale.setMinHeight(dp(48));
            followTailscale.setChecked(TailscaleSession.enabled(this));
            followTailscale.setOnCheckedChangeListener((button, checked) -> TailscaleSession.setEnabled(this, checked));
            place(form, followTailscale, 12);
            place(form, label("Only remote addresses start Tailscale. Android shows VPN status. Open Tailscale to disconnect when finished.",
                    14, colors.secondary()), 4);
        }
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
        pageHeading(form, Section.TERMINAL, null);
        TextView preview = label("$ omuxctl ping\npong\n$ ▏", terminalTextSize, TERMINAL_TEXT);
        preview.setTypeface(Typeface.MONOSPACE);
        preview.setBackground(background(TERMINAL_BACKGROUND, 16, false));
        preview.setPadding(dp(18), dp(16), dp(18), dp(16));
        preview.setLineSpacing(dp(3), 1);
        place(form, preview, 20);
        TextView size = heading("Text size · " + terminalTextSize + " sp", 18);
        place(form, size, 24);
        LinearLayout controls = new LinearLayout(this);
        controls.addView(button("Smaller", false, () -> {
            setTerminalTextSize(terminalTextSize - 1, size);
            preview.setTextSize(terminalTextSize);
        }),
                new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams larger = new LinearLayout.LayoutParams(0, -2, 1);
        larger.leftMargin = dp(8);
        controls.addView(button("Larger", false, () -> {
            setTerminalTextSize(terminalTextSize + 1, size);
            preview.setTextSize(terminalTextSize);
        }), larger);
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
        place(form, label("Scroll to the latest line as the terminal prints new output.", 14, colors.secondary()), 4);
    }

    private void setTerminalTextSize(int value, TextView size) {
        terminalTextSize = Math.max(11, Math.min(22, value));
        getSharedPreferences("omux-display", MODE_PRIVATE).edit().putInt("font", terminalTextSize).apply();
        if (size != null) size.setText("Text size · " + terminalTextSize + " sp");
        else if (output != null) {
            output.setTextSize(terminalTextSize);
            if (wrapTerminal) displayOutput(output.getText());
        }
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
        embedded.setAutomatic(false);
        embedded.stop();
        AttentionWatch.stop(this);
        try {
            account.forget();
        } catch (IOException error) {
            accountError = error.getMessage();
            showPairing();
            return;
        }
        String pushToken = OmuxPush.disableForSignOut(this, session.userID());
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
        discovery.execute(() -> {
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
        cancelRetries();
        manuallyDisconnected = error == null;
        disconnect(error, false);
    }

    private void disconnect(String error, boolean rebuildDevices) {
        dismissCommandReview();
        boolean inPairingForm = !rebuildDevices && !connected && pairingProgress != null;
        closeBrowserPreview();
        handler.removeCallbacks(refresh);
        phoneApproval.lock();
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
                boolean resume = !active && connected && !accountConnection && !connectedRoutes.isEmpty()
                        && connectedRoutes.get(0).link().equals(savedPairingLink);
                disconnect(message);
                if (resume) reconnect.afterFailure(ConnectionFailure.UNREACHABLE, true);
                return;
            }
            List<Pairing> routes = connectedRoutes;
            String device = deviceID;
            boolean guest = !accountConnection;
            openNotificationAfterRefresh = false;
            phoneApproval.lock();
            dismissCommandReview();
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
                String beforeGrant = attempt.trustedSession();
                boolean beforeReadOnly = attempt.isViewOnly();
                List<TerminalClient.Terminal> list = attempt.sessions();
                boolean accessChanged = beforeReadOnly != attempt.isViewOnly()
                        || !java.util.Objects.equals(beforeGrant, attempt.trustedSession());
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
                    if (accessChanged) phoneApproval.lock();
                    boolean changed = accessChanged || !terminals.equals(list);
                    var previousTerminal = selectedTerminal();
                    boolean searchChanged = (terminals.size() > 1) != (list.size() > 1);
                    terminals = list;
                    captureNotifications(list);
                    refreshing = false;
                    if (openNotificationAfterRefresh && java.util.Objects.equals(currentId, selectedId)) {
                        openNotificationAfterRefresh = false;
                        openSelectedOrList();
                    } else {
                        if (currentId == null && changed && panel == Panel.DEVICES) {
                            if (accessChanged || terminalResults == null || (!inbox && searchChanged)) showTerminals();
                            else refreshTerminalRows();
                        }
                        if (currentId != null && currentId.equals(selectedId) && panel == Panel.DEVICES) {
                            var terminal = selectedTerminal();
                            if (terminal != null && (accessChanged || reviewingOnMac != requiresMac(terminal)
                                    || (previousTerminal != null && !java.util.Objects.equals(
                                            previousTerminal.permissionReview(), terminal.permissionReview()))
                                    || ((!terminal.codexAction().isEmpty() || !nativeAction.isEmpty())
                                        && (!nativeAction.equals(terminal.codexAction())
                                            || !java.util.Objects.equals(replyAttention,
                                                terminal.attentionId().isEmpty() ? null : terminal.attentionId()))))) {
                                openTerminal(terminal);
                            }
                            updateTerminal(screen);
                        }
                    }
                    scheduleRefresh(java.util.Objects.equals(currentId, selectedId)
                            ? (selectedId == null ? 1_500 : 750) : 0);
                });
            } catch (IOException | JSONException error) {
                fail(attempt, error instanceof SocketTimeoutException
                        ? "The Mac didn’t respond. Check the network, then reconnect."
                        : "Connection closed. Check Mobile Access on your computer, then reconnect.");
            }
        });
    }

    private void showTerminals() {
        panel = Panel.DEVICES;
        page("", "Devices", this::showPairing);
        LinearLayout list = scrollingContent();
        pageHeading(list, inbox ? Section.INBOX : Section.WORKSPACES, null);
        sessionSummary = label("", 15, colors.secondary());
        place(list, sessionSummary, 6);
        LinearLayout tabs = new LinearLayout(this);
        Button all = button("Workspaces", !inbox, () -> {
            if (inbox) { inbox = false; showTerminals(); }
        });
        inboxTab = button("Inbox", inbox, () -> {
            if (!inbox) { inbox = true; showTerminals(); }
        });
        tabs.setBackground(background(colors.surface(), 16, false));
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        all.setBackground(background(inbox ? Color.TRANSPARENT : accent(Section.WORKSPACES), 12, true));
        inboxTab.setBackground(background(inbox ? accent(Section.INBOX) : Color.TRANSPARENT, 12, true));
        all.setSelected(!inbox);
        inboxTab.setSelected(inbox);
        tabs.addView(all, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams spacing = new LinearLayout.LayoutParams(0, -2, 1);
        spacing.leftMargin = dp(8);
        tabs.addView(inboxTab, spacing);
        place(list, tabs, 16);
        if (!inbox && client != null && !client.isViewOnly()) {
            var tools = button("Session tools", false, () -> {});
            tools.setOnClickListener(view -> {
                PopupMenu menu = new PopupMenu(this, view);
                menu.getMenu().add("Sent files").setOnMenuItemClickListener(item -> { showSentFiles(false); return true; });
                menu.getMenu().add("Previews").setOnMenuItemClickListener(item -> { choosePreview(); return true; });
                menu.show();
            });
            place(list, tools, 8);
        }
        if (sharedAttachment != null) {
            place(list, label("Choose a terminal for the shared file.", 15, colors.text()), 12);
            place(list, button("Cancel attachment", false, () -> {
                clearSharedAttachment();
                showTerminals();
            }), 8);
        }
        LinearLayout results = column();
        if (!inbox && terminals.size() > 1) {
            EditText search = field("Search workspace, branch or path", false);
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
        } else if (!inbox) {
            terminalQuery = "";
        }
        place(list, results, 8);
        terminalResults = results;
        refreshTerminalRows();
        content.setFocusableInTouchMode(true);
        content.requestFocus();
    }

    static String sessionPaths(String workspace, String directory) {
        if (workspace.equals(directory) || workspace.equals(directory + "/") || directory.equals(workspace + "/")
                || workspace.equals(directory + "\\") || directory.equals(workspace + "\\")) return directory;
        return workspace + "\nIn " + directory;
    }

    private void refreshTerminalRows() {
        long waiting = terminals.stream().filter(item -> "blocked".equals(item.activity()) && item.running()).count();
        int count = workspacePanes(terminals, "").size();
        sessionSummary.setText(inbox
                ? (waiting == 1 ? "1 terminal needs input" : waiting + " terminals need input")
                : count + (count == 1 ? " workspace" : " workspaces") + " · " + terminals.size()
                        + (terminals.size() == 1 ? " terminal" : " terminals"));
        inboxTab.setText(waiting > 0 ? "Inbox (" + waiting + ")" : "Inbox");
        populateTerminals(terminalResults);
    }

    static java.util.Map<String, List<TerminalClient.Terminal>> workspacePanes(
            List<TerminalClient.Terminal> terminals, String query) {
        var groups = new java.util.LinkedHashMap<String, List<TerminalClient.Terminal>>();
        for (var terminal : terminals) {
            groups.computeIfAbsent(terminal.workspaceID(), id -> new ArrayList<>()).add(terminal);
        }
        String search = query.strip().toLowerCase(java.util.Locale.ROOT);
        if (!search.isEmpty()) groups.values().removeIf(panes -> panes.stream().noneMatch(pane ->
                java.util.stream.Stream.of(pane.title(), pane.branch(), pane.workspacePath(), pane.directory())
                        .anyMatch(value -> value.toLowerCase(java.util.Locale.ROOT).contains(search))));
        return groups;
    }

    private void populateTerminals(LinearLayout list) {
        list.removeAllViews();
        if (inbox) {
            for (boolean requests : new boolean[] {true, false}) {
                boolean first = true;
                for (var item : terminals) {
                    if (!item.inInbox() || requests != "blocked".equals(item.activity())) continue;
                    if (first) {
                        TextView group = heading(requests ? "Needs your input" : "Errors", 17);
                        if (Build.VERSION.SDK_INT >= 28) group.setAccessibilityHeading(true);
                        place(list, group, 16);
                        first = false;
                    }
                    place(list, paneRow(item, true), 8);
                }
            }
        } else {
            for (var panes : workspacePanes(terminals, terminalQuery).values()) {
                var first = panes.get(0);
                LinearLayout card = insetGroup();
                TextView name = heading(first.workspaceName(), 19);
                if (Build.VERSION.SDK_INT >= 28) name.setAccessibilityHeading(true);
                card.addView(name);
                TextView path = label(first.workspacePath(), 13, colors.secondary());
                path.setMaxLines(2);
                path.setEllipsize(TextUtils.TruncateAt.START);
                place(card, path, 4);
                LinearLayout header = new LinearLayout(this);
                header.setGravity(Gravity.CENTER_VERTICAL);
                TextView count = label(panes.size() + (panes.size() == 1 ? " terminal" : " terminals"),
                        14, colors.secondary());
                header.addView(count, new LinearLayout.LayoutParams(0, -2, 1));
                if (sharedAttachment == null) {
                    Button review = button("Review", false, () -> showWorkspaceReview(first));
                    review.setTextColor(accent(Section.WORKSPACES));
                    review.setContentDescription("Review " + first.workspaceName());
                    header.addView(review);
                }
                place(card, header, 4);
                String space = getPreferences(MODE_PRIVATE).getString(workspaceStorageKey(first) + ":spaceName", "");
                if (!space.isBlank()) place(card, label("Omnix · " + space, 14, accent(Section.WORKSPACES)), 4);
                addPaneTiles(card, panes);
                place(list, card, 12);
            }
        }
        if (list.getChildCount() == 0) {
            String message = inbox ? "Agent requests and updates appear here."
                    : terminals.isEmpty() ? "Open a workspace and terminal in Omux on your computer."
                    : "No workspaces match your search.";
            place(list, label(message, 15, colors.secondary()), 16);
        }
    }

    // Pane numbers identify terminals. The host does not send desktop split geometry.
    void addPaneTiles(LinearLayout card, List<TerminalClient.Terminal> panes) {
        var config = getResources().getConfiguration();
        int columns = paneColumns(config.screenWidthDp, config.fontScale);
        for (int i = 0; i < panes.size(); i += columns) {
            LinearLayout line = new LinearLayout(this);
            line.setBaselineAligned(false);
            for (int j = 0; j < columns && i + j < panes.size(); j++) {
                var size = new LinearLayout.LayoutParams(0, -1, 1);
                if (j > 0) size.setMarginStart(dp(8));
                line.addView(paneRow(panes.get(i + j), false), size);
            }
            place(card, line, 8);
        }
    }

    static int paneColumns(int widthDp, float fontScale) {
        // Leave room for both page margins, card padding and the gap between panes.
        return widthDp - 74 >= 270 * Math.max(1f, fontScale) ? 2 : 1;
    }

    private View paneRow(TerminalClient.Terminal item, boolean showWorkspace) {
        LinearLayout row = column();
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setMinimumHeight(dp(56));
        boolean waiting = item.running() && "blocked".equals(item.activity());
        int fill = showWorkspace ? colors.surface() : colors.background();
        row.setBackground(background(waiting ? tint(Section.INBOX) : fill, 12, true));
        row.setFocusable(true);
        row.setOnClickListener(view -> {
            if (sharedAttachment == null) openTerminal(item);
            else if (canWrite(item) && item.running() && item.supportsAttachments()) confirmSharedAttachment(item);
            else pushToast("This terminal can’t receive attachments.");
        });
        String name = "Terminal " + item.paneNumber();
        row.addView(heading(showWorkspace ? item.workspaceName() + " · " + name : name, 15));
        int statusColor = waiting ? accent(Section.INBOX) : colors.secondary();
        if (item.running() && "error".equals(item.activity())) statusColor = accent(Section.NOTIFICATIONS);
        if (item.running() && "done".equals(item.activity())) statusColor = accent(Section.TERMINAL);
        place(row, label(item.status(), 14, statusColor), 3);
        if (!item.branch().isBlank()) {
            TextView branch = label(item.branch(), 12, colors.secondary());
            branch.setTypeface(Typeface.MONOSPACE);
            branch.setSingleLine();
            branch.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            place(row, branch, 5);
        }
        return row;
    }

    private void choosePane(TerminalClient.Terminal current) {
        var panes = workspacePanes(terminals, "").get(current.workspaceID());
        if (panes == null || panes.size() < 2) return;
        String[] labels = panes.stream().map(pane -> "Terminal " + pane.paneNumber() + " · " + pane.status())
                .toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle(current.workspaceName()).setSingleChoiceItems(labels,
                panes.indexOf(current),
                (dialog, index) -> {
                    dialog.dismiss();
                    String id = panes.get(index).id();
                    if (id.equals(currentId)) return;
                    terminals.stream().filter(pane -> pane.id().equals(id)).findFirst().ifPresent(this::openTerminal);
                }).setNegativeButton("Cancel", null).show();
    }

    private void syncProjectLabels(TerminalClient attempt, List<TerminalClient.Terminal> list) {
        var profile = workspaceProfile;
        if (profile == null || profile.workspaceSession() == null || !profile.workspaceSession().valid()) return;
        discovery.execute(() -> {
            try {
                var links = workspaceDirectory.links(profile.workspaceSession());
                var spaces = workspaceDirectory.spaces(profile.workspaceSession());
                var names = new java.util.HashMap<String, String>();
                for (var terminal : list) {
                    var project = OmnixWorkspaceDirectory.project(links, terminal.workspaceID());
                    if (!project.active()) continue;
                    for (var space : spaces) {
                        if (space.id().equals(project.space())) names.put(terminal.workspaceID(), space.name());
                    }
                }
                runOnUiThread(() -> {
                    if (attempt != client || !connected || profile != workspaceProfile || isDestroyed()) return;
                    var prefs = getPreferences(MODE_PRIVATE).edit();
                    for (var terminal : list) {
                        String key = workspaceStorageKey(terminal);
                        prefs.putString(key + ":spaceName", names.get(terminal.workspaceID()));
                    }
                    prefs.apply();
                    if (terminalResults != null) refreshTerminalRows();
                });
            } catch (IOException | JSONException unavailable) {
                // Keep the previous label offline. Review always checks the current account before loading items.
            }
        });
    }

    private void showWorkspaceReview(TerminalClient.Terminal terminal) {
        var profile = workspaceProfile;
        String key = workspaceStorageKey(terminal);
        String linked = getPreferences(MODE_PRIVATE).getString(key + ":spaceName", "");
        var menu = new AlertDialog.Builder(this).setTitle(terminal.workspaceName())
                .setNegativeButton("Close", null);
        String[] kinds = {"GitHub issues", "Git changes", "Omnix tasks", "Omnix decisions", "Omnix initiatives",
                linked.isEmpty() ? "Link an Omnix space" : "Change linked Omnix space", "Saved work links"};
        String[] requests = {"GitHub", "Changes", "Tasks", "Decisions", "Initiatives"};
        menu.setItems(kinds, (dialog, index) -> {
            if (index == 6) { showSavedWork(terminal); return; }
            if (index == 1) { openReview("Changes", terminal); return; }
            if (profile == null || profile.workspaceSession() == null || !profile.workspaceSession().valid()) {
                if (index == 5) pushToast("Open Omnix and sign in to link an account space.");
                else openReview(requests[index], terminal);
                return;
            }
            loadOmnixSpaces(terminal, profile, key, index == 5 ? null : requests[index]);
        }).show();
    }

    private String workspaceStorageKey(TerminalClient.Terminal terminal) {
        return new JSONArray(List.of(accountID(), deviceID == null ? "" : deviceID, terminal.workspaceID())).toString();
    }

    private void loadOmnixSpaces(TerminalClient.Terminal terminal, WorkspaceProfile profile,
                                 String key, String kind) {
        var loading = new AlertDialog.Builder(this).setTitle("Omnix spaces")
                .setMessage("Loading spaces for your Omnix account…").setNegativeButton("Cancel", null).show();
        discovery.execute(() -> {
            try {
                var spaces = workspaceDirectory.spaces(profile.workspaceSession());
                OmnixWorkspaceDirectory.Project saved;
                try { saved = workspaceDirectory.link(profile.workspaceSession(), terminal.workspaceID()); }
                catch (OmnixWorkspaceDirectory.LinksUnavailable unavailable) { saved = null; }
                var project = saved;
                String linked = project == null ? getPreferences(MODE_PRIVATE).getString(key + ":space", "") : project.space();
                runOnUiThread(() -> {
                    if (!loading.isShowing() || !sameWorkspaceReview(terminal, key, profile)) return;
                    loading.dismiss();
                    boolean inactive = project != null && !project.active() && !linked.isBlank();
                    if (inactive) pushToast("Space unavailable. Check membership or disconnect this project.");
                    var selected = spaces.stream().filter(space -> !inactive && space.id().equals(linked)).findFirst();
                    if (project == null) pushToast("Browse only. Account links require the Omnix server update.");
                    if (selected.isPresent()) rememberSpace(key, selected.get());
                    else {
                        getPreferences(MODE_PRIVATE).edit().remove(key + ":space").remove(key + ":spaceName").apply();
                        if (terminalResults != null) refreshTerminalRows();
                    }
                    if (kind != null && selected.isPresent()) showOmnixItems(terminal, profile, selected.get(), kind);
                    else chooseSuperSpace(terminal, profile, key, spaces, kind, project);
                });
            } catch (IOException | JSONException error) {
                runOnUiThread(() -> {
                    if (!loading.isShowing() || !sameWorkspaceReview(terminal, key, profile)) return;
                    loading.dismiss();
                    var failure = new AlertDialog.Builder(this).setTitle("Couldn’t load Omnix spaces")
                            .setMessage("Check your connection and sign-in, then try again.")
                            .setNegativeButton("Close", null);
                    if (kind != null) failure.setPositiveButton("Desktop snapshot", (d, i) -> openReview(kind, terminal));
                    failure.show();
                });
            }
        });
    }

    private boolean sameWorkspaceReview(TerminalClient.Terminal terminal, String key, WorkspaceProfile profile) {
        return !isFinishing() && !isDestroyed() && connected && workspaceStorageKey(terminal).equals(key)
                && workspaceProfile != null && workspaceProfile.id().equals(profile.id());
    }

    private void rememberSpace(String key, OmnixWorkspaceDirectory.Space space) {
        getPreferences(MODE_PRIVATE).edit().putString(key + ":space", space.id())
                .putString(key + ":spaceName", space.name()).apply();
        if (terminalResults != null) refreshTerminalRows();
    }

    private void chooseSuperSpace(TerminalClient.Terminal terminal, WorkspaceProfile profile, String key,
                                  List<OmnixWorkspaceDirectory.Space> spaces, String kind, OmnixWorkspaceDirectory.Project project) {
        var roots = spaces.stream().filter(space -> space.parentID().isEmpty()).collect(java.util.stream.Collectors.toList());
        var picker = new AlertDialog.Builder(this).setTitle("Choose a super space")
                .setNegativeButton("Cancel", null);
        if (roots.isEmpty()) picker.setMessage("No super spaces are available on this Omnix account.");
        else picker.setItems(roots.stream().map(OmnixWorkspaceDirectory.Space::name).toArray(String[]::new),
                (dialog, index) -> chooseSubspace(terminal, profile, key, spaces, roots.get(index), kind, project));
        if (project != null && !project.space().isEmpty()) picker.setPositiveButton("Disconnect", (d, i) ->
                confirmSpaceChange(terminal, profile, key, project, null, null));
        if (kind != null) picker.setNeutralButton("Desktop snapshot", (d, i) -> openReview(kind, terminal));
        picker.show();
    }

    private void chooseSubspace(TerminalClient.Terminal terminal, WorkspaceProfile profile, String key,
                                 List<OmnixWorkspaceDirectory.Space> spaces, OmnixWorkspaceDirectory.Space space,
                                 String kind, OmnixWorkspaceDirectory.Project project) {
        var children = spaces.stream().filter(child -> child.parentID().equals(space.id())).collect(java.util.stream.Collectors.toList());
        var picker = new AlertDialog.Builder(this).setTitle(space.name()).setNegativeButton("Cancel", null)
                .setPositiveButton(project == null ? "Browse here" : "Link this space", (d, i) -> {
                    if (project == null) {
                        if (!sameWorkspaceReview(terminal, key, profile)) return;
                        showOmnixItems(terminal, profile, space, kind == null ? "Tasks" : kind);
                    } else confirmSpaceChange(terminal, profile, key, project, space, kind);
                });
        if (children.isEmpty()) picker.setMessage("Link " + terminal.workspaceName() + " to this Omnix space.");
        else picker.setItems(children.stream().map(OmnixWorkspaceDirectory.Space::name).toArray(String[]::new),
                (d, i) -> chooseSubspace(terminal, profile, key, spaces, children.get(i), kind, project));
        picker.show();
    }

    private void confirmSpaceChange(TerminalClient.Terminal terminal, WorkspaceProfile profile, String key,
                                    OmnixWorkspaceDirectory.Project project, OmnixWorkspaceDirectory.Space space, String kind) {
        if (!sameWorkspaceReview(terminal, key, profile)) return;
        String next = space == null ? "" : space.id();
        Runnable save = () -> updateProject(terminal, profile, key, project.space(), next, null, null, false, () -> {
            if (space == null) {
                getPreferences(MODE_PRIVATE).edit().remove(key + ":space").remove(key + ":spaceName").apply();
                if (terminalResults != null) refreshTerminalRows();
                pushToast("Space disconnected.");
            } else {
                rememberSpace(key, space);
                if (kind == null) pushToast("Linked " + space.name() + " to " + terminal.workspaceName() + ".");
                else showOmnixItems(terminal, profile, space, kind);
            }
        });
        if (space == null || (project.hasWork() && !project.space().equals(next))) {
            new AlertDialog.Builder(this).setTitle(space == null ? "Disconnect this space?" : "Change space?")
                    .setMessage("This removes the project’s previous task and issue links on all devices. The original work stays in Omnix.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Continue", (d, i) -> save.run()).show();
        } else save.run();
    }

    private void updateProject(TerminalClient.Terminal terminal, WorkspaceProfile profile, String key, String previous,
                               String space, String kind, String item, boolean assign, Runnable done) {
        if (!sameWorkspaceReview(terminal, key, profile)) return;
        var saving = new AlertDialog.Builder(this).setMessage("Saving to Omnix…").setCancelable(false).show();
        discovery.execute(() -> {
            String failure = null;
            try {
                workspaceDirectory.change(profile.workspaceSession(), terminal.workspaceID(), previous, space, kind, item, assign);
            } catch (IOException | JSONException error) {
                failure = error instanceof OmnixWorkspaceDirectory.LinkError ? error.getMessage()
                        : "Couldn’t confirm the link. Refresh the workspace and try again.";
            }
            String message = failure;
            runOnUiThread(() -> {
                if (!saving.isShowing()) return;
                saving.dismiss();
                if (!sameWorkspaceReview(terminal, key, profile)) return;
                if (message != null) pushToast(message);
                else done.run();
            });
        });
    }

    private void showOmnixItems(TerminalClient.Terminal terminal, WorkspaceProfile profile,
                                OmnixWorkspaceDirectory.Space space, String kind) {
        String key = workspaceStorageKey(terminal);
        LinearLayout body = column();
        body.setPadding(dp(18), dp(8), dp(18), dp(14));
        TextView message = label("Loading " + kind.toLowerCase(java.util.Locale.ROOT) + "…", 15, colors.secondary());
        body.addView(message);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        var dialog = new AlertDialog.Builder(this).setTitle(reviewTitle(kind) + " · " + space.name())
                .setView(scroll).setNegativeButton("Close", null)
                .setNeutralButton("Desktop snapshot", (d, i) -> openReview(kind, terminal))
                .setPositiveButton("Refresh", (d, i) -> showOmnixItems(terminal, profile, space, kind)).show();
        discovery.execute(() -> {
            try {
                OmnixWorkspaceDirectory.Project saved;
                try { saved = workspaceDirectory.link(profile.workspaceSession(), terminal.workspaceID()); }
                catch (OmnixWorkspaceDirectory.LinksUnavailable unavailable) { saved = null; }
                var project = saved;
                if (project != null && (!project.active() || !space.id().equals(project.space()))) throw new IOException("Space changed");
                var items = workspaceDirectory.items(profile.workspaceSession(), space, kind);
                runOnUiThread(() -> {
                    if (!dialog.isShowing() || !sameWorkspaceReview(terminal, key, profile)) return;
                    showOmnixItemRows(body, message, terminal, items, kind, space, "", project, profile, key);
                });
            } catch (IOException | JSONException error) {
                runOnUiThread(() -> {
                    if (!dialog.isShowing() || !sameWorkspaceReview(terminal, key, profile)) return;
                    message.setText("Couldn’t load this Omnix space. Check your sign-in or open the desktop snapshot.");
                });
            }
        });
    }

    private void showOmnixItemRows(LinearLayout body, TextView message, TerminalClient.Terminal terminal,
                                   List<OmnixWorkspaceDirectory.Item> items, String kind, OmnixWorkspaceDirectory.Space space,
                                   String repository, OmnixWorkspaceDirectory.Project project, WorkspaceProfile profile, String key) {
        if (body.getChildCount() > 1) body.removeViews(1, body.getChildCount() - 1);
        var repositories = items.stream().map(OmnixWorkspaceDirectory.Item::repository)
                .filter(name -> !name.isBlank()).distinct().sorted().collect(java.util.stream.Collectors.toList());
        if (repositories.size() > 1) {
            var choices = new ArrayList<String>();
            choices.add("All repositories");
            choices.addAll(repositories);
            place(body, button(repository.isEmpty() ? "All repositories" : repository, false, () ->
                    new AlertDialog.Builder(this).setTitle("GitHub repository")
                            .setItems(choices.toArray(new String[0]), (d, i) ->
                                    showOmnixItemRows(body, message, terminal, items, kind, space, i == 0 ? "" : choices.get(i), project, profile, key))
                            .setNegativeButton("Cancel", null).show()), 10);
        }
        var shown = items.stream().filter(item -> repository.isEmpty() || repository.equals(item.repository()))
                .collect(java.util.stream.Collectors.toList());
        message.setText(shown.isEmpty()
                ? ("GitHub".equals(kind) ? "No GitHub issues are synced to this Omnix space."
                        : "No " + kind.toLowerCase(java.util.Locale.ROOT) + " in this space.")
                : shown.size() + " in " + space.name());
        for (var item : shown) {
            Uri uri = Uri.parse(item.url());
            if (allowedReviewLink(kind, uri)) {
                boolean linked = project != null && project.assigned(kind, item.id());
                boolean assignable = project != null && (kind.equals("Tasks") || kind.equals("GitHub"));
                Button action = button((assignable && linked ? "Linked · " : "") + item.title(), false, () -> {
                    if (!assignable) { workLinkActions(terminal, item.title(), uri); return; }
                    new AlertDialog.Builder(this).setTitle(item.title())
                            .setItems(new String[]{linked ? "Unlink from project" : "Link to this project", "Open, save or share"},
                                    (d, i) -> {
                                        if (i == 1) { workLinkActions(terminal, item.title(), uri); return; }
                                        updateProject(terminal, profile, key, space.id(), space.id(), kind, item.id(), !linked, () -> {
                                            if (!body.isAttachedToWindow()) return;
                                            var ids = kind.equals("Tasks") ? project.tasks() : project.issues();
                                            if (linked) ids.remove(item.id()); else ids.add(item.id());
                                            showOmnixItemRows(body, message, terminal, items, kind, space, repository, project, profile, key);
                                        });
                                    }).setNegativeButton("Cancel", null).show();
                });
                action.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                place(body, action, 10);
            } else place(body, heading(item.title(), 16), 12);
            String details = item.repository().isBlank() ? item.status() : item.repository() + " · " + item.status();
            if (!details.isBlank()) place(body, label(details, 13, colors.secondary()), 2);
        }
    }

    private void workLinkActions(TerminalClient.Terminal terminal, String name, Uri uri) {
        String key = workspaceStorageKey(terminal) + ":links";
        var links = savedWork(key);
        boolean saved = links.has(uri.toString());
        var dialog = new AlertDialog.Builder(this).setTitle(name)
                .setItems(new String[]{"Open link", saved ? "Remove from saved work" : "Save to this workspace", "Share link"},
                        (view, index) -> {
                            if (!connected || !key.equals(workspaceStorageKey(terminal) + ":links")) return;
                            if (index == 0) {
                                try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); }
                                catch (android.content.ActivityNotFoundException unavailable) { pushToast("Install a browser to open this link."); }
                            } else if (index == 1) {
                                if (saved) links.remove(uri.toString());
                                else {
                                    if (links.length() >= 100) { pushToast("Remove a saved link before adding another."); return; }
                                    try { links.put(uri.toString(), name); }
                                    catch (JSONException invalid) { return; }
                                }
                                getPreferences(MODE_PRIVATE).edit().putString(key, links.toString()).apply();
                                pushToast(saved ? "Link removed." : "Saved on this phone for " + terminal.workspaceName() + ".");
                            } else {
                                Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                                        .putExtra(Intent.EXTRA_TEXT, name + "\n" + uri);
                                startActivity(Intent.createChooser(share, "Share work link"));
                            }
                        });
        dialog.setNegativeButton("Close", null).show();
    }

    private JSONObject savedWork(String key) {
        try { return new JSONObject(getPreferences(MODE_PRIVATE).getString(key, "{}")); }
        catch (JSONException error) { return new JSONObject(); }
    }

    private void showSavedWork(TerminalClient.Terminal terminal) {
        var links = savedWork(workspaceStorageKey(terminal) + ":links");
        var urls = new ArrayList<String>();
        links.keys().forEachRemaining(urls::add);
        var popup = new AlertDialog.Builder(this).setTitle("Saved work · " + terminal.workspaceName())
                .setNegativeButton("Close", null);
        if (urls.isEmpty()) popup.setMessage("Links you save for this workspace appear here.");
        else popup.setItems(urls.stream().map(url -> links.optString(url)).toArray(String[]::new),
                (dialog, index) -> {
                    String url = urls.get(index);
                    workLinkActions(terminal, links.optString(url), Uri.parse(url));
                });
        popup.show();
    }

    private void showTerminal() {
        TerminalClient.Terminal terminal = selectedTerminal();
        panel = Panel.DEVICES;
        page(terminal == null ? "Terminal" : terminal.title(), "Back", this::goBackToTerminals, true);
        Button latest = terminalButton("↓", "Jump to latest", this::jumpToLatest);
        latest.setVisibility(View.GONE);
        FrameLayout viewport = new FrameLayout(this);
        content.addView(viewport, new LinearLayout.LayoutParams(-1, 0, 1));
        outputScroll = new TerminalScrollView(this);
        outputScroll.setFillViewport(true);
        historyGeneration++;
        loadingHistory = false;
        historyCursor = "";
        outputScroll.onEarlier(this::loadEarlier);
        View.OnScrollChangeListener refreshJump = (view, x, y, oldX, oldY) ->
                latest.setVisibility(outputScroll.canScrollVertically(1) || outputWidth.getScrollX() > 0
                        ? View.VISIBLE : View.GONE);
        outputScroll.setOnScrollChangeListener(refreshJump);
        outputScroll.setBackgroundColor(TERMINAL_BACKGROUND);
        viewport.addView(outputScroll, new FrameLayout.LayoutParams(-1, -1));
        var jump = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END | Gravity.BOTTOM);
        jump.setMargins(dp(8), dp(8), dp(8), dp(8));
        viewport.addView(latest, jump);
        outputWidth = new TerminalScrollView.Width(this);
        outputWidth.setOnScrollChangeListener(refreshJump);
        outputWidth.setFillViewport(true);
        outputScroll.addView(outputWidth);
        output = new TerminalScrollView.Output(this);
        output.setText("Loading terminal…");
        output.setTextColor(TERMINAL_TEXT);
        output.setTextSize(terminalTextSize);
        renderedFrame = null;
        output.setTypeface(Typeface.MONOSPACE);
        output.setPadding(dp(16), dp(16), dp(16), dp(16));
        wrapTerminal = getSharedPreferences("omux-display", MODE_PRIVATE).getBoolean("wrap", false);
        attachOutput();
        LinearLayout composer = column();
        composer.setBackgroundColor(TERMINAL_BACKGROUND);
        composer.setPadding(dp(10), dp(4), dp(10), dp(8));
        content.addView(composer);
        status = label("", 13, TERMINAL_MUTED);
        status.setVisibility(View.GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        composer.addView(status);
        HorizontalScrollView toolbar = new HorizontalScrollView(this);
        toolbar.setHorizontalScrollBarEnabled(false);
        keys = new LinearLayout(this);
        toolbar.addView(keys);
        if (client != null && client.isViewOnly()) {
            place(composer, label(client.accessNotice(), 14, TERMINAL_MUTED), 4);
        } else if (requiresMac(terminal)) {
            place(composer, label("Review this request in Omux on your computer.", 14, TERMINAL_MUTED), 4);
        } else if (!nativeAction.isEmpty()) {
            var guidance = label("question".equals(nativeAction)
                    ? "Open queued questions, then review Codex’s choices in the terminal."
                    : terminal != null && terminal.permissionReview() != null
                            ? "Check the command above, then review the request."
                            : "Review the request in Codex. Use the arrow keys and Return to choose.", 14, TERMINAL_MUTED);
            place(composer, guidance, 4);
        }
        approvalChoices = null;
        choiceLabel = null;
        reviewButton = null;
        boolean structuredApproval = terminal != null && terminal.permissionReview() != null
                && terminal.canApproveCodexPermission() && canWrite(terminal);
        if (structuredApproval) {
            choiceLabel = label("", 14, TERMINAL_TEXT);
            choiceLabel.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            place(composer, choiceLabel, 4);
            toolbar.removeView(keys);
            keys.setGravity(Gravity.CENTER_VERTICAL);
            keys.addView(terminalButton("↑", "Previous permission option", () -> moveChoice(-1)), dp(48), dp(48));
            var down = new LinearLayout.LayoutParams(dp(48), dp(48));
            down.setMargins(dp(6), 0, dp(10), 0);
            keys.addView(terminalButton("↓", "Next permission option", () -> moveChoice(1)), down);
            reviewButton = button("Review request", true, () -> showCommandPermission(terminal));
            keys.addView(reviewButton, new LinearLayout.LayoutParams(0, -2, 1));
            place(composer, keys, 6);
            moveChoice(0);
        } else if ("permission".equals(nativeAction)) {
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
        toolbar.setVisibility(canWrite(terminal) && !structuredApproval ? View.VISIBLE : View.GONE);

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
        input.setBackground(background(TERMINAL_CONTROL, 24, false));
        input.setTextColor(TERMINAL_TEXT);
        input.setHintTextColor(TERMINAL_MUTED);
        input.setPadding(dp(16), 0, dp(12), 0);
        row.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        inputExpanded = false;
        expandInput = terminalButton("↗", "Expand command editor", this::toggleExpandedInput);
        expandInput.setContentDescription("Expand command editor");
        var expandSpace = new LinearLayout.LayoutParams(dp(48), dp(48));
        expandSpace.setMarginStart(dp(6));
        row.addView(expandInput, expandSpace);
        send = button("question".equals(nativeAction) ? "Type" : replyAttention == null ? "Send" : "Reply",
                true, this::sendCommand);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.leftMargin = dp(6);
        send.setBackground(background(0xffb8d9ff, 24, true));
        send.setTextColor(0xff11233b);
        row.addView(send, params);
        if (!canWrite(terminal) || (!nativeAction.isEmpty() && !"question".equals(nativeAction))) row.setVisibility(View.GONE);
        place(composer, row, 4);
        content.setFocusableInTouchMode(true);
        content.requestFocus();
        updateTerminal(null);
    }

    private void loadEarlier() {
        if (client == null || currentId == null || loadingHistory || historyCursor.isEmpty()
                || output.hasSelection() || requiresMac(selectedTerminal()) || !nativeAction.isEmpty()) return;
        var attempt = client;
        String id = currentId;
        String cursor = historyCursor;
        int generation = historyGeneration;
        loadingHistory = true;
        network.execute(() -> {
            try {
                TerminalFrame page = attempt.earlier(id, cursor);
                runOnUiThread(() -> {
                    if (generation != historyGeneration) return;
                    loadingHistory = false;
                    if (client != attempt || !id.equals(currentId) || !cursor.equals(historyCursor)
                            || panel != Panel.DEVICES || !active || outputScroll.isTouching()
                            || output.hasSelection() || outputScroll.getScrollY() > outputScroll.getHeight()
                            || requiresMac(selectedTerminal()) || !nativeAction.isEmpty()) return;
                    historyCursor = page.historyCursor();
                    if (page.text().isEmpty() || page.text().length() + output.length() > 4_000_000) {
                        historyCursor = "";
                        pushToast("Start of available history");
                        return;
                    }
                    outputScroll.beforePrepend();
                    displayOutput(new android.text.SpannableStringBuilder(page.text()).append(output.getText()));
                });
            } catch (IOException | JSONException error) {
                runOnUiThread(() -> {
                    if (generation != historyGeneration) return;
                    loadingHistory = false;
                    if (client == attempt && id.equals(currentId)) pushToast("Earlier output unavailable. Try again.");
                });
            }
        });
    }

    private void jumpToLatest() {
        historyGeneration++;
        loadingHistory = false;
        if (output.getText() instanceof android.text.Spannable text) android.text.Selection.removeSelection(text);
        outputScroll.latest();
        scheduleRefresh(0);
    }

    private void displayOutput(CharSequence text) {
        output.setText(TerminalScrollView.alignRows(text, output.getPaint(), wrapTerminal));
    }

    private void attachOutput() {
        outputWidth.removeAllViews();
        outputScroll.removeAllViews();
        output.setHorizontallyScrolling(!wrapTerminal);
        if (wrapTerminal) {
            outputScroll.addView(output, new FrameLayout.LayoutParams(-1, -2));
        } else {
            outputScroll.addView(outputWidth);
            outputWidth.addView(output);
        }
    }

    private Button terminalButton(String text, String description, Runnable action) {
        Button b = button(text, false, action);
        b.setContentDescription(description);
        b.setTooltipText(description);
        b.setTextColor(TERMINAL_TEXT);
        b.setTextSize(20);
        b.setPadding(0, 0, 0, 0);
        b.setBackground(background(TERMINAL_CONTROL, 24, true));
        return b;
    }

    private void terminalHeader(LinearLayout bar, String heading, Runnable backAction) {
        var terminal = selectedTerminal();
        bar.setBackgroundColor(TERMINAL_BACKGROUND);
        bar.setPadding(dp(10), 0, dp(10), 0);
        bar.addView(terminalButton("‹", "Back to workspaces", backAction), dp(48), dp(48));
        title = label(heading, 15, TERMINAL_TEXT);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setGravity(Gravity.CENTER);
        title.setBackground(background(TERMINAL_CONTROL, 24, true));
        title.setPadding(dp(12), 0, dp(12), 0);
        title.setTooltipText("Current folder");
        title.setOnClickListener(v -> {
            var selected = selectedTerminal();
            if (selected == null) return;
            String path = selected.directory();
            new AlertDialog.Builder(this).setTitle("Current folder").setMessage(path)
                    .setPositiveButton("Close", null).setNeutralButton("Copy path", (d, i) ->
                            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Folder", path))).show();
        });
        var space = new LinearLayout.LayoutParams(0, dp(48), 1);
        space.setMargins(dp(10), 0, dp(10), 0);
        bar.addView(title, space);
        if (terminal != null && workspacePanes(terminals, "").getOrDefault(terminal.workspaceID(), List.of()).size() > 1) {
            var panes = terminalButton("", "Switch panes, currently terminal " + terminal.paneNumber(), () -> choosePane(terminal));
            panes.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_omux_panes, 0, 0, 0);
            var icon = panes.getCompoundDrawablesRelative()[0].mutate();
            icon.setTint(TERMINAL_TEXT);
            panes.setPadding((dp(48) - icon.getIntrinsicWidth()) / 2, 0, 0, 0);
            bar.addView(panes, dp(48), dp(48));
        }
        Button options = terminalButton("•••", "Terminal options", () -> {});
        options.setBackground(background(Color.TRANSPARENT, 24, true));
        options.setOnClickListener(this::showTerminalOptions);
        bar.addView(options, dp(48), dp(48));
    }

    private void updateTerminal(TerminalFrame screen) {
        TerminalClient.Terminal terminal = selectedTerminal();
        if (commandReviewDialog != null && (terminal == null || !terminal.running() || !canWrite(terminal)
                || terminal.permissionReview() == null || !terminal.canApproveCodexPermission()
                || screen == null || renderedFrame == null || !matchesReview(terminal)
                || !screen.approvalAttention().equals(renderedFrame.approvalAttention())
                || !screen.reviewToken().equals(renderedFrame.reviewToken()))) {
            dismissCommandReview();
        }
        if (terminal == null) {
            output.setText("Terminal closed.");
            renderedFrame = null;
        } else if (requiresMac(terminal)) {
            output.setText("Review this permission or sign-in request on your computer.");
            renderedFrame = null;
        } else {
            title.setText(terminal.title());
            if (screen != null && !screen.equals(renderedFrame)
                    && (renderedFrame == null || !outputScroll.reading(output)
                        || !screen.reviewToken().equals(renderedFrame.reviewToken())
                        || !java.util.Objects.equals(screen.approvalAttention(), renderedFrame.approvalAttention()))) {
                outputScroll.beforeFrame(followOutput);
                if (reviewButton != null && (renderedFrame == null
                        || !screen.reviewToken().equals(renderedFrame.reviewToken())
                        || !screen.approvalAttention().equals(renderedFrame.approvalAttention())
                        || !screen.text().equals(renderedFrame.text()))) {
                    approvalChoices = screen.command().isEmpty() ? null : ApprovalChoices.parse(screen.text());
                    moveChoice(0);
                }
                renderedFrame = screen;
                historyCursor = screen.historyCursor();
                output.setTextColor(screen.textColor());
                outputScroll.setBackgroundColor(screen.canvasColor());
                displayOutput(screen.styledText());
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
        if (nativeAction.isEmpty() && replyAttention == null && client != null) {
            String grant = client.trustedSession();
            send.setText(grant == null || phoneApproval.isUnlocked(client, grant, approvalClock()) ? "Send" : "Unlock");
        }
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

    private void moveChoice(int direction) {
        if (approvalChoices != null) approvalChoices.move(direction);
        choiceLabel.setText(approvalChoices == null ? "" : approvalChoices.label());
        choiceLabel.setVisibility(approvalChoices == null ? View.GONE : View.VISIBLE);
        for (int i = 0; i < 2; i++) keys.getChildAt(i).setVisibility(approvalChoices == null ? View.GONE : View.VISIBLE);
        reviewButton.setText(approvalChoices != null && approvalChoices.current() == ApprovalChoices.Choice.DESKTOP
                ? "On computer only" : "Review request");
    }

    private void key(String name, String value) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.rightMargin = dp(6);
        String caption = switch (name) {
            case "Up" -> "↑";
            case "Down" -> "↓";
            case "Left" -> "←";
            case "Right" -> "→";
            case "Return" -> "↵";
            default -> name;
        };
        Button key = terminalButton(caption, name, () -> submit(value, null));
        if (caption.length() > 1) key.setTextSize(14);
        key.setPadding(dp(8), 0, dp(8), 0);
        key.setBackground(new android.graphics.drawable.InsetDrawable(background(TERMINAL_CONTROL, 10, true),
                0, dp(5), 0, dp(5)));
        keys.addView(key, params);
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

    private void submit(String value, String draft) { submit(value, draft, null); }

    private void submit(String value, String draft, String receivedPath) {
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
        String grant = attempt.trustedSession();
        boolean needsVerification = grant != null || "permission".equals(nativeAction);
        if (needsVerification && !phoneApproval.isUnlocked(attempt, grant, approvalClock())) {
            verifyPhone(attempt, grant, () -> {
                if (terminal.id().equals(currentId)) {
                    updateTerminal(null);
                    showInputStatus("Phone verified. Tap again to send.");
                }
            });
            return;
        }
        if (reply != null) pendingReplies.put(key, reply);
        sending = true;
        showInputStatus(null);
        updateTerminal(null);
        network.execute(() -> {
            try {
                checkUnlock(attempt, grant);
                if (needsVerification && grant == null && !phoneApproval.use(attempt, null, approvalClock())) {
                    throw new TerminalClient.Rejected("Phone locked. Verify again to send.");
                }
                if (receivedPath != null) attempt.pasteReceived(terminal.id(), receivedPath, grant);
                else if (reply == null) attempt.send(terminal.id(), value, actionAttention, grant);
                else attempt.reply(terminal.id(), reply.attention(), reply.id(), value, grant);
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
                            showInputStatus("Reply accepted by your computer.");
                        } else if (actionAttention != null && draft != null) {
                            showInputStatus("Text entered on your computer. Review it in Codex before pressing Return.");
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
                    showInputStatus(accepted ? "Reply accepted by your computer."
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

    private void resumeWorkspace() {
        terminalToResume = currentId != null && selectedTerminal() != null && !accountConnection
                ? draftKey(currentId) : null;
        returnToWorkspace();
    }

    private void page(String heading, String action, Runnable perform) {
        page(heading, action, perform, false);
    }

    private void page(String heading, String action, Runnable perform, boolean terminalPage) {
        back.setEnabled(panel != Panel.DEVICES || (connected ? currentId != null : client != null));
        profileImage = null;
        notificationBell = null;
        unreadBadge = null;
        terminalResults = null;
        sessionSummary = null;
        inboxTab = null;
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
        var bars = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        bars.setAppearanceLightStatusBars(!terminalPage && colors == Palette.LIGHT);
        bars.setAppearanceLightNavigationBars(!terminalPage && colors == Palette.LIGHT);
        root.setBackgroundColor(terminalPage ? TERMINAL_BACKGROUND : colors.background());
        if (Build.VERSION.SDK_INT < 35) {
            getWindow().setStatusBarColor(terminalPage ? TERMINAL_BACKGROUND : colors.background());
            getWindow().setNavigationBarColor(terminalPage ? TERMINAL_BACKGROUND : colors.background());
        }
        if (terminalPage) {
            terminalHeader(bar, heading, perform);
            content.addView(bar, new LinearLayout.LayoutParams(-1, dp(64)));
            setContentView(root);
            root.requestApplyInsets();
            return;
        }
        boolean modeHome = panel == Panel.DEVICES && currentId == null;
        boolean backAction = "Back".equals(action);
        Button mode = button(backAction ? "Back" : "Omnix", false, backAction ? perform : this::resumeWorkspace);
        mode.setContentDescription(backAction ? "Back" : "Return to Omnix");
        mode.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_chevron_back, 0, 0, 0);
        mode.getCompoundDrawablesRelative()[0].mutate().setTint(colors.text());
        mode.setCompoundDrawablePadding(dp(4));
        mode.setBackground(background(Color.TRANSPARENT, 20, true));
        mode.setPadding(0, 0, dp(6), 0);
        bar.addView(mode);
        title = label(heading.isEmpty() ? "Omux" : heading, 17, colors.text());
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        LinearLayout.LayoutParams titleSpace = new LinearLayout.LayoutParams(0, -2, 1);
        titleSpace.leftMargin = dp(10);
        titleSpace.rightMargin = dp(8);
        bar.addView(title, titleSpace);
        if (backAction && panel == Panel.DEVICES) {
            bar.addView(button("Omnix", false, this::resumeWorkspace));
        } else if (backAction && panel == Panel.NOTIFICATIONS) {
            bar.addView(notificationMenu("Notification options", this::notificationOptions));
        } else if (backAction) {
            bar.addView(new View(this), new LinearLayout.LayoutParams(dp(68), 1));
        } else if (action != null) {
            Button command = button(action, false, perform);
            if (modeHome) {
                // Reserve room for notifications and account on narrow phones.
                title.setText("");
                command.setPadding(dp(8), 0, dp(8), 0);
                command.setMinWidth(dp(48));
            }
            bar.addView(command);
        }
        if (modeHome) {
            notificationBell = new android.widget.ImageButton(this);
            notificationBell.setImageResource(R.drawable.ic_terminal_notifications);
            notificationBell.setColorFilter(colors.text());
            notificationBell.setBackground(background(Color.TRANSPARENT, 24, true));
            notificationBell.setTooltipText("Omux notifications");
            notificationBell.setOnClickListener(view -> showNotifications());
            FrameLayout bell = new FrameLayout(this);
            bell.addView(notificationBell, new FrameLayout.LayoutParams(-1, -1));
            unreadBadge = label("", 11, Color.WHITE);
            unreadBadge.setGravity(Gravity.CENTER);
            unreadBadge.setMinWidth(dp(19));
            unreadBadge.setMinHeight(dp(19));
            unreadBadge.setPadding(dp(4), 0, dp(4), 0);
            unreadBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            unreadBadge.setBackground(background(Section.NOTIFICATIONS.light, 12, false));
            bell.addView(unreadBadge, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.TOP));
            bar.addView(bell, new LinearLayout.LayoutParams(dp(48), dp(48)));
            updateNotificationBell();
        }
        if (action == null || modeHome) bar.addView(accountAvatar());
        content.addView(bar, new LinearLayout.LayoutParams(-1, dp(56)));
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
        if (!embedded.automatic()) embedded.stop();
        if (currentLaunch == null && isTaskRoot()) {
            Intent workspace = getPackageManager().getLaunchIntentForPackage(getPackageName());
            if (workspace != null) startActivity(workspace.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION));
        }
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0);
        finish();
        if (Build.VERSION.SDK_INT < 34) overridePendingTransition(0, 0);
    }

    private SentFiles sentFiles() {
        return new SentFiles(getSharedPreferences("omux-sent-files", MODE_PRIVATE), accountID(), deviceID);
    }

    private void showSentFiles(boolean inTerminal) {
        SentFiles history = sentFiles();
        var files = history.entries();
        String target = currentId;
        TerminalClient connection = client;
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("Sent to this computer")
                .setNegativeButton("Close", null);
        if (files.isEmpty()) {
            dialog.setMessage("Files uploaded from this phone will appear here.").show();
            return;
        }
        CharSequence[] rows = new CharSequence[files.size()];
        for (int i = 0; i < files.size(); i++) {
            var file = files.get(i);
            String date = android.text.format.DateUtils.getRelativeTimeSpanString(file.time()).toString();
            rows[i] = new java.io.File(file.path().replace('\\', '/')).getName() + "\n" + (file.temporary() ? "Temporary · " : "") + date;
        }
        dialog.setItems(rows, (list, index) -> {
            var file = files.get(index);
            String path = file.path();
            var detail = new AlertDialog.Builder(this).setTitle(new java.io.File(path.replace('\\', '/')).getName())
                    .setMessage(path + (file.temporary() ? "\n\nTemporary files last up to 15 minutes while access remains active." : ""))
                    .setNegativeButton("Back", (d, i) -> showSentFiles(inTerminal))
                    .setNeutralButton("Copy path", (d, i) -> getSystemService(ClipboardManager.class)
                            .setPrimaryClip(ClipData.newPlainText("computer path", path)));
            if (inTerminal && canWrite(selectedTerminal()) && selectedTerminal().running()) {
                detail.setPositiveButton("Paste in terminal", (d, i) -> {
                    if (connection != client || target == null || !target.equals(currentId)
                            || !history.matches(accountID(), deviceID) || !canWrite(selectedTerminal())
                            || !selectedTerminal().running() || sending || replyAttention != null
                            || !hasCurrentApprovalScreen() || pendingReplies.containsKey(draftKey(target))
                            || !nativeAction.isEmpty() || file.expired()) {
                        pushToast("Open the original writable terminal and check the file is still available.");
                        return;
                    }
                    if (SentFiles.windows(path)) submit("", null, path);
                    else submit(file.quotedPath(), null);
                });
            }
            detail.show();
        }).setNeutralButton("Clear history", (d, i) -> history.clear()).show();
    }

    private void showTerminalOptions(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        TerminalClient.Terminal terminal = selectedTerminal();
        if (terminal != null && terminal.supportsWorkspaceUploads() && terminal.running() && canWrite(terminal)) {
            menu.getMenu().add("Upload files").setOnMenuItemClickListener(item -> { pickWorkspaceUploads(); return true; });
        }
        menu.getMenu().add("Start Omnix CLI").setOnMenuItemClickListener(item -> {
            confirmOmnixCli(terminal.id());
            return true;
        }).setEnabled(canStartOmnixCli(terminal));
        menu.getMenu().add("Phone previews").setOnMenuItemClickListener(item -> {
            choosePreview();
            return true;
        });
        if (terminal != null && terminal.supportsAttachments()) {
            menu.getMenu().add("Paste temporary file into terminal").setOnMenuItemClickListener(item -> {
                attachmentTarget = draftKey(terminal.id());
                try { attachmentPicker.launch("*/*"); }
                catch (android.content.ActivityNotFoundException unavailable) {
                    attachmentTarget = null;
                    showInputStatus("There’s no file picker available.");
                }
                return true;
            }).setEnabled(!sending);
        }
        menu.getMenu().add("Sent files").setOnMenuItemClickListener(item -> {
            showSentFiles(true);
            return true;
        }).setEnabled(deviceID != null);
        menu.getMenu().add("Wrap long lines").setCheckable(true).setChecked(wrapTerminal)
                .setOnMenuItemClickListener(item -> {
                    wrapTerminal = !wrapTerminal;
                    getSharedPreferences("omux-display", MODE_PRIVATE).edit().putBoolean("wrap", wrapTerminal).apply();
                    outputScroll.beforeFrame(followOutput);
                    attachOutput();
                    displayOutput(output.getText());
                    return true;
                });
        menu.getMenu().add("Return to Omnix").setOnMenuItemClickListener(item -> {
            resumeWorkspace();
            return true;
        });
        menu.getMenu().add("Copy output").setOnMenuItemClickListener(item -> {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Terminal output", output.getText().toString()));
            return true;
        });
        if (!historyCursor.isEmpty() && nativeAction.isEmpty()) {
            menu.getMenu().add("Earlier output").setOnMenuItemClickListener(item -> {
                outputScroll.scrollTo(0, 0);
                loadEarlier();
                return true;
            });
        }
        menu.getMenu().add("Jump to latest").setOnMenuItemClickListener(item -> {
            jumpToLatest();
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
                .setMessage("Run omnix in this desktop terminal. Make sure it’s at a shell prompt.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Run omnix", (dialog, which) -> {
                    if (terminalId.equals(currentId) && canStartOmnixCli(selectedTerminal())) submit("omnix\r", null);
                    else if (terminalId.equals(currentId)) showInputStatus("This terminal can’t accept the command right now.");
                })
                .show();
    }

    private static String reviewTitle(String kind) {
        return switch (kind) {
            case "GitHub" -> "GitHub issues";
            case "Changes" -> "Git changes";
            default -> kind;
        };
    }

    private void openReview(String kind, TerminalClient.Terminal terminal) {
        var attempt = client;
        if (attempt == null || !connected) return;
        String reviewKey = kind + ":" + terminal.id();
        LinearLayout body = column();
        body.setPadding(dp(16), dp(8), dp(16), dp(12));
        TextView status = label("Loading shared snapshot…", 15, colors.secondary());
        body.addView(status);
        place(body, label("Refresh checks the latest snapshot shared from your desktop; it doesn’t change your workspace.",
                13, colors.secondary()), 8);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setBackgroundColor(colors.surface());
        scroll.addView(body);
        var dialog = new AlertDialog.Builder(this).setTitle(reviewTitle(kind) + " · " + terminal.title()).setView(scroll)
                .setNegativeButton("Close", null).setPositiveButton("Refresh", (d, i) -> openReview(kind, terminal)).show();
        network.execute(() -> {
            try {
                var response = attempt.review(terminal.id(), kind);
                var rows = response.getJSONArray("reviewRows");
                runOnUiThread(() -> {
                    if (!dialog.isShowing() || isDestroyed() || isFinishing()) return;
                    if (attempt != client || !connected) { dialog.dismiss(); return; }
                    long checkedAt = System.currentTimeMillis();
                    lastSuccessfulReviewAt.put(reviewKey, checkedAt);
                    status.setText(reviewSuccess(terminal.workspacePath(), checkedAt));
                    if ("Changes".equals(kind)) {
                        var row = rows.optJSONArray(0);
                        if (row == null) { status.setText(reviewSuccess(terminal.workspacePath(), checkedAt)
                                + "\nNo shared changes."); return; }
                        place(body, heading(row.optString(0) + "  " + row.optString(2), 17), 10);
                        if (!attempt.isViewOnly() && response.has("reviewID")) {
                            var actions = new LinearLayout(this);
                            for (String target : new String[]{"Commit", "PR"}) {
                                actions.addView(button(target + " draft", false, () -> composeProposal(
                                        attempt, terminal.id(), response.optString("reviewID"), target)),
                                        new LinearLayout.LayoutParams(0, -2, 1));
                            }
                            place(body, actions, 8);
                        }
                        renderPatch(body, row.optString(1));
                    } else {
                        for (int i = 0; i < rows.length(); i++) {
                            var row = rows.optJSONArray(i);
                            if (row == null) continue;
                            android.net.Uri uri = android.net.Uri.parse(row.optString(0));
                            if (!allowedReviewLink(kind, uri)) continue;
                            if (i == 0 && "GitHub".equals(kind)) {
                                var repo = uri.getPathSegments();
                                var all = new android.net.Uri.Builder().scheme("https").authority("github.com")
                                        .appendPath(repo.get(0)).appendPath(repo.get(1)).appendPath("issues")
                                        .appendQueryParameter("q", "is:issue").build();
                                place(body, button("All repository issues ↗", true, () -> {
                                    try { startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, all)); }
                                    catch (android.content.ActivityNotFoundException e) { status.setText("Install a browser to open GitHub."); }
                                }), 10);
                            }
                            String title = row.optString(1);
                            String meta = "GitHub".equals(kind) ? "#" + uri.getLastPathSegment() + " · " + row.optString(2) : kind;
                            place(body, label(meta, 13, colors.secondary()), 16);
                            TextView item = label(title, 16, colors.text());
                            item.setTextIsSelectable(true);
                            place(body, item, 4);
                            place(body, button("Open, save or share", false,
                                    () -> workLinkActions(terminal, title, uri)), 8);
                            divider(body);
                        }
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!dialog.isShowing() || isDestroyed()) return;
                    String message = e.getMessage();
                    if (e instanceof java.io.EOFException || e instanceof SocketTimeoutException
                            || e instanceof java.net.SocketException) {
                        message = "Desktop unavailable";
                    }
                    status.setText(reviewError(kind, message, lastSuccessfulReviewAt.get(reviewKey)));
                });
            }
        });
    }

    static String reviewError(String kind, String message) {
        return reviewError(kind, message, null);
    }

    static String reviewError(String kind, String message, Long lastSuccessfulAt) {
        String hint;
        if (message == null || "Disconnected".equals(message) || "Terminal unavailable".equals(message)
                || "Desktop unavailable".equals(message)) {
            hint = "Desktop unavailable. Reconnect to your Mac, then tap Refresh to check the latest shared snapshot.";
        } else if ("On your Mac open GitHub or Changes in this workspace and choose Share with phone.".equals(message)) {
            String step = switch (kind) {
                case "Tasks", "Decisions", "Initiatives" -> "open Omnix → " + kind + " and select your Omnix workspace";
                case "Changes" -> "open Changes and select a diff";
                default -> "open GitHub and load issues";
            };
            hint = "No current " + kind + " snapshot. A new desktop share is needed the first time and again after "
                    + "the previous share expires. On your Mac, select this workspace, " + step
                    + ", then choose Share with phone. Tap Refresh here to check the new share.";
        } else {
            hint = message;
        }
        if (lastSuccessfulAt != null) {
            hint += "\nLast successful refresh: " + reviewTimestamp(lastSuccessfulAt);
        }
        return hint;
    }

    static String reviewSuccess(String workspacePath, long checkedAt) {
        return "Last successful refresh: " + reviewTimestamp(checkedAt) + "  ·  " + workspacePath;
    }

    static String reviewTimestamp(long timestamp) {
        return java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                .format(new java.util.Date(timestamp));
    }

    static boolean allowedReviewLink(String kind, android.net.Uri uri) {
        if (!"https".equals(uri.getScheme()) || uri.getUserInfo() != null || uri.getPort() != -1
                || uri.getHost() == null || uri.getPath() == null) return false;
        return switch (kind) {
            case "GitHub" -> "github.com".equals(uri.getHost()) && uri.getPath().matches("/[^/]+/[^/]+/issues/[0-9]+");
            case "Tasks", "Decisions", "Initiatives" ->
                    "www.omni-x.co.in".equals(uri.getEncodedAuthority()) && uri.getFragment() == null
                    && ("/" + kind.toLowerCase(java.util.Locale.ROOT)).equals(uri.getEncodedPath())
                    && uri.getEncodedQuery() != null
                    && uri.getEncodedQuery().matches("id=[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}");
            default -> false;
        };
    }

    private void composeProposal(TerminalClient attempt, String terminal, String snapshot, String kind) {
        LinearLayout form = column();
        form.setPadding(dp(18), dp(10), dp(18), dp(12));
        form.setBackgroundColor(colors.surface());
        EditText title = field("Title", false);
        EditText description = field("Description", false);
        description.setSingleLine(false);
        description.setMinLines(3);
        description.setMaxLines(6);
        description.setGravity(Gravity.TOP);
        form.addView(title);
        place(form, description, 10);
        var status = label("Review and confirm on your Mac. Sending a draft does not publish it.", 14, colors.secondary());
        place(form, status, 10);
        var dialog = new AlertDialog.Builder(this).setTitle(kind + " draft").setView(form)
                .setNegativeButton("Close", null).setPositiveButton("Send draft", null).show();
        var send = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        send.setOnClickListener(v -> {
            String summary = title.getText().toString().trim();
            if (summary.isEmpty() || summary.length() > 200) { title.setError("Enter 1–200 characters"); return; }
            String grant = attempt.trustedSession();
            if (needsUnlock(attempt, grant, () -> { if (dialog.isShowing()) send.performClick(); })) return;
            String text = summary + "\n" + description.getText();
            send.setEnabled(false);
            title.setEnabled(false);
            description.setEnabled(false);
            network.execute(() -> {
                try {
                    if (attempt != client) throw new java.io.IOException("Reconnect first.");
                    checkUnlock(attempt, grant);
                    attempt.propose(terminal, snapshot, kind, text, grant);
                    runOnUiThread(() -> status.setText("Sent. On Mac choose Changes → "
                            + ("PR".equals(kind) ? "Draft PR" : "Commit") + " → Import phone draft."));
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        status.setText(e.getMessage());
                        send.setEnabled(true);
                        title.setEnabled(true);
                        description.setEnabled(true);
                    });
                }
            });
        });
    }

    void renderPatch(LinearLayout body, String patch) {
        String[] lines = patch.split("\n", -1);
        LinearLayout page = column();
        place(body, page, 8);
        renderPatchPage(page, lines, 0);
        place(body, button("Copy diff", false, () -> getSystemService(ClipboardManager.class)
                .setPrimaryClip(ClipData.newPlainText("Git diff", patch))), 12);
    }

    private void renderPatchPage(LinearLayout body, String[] lines, int first) {
        body.removeAllViews();
        int end = Math.min(first + 100, lines.length);
        if (lines.length > 100) {
            var pager = new LinearLayout(this);
            Button before = button("Previous", false, () -> renderPatchPage(body, lines, first - 100));
            Button after = button("Next", false, () -> renderPatchPage(body, lines, end));
            before.setEnabled(first > 0);
            after.setEnabled(end < lines.length);
            pager.addView(before);
            var range = label((first + 1) + "–" + end + " / " + lines.length, 13, colors.text());
            range.setGravity(Gravity.CENTER);
            pager.addView(range, new LinearLayout.LayoutParams(0, -1, 1));
            pager.addView(after);
            body.addView(pager);
        }
        var code = new android.text.SpannableStringBuilder();
        boolean dark = Color.red(colors.surface()) < 128;
        int line = first;
        while (line < end) {
            String text = lines[line];
            if (text.length() > 4000) text = text.substring(0, 4000) + "… [copy for full line]";
            int start = code.length();
            code.append(String.valueOf(++line)).append("  ").append(text).append("\n");
            int color = text.startsWith("+") ? (dark ? 0xff80eab1 : 0xff006838)
                    : text.startsWith("-") ? (dark ? 0xffff9f99 : 0xffae2530)
                    : text.startsWith("@@") || text.startsWith("diff --git") ? (dark ? 0xff90cafa : 0xff175a9c)
                    : colors.text();
            code.setSpan(new android.text.style.ForegroundColorSpan(color), start, code.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        TextView output = label("", 14, colors.text());
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextIsSelectable(true);
        output.setLineSpacing(dp(4), 1);
        output.setText(code);
        HorizontalScrollView horizontal = new HorizontalScrollView(this);
        horizontal.addView(output);
        place(body, horizontal, 12);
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
                        builder.setMessage("Share a listening port from the workspace’s ports menu on your computer.");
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
            browserPreview = new PreviewBridge(connectedRoutes, port, client.embedded);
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
        new android.app.AlertDialog.Builder(this).setTitle("Upload to Mac · " + terminal.limitMB() + " MB per file")
                .setItems(new String[] {"Photos and videos", "Files"}, (dialog, index) -> {
                    uploadTarget = target;
                    try {
                        if (index == 0) {
                            uploadPhotoPicker.launch(new androidx.activity.result.PickVisualMediaRequest.Builder()
                                    .setMediaType(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageAndVideo.INSTANCE)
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
        form.addView(label("Destination on computer\n" + terminal.directory(), 14, colors.text()));
        form.addView(folder);
        form.addView(label("Save and paste inserts the computer path in the terminal. Review it before pressing Enter.", 14, colors.secondary()));
        new android.app.AlertDialog.Builder(this).setTitle("Upload " + files.size() + (files.size() == 1 ? " file" : " files"))
                .setView(form).setNegativeButton("Cancel", null)
                .setNeutralButton("Save only", (dialog, button) ->
                        uploadNext(target, files, 0, folder.getText().toString(), "ask", false))
                .setPositiveButton("Save and paste", (dialog, button) ->
                        uploadNext(target, files, 0, folder.getText().toString(), "ask", true)).show();
    }

    private void uploadNext(DraftKey target, List<Uri> files, int index, String folder, String conflict, boolean paste) {
        TerminalClient.Terminal terminal = selectedTerminal();
        TerminalClient attempt = client;
        if (attempt == null || terminal == null || !target.equals(draftKey(terminal.id()))
                || !terminal.supportsWorkspaceUploads() || !terminal.running() || !canWrite(terminal) || sending) return;
        if (index >= files.size()) return;
        String grant = attempt.trustedSession();
        if (needsUnlock(attempt, grant, () -> uploadNext(target, files, index, folder, conflict, paste))) return;
        sending = true;
        SentFiles history = sentFiles();
        String progressLabel = "Uploading " + (index + 1) + " of " + files.size();
        showInputStatus(progressLabel + "…");
        updateTerminal(null);
        network.execute(() -> {
            String name = "This file";
            TerminalClient.Upload uploaded = null;
            String error = null;
            boolean uncertain = false;
            Uri file = files.get(index);
            try {
                name = attachmentName(file, terminal.limitMB());
                try (var stream = getContentResolver().openInputStream(file)) {
                    if (stream == null) throw new java.io.FileNotFoundException();
                    checkUnlock(attempt, grant);
                    uploaded = attempt.upload(terminal.id(), name, folder, conflict, paste, grant, stream, terminal.limitMB(), bytes -> runOnUiThread(() -> {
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
                error = "Delivery couldn’t be confirmed. Check the folder on your computer before retrying.";
                uncertain = true;
            }
            String fileName = name;
            String savedName = uploaded == null ? null : uploaded.path();
            if (savedName != null) history.add(savedName, false);
            String receipt = uploaded == null ? "" : (uploaded.pasted() ? "Pasted · " :
                    paste ? "Saved without pasting · " : "Saved · ") + savedName;
            String message = error;
            String retryConflict = uncertain ? "ask" : conflict;
            runOnUiThread(() -> {
                if (client != attempt) return;
                sending = false;
                if (!terminal.id().equals(currentId) || panel != Panel.DEVICES || isFinishing()) {
                    if (savedName != null) pushToast(receipt);
                    return;
                }
                updateTerminal(null);
                Runnable next = () -> uploadNext(target, files, index + 1, folder, "ask", paste);
                if (message != null) {
                    showInputStatus(message);
                    new android.app.AlertDialog.Builder(this).setTitle(fileName).setMessage(message)
                            .setNegativeButton("Skip", (dialog, button) -> next.run())
                            .setPositiveButton("Retry", (dialog, button) -> uploadNext(target, files, index, folder, retryConflict, paste))
                            .show();
                } else if (savedName == null) {
                    new android.app.AlertDialog.Builder(this).setTitle("A file named " + fileName + " already exists")
                            .setItems(new String[] {"Keep both", "Replace", "Skip"}, (dialog, choice) -> {
                                if (choice == 2) next.run();
                                else uploadNext(target, files, index, folder, choice == 0 ? "keepBoth" : "replace", paste);
                            }).show();
                } else {
                    showInputStatus(receipt);
                    next.run();
                }
            });
        });
    }

    private void sendAttachment(Uri file, TerminalClient.Terminal terminal, boolean shared) {
        TerminalClient attempt = client;
        if (attempt == null || terminal == null || !terminal.running() || !terminal.supportsAttachments() || sending || !canWrite(terminal)) return;
        String grant = attempt.trustedSession();
        if (needsUnlock(attempt, grant, () -> {
            if (terminal.id().equals(currentId)) sendAttachment(file, terminal, shared);
        })) return;
        sending = true;
        SentFiles history = sentFiles();
        showInputStatus("Sending attachment…");
        updateTerminal(null);
        network.execute(() -> {
            String notice;
            boolean sent = false;
            try {
                String name = attachmentName(file, terminal.limitMB());
                try (var stream = getContentResolver().openInputStream(file)) {
                    if (stream == null) throw new java.io.FileNotFoundException();
                    checkUnlock(attempt, grant);
                    String path = attempt.attach(terminal.id(), name, grant, stream, terminal.limitMB(), bytes -> runOnUiThread(() -> {
                        if (client == attempt && terminal.id().equals(currentId) && panel == Panel.DEVICES)
                            showInputStatus("Sending · " + ((bytes + 1023) / 1024) + " KB");
                    }));
                    history.add(path, true);
                }
                sent = true;
                notice = "Pasted a temporary computer path for " + name + ". Send within 15 minutes.";
            } catch (TerminalClient.Rejected error) {
                notice = error.getMessage();
            } catch (java.io.FileNotFoundException | SecurityException unavailable) {
                notice = "Couldn’t open this file. Choose it again.";
            } catch (IOException | JSONException interrupted) {
                notice = "Attachment delivery wasn’t confirmed. Check the desktop terminal before sending again.";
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

    private String attachmentName(Uri file, int limitMB) throws TerminalClient.Rejected {
        String name = "Attachment";
        String column = android.provider.OpenableColumns.DISPLAY_NAME;
        try (var metadata = getContentResolver().query(file,
                new String[] { android.provider.OpenableColumns.SIZE }, null, null, null)) {
            if (metadata != null && metadata.moveToFirst() && !metadata.isNull(0)
                    && metadata.getLong(0) > limitMB * 1024 * 1024)
                throw new TerminalClient.Rejected("File exceeds " + limitMB + " MB. Trim the video or choose a smaller file.");
        } catch (IllegalArgumentException unsupported) {
            // The streaming limit still applies when size is unknown.
        }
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

    private void pageHeading(LinearLayout container, Section section, String details) {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageResource(section.icon);
        icon.setColorFilter(accent(section));
        icon.setBackground(background(tint(section), 14, false));
        icon.setPadding(dp(10), dp(10), dp(10), dp(10));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(icon, new LinearLayout.LayoutParams(dp(46), dp(46)));
        TextView title = heading(section.title, section == Section.TERMINAL ? 23 : 27);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        var space = new LinearLayout.LayoutParams(0, -2, 1);
        space.setMarginStart(dp(12));
        header.addView(title, space);
        container.addView(header);
        if (details != null) place(container, label(details, 15, colors.secondary()), 12);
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
        field.setBackground(background(colors.surface(), 16, false));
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
        button.setBackground(background(primary ? colors.action() : colors.surface(), 20, true));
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
