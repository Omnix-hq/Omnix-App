package app.omux.android;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

/** Foreground-only private node. Never sends a disconnect to the system VPN. */
public final class EmbeddedNetwork implements Application.ActivityLifecycleCallbacks {
    private static EmbeddedNetwork instance;
    private final Application app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final java.util.Set<Runnable> observers = new java.util.HashSet<>();
    private final Runnable background = () -> {
        if (running()) {
            stop();
            refresh();
        }
    };
    private int visible;
    private boolean authorizing;
    private boolean automaticSession;
    private final File executable;
    private volatile boolean running;
    private volatile Route route;
    private Process process;
    private Uri login;
    private int generation;
    private String status = "Connect just Omux without starting the device VPN.";

    private EmbeddedNetwork(Application app) {
        this.app = app;
        executable = new File(app.getApplicationInfo().nativeLibraryDir, "libomuxnet.so");
        app.registerActivityLifecycleCallbacks(this);
    }

    public static EmbeddedNetwork install(Application app) {
        if (instance == null) instance = new EmbeddedNetwork(app);
        return instance;
    }

    void observe(Runnable callback) { observers.add(callback); }
    void removeObserver(Runnable callback) { observers.remove(callback); }
    private void refresh() { for (Runnable callback : new java.util.ArrayList<>(observers)) callback.run(); }

    boolean automatic() {
        return app.getSharedPreferences("tailscale", 0).getBoolean("private-while-open", false);
    }

    void setAutomatic(boolean enabled) {
        app.getSharedPreferences("tailscale", 0).edit().putBoolean("private-while-open", enabled).apply();
        if (enabled) {
            automaticSession = true;
            connectIfNeeded();
        } else if (automaticSession) stop();
        refresh();
    }

    private void connectIfNeeded() {
        if (!available() || running || !automatic() || visible == 0) return;
        if (TailscaleSession.hasActiveVPN(app)) {
            status = "Using the existing VPN. Omux will leave it connected.";
            refresh();
            return;
        }
        automaticSession = true;
        start();
    }

    @Override public void onActivityStarted(Activity activity) {
        main.removeCallbacks(background);
        authorizing = false;
        if (++visible == 1) connectIfNeeded();
    }

    @Override public void onActivityStopped(Activity activity) {
        // Registration can occur after a different entry activity already started.
        if (visible > 0 && --visible == 0 && running) {
            // Allow activity transitions and a bounded trip to the sign-in browser.
            main.postDelayed(background, authorizing && login != null ? 120_000 : 900);
        }
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityResumed(Activity activity) {}
    @Override public void onActivityPaused(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
    @Override public void onActivityDestroyed(Activity activity) {}

    boolean available() { return executable.canExecute(); }
    boolean running() { return running; }
    String status() { return status; }
    boolean needsLogin() { return login != null; }

    void signIn(Activity activity) {
        if (login == null) return;
        try { activity.startActivity(new Intent(Intent.ACTION_VIEW, login)); authorizing = true; }
        catch (android.content.ActivityNotFoundException ignored) {
            status = "Install a browser to sign in.";
            refresh();
        }
    }

    void confirm(Activity activity) {
        new AlertDialog.Builder(activity).setTitle("Connect Omux to Tailscale?")
            .setMessage("This adds omux-phone to your private network and saves its identity on this phone. Only Omux uses this connection. Stop it in Account or by closing Omux.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Connect", (dialog, which) -> start()).show();
    }

    private void start() {
        if (running || !available() || visible == 0) return;
        running = true;
        status = "Connecting…";
        int current = ++generation;
        refresh();
        File home = app.getNoBackupFilesDir();
        new Thread(() -> {
            Process child = null;
            try {
                ProcessBuilder builder = new ProcessBuilder(executable.getPath());
                builder.environment().clear();
                builder.environment().put("HOME", home.getPath());
                builder.environment().put("TMPDIR", home.getPath());
                builder.environment().put("PATH", "/system/bin");
                builder.redirectError(new File("/dev/null"));
                child = builder.start();
                Process started = child;
                main.post(() -> {
                    if (current == generation) process = started;
                    else started.destroy();
                });
                try (BufferedReader lines = new BufferedReader(new InputStreamReader(
                        child.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = lines.readLine()) != null) {
                        String message = line;
                        main.post(() -> {
                            if (current == generation) receive(message);
                        });
                    }
                }
            } catch (IOException | SecurityException ignored) {
                // Never log the sign-in URL or bridge key.
            } finally {
                if (child != null) child.destroy();
                main.post(() -> {
                    if (current != generation) return;
                    stop();
                    status = "Connection ended. Check your network and reconnect.";
                    refresh();
                });
            }
        }, "Omux private network").start();
    }

    private void receive(String line) {
        if (line.startsWith("login ")) {
            Uri url = Uri.parse(line.substring(6));
            if (!"https".equals(url.getScheme()) || !"login.tailscale.com".equals(url.getAuthority())) return;
            login = url;
            status = "Sign in with your Mac’s Tailscale account.";
        } else if (line.equals("approval required")) {
            login = null;
            status = "Waiting for administrator approval";
        } else if (line.matches("bridge [0-9]{1,5} [a-f0-9]{64}")) {
            String[] fields = line.split(" ");
            byte[] key = new byte[32];
            for (int i = 0; i < key.length; i++)
                key[i] = (byte) Integer.parseInt(fields[2].substring(i * 2, i * 2 + 2), 16);
            route = new Route(Integer.parseInt(fields[1]), key);
            login = null;
            status = "Connected · Open Devices to pair your computer.";
            if (visible == 0 && authorizing) {
                main.removeCallbacks(background);
                main.postDelayed(background, 900);
            }
        }
        refresh();
    }

    void stop() {
        main.removeCallbacks(background);
        automaticSession = false;
        authorizing = false;
        generation++;
        route = null;
        login = null;
        running = false;
        if (process != null) {
            try { process.getOutputStream().close(); } catch (IOException ignored) { process.destroy(); }
            process = null;
        }
        status = "Disconnected";
    }

    void prepare(TerminalClient client, Pairing pairing) throws IOException {
        if (TailscaleSession.isRemote(pairing.host()) && running) {
            // A remembered pairing can reconnect before tsnet has rejoined.
            for (int i = 0; i < 50 && running && route == null; i++) {
                try { Thread.sleep(100); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException();
                }
            }
            Route selected = route;
            if (selected == null || !pairing.host().matches("[0-9.]+"))
                throw new IOException("Use the numeric Tailscale address after signing in.");
            client.embedded = selected;
        } else if (!automatic()) {
            TailscaleSession.prepare(app, pairing);
        }
    }

    record Route(int port, byte[] key) {
        void connect(Socket socket, Pairing pairing, int timeout) throws IOException {
            socket.connect(new InetSocketAddress("127.0.0.1", port), timeout);
            socket.setSoTimeout(timeout);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.write(key);
            out.write(InetAddress.getByName(pairing.host()).getAddress());
            out.writeShort(pairing.port());
            out.flush();
            if (socket.getInputStream().read() != 1) throw new IOException("Private route unavailable");
        }
    }
}
