package com.bainamigo.perch;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    private TextView sOverlay, sAccess, sNotif;
    private Button bStart;

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView tv(String s, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        return t;
    }

    /** Adds a titled step with a status line and a button; returns the status view. */
    private TextView step(LinearLayout root, String title, String desc, String btn, View.OnClickListener l) {
        TextView h = tv(title, 16, 0xFF111111, true);
        h.setPadding(0, dp(22), 0, 0);
        root.addView(h);
        root.addView(tv(desc, 13, 0xFF666666, false));
        TextView status = tv("", 13, 0xFF444444, true);
        status.setPadding(0, dp(4), 0, 0);
        root.addView(status);
        Button b = new Button(this);
        b.setText(btn);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        root.addView(b);
        return status;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(40));
        sv.addView(root);

        root.addView(tv("Perch", 32, 0xFF111111, true));
        root.addView(tv("A floating pill and glass dock for Android.", 14, 0xFF666666, false));

        sOverlay = step(root, "1 \u00B7 Display over other apps",
                "Lets the pill and the dock float above other apps.", "Open settings",
                v -> startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()))));

        sAccess = step(root, "2 \u00B7 Notification access",
                "Needed to read the now-playing track and control music. Perch does not read your notifications.",
                "Open settings",
                v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));

        sNotif = step(root, "3 \u00B7 Notifications",
                "Android 13+ asks for this so the \"Perch is running\" notification can show.",
                "Allow",
                v -> { if (Build.VERSION.SDK_INT >= 33)
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1); });

        TextView h = tv("Dock", 16, 0xFF111111, true);
        h.setPadding(0, dp(26), 0, dp(4));
        root.addView(h);
        Switch sw = new Switch(this);
        sw.setText("Show glass dock");
        sw.setChecked(Prefs.sp(this).getBoolean("dock_on", true));
        sw.setOnCheckedChangeListener((v, on) -> {
            Prefs.sp(this).edit().putBoolean("dock_on", on).apply();
            refreshService();
        });
        root.addView(sw);
        Button pick = new Button(this);
        pick.setText("Choose dock apps");
        pick.setAllCaps(false);
        pick.setOnClickListener(v -> pickApps());
        root.addView(pick);

        TextView h2 = tv("Pill distance from top", 16, 0xFF111111, true);
        h2.setPadding(0, dp(22), 0, 0);
        root.addView(h2);
        SeekBar sb = new SeekBar(this);
        sb.setMax(80);
        sb.setProgress(Prefs.sp(this).getInt("pill_y", 36));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user) Prefs.sp(MainActivity.this).edit().putInt("pill_y", p).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { refreshService(); }
        });
        root.addView(sb);

        bStart = new Button(this);
        bStart.setAllCaps(false);
        bStart.setTextSize(16);
        bStart.setOnClickListener(v -> toggleService());
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56));
        sp.topMargin = dp(28);
        root.addView(bStart, sp);

        setContentView(sv);
    }

    @Override protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private boolean accessOn() {
        String f = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return f != null && f.contains(getPackageName());
    }

    private void refreshStatus() {
        sOverlay.setText(Settings.canDrawOverlays(this) ? "\u2713 Allowed" : "\u2717 Not allowed yet");
        sAccess.setText(accessOn() ? "\u2713 Allowed" : "\u2717 Not allowed yet (needed for music)");
        if (Build.VERSION.SDK_INT >= 33) {
            boolean ok = checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    == PackageManager.PERMISSION_GRANTED;
            sNotif.setText(ok ? "\u2713 Allowed" : "\u2717 Not allowed yet");
        } else {
            sNotif.setText("\u2713 Not needed on this Android version");
        }
        bStart.setText(PillService.running ? "Stop Perch" : "Start Perch");
    }

    private void toggleService() {
        if (PillService.running) {
            startService(new Intent(this, PillService.class).setAction(PillService.ACTION_STOP));
        } else {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Allow \"Display over other apps\" first (step 1)",
                        Toast.LENGTH_LONG).show();
                return;
            }
            startForegroundService(new Intent(this, PillService.class));
        }
        new Handler(Looper.getMainLooper()).postDelayed(this::refreshStatus, 400);
    }

    private void refreshService() {
        if (PillService.running) {
            startService(new Intent(this, PillService.class).setAction(PillService.ACTION_REFRESH));
        }
    }

    private void pickApps() {
        PackageManager pm = getPackageManager();
        Intent mi = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Map<String, String> byPkg = new LinkedHashMap<>();
        for (ResolveInfo ri : pm.queryIntentActivities(mi, 0)) {
            byPkg.put(ri.activityInfo.packageName, ri.loadLabel(pm).toString());
        }
        List<String[]> apps = new ArrayList<>();
        for (Map.Entry<String, String> e : byPkg.entrySet()) {
            apps.add(new String[]{e.getValue(), e.getKey()});
        }
        Collections.sort(apps, (a, c) -> a[0].compareToIgnoreCase(c[0]));

        Set<String> cur = new HashSet<>(Prefs.dock(this));
        final String[] labels = new String[apps.size()];
        final boolean[] checked = new boolean[apps.size()];
        for (int i = 0; i < apps.size(); i++) {
            labels[i] = apps.get(i)[0];
            checked[i] = cur.contains(apps.get(i)[1]);
        }
        new AlertDialog.Builder(this)
                .setTitle("Dock apps")
                .setMultiChoiceItems(labels, checked, (d, which, on) -> checked[which] = on)
                .setPositiveButton("Save", (d, w) -> {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < checked.length; i++) {
                        if (!checked[i]) continue;
                        if (sb.length() > 0) sb.append(',');
                        sb.append(apps.get(i)[1]);
                    }
                    Prefs.sp(this).edit().putString("dock_apps", sb.length() == 0 ? "-" : sb.toString()).apply();
                    refreshService();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
