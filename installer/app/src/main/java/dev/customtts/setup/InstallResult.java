package dev.customtts.setup;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

// Only the explicit, app-owned PackageInstaller callback can deliver a confirmation.
public final class InstallResult extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        ((Setup) context.getApplicationContext()).onInstallResult(intent);
    }
}
