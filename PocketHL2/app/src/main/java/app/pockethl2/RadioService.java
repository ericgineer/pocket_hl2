package app.pockethl2;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.service.media.MediaBrowserService;
import app.pockethl2.core.BandPlan;
import app.pockethl2.core.Engine;
import app.pockethl2.core.Memory;
import app.pockethl2.core.VoiceQuery;
import java.util.ArrayList;
import java.util.List;

/**
 * Keeps the radio running with the screen off, and is what Android Auto talks to.
 * Nothing in this class can start a transmission: the car display is receive-only by construction.
 */
public final class RadioService extends MediaBrowserService implements App.Watcher {
    static final String RUN = "run", STOP = "stop";
    private static final String CHANNEL = "radio", UP = "step_up", DOWN = "step_down", NR = "nr";

    private App app; private Engine e;
    private MediaSession session;
    private AudioManager am; private AudioFocusRequest focus; private boolean hasFocus, foreground;
    private PowerManager.WakeLock wake; private WifiManager.WifiLock wifi;
    private String shown = "";

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    @Override public void onCreate() {
        super.onCreate();
        app = App.of(this); e = app.engine;
        session = new MediaSession(this, "PocketHL2");
        session.setCallback(new Controls());
        session.setSessionActivity(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        session.setActive(true);
        setSessionToken(session.getSessionToken());
        am = getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setWillPauseWhenDucked(true).setAcceptsDelayedFocusGain(true).setOnAudioFocusChangeListener(this::focusChanged).build();
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketHL2:radio");
        wake.setReferenceCounted(false);
        wifi = ((WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE)).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "PocketHL2:radio");
        wifi.setReferenceCounted(false);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Radio running", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        app.watchers.add(this);
        publish();
    }

