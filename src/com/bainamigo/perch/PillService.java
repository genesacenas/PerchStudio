package com.bainamigo.perch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;

/**
 * Foreground service that owns two overlay windows:
 *   1. the pill (top, collapsed/expanded: Music + Notes)
 *   2. the glass dock (bottom, favourite apps)
 */
public class PillService extends Service {
    static final String ACTION_STOP = "com.bainamigo.perch.STOP";
    static final String ACTION_REFRESH = "com.bainamigo.perch.REFRESH";
    static final String CH = "perch";
    static volatile boolean running = false;

    private static final int PILL_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;

    private final Handler h = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private SharedPreferences sp;
    private NotesDb db;
    private float dens;

    // pill views
    private LinearLayout pill, collapsedRow, expandedBox, musicBox, notesBox, notesList;
    private WindowManager.LayoutParams pillLp;
    private ImageView collapsedArt, art;
    private TextView collapsedTv, titleTv, artistTv, tabMusic, tabNotes;
    private ProgressBar prog;
    private ImageButton btnPlay;
    private EditText noteIn;
    private boolean expanded = false;
    private int tab = 0;

    // dock
    private View dockView;
    private boolean dockVertical = false;
    private LinearLayout dockRow;
    private java.util.List<ImageView> dockIcons;
    private TextView dockPrev, dockNext;
    private WindowManager.LayoutParams dockLp;
    private int dockPage = 0;
    private int dockPages = 1;

    // media
    private MediaSessionManager msm;
    private MediaController mc;
    private boolean registered = false;
    private boolean noAccess = true;

