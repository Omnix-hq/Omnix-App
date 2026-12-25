package app.omux.android;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import org.bouncycastle.tls.BasicTlsPSKIdentity;
import org.bouncycastle.tls.CipherSuite;
import org.bouncycastle.tls.PSKTlsClient;
import org.bouncycastle.tls.ProtocolVersion;
import org.bouncycastle.tls.TlsClientProtocol;
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

final class TerminalClient implements Closeable {
    private static final int TIMEOUT_MS = 8000;
    private static final int FRAME_LIMIT = 1_048_576;
    volatile EmbeddedNetwork.Route embedded;
    private volatile Socket socket = new Socket();
    private boolean closed;
    private ConnectionFailure.Stage stage = ConnectionFailure.Stage.ROUTE;
    ConnectionFailure.Stage stage() { return stage; }
    private static final String KEY_ALIAS = "omux-device-proof-v2";
    // Network.framework supplies an empty exporter context. TLS 1.2 distinguishes it from an absent context.
    private static final byte[] EXPORTER_CONTEXT = new byte[0];
    private static final String PROOF_LABEL = "EXPORTER-omux-device-proof-v2";
    private static final String CONFIRMATION_LABEL = "EXPORTER-omux-pairing-confirmation-v2";
    private byte[] proof;
    private String pairingCode;
    private String computerName = "";
    String computerName() { return computerName; }
    private volatile String trustedSession;
    String trustedSession() { return trustedSession; }

    private volatile boolean viewOnly = true;
    private volatile String accessNotice = "View-only access";
    String accessNotice() { return accessNotice; }
    private InputStream input;
    private OutputStream output;

    record PermissionReview(String summary, String token) {}

    record Terminal(String id, String title, String directory, String workspacePath, String branch, int limitMB, boolean running, String activity, String attentionId,
                    boolean supportsAttachments, String codexAction, boolean requiresMacReview,
                    boolean canApproveCodexPermission, boolean supportsWorkspaceUploads, PermissionReview permissionReview,
                    String workspaceID, String workspaceName, int paneNumber) {
        String status() {
            if (!running) return "Exited";
            return switch (activity) {
                case "blocked" -> switch (codexAction) {
                    case "question" -> "Codex has a question";
                    case "permission" -> "Codex needs permission";
                    case "auth" -> "Codex needs sign-in";
                    default -> "Needs input";
                };
                case "done" -> "Done";
                case "idle" -> "Idle";
                case "error" -> "Failed";
                default -> "Running";
            };
        }

        boolean inInbox() {
            return running && ("blocked".equals(activity) || "error".equals(activity));
        }
    }

    Pairing connect(Pairing pairing) throws IOException, JSONException {
        return connect(pairing, code -> {});
    }

    Pairing connect(Pairing pairing, Consumer<String> onPairingCode) throws IOException, JSONException {
        try {
            stage = ConnectionFailure.Stage.DEVICE_KEY;
            KeyStore.PrivateKeyEntry identity = deviceIdentity();
            establish(socket, pairing);
            Pairing credential = pairing;
            if (pairing.invitation()) {
                onPairingCode.accept(pairingCode);
                socket.setSoTimeout(125_000);
                byte[] publicKey = SubjectPublicKeyInfo.getInstance(identity.getCertificate().getPublicKey().getEncoded())
                        .getPublicKeyData().getBytes();
                JSONObject reply = request("redeem", null, Base64.getEncoder().encodeToString(publicKey));
                String encoded = reply.getString("pairingKey");
                int port = reply.getInt("pairingPort");
                if (port < 1 || port > 65535 || !encoded.matches("[A-Za-z0-9+/]{43}=")) {
                    throw new IOException("Invalid pairing response.");
                }
                credential = new Pairing(pairing.host(), port, Base64.getDecoder().decode(encoded), false);
                Socket next;
                synchronized (this) {
                    if (closed) throw new IOException("Pairing was cancelled.");
                    socket.close();
                    next = new Socket();
                    socket = next;
                }
                establish(next, credential);
            }
            stage = ConnectionFailure.Stage.DEVICE_KEY;
            Signature signature = Signature.getInstance("SHA256withECDSA");
            signature.initSign(identity.getPrivateKey());
            signature.update(proof);
            String signedProof = Base64.getEncoder().encodeToString(signature.sign());
            stage = ConnectionFailure.Stage.AUTHENTICATION;
            JSONObject authentication = request("authenticate", null, signedProof);
            if (!authentication.getBoolean("accepted")) throw new IOException("The Mac rejected this device.");
            viewOnly = authentication.optBoolean("viewOnly", true);
            if (authentication.opt("computerName") instanceof String name) {
                computerName = name.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", "").strip();
                if (computerName.length() > 120) computerName = "";
            }
            stage = ConnectionFailure.Stage.WORKSPACES;
            return credential;
        } catch (GeneralSecurityException error) {
            throw new IOException("The phone couldn’t access its Omux pairing key.", error);
        }
    }