    /** Headphones pulled out or the car's Bluetooth dropped: do not blast from the phone. */
    private final BroadcastReceiver noisy = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { if (!app.carMicOpen) e.setMuted(true); } };

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null ? null : i.getAction();
        if (STOP.equals(a)) { enterForeground(); app.disconnect(); return START_NOT_STICKY; }
        enterForeground();
        if (!e.running()) { stopForeground(STOP_FOREGROUND_REMOVE); foreground = false; stopSelf(); return START_NOT_STICKY; }
        wake.acquire(12 * 3600 * 1000L); wifi.acquire();
        takeFocus();
        return START_NOT_STICKY;
    }

    private void enterForeground() {
        Notification n = notification();
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                int t = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
                boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
                try { startForeground(1, n, mic ? t | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : t); }
                catch (SecurityException x) { startForeground(1, n, t); } // started from the car with the app closed: receive only
            } else startForeground(1, n);
            foreground = true;
        } catch (RuntimeException x) { app.message("Android did not allow background running"); }
    }

    /** Called when microphone permission arrives while already running. */
    void refreshType() { if (foreground) enterForeground(); }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, RadioService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_wave).setContentTitle(title()).setContentText(e.radioName)
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stop), "Turn off", stop).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0)).build();
    }

    private void takeFocus() {
        int r = am.requestAudioFocus(focus);
        hasFocus = r != AudioManager.AUDIOFOCUS_REQUEST_FAILED; // "delayed" means the sound comes back after the call
        e.duck = r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ? 1 : 0;
    }

    private void focusChanged(int c) {
        switch (c) {
            case AudioManager.AUDIOFOCUS_GAIN: e.duck = 1; break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK: e.duck = 0.12; break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT: e.duck = 0; if (!app.carMicOpen) e.forceRx("Transmit stopped for a call or alert"); break; // our own hands-free link can cause this; CarMic watches for real calls
            default: hasFocus = false; e.duck = 0; e.muted = true; e.forceRx("Another app took over the sound"); app.changed(); break;
        }
    }

    @Override public void onDestroy() {
        alive = false; app.watchers.remove(this);
        unregisterReceiver(noisy);
        am.abandonAudioFocusRequest(focus);
        if (wake.isHeld()) wake.release();
        if (wifi.isHeld()) wifi.release();
        session.release();
        super.onDestroy();
    }

    // ======================== what the car shows ============================

    private String title() { return Engine.fmt(e.vfoA) + " " + e.mode.label(); }
    private static String bandName(BandPlan.Band b) { return b == null ? "" : b.ham ? b.name + " meters" : b.name; }

    @Override public void message(String s) { }
    /** Tuning can change things many times a second, so updates to the car and notification are paced. */
    @Override public void changed() { if (!queued) { queued = true; app.main.postDelayed(() -> { queued = false; if (alive) publish(); }, 200); } }
    private boolean queued, alive = true; private int savedCount = -1;

    private void publish() {
        if (e.running()) { if (!app.carMicOpen && (app.refocus || (!e.muted && !hasFocus))) { app.refocus = false; takeFocus(); } }
        else if (foreground) { // turned off while the car is still bound to this service
            foreground = false; stopForeground(STOP_FOREGROUND_REMOVE); am.abandonAudioFocusRequest(focus); hasFocus = false;
            if (wake.isHeld()) wake.release(); if (wifi.isHeld()) wifi.release();
        }
        if (savedCount != e.memories.size()) { if (savedCount >= 0) notifyChildrenChanged("saved"); savedCount = e.memories.size(); }
        boolean on = e.link == Engine.Link.ON || e.link == Engine.Link.LOST;
        String line2 = e.seeking() ? "Seeking" : bandName(BandPlan.at(e.vfoA));
        for (Memory m : e.memories) if (m.hz == e.vfoA) line2 = m.name;
        int st = on ? (e.muted ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_PLAYING) : app.searching || e.link == Engine.Link.CONNECTING ? PlaybackState.STATE_BUFFERING : app.problem != null ? PlaybackState.STATE_ERROR : PlaybackState.STATE_PAUSED;
        String now = title() + line2 + st + e.nr + e.carStep + app.problem;
        if (now.equals(shown)) return;
        shown = now;
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title()).putString(MediaMetadata.METADATA_KEY_ARTIST, line2)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "Pocket HL2").putLong(MediaMetadata.METADATA_KEY_DURATION, -1).build());
        String stp = e.carStep >= 1000 ? e.carStep / 1000 + " kHz" : e.carStep + " Hz";
        PlaybackState.Builder b = new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID | PlaybackState.ACTION_PLAY_FROM_SEARCH)
                .setState(st, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1)
                .addCustomAction(DOWN, "Down " + stp, R.drawable.ic_minus)
                .addCustomAction(UP, "Up " + stp, R.drawable.ic_plus)
                .addCustomAction(NR, e.nr > 0 ? "Noise reduction off" : "Noise reduction on", e.nr > 0 ? R.drawable.ic_nr_on : R.drawable.ic_nr);
        if (st == PlaybackState.STATE_ERROR) b.setErrorMessage(app.problem + ". Check it when you are parked.");
        session.setPlaybackState(b.build());
        if (foreground) getSystemService(NotificationManager.class).notify(1, notification());
    }

    private final class Controls extends MediaSession.Callback {
        @Override public void onPlay() { e.muted = false; if (!e.running()) app.autoConnect(); else takeFocus(); app.changed(); }
        @Override public void onPause() { e.muted = true; e.stopSeek(); app.changed(); }
        @Override public void onStop() { onPause(); }
        @Override public void onSkipToNext() { if (e.seeking()) e.stopSeek(); else e.seek(1); app.changed(); }
        @Override public void onSkipToPrevious() { if (e.seeking()) e.stopSeek(); else e.seek(-1); app.changed(); }
        @Override public void onCustomAction(String a, Bundle x) {
            e.stopSeek();
            if (UP.equals(a)) e.stepBy(1, e.carStep); else if (DOWN.equals(a)) e.stepBy(-1, e.carStep); else if (NR.equals(a)) { e.nr = e.nr > 0 ? 0 : 2; e.apply(); }
            app.changed();
        }
        @Override public void onPlayFromMediaId(String id, Bundle x) {
            if (id.startsWith("b:")) { for (BandPlan.Band b : BandPlan.BANDS) if (b.name.equals(id.substring(2))) e.goBand(b); }
            else if (id.startsWith("m:")) for (Memory m : e.memories) if (id.equals("m:" + m.name + ":" + m.hz)) e.recall(m);
            onPlay();
        }
        @Override public void onPlayFromSearch(String q, Bundle x) {
            VoiceQuery v = VoiceQuery.parse(q, e.memories);
            if (v.band != null) e.goBand(v.band); else if (v.memory != null) e.recall(v.memory); else if (v.hz > 0) { e.stopSeek(); e.setFreq(v.hz); }
            onPlay();
        }
    }

    // ======================== browsing in the car ===========================

    @Override public BrowserRoot onGetRoot(String pkg, int uid, Bundle hints) {
        Bundle b = new Bundle();
        b.putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true);
        b.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1);
        b.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1);
        return new BrowserRoot("root", b);
    }

    @Override public void onLoadChildren(String parent, Result<List<MediaBrowser.MediaItem>> r) {
        List<MediaBrowser.MediaItem> l = new ArrayList<>();
        switch (parent) {
            case "root": l.add(folder("saved", "Saved", R.drawable.ic_star)); l.add(folder("bands", "Bands", R.drawable.ic_wave)); break;
            case "saved": for (Memory m : e.memories) l.add(item("m:" + m.name + ":" + m.hz, m.name, Engine.fmt(m.hz) + " " + m.mode.label())); break;
            case "bands": for (BandPlan.Band b : BandPlan.BANDS) l.add(item("b:" + b.name, bandName(b), b.ham ? "Last used frequency" : "Listen only")); break;
            default: break;
        }
        r.sendResult(l);
    }

    private MediaBrowser.MediaItem folder(String id, String t, int icon) {
        return new MediaBrowser.MediaItem(new MediaDescription.Builder().setMediaId(id).setTitle(t).setIconUri(android.net.Uri.parse("android.resource://" + getPackageName() + "/" + icon)).build(), MediaBrowser.MediaItem.FLAG_BROWSABLE);
    }
    private static MediaBrowser.MediaItem item(String id, String t, String s) {
        return new MediaBrowser.MediaItem(new MediaDescription.Builder().setMediaId(id).setTitle(t).setSubtitle(s).build(), MediaBrowser.MediaItem.FLAG_PLAYABLE);
    }
}
