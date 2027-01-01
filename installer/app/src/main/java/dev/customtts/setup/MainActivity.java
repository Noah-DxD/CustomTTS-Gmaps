package dev.customtts.setup;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import static dev.customtts.setup.Payload.State;

public final class MainActivity extends Activity {
    private static final int INK = 0xff152c36, MUTED = 0xff485c66, GREEN = 0xff006b58,
            MINT = 0xffdbf4ea, GRAY = 0xffe9eef2, CAUTION = 0xff924514;
    private static final String GUIDE = "https://github.com/Noah-DxD/CustomTTS-Gmaps#installation";
    private Setup app;
    private LinearLayout page;
    private ProgressBar bar;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        app = (Setup) getApplication();
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        page = column();
        page.setPadding(dp(22), dp(28), dp(22), dp(24));
        ScrollView.LayoutParams params = new ScrollView.LayoutParams(
                Math.min(getResources().getDisplayMetrics().widthPixels, dp(520)),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL);
        scroll.addView(page, params);
        if (Build.VERSION.SDK_INT >= 35) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                var safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        }
        setContentView(scroll);
    }

    @Override protected void onResume() {
        super.onResume();
        app.attach(this);
    }

    @Override protected void onPause() {
        app.detach(this);
        super.onPause();
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void add(LinearLayout parent, View child, int margin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(margin);
        parent.addView(child, lp);
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable rounded = new GradientDrawable();
        rounded.setColor(color);
        rounded.setCornerRadius(dp(radius));
        return rounded;
    }

    private TextView label(String words, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(words);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setLineSpacing(0, 1.12f);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private void action(String words, boolean primary, Runnable click) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(words);
        button.setTextSize(primary ? 16 : 15);
        button.setTextColor(primary ? 0xffffffff : GREEN);
        button.setMinimumHeight(dp(primary ? 54 : 48));
        button.setStateListAnimator(null);
        button.setPadding(dp(12), dp(10), dp(12), dp(10));
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33000000),
                shape(primary ? GREEN : 0x00000000, 16), shape(0xffffffff, 16)));
        button.setOnClickListener(v -> click.run());
        add(page, button, primary ? 22 : 4);
    }

    private void card(int index, State state) {
        Payload part = app.bundles[index];
        LinearLayout row = new LinearLayout(this);
        row.setBackground(shape(0xffffffff, 18));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(17), dp(16), dp(17));
        boolean attention = !state.ready() && !state.installable();
        int color = state.ready() ? GREEN : attention ? CAUTION : MUTED;
        TextView number = label(state.ready() ? "✓" : Integer.toString(index + 1), 18, color, true);
        number.setBackground(shape(state.ready() ? MINT : attention ? 0xfffff0dd : GRAY, 24));
        number.setGravity(Gravity.CENTER);
        number.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(number, dp(38), dp(38));
        LinearLayout copy = column();
        copy.setPadding(dp(14), 0, 0, 0);
        add(copy, label(part.title, 17, INK, true), 0);
        String detail = switch (state) {
            case MISSING -> part.version + "  ·  " + Math.round(part.bytes / 1048576.0) + " MiB";
            case UPDATE -> "Update available  ·  " + part.version;
            case READY -> part.version + "  ·  Verified";
            case NEWER -> "Newer signed version kept";
            case OTHER_SIGNER -> "Different signing certificate. Setup won't replace it.";
            case DISABLED -> "Disabled or suspended. Check Android app settings.";
            case DIFFERENT_BUILD -> "Different build with the same version. Kept in place.";
            case UNKNOWN -> "Could not verify the installed app.";
        };
        add(copy, label(detail, 14, color, false), 5);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        add(page, row, index == 0 ? 24 : 10);
    }

    void showProgress(int value) {
        if (bar != null && !bar.isIndeterminate()) bar.setProgress(value);
    }

    void render() {
        page.removeAllViews();
        bar = null;
        LinearLayout brand = new LinearLayout(this);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_setup);
        brand.addView(icon, dp(34), dp(34));
        TextView title = label("CustomTTS Setup", 16, GREEN, true);
        title.setPadding(dp(12), 0, 0, 0);
        brand.addView(title);
        add(page, brand, 0);

        State[] s = app.states;
        boolean ready = s != null && s[0].ready() && s[1].ready();
        int next = s == null ? -1 : Payload.next(s[0], s[1]);
        boolean allowed = getPackageManager().canRequestPackageInstalls();
        String heading, explanation;
        if (app.busy != null) {
            heading = app.busy;
            explanation = app.progress >= 0 ? "Keep Setup open while the file is checked."
                    : app.activeSession() ? "Confirm the installation when prompted. Android can take a minute to finish."
                    : "Checking the version and signature of each app.";
        } else if (ready) {
            heading = "Both apps are installed";
            explanation = "In AniTTS, open Navigation, play a sample and allow Maps access on the Home screen.";
        } else if (next < 0) {
            heading = "Check your apps";
            explanation = "Setup stopped to protect your current installation. Review the details below before trying again.";
        } else {
            heading = next == 0 ? "Set up navigation" : "Set up Maps";
            explanation = next == 0 ? "MicroG RE provides the services Maps needs. Both apps are included. Android will ask you to confirm each installation."
                    : "MicroG RE is installed. Add the Maps client to use your AniTTS voice pack.";
        }
        add(page, label(heading, 28, INK, true), 25);
        add(page, label(explanation, 16, MUTED, false), 10);
        if (s != null) {
            card(0, s[0]);
            card(1, s[1]);
        }
        if (app.busy != null) {
            bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(app.progress < 0);
            showProgress(app.progress);
            add(page, bar, 24);
            if (app.activeSession()) action("Cancel and check again", false, app::cancel);
            return;
        }
        if (!app.message.isEmpty()) add(page, label(app.message, 15, CAUTION, false), 16);

        if (ready) {
            Intent voice = getPackageManager().getLaunchIntentForPackage("dev.animetts.beta");
            if (voice == null) voice = getPackageManager().getLaunchIntentForPackage("dev.animetts");
            Intent open = voice;
            if (open != null) action("Open AniTTS", true, () -> launch(open));
            else action("Get AniTTS on GitHub", true, () -> browse("https://github.com/Noah-DxD/AniTTS#installation"));
            action("Open CustomTTS Gmaps", false, () ->
                    launch(getPackageManager().getLaunchIntentForPackage(app.bundles[1].name)));
            add(page, label("You can now uninstall Setup to free up space. Both apps will stay installed.", 14, MUTED, false), 10);
        } else if (next < 0) {
            action("Check again", true, app::refresh);
        } else if (!allowed) {
            add(page, label("Android needs permission for CustomTTS Setup to request installs. Allow this source, then come back here.", 15, MUTED, false), 18);
            action("Open install settings", true, this::permission);
        } else {
            String verb = s[next] == State.MISSING ? "Install " : "Update ";
            action(verb + app.bundles[next].title, true, () -> app.install(next));
        }
        if (allowed && (ready || next < 0)) action("Review install permission", false, this::permission);
        if (!ready && next >= 0) {
            add(page, label("Using Android Auto? Check the guide first. Your car may only show the official Maps app.", 14, MUTED, false), 16);
        }
        action("Setup guide & Android Auto", false, () -> browse(GUIDE));
        action("About the included apps", false, this::about);
    }

    private void permission() {
        launch(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
    }

    private void browse(String url) { launch(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }

    private void launch(Intent intent) {
        try {
            if (intent == null) throw new ActivityNotFoundException();
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, "Couldn't open this page. Check your apps and device settings.", Toast.LENGTH_LONG).show();
        }
    }

    private void about() {
        new AlertDialog.Builder(this).setTitle("Included apps")
                .setMessage("MicroG RE 7.3.0 and CustomTTS Gmaps Coverage11 are installed separately. Setup never changes stock Maps. Android Auto availability depends on your phone and car.\n\n"
                        + "Only use voices you have permission to reproduce. Check directions while parked.\n\n"
                        + "Independent project. Google Maps belongs to Google. License files and credits are in assets/notices inside this APK.")
                .setNeutralButton("microG source", (d, w) -> browse("https://github.com/MorpheApp/morphe-microg/tree/7.3.0"))
                .setPositiveButton("Close", null).show();
    }
}