    boolean isViewOnly() { return viewOnly; }

    private static synchronized KeyStore.PrivateKeyEntry deviceIdentity() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(KEY_ALIAS)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build());
            generator.generateKeyPair();
        }
        KeyStore.Entry entry = store.getEntry(KEY_ALIAS, null);
        if (entry instanceof KeyStore.PrivateKeyEntry key) return key;
        throw new GeneralSecurityException("Device key unavailable");
    }

    private void establish(Socket socket, Pairing pairing) throws IOException {
        if (embedded != null) embedded.connect(socket, pairing, TIMEOUT_MS);
        else {
            stage = ConnectionFailure.Stage.SOCKET;
            socket.connect(new InetSocketAddress(pairing.host(), pairing.port()), TIMEOUT_MS);
        }
        stage = ConnectionFailure.Stage.SECURE_CHANNEL;
        socket.setSoTimeout(TIMEOUT_MS);
        socket.setTcpNoDelay(true);

        TlsClientProtocol tls = new TlsClientProtocol(socket.getInputStream(), socket.getOutputStream());
        tls.connect(new PSKTlsClient(new BcTlsCrypto(new SecureRandom()),
                new BasicTlsPSKIdentity("omux-mobile-v2", pairing.key())) {
            @Override
            protected ProtocolVersion[] getSupportedVersions() {
                return ProtocolVersion.TLSv12.only();
            }

            @Override
            protected int[] getSupportedCipherSuites() {
                return new int[] {CipherSuite.TLS_ECDHE_PSK_WITH_CHACHA20_POLY1305_SHA256};
            }

            @Override
            public void notifyHandshakeComplete() throws IOException {
                super.notifyHandshakeComplete();
                proof = context.exportKeyingMaterial(PROOF_LABEL, EXPORTER_CONTEXT, 32);
                byte[] digits = context.exportKeyingMaterial(CONFIRMATION_LABEL, EXPORTER_CONTEXT, 4);
                long value = 0;
                for (byte digit : digits) value = (value << 8) | (digit & 255L);
                pairingCode = String.format(Locale.ROOT, "%06d", value % 1_000_000);
            }
        });

        input = new BufferedInputStream(tls.getInputStream());
        output = tls.getOutputStream();
    }

    List<Integer> previewPorts() throws IOException, JSONException {
        var response = request("list", null, null);
        // Mac build 209 only includes preview grants in the dedicated response.
        if (!response.has("previewPorts") && response.optBoolean("supportsReview", false)) {
            response = request("previewList", null, null);
        }
        var ports = response.optJSONArray("previewPorts");
        var result = new ArrayList<Integer>();
        if (ports != null) {
            for (int index = 0; index < ports.length(); index++) {
                int port = ports.optInt(index, 0);
                if (port > 0 && port <= 65535) result.add(port);
            }
        }
        return result;
    }

    void openPreview(int port) throws IOException, JSONException {
        request("previewOpen", null, null, null, null, null, port);
        socket.setSoTimeout(0);
    }

    InputStream previewInput() { return input; }
    OutputStream previewOutput() { return output; }

    private volatile boolean supportsReview;

    JSONObject review(String terminal, String kind) throws IOException, JSONException {
        if (!supportsReview) throw new IOException("Update Omux on your Mac and reconnect to view shared reviews.");
        return request("reviewSnapshot", terminal, null, null, null, null, 0,
                new JSONObject().put("reviewKind", kind));
    }

    void propose(String terminal, String snapshot, String kind, String draft, String grant) throws IOException, JSONException {
        byte[] data = draft.getBytes(StandardCharsets.UTF_8);
        if (isViewOnly() || data.length == 0 || data.length > 16000) throw new Rejected("Use a writable device and a draft under 16 KB.");
        JSONObject reply = request("reviewProposal", terminal, Base64.getEncoder().encodeToString(data),
                null, snapshot, null, 0, new JSONObject().put("reviewKind", kind).put("trustedSession", grant));
        if (!reply.optBoolean("accepted")) throw new Rejected("Refresh Changes and try again.");
    }

    List<Terminal> sessions() throws IOException, JSONException {
        JSONObject response = request("list", null, null);
        supportsReview = response.optBoolean("supportsReview", false);
        return decodeSessions(response.getJSONArray("sessions"));
    }

    static List<Terminal> decodeSessions(JSONArray items) throws JSONException {
        var counts = new java.util.HashMap<String, Integer>();
        List<Terminal> terminals = new ArrayList<>(items.length());
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.getJSONObject(index);
            String directory = item.getString("directory");
            String path = item.optString("workspacePath", directory);
            String title = item.optString("workspaceName", "").strip();
            if (title.isBlank()) title = new java.io.File(path.replace('\\', '/')).getName();
            if (title.isBlank()) title = "Workspace";
            String workspaceID = item.isNull("workspaceID") ? path : item.optString("workspaceID", path);
            if (workspaceID.isBlank()) workspaceID = path;
            String workspaceName = title;
            int number = counts.merge(workspaceID, 1, Integer::sum);
            if (number > 1) title += " · " + number;
            JSONObject review = item.optJSONObject("commandPermissionReview");
            PermissionReview permission = review == null ? null
                    : new PermissionReview(review.getString("summary"), review.getString("token"));
            terminals.add(new Terminal(item.getString("id"), title,
                    directory, path, item.optString("gitBranch", ""),
                    item.optInt("uploadLimitBytes") >= 64 * 1024 * 1024 ? 64 : 16, item.getBoolean("isRunning"),
                    item.optString("activity", ""), item.optString("attentionID", ""),
                    item.optBoolean("supportsAttachments"), item.optString("codexAction", ""), item.optBoolean("requiresMacReview"),
                    item.optBoolean("canApproveCodexPermission"), item.optBoolean("supportsWorkspaceUploads"), permission,
                    workspaceID, workspaceName, number));
        }
        return terminals;
    }

    TerminalFrame earlier(String id, String cursor) throws IOException, JSONException {
        JSONObject page = request("screen", id, null, null, null, null, 0,
                new JSONObject().put("historyBefore", cursor)).getJSONObject("screen");
        if (page.getJSONArray("lines").length() != 0 || page.has("appearance")) {
            throw new Rejected("The screen changed. Return to live output.");
        }
        return TerminalFrame.decode(page);
    }

    TerminalFrame screen(String id) throws IOException, JSONException {
        return TerminalFrame.decode(request("screen", id, null).getJSONObject("screen"));
    }

    void pasteReceived(String id, String path, String grant) throws IOException, JSONException {
        JSONObject reply = request("pasteReceived", id, null, null, null, null, 0,
                new JSONObject().put("uploadedPath", path).put("trustedSession", grant));
        if (!reply.optBoolean("accepted")) throw new Rejected("Couldn’t paste the saved path.");
    }

    void send(String id, String value, String attention, String grant) throws IOException, JSONException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0 || bytes.length > 65_536) {
            throw new Rejected("Terminal input must be between 1 and 65,536 bytes.");
        }
        if (grant != null && !grant.equals(trustedSession)) throw new Rejected("Trust changed. Retry.");
        request("input", id, Base64.getEncoder().encodeToString(bytes), attention, null, null, 0,
                new JSONObject().put("trustedSession", grant));
    }

    String attach(String terminal, String name, String grant, InputStream file, int limitMB, java.util.function.IntConsumer progress) throws IOException, JSONException {
        request("attachmentStart", terminal, null, null, null, name, 0, new JSONObject().put("trustedSession", grant));
        return transfer(terminal, grant, file, limitMB, progress).optString("uploadedPath", "");
    }

    record Upload(String path, boolean pasted) {}

    Upload upload(String terminal, String name, String folder, String conflict, boolean paste, String grant, InputStream file, int limitMB,
                  java.util.function.IntConsumer progress) throws IOException, JSONException {
        request("attachmentStart", terminal, null, null, null, name, 0,
                new JSONObject().put("trustedSession", grant).put("uploadFolder", folder).put("uploadConflict", conflict).put("pasteUpload", paste));
        JSONObject result = transfer(terminal, grant, file, limitMB, progress);
        if (result.optBoolean("uploadNameConflict")) return null;
        return new Upload(result.optString("uploadedPath", result.getString("uploadedName")), result.optBoolean("pastedUpload"));
    }

    private JSONObject transfer(String terminal, String grant, InputStream file, int limitMB, java.util.function.IntConsumer progress)
            throws IOException, JSONException {
        final int limit = limitMB * 1024 * 1024;
        byte[] buffer = new byte[256 * 1024];
        try {
            int total = 0;
            // Keep large files below the Mac's per-peer request limit.
            long nextChunk = 0;
            for (int count; (count = file.read(buffer)) != -1; ) {
                if (count == 0) continue;
                if (total > limit - count) throw new Rejected("Choose a file up to " + limitMB + " MB.");
                total += count;
                var bytes = java.util.Arrays.copyOf(buffer, count);
                long delay = nextChunk - android.os.SystemClock.elapsedRealtime();
                if (delay > 0) android.os.SystemClock.sleep(delay);
                nextChunk = android.os.SystemClock.elapsedRealtime() + 40;
                request("attachmentChunk", terminal, Base64.getEncoder().encodeToString(bytes), null, null, null, 0,
                        new JSONObject().put("trustedSession", grant));
                progress.accept(total);
            }
            return request("attachmentFinish", terminal, null, null, null, null, 0, new JSONObject().put("trustedSession", grant));
        } catch (IOException | JSONException error) {
            try { request("attachmentCancel", terminal, null); } catch (IOException | JSONException ignored) {}
            throw error;
        }
    }

    private JSONObject request(String operation, String sessionId, String bytes) throws IOException, JSONException {
        return request(operation, sessionId, bytes, null, null);
    }

    void decideCommandPermission(Terminal terminal, boolean approve, String grant) throws IOException, JSONException {
        if (!java.util.Objects.equals(grant, trustedSession)) throw new Rejected("Trust changed. Retry.");
        JSONObject decision = new JSONObject().put("approvalToken", terminal.permissionReview().token())
                .put("approveCommand", approve).put("trustedSession", grant);
        JSONObject reply = request("commandPermission", terminal.id(), null, terminal.attentionId(), null,
                null, 0, decision);
        if (!reply.optBoolean("accepted")) throw new IOException("Missing permission decision receipt.");
    }

    void reply(String terminal, String attention, String replyId, String text, String grant) throws IOException, JSONException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0 || bytes.length > 65_536) throw new Rejected("Enter a reply of up to 64 KiB.");
        JSONObject response = request("reply", terminal, Base64.getEncoder().encodeToString(bytes), attention, replyId, null, 0,
                new JSONObject().put("trustedSession", grant));
        if (!response.getBoolean("accepted")) throw new IOException("Reply receipt missing");
    }

    boolean wasAccepted(String terminal, String attention, String replyId) throws IOException, JSONException {
        return request("receipt", terminal, null, attention, replyId).getBoolean("accepted");
    }

    private JSONObject request(String operation, String sessionId, String bytes, String attentionId, String replyId)
            throws IOException, JSONException {
        return request(operation, sessionId, bytes, attentionId, replyId, null);
    }

    private JSONObject request(String operation, String sessionId, String bytes, String attentionId, String replyId,
                               String attachmentName) throws IOException, JSONException {
        return request(operation, sessionId, bytes, attentionId, replyId, attachmentName, 0);
    }

    private JSONObject request(String operation, String sessionId, String bytes, String attentionId, String replyId,
                               String attachmentName, int previewPort) throws IOException, JSONException {
        return request(operation, sessionId, bytes, attentionId, replyId, attachmentName, previewPort, new JSONObject());
    }

    private JSONObject request(String operation, String sessionId, String bytes, String attentionId, String replyId,
                               String attachmentName, int previewPort, JSONObject request) throws IOException, JSONException {
        String id = UUID.randomUUID().toString();
        request.put("id", id).put("operation", operation)
                .put("sessionID", sessionId).put("bytes", bytes)
                .put("attentionID", attentionId).put("replyID", replyId).put("attachmentName", attachmentName);
        if ("screen".equals(operation)) request.put("includeAppearance", true).put("includeScrollback", true);
        if (previewPort > 0) request.put("previewPort", previewPort);
        output.write((request + "\n").getBytes(StandardCharsets.UTF_8));
        output.flush();

        int previous = socket.getSoTimeout();
        int timeout = responseTimeout(operation, previous);
        if (timeout != previous) socket.setSoTimeout(timeout);
        ByteArrayOutputStream frame;
        try {
            frame = readFrame();
        } finally {
            if (timeout != previous && !socket.isClosed()) socket.setSoTimeout(previous);
        }

        JSONObject reply = new JSONObject(new String(frame.toByteArray(), StandardCharsets.UTF_8));
        if (!id.equalsIgnoreCase(reply.getString("id"))) throw new IOException("Unexpected reply");
        if (reply.has("error")) throw new Rejected(reply.getString("error"));
        if ("list".equals(operation)) {
            trustedSession = reply.optString("trustedSession", null);
            viewOnly = reply.optBoolean("viewOnly", viewOnly);
            accessNotice = reply.optString("accessNotice", "View-only access");
        }
        return reply;
    }

    static int responseTimeout(String operation, int current) {
        // Allow time for a person to review a single action. Never replay it.
        return switch (operation) {
            case "input", "reply", "commandPermission", "attachmentStart", "pasteReceived" ->
                    Math.max(current, 120_000);
            default -> current;
        };
    }

    private ByteArrayOutputStream readFrame() throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        for (int value; (value = input.read()) != '\n'; ) {
            if (value == -1) throw new EOFException();
            if (frame.size() == FRAME_LIMIT) throw new IOException("Reply too large");
            frame.write(value);
        }
        return frame;
    }

    @Override
    public synchronized void close() {
        closed = true;
        try {
            socket.close();
        } catch (IOException ignored) {
            // Closing is best effort. The socket is never reused.
        }
    }

    static final class Rejected extends IOException {
        Rejected(String message) {
            super("Desktop approval denied or expired.".equals(message)
                    ? "Action denied or expired. Check the approval prompt on your unlocked Mac when you retry."
                    : message);
        }
    }
}
