package dev.customtts.setup;

import android.app.Application;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static dev.customtts.setup.Payload.State;

// Own the operation independently of the visible screen (rotation and settings round trips).
public final class Setup extends Application {
    final Payload[] bundles = new Payload[2];
    State[] states;
    String message = "";
    String busy;
    int progress = -1;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private MainActivity visible;
    private Intent confirmation;
    private int active = -1;
    private PackageInstaller installer;
    private static final String SESSION = "session";

    @Override public void onCreate() {
        super.onCreate();
        installer = getPackageManager().getPackageInstaller();
        Properties p = new Properties();
        try (InputStream input = getAssets().open("payload.properties")) {
            p.load(input);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        bundles[0] = new Payload(p, "microg");
        bundles[1] = new Payload(p, "maps");
        active = getSharedPreferences("setup", MODE_PRIVATE).getInt(SESSION, -1);
        // This installer only owns one session at a time. Discard an interrupted stream.
        for (PackageInstaller.SessionInfo info : installer.getMySessions()) {
            if (info.getSessionId() != active && !info.isSealed()) abandon(info.getSessionId());
        }
        if (active >= 0) busy = "Waiting for Android";
    }

    void attach(MainActivity screen) {
        visible = screen;
        if (confirmation != null) {
            display();
            showConfirmation();
        } else if (active >= 0) {
            // A confirmation can disappear when the system stops our process.
            if (installer.getSessionInfo(active) == null) finishSession("");
            else display();
        } else if (busy == null) refresh();
        else display();
    }

    void detach(MainActivity screen) {
        if (visible == screen) visible = null;
    }

    private void display() {
        if (visible != null) visible.render();
    }

    private State inspect(Payload item) {
        try {
            PackageInfo app = getPackageManager().getPackageInfo(item.name,
                    PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.MATCH_DISABLED_COMPONENTS);
            if (app.signingInfo == null || app.signingInfo.hasMultipleSigners()) return State.OTHER_SIGNER;
            Signature[] signatures = app.signingInfo.getApkContentsSigners();
            if (signatures.length != 1) return State.OTHER_SIGNER;
            String cert = Payload.hex(Payload.digest().digest(signatures[0].toByteArray()));
            ApplicationInfo info = app.applicationInfo;
            boolean enabled = info.enabled && (info.flags & ApplicationInfo.FLAG_SUSPENDED) == 0;
            long code = app.getLongVersionCode();
            boolean same = false;
            if (item.signer.equals(cert) && enabled && code == item.code
                    && new File(info.sourceDir).length() <= item.bytes) {
                try (InputStream input = new FileInputStream(info.sourceDir)) {
                    same = item.matchesInstalled(input);
                }
            }
            return item.classify(enabled, cert, code, same);
        } catch (PackageManager.NameNotFoundException absent) {
            return State.MISSING;
        } catch (IOException | RuntimeException unreadable) {
            return State.UNKNOWN;
        }
    }

    void refresh() {
        if (busy != null) return;
        busy = "Checking installed apps";
        display();
        worker.execute(() -> {
            State[] result = {inspect(bundles[0]), inspect(bundles[1])};
            ui.post(() -> {
                states = result;
                busy = null;
                display();
            });
        });
    }

    void install(int index) {
        if (busy != null || states == null || index != Payload.next(states[0], states[1]) || index < 0) return;
        Payload item = bundles[index];
        State expected = states[index];
        message = "";
        busy = "Verifying " + item.title;
        progress = 0;
        display();
        worker.execute(() -> {
            try {
                if (inspect(item) != expected || (index == 1 && !inspect(bundles[0]).ready())) {
                    ui.post(() -> finishSession("The installed apps changed. Check the list again."));
                    return;
                }
                stage(item);
            } catch (IOException | RuntimeException e) {
                ui.post(() -> finishSession("Could not prepare " + item.title
                        + ". Check free space and installation permission, then retry."));
            }
        });
    }

    private void stage(Payload item) throws IOException {
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(item.name);
        params.setSize(item.bytes);
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        }
        int id = installer.createSession(params);
        boolean prepared = false;
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (InputStream input = getAssets().open(item.key + ".apk");
                 OutputStream out = session.openWrite("base.apk", 0, item.bytes)) {
                if (!item.transfer(input, out, percent -> ui.post(() -> {
                    progress = percent;
                    if (visible != null) visible.showProgress(percent);
                }))) {
                    ui.post(() -> finishSession("File verification failed. Get a fresh copy of Setup."));
                    return;
                }
                session.fsync(out);
            }
            prepared = true;
        } finally {
            if (!prepared) abandon(id);
        }
        ui.post(() -> commit(id));
    }

    private void commit(int id) {
        progress = -1;
        if (visible == null) {
            abandon(id);
            finishSession("Keep Setup open until Android asks you to confirm.");
            return;
        }
        active = id;
        getSharedPreferences("setup", MODE_PRIVATE).edit().putInt(SESSION, id).apply();
        busy = "Waiting for Android";
        display();
        try (PackageInstaller.Session session = installer.openSession(id)) {
            // Android fills in the status extras. Never expose this PendingIntent to another app.
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            Intent result = new Intent(this, InstallResult.class).setAction(getPackageName() + ".INSTALL." + id);
            PendingIntent reply = PendingIntent.getBroadcast(this, id, result, flags);
            session.commit(reply.getIntentSender());
        } catch (IOException | RuntimeException e) {
            abandon(id);
            finishSession("Android could not start installation. Check your device settings.");
        }
    }

    void onInstallResult(Intent result) {
        if (active < 0 || result.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != active) return;
        int status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            confirmation = Build.VERSION.SDK_INT >= 33
                    ? result.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)
                    : result.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirmation == null) cancel();
            else showConfirmation();
            return;
        }
        finishSession(switch (status) {
            case PackageInstaller.STATUS_SUCCESS -> "";
            case PackageInstaller.STATUS_FAILURE_ABORTED -> "Installation cancelled. You can try again.";
            case PackageInstaller.STATUS_FAILURE_STORAGE -> "Free up some storage and try again.";
            case PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android blocked installation. Check the device policy.";
            case PackageInstaller.STATUS_FAILURE_CONFLICT -> "An installed app conflicts with this package. Keep your existing installation.";
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This app is incompatible with your phone.";
            default -> "Android could not install this app. Check compatibility and try again.";
        });
    }

    private void showConfirmation() {
        if (visible == null) return;
        Intent prompt = confirmation;
        confirmation = null;
        try {
            visible.startActivity(prompt);
        } catch (RuntimeException e) {
            cancel();
        }
    }

    private void abandon(int id) {
        try { installer.abandonSession(id); }
        catch (RuntimeException ignored) { /* Already closed or finalized by Android. */ }
    }

    boolean activeSession() { return active >= 0; }

    void cancel() {
        if (active < 0) return;
        abandon(active);
        finishSession("Checking what Android installed. Confirm any remaining apps separately.");
    }

    private void finishSession(String note) {
        active = -1;
        confirmation = null;
        getSharedPreferences("setup", MODE_PRIVATE).edit().remove(SESSION).apply();
        message = note;
        progress = -1;
        busy = null;
        refresh();
    }
}