    private final MediaController.Callback cb = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata m) { updateMusicUi(); }
        @Override public void onPlaybackStateChanged(PlaybackState s) { updateMusicUi(); }
        @Override public void onSessionDestroyed() { mc = null; updateMusicUi(); }
    };

    private final MediaSessionManager.OnActiveSessionsChangedListener sessListener = this::pick;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!registered) tryRegister();
            if (expanded && tab == 0) tickProgress();
            h.postDelayed(this, 1000);
        }
    };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        running = true;
        startForeground(1, buildNotification());
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return; }
        dens = getResources().getDisplayMetrics().density;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        sp = Prefs.sp(this);
        db = new NotesDb(this);
        msm = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
        buildPill();
        rebuildDock();
        tryRegister();
        h.postDelayed(tick, 1000);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null ? null : i.getAction();
        if (ACTION_STOP.equals(a)) { stopSelf(); return START_NOT_STICKY; }
        if (ACTION_REFRESH.equals(a) && wm != null) {
            pillLp.y = dp(sp.getInt("pill_y", 36));
            try { wm.updateViewLayout(pill, pillLp); } catch (Exception ignored) { }
            rebuildDock();
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        h.removeCallbacksAndMessages(null);
        try { if (mc != null) mc.unregisterCallback(cb); } catch (Exception ignored) { }
        try { if (registered && msm != null) msm.removeOnActiveSessionsChangedListener(sessListener); }
        catch (Exception ignored) { }
        if (wm != null) {
            if (pill != null) try { wm.removeView(pill); } catch (Exception ignored) { }
            if (dockView != null) try { wm.removeView(dockView); } catch (Exception ignored) { }
        }
        if (db != null) db.close();
        super.onDestroy();
    }

    // ------------------------------------------------------------ notification

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CH, "Perch",
                NotificationManager.IMPORTANCE_MIN));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, PillService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE);
        Notification.Action a = new Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_delete), "Stop", stop).build();
        return new Notification.Builder(this, CH)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Perch is running")
                .setContentText("Tap to open settings")
                .setContentIntent(open)
                .addAction(a)
                .setOngoing(true)
                .build();
    }

    // ------------------------------------------------------------ small helpers

    private int dp(int v) { return Math.round(v * dens); }

    private static GradientDrawable shape(int color, float radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        if (stroke != 0) g.setStroke(2, stroke);
        return g;
    }

    private TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private static LinearLayout.LayoutParams lp(int w, int hh, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, hh);
        p.setMargins(l, t, r, b);
        return p;
    }

    private ImageButton ib(int res, View.OnClickListener l) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(res);
        b.setColorFilter(Color.WHITE);
        b.setBackground(null);
        b.setOnClickListener(l);
        return b;
    }

    private void round(View v, int r) {
        v.setBackground(shape(0xFF222222, dp(r), 0));
        v.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        v.setClipToOutline(true);
    }

    // ------------------------------------------------------------ pill

    private void buildPill() {
        pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.VERTICAL);
        pill.setBackground(shape(0xFF000000, dp(20), 0x33FFFFFF));
        pill.setPadding(dp(14), dp(7), dp(14), dp(7));
        pill.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_OUTSIDE && expanded) setExpanded(false);
            return false;
        });

        // ---- collapsed row
        collapsedRow = new LinearLayout(this);
        collapsedRow.setGravity(Gravity.CENTER_VERTICAL);
        collapsedArt = new ImageView(this);
        collapsedArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        round(collapsedArt, 10);
        collapsedRow.addView(collapsedArt, lp(dp(20), dp(20), 0, 0, dp(8), 0));
        collapsedTv = text("Perch", 12, Color.WHITE);
        collapsedTv.setSingleLine(true);
        collapsedTv.setEllipsize(TextUtils.TruncateAt.END);
        collapsedTv.setMaxWidth(dp(170));
        collapsedRow.addView(collapsedTv);
        collapsedRow.setOnClickListener(v -> setExpanded(true));
        pill.addView(collapsedRow);

        // ---- expanded box
        expandedBox = new LinearLayout(this);
        expandedBox.setOrientation(LinearLayout.VERTICAL);
        expandedBox.setVisibility(View.GONE);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        tabMusic = text("Music", 13, Color.WHITE);
        tabMusic.setPadding(dp(4), dp(6), dp(14), dp(6));
        tabMusic.setOnClickListener(v -> showTab(0, true));
        tabNotes = text("Notes", 13, 0x77FFFFFF);
        tabNotes.setPadding(dp(4), dp(6), dp(14), dp(6));
        tabNotes.setOnClickListener(v -> showTab(1, true));
        View spacer = new View(this);
        TextView collapse = text("\u25B2", 14, 0x99FFFFFF);
        collapse.setPadding(dp(14), dp(6), dp(4), dp(6));
        collapse.setOnClickListener(v -> setExpanded(false));
        tabs.addView(tabMusic);
        tabs.addView(tabNotes);
        tabs.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        tabs.addView(collapse);
        expandedBox.addView(tabs);

        buildMusicBox();
        buildNotesBox();
        expandedBox.addView(musicBox);
        expandedBox.addView(notesBox);
        pill.addView(expandedBox);

        // ---- window
        pillLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                PILL_FLAGS, PixelFormat.TRANSLUCENT);
        pillLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        pillLp.y = dp(sp.getInt("pill_y", 36));
        if (Build.VERSION.SDK_INT >= 28) {
            pillLp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        wm.addView(pill, pillLp);
        showTab(0, false);
        updateMusicUi();
    }

    private void setExpanded(boolean e) {
        expanded = e;
        TransitionManager.beginDelayedTransition(pill, new AutoTransition().setDuration(180));
        collapsedRow.setVisibility(e ? View.GONE : View.VISIBLE);
        expandedBox.setVisibility(e ? View.VISIBLE : View.GONE);
        pill.setMinimumWidth(e ? dp(320) : 0);
        pill.setBackground(shape(0xFF000000, dp(e ? 28 : 20), 0x33FFFFFF));
        showTab(tab, false);
        if (!e && noteIn != null) noteIn.clearFocus();
        updateMusicUi();
    }

    private void showTab(int t, boolean animate) {
        if (animate && expanded) {
            TransitionManager.beginDelayedTransition(pill, new AutoTransition().setDuration(150));
        }
        tab = t;
        musicBox.setVisibility(t == 0 ? View.VISIBLE : View.GONE);
        notesBox.setVisibility(t == 1 ? View.VISIBLE : View.GONE);
        tabMusic.setTextColor(t == 0 ? Color.WHITE : 0x77FFFFFF);
        tabNotes.setTextColor(t == 1 ? Color.WHITE : 0x77FFFFFF);
        if (t == 1) refreshNotes();
        setFocusable(expanded && t == 1);
    }

    /** Only the Notes tab needs the keyboard, so only then is the window focusable. */
    private void setFocusable(boolean f) {
        if (pillLp == null || pill == null) return;
        int old = pillLp.flags;
        if (f) pillLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        else pillLp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        if (old != pillLp.flags) {
            try { wm.updateViewLayout(pill, pillLp); } catch (Exception ignored) { }
        }
    }

    // ------------------------------------------------------------ music UI

    private void buildMusicBox() {
        musicBox = new LinearLayout(this);
        musicBox.setOrientation(LinearLayout.VERTICAL);
        musicBox.setPadding(0, dp(6), 0, 0);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        round(art, 12);
        top.addView(art, lp(dp(56), dp(56), 0, 0, dp(12), 0));

        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        titleTv = text("", 15, Color.WHITE);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        artistTv = text("", 12, 0xAAFFFFFF);
        artistTv.setSingleLine(true);
        artistTv.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(titleTv);
        tx.addView(artistTv);
        top.addView(tx, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        musicBox.addView(top);

        prog = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        prog.setMax(1000);
        prog.setProgressTintList(ColorStateList.valueOf(Color.WHITE));
        prog.setProgressBackgroundTintList(ColorStateList.valueOf(0x33FFFFFF));
        musicBox.addView(prog, lp(LinearLayout.LayoutParams.MATCH_PARENT, dp(8), 0, dp(10), 0, 0));

        LinearLayout ctr = new LinearLayout(this);
        ctr.setGravity(Gravity.CENTER);
        ctr.addView(ib(android.R.drawable.ic_media_previous, v -> ctl(0)), lp(dp(64), dp(48), 0, 0, 0, 0));
        btnPlay = ib(android.R.drawable.ic_media_play, v -> ctl(1));
        ctr.addView(btnPlay, lp(dp(64), dp(48), 0, 0, 0, 0));
        ctr.addView(ib(android.R.drawable.ic_media_next, v -> ctl(2)), lp(dp(64), dp(48), 0, 0, 0, 0));
        musicBox.addView(ctr);
    }

    private void ctl(int what) {
        if (mc == null) return;
        MediaController.TransportControls t = mc.getTransportControls();
        if (what == 0) t.skipToPrevious();
        else if (what == 2) t.skipToNext();
        else {
            PlaybackState s = mc.getPlaybackState();
            if (s != null && s.getState() == PlaybackState.STATE_PLAYING) t.pause();
            else t.play();
        }
    }

    private void updateMusicUi() {
        if (collapsedTv == null) return;
        String title = null, artist = null;
        Bitmap bm = null;
        boolean playing = false;
        if (mc != null) {
            MediaMetadata md = mc.getMetadata();
            if (md != null) {
                title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
                artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
                if (artist == null) artist = md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
                bm = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (bm == null) bm = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
                if (bm == null) bm = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
            }
            PlaybackState ps = mc.getPlaybackState();
            playing = ps != null && ps.getState() == PlaybackState.STATE_PLAYING;
        }
        boolean hasArtist = artist != null && !artist.isEmpty();
        collapsedTv.setText(title == null ? "Perch" : (hasArtist ? title + " \u00B7 " + artist : title));
        if (title != null) {
            titleTv.setText(title);
            artistTv.setText(hasArtist ? artist : "");
        } else {
            titleTv.setText(noAccess ? "Enable notification access" : "Nothing playing");
            artistTv.setText(noAccess ? "Open Perch and complete step 2" : "Play something in any music app");
        }
        if (bm != null) {
            collapsedArt.clearColorFilter();
            art.clearColorFilter();
            collapsedArt.setImageBitmap(bm);
            art.setImageBitmap(bm);
        } else {
            collapsedArt.setImageResource(android.R.drawable.ic_media_play);
            art.setImageResource(android.R.drawable.ic_media_play);
            collapsedArt.setColorFilter(Color.WHITE);
            art.setColorFilter(Color.WHITE);
        }
        btnPlay.setImageResource(playing ? android.R.drawable.ic_media_pause
                : android.R.drawable.ic_media_play);
        tickProgress();
    }

    private void tickProgress() {
        if (prog == null) return;
        if (mc == null) { prog.setProgress(0); return; }
        PlaybackState ps = mc.getPlaybackState();
        MediaMetadata md = mc.getMetadata();
        long dur = md == null ? 0 : md.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (ps == null || dur <= 0) { prog.setProgress(0); return; }
        long pos = ps.getPosition();
        if (ps.getState() == PlaybackState.STATE_PLAYING) {
            long dt = SystemClock.elapsedRealtime() - ps.getLastPositionUpdateTime();
            pos += (long) (dt * ps.getPlaybackSpeed());
        }
        prog.setProgress((int) Math.max(0, Math.min(1000, pos * 1000 / dur)));
    }

    // ------------------------------------------------------------ media sessions

    private void tryRegister() {
        try {
            ComponentName cn = new ComponentName(this, PerchListener.class);
            msm.addOnActiveSessionsChangedListener(sessListener, cn, h);
            registered = true;
            noAccess = false;
            pick(msm.getActiveSessions(cn));
        } catch (SecurityException e) {
            registered = false;
            if (!noAccess) { noAccess = true; updateMusicUi(); }
        }
    }

    private void pick(List<MediaController> list) {
        MediaController best = null;
        if (list != null) {
            for (MediaController c : list) {
                PlaybackState s = c.getPlaybackState();
                if (s != null && s.getState() == PlaybackState.STATE_PLAYING) { best = c; break; }
                if (best == null) best = c;
            }
        }
        if (best != null && mc != null && best.getSessionToken().equals(mc.getSessionToken())) {
            updateMusicUi();
            return;
        }
        if (mc != null) { try { mc.unregisterCallback(cb); } catch (Exception ignored) { } }
        mc = best;
        if (mc != null) mc.registerCallback(cb, h);
        updateMusicUi();
    }

    // ------------------------------------------------------------ notes UI

    private void buildNotesBox() {
        notesBox = new LinearLayout(this);
        notesBox.setOrientation(LinearLayout.VERTICAL);
        notesBox.setPadding(0, dp(6), 0, 0);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        noteIn = new EditText(this);
        noteIn.setHint("New note");
        noteIn.setHintTextColor(0x66FFFFFF);
        noteIn.setTextColor(Color.WHITE);
        noteIn.setTextSize(14);
        noteIn.setSingleLine(true);
        noteIn.setImeOptions(EditorInfo.IME_ACTION_DONE);
        noteIn.setBackground(shape(0x22FFFFFF, dp(14), 0));
        noteIn.setPadding(dp(12), dp(8), dp(12), dp(8));
        noteIn.setOnEditorActionListener((v, a, e) -> { addNote(); return true; });
        row.addView(noteIn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView add = text("Add", 14, 0xFF7CC4FF);
        add.setPadding(dp(14), dp(8), dp(4), dp(8));
        add.setOnClickListener(v -> addNote());
        row.addView(add);
        notesBox.addView(row);

        notesList = new LinearLayout(this);
        notesList.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this) {
            @Override protected void onMeasure(int w, int hs) {
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(dp(160), View.MeasureSpec.AT_MOST));
            }
        };
        sv.addView(notesList);
        notesBox.addView(sv, lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp(6), 0, 0));
    }

    private void addNote() {
        String t = noteIn.getText().toString().trim();
        if (t.isEmpty()) return;
        db.add(t);
        noteIn.setText("");
        refreshNotes();
    }

    private void refreshNotes() {
        notesList.removeAllViews();
        List<NotesDb.Note> ns = db.all();
        if (ns.isEmpty()) {
            TextView e = text("No notes yet", 13, 0x77FFFFFF);
            e.setPadding(dp(4), dp(8), 0, dp(4));
            notesList.addView(e);
            return;
        }
        for (final NotesDb.Note n : ns) {
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            TextView t = text(n.text, 14, Color.WHITE);
            t.setPadding(dp(4), dp(6), dp(4), dp(6));
            r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView x = text("\u2715", 16, 0xFFFF6B6B);
            x.setPadding(dp(12), dp(8), dp(4), dp(8));
            x.setOnClickListener(v -> { db.delete(n.id); refreshNotes(); });
            r.addView(x);
            notesList.addView(r);
        }
    }

    // ------------------------------------------------------------ dock

    private void rebuildDock() {
        if (dockView != null) {
            try { wm.removeView(dockView); } catch (Exception ignored) { }
            dockView = null;
        }
        if (!sp.getBoolean("dock_on", true)) return;

        PackageManager pm = getPackageManager();
        final LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(8), dp(8), dp(8), dp(8));
        final java.util.List<ImageView> icons = new java.util.ArrayList<>();
        final java.util.List<Intent> launches = new java.util.ArrayList<>();

        final TextView prevBtn = arrowBtn("◀");
        final TextView nextBtn = arrowBtn("▶");
        row.addView(prevBtn);

        for (String p : Prefs.dock(this)) {
            final Intent li = pm.getLaunchIntentForPackage(p);
            if (li == null) continue;
            Drawable ic;
            try { ic = pm.getApplicationIcon(p); } catch (Exception e) { continue; }
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(ic);
            row.addView(iv);
            icons.add(iv);
            launches.add(li);
        }
        if (icons.isEmpty()) return;
        row.addView(nextBtn);
        row.setBackground(shape(0x40FFFFFF, dp(28), 0x66FFFFFF));
        row.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        row.setClipToOutline(true);

        dockVertical = sp.getBoolean("dock_vertical", false);
        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        if (sp.contains("dock_x")) {
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = sp.getInt("dock_x", 0);
            lp.y = sp.getInt("dock_y", 0);
        } else {
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.y = dp(12);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            lp.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
            lp.setBlurBehindRadius(dp(24));
        }
        dockRow = row;
        dockIcons = icons;
        dockPrev = prevBtn;
        dockNext = nextBtn;
        dockLp = lp;
        layoutDock();

        // Drag to move; near the left/right edge the bar stands vertical,
        // in the middle it lies horizontal. Position + orientation saved.
        // A still tap launches the icon under the finger; arrowheads page.
        row.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;
            private boolean dragging;

            @Override public boolean onTouch(View v, MotionEvent e) {
                int sw = getResources().getDisplayMetrics().widthPixels;
                int sh = getResources().getDisplayMetrics().heightPixels;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: {
                        if (lp.gravity != (Gravity.TOP | Gravity.START)) {
                            int[] loc = new int[2];
                            v.getLocationOnScreen(loc);
                            lp.gravity = Gravity.TOP | Gravity.START;
                            lp.x = loc[0];
                            lp.y = loc[1];
                            try { wm.updateViewLayout(v, lp); } catch (Exception ignored) { }
                        }
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = lp.x;
                        startY = lp.y;
                        dragging = false;
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (!dragging && Math.hypot(dx, dy) > dp(10)) dragging = true;
                        if (dragging) {
                            lp.x = Math.max(0, Math.min(startX + (int) dx, sw - v.getWidth()));
                            lp.y = Math.max(0, Math.min(startY + (int) dy, sh - v.getHeight()));
                            int centerX = lp.x + v.getWidth() / 2;
                            float fingerX = e.getRawX();
                            boolean wantVertical = fingerX < sw * 0.15f
                                    || fingerX > sw * 0.85f;
                            if (wantVertical != dockVertical) {
                                dockVertical = wantVertical;
                                layoutDock();
                                if (dockVertical) {
                                    lp.x = fingerX < sw / 2 ? 0 : sw - lp.width;
                                } else {
                                    lp.x = Math.max(0, Math.min(
                                            centerX - lp.width / 2, sw - lp.width));
                                }
                                lp.y = Math.max(0, Math.min(lp.y, sh - dp(80)));
                                downRawX = e.getRawX();
                                downRawY = e.getRawY();
                                startX = lp.x;
                                startY = lp.y;
                            }
                            try { wm.updateViewLayout(v, lp); } catch (Exception ignored) { }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP: {
                        if (dragging) {
                            sp.edit().putInt("dock_x", lp.x).putInt("dock_y", lp.y)
                                    .putBoolean("dock_vertical", dockVertical).apply();
                        } else if (hit(prevBtn, e)) {
                            if (dockPage > 0) {
                                dockPage--;
                                layoutDock();
                                try { wm.updateViewLayout(row, lp); } catch (Exception ignored) { }
                            }
                        } else if (hit(nextBtn, e)) {
                            if (dockPage < dockPages - 1) {
                                dockPage++;
                                layoutDock();
                                try { wm.updateViewLayout(row, lp); } catch (Exception ignored) { }
                            }
                        } else {
                            for (int i = 0; i < icons.size(); i++) {
                                if (icons.get(i).getVisibility() != View.VISIBLE) continue;
                                if (hit(icons.get(i), e)) {
                                    Intent li = launches.get(i);
                                    li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                    try { startActivity(li); } catch (Exception ignored) { }
                                    break;
                                }
                            }
                        }
                        return true;
                    }
                    default:
                        return true;
                }
            }
        });

        wm.addView(row, lp);
        dockView = row;
    }

    private TextView arrowBtn(String glyph) {
        TextView t = new TextView(this);
        t.setText(glyph);
        t.setTextColor(0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setVisibility(View.GONE);
        return t;
    }

    private boolean hit(View v, MotionEvent e) {
        if (v.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        return e.getRawX() >= loc[0] && e.getRawX() < loc[0] + v.getWidth()
                && e.getRawY() >= loc[1] && e.getRawY() < loc[1] + v.getHeight();
    }

    // Size the bar for its orientation. Icons shrink to a floor; if the
    // count still cannot fit, arrowhead buttons page the overflow.
    private void layoutDock() {
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int avail = dockVertical ? sh - dp(160) : sw - dp(24);
        dockRow.setOrientation(dockVertical
                ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        dockPrev.setText(dockVertical ? "▲" : "◀");
        dockNext.setText(dockVertical ? "▼" : "▶");

        int count = dockIcons.size();
        int minCell = dp(44);
        int capacity = Math.max(3, (avail - dp(16)) / minCell);
        boolean overflow = count > capacity;
        int perPage = overflow ? capacity - 2 : count;
        dockPages = overflow ? (count + perPage - 1) / perPage : 1;
        if (dockPage >= dockPages) dockPage = dockPages - 1;
        if (dockPage < 0) dockPage = 0;

        int cells = overflow ? capacity : count;
        int cell = Math.min(dp(56), (avail - dp(16)) / cells);
        int icon = Math.max(dp(30), cell - dp(10));

        dockPrev.setVisibility(overflow ? View.VISIBLE : View.GONE);
        dockNext.setVisibility(overflow ? View.VISIBLE : View.GONE);
        dockPrev.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, icon * 0.55f);
        dockNext.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, icon * 0.55f);
        dockPrev.setLayoutParams(lp(cell, cell, 0, 0, 0, 0));
        dockNext.setLayoutParams(lp(cell, cell, 0, 0, 0, 0));
        dockPrev.setAlpha(dockPage > 0 ? 1.0f : 0.3f);
        dockNext.setAlpha(dockPage < dockPages - 1 ? 1.0f : 0.3f);

        int from = dockPage * perPage;
        int to = Math.min(count, from + perPage);
        for (int i = 0; i < count; i++) {
            ImageView iv = dockIcons.get(i);
            iv.setVisibility(i >= from && i < to ? View.VISIBLE : View.GONE);
            iv.setLayoutParams(lp(icon, icon, dp(5), dp(5), dp(5), dp(5)));
        }
        int barLen = cells * cell + dp(16);
        if (dockVertical) {
            dockLp.width = icon + dp(26);
            dockLp.height = barLen;
        } else {
            dockLp.width = Math.min(barLen, sw - dp(24));
            dockLp.height = WindowManager.LayoutParams.WRAP_CONTENT;
        }
    }
}
