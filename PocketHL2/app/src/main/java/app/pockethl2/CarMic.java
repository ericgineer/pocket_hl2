package app.pockethl2;

import android.Manifest;
import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.ToneGenerator;
import app.pockethl2.core.Engine;
import java.util.function.BooleanSupplier;

/**
 * The car's own microphone, reached over the Bluetooth hands-free link that phone calls use.
 * Android Auto offers apps its microphone only through the Car App Library, which it refuses for
 * apps installed outside the Play Store, so this is the route that works here.
 */
@TargetApi(31)
final class CarMic implements Engine.AudioIn {
    private static CarMic current; // the hands-free link is shared by the whole phone, so only one at a time

    private final App app; private final AudioManager am;
    private AudioRecord rec; private short[] s = new short[0]; private int reads; private boolean closed;
    private final AudioManager.OnModeChangedListener calls;

    private CarMic(App a) {
        app = a; am = a.getSystemService(AudioManager.class);
        calls = m -> { if (call(m)) app.engine.forceRx("Transmit stopped for a phone call"); };
    }

    private static boolean call(int m) { return m == AudioManager.MODE_RINGTONE || m == AudioManager.MODE_IN_CALL; }
    private static boolean handsFree(AudioDeviceInfo d) { return d != null && (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || d.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET); }

    /** Blocks until the link carries sound. Returns null, after saying why, if it does not come up. */
    static CarMic open(App a, BooleanSupplier wanted) {
        CarMic m = new CarMic(a), old;
        synchronized (CarMic.class) { old = current; current = m; }
        if (old != null) old.close();
        String why;
        try { why = m.start(wanted); } catch (RuntimeException e) { why = "The car microphone could not be opened"; }
        if (why == null) return m;
        m.close();
        if (!why.isEmpty()) a.message(why);
        return null;
    }

    @SuppressLint("MissingPermission")
    private String start(BooleanSupplier wanted) {
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return "Allow the microphone in the app's settings first";
        if (call(am.getMode())) return "The car microphone is busy with a phone call";
        AudioDeviceInfo link = null, in = null;
        for (AudioDeviceInfo d : am.getAvailableCommunicationDevices()) if (handsFree(d) && (link == null || d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO)) link = d;
        if (link == null) return "The car's hands-free microphone is not connected. Check that phone calls are on for the car in Bluetooth settings";
        app.carMicOpen = true;
        am.addOnModeChangedListener(app.getMainExecutor(), calls);
        am.setMode(AudioManager.MODE_IN_COMMUNICATION);
        if (!am.setCommunicationDevice(link)) return "Android would not switch to the car microphone";
        int min = AudioRecord.getMinBufferSize(48000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 48000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 9600 * 2));
        if (rec.getState() != AudioRecord.STATE_INITIALIZED) return "The car microphone could not be opened";
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) if (d.getType() == link.getType() && (in == null || d.getAddress().equals(link.getAddress()))) in = d;
        if (in != null) rec.setPreferredDevice(in);
        rec.startRecording();
        // Accepting the request does not mean the link is up: wait until sound really arrives from it.
        short[] b = new short[960]; long t0 = System.currentTimeMillis(), routed = 0;
        while (System.currentTimeMillis() - t0 < 5000) {
            if (!wanted.getAsBoolean() || closed) return "";
            int n = rec.read(b, 0, b.length);
            if (n < 0) return "The car microphone could not be opened";
            if (!handsFree(rec.getRoutedDevice())) { routed = 0; continue; }
            if (routed == 0) routed = System.currentTimeMillis();
            boolean sound = false; for (int i = 0; i < n; i++) if (b[i] != 0) { sound = true; break; }
            // Some cars send pure silence until someone speaks, so do not insist on hearing something.
            if (sound || System.currentTimeMillis() - routed > 2000) { beep(); return null; }
        }
        return "The car microphone did not answer. Try the phone's microphone instead";
    }

    private void beep() {
        try { ToneGenerator t = new ToneGenerator(AudioManager.STREAM_VOICE_CALL, 70); t.startTone(ToneGenerator.TONE_PROP_BEEP, 120); app.main.postDelayed(t::release, 500); } catch (RuntimeException ignored) { }
    }

    @Override public boolean read(double[] m, int n) {
        if (closed) return false;
        if (s.length < n) s = new short[n];
        // If the link drops, Android would quietly carry on with the phone's microphone. Stop instead.
        if (++reads % 40 == 0 && !handsFree(rec.getRoutedDevice())) return false;
        int o = 0;
        while (o < n) { int k = rec.read(s, o, n - o); if (k <= 0) return false; o += k; }
        for (int i = 0; i < n; i++) m[i] = s[i] / 32768.0;
        return true;
    }

    @Override public void close() {
        synchronized (CarMic.class) {
            if (closed) return;
            closed = true;
            if (rec != null) { try { rec.stop(); } catch (IllegalStateException ignored) { } }
            if (current == this || current == null) {
                current = null;
                am.clearCommunicationDevice();
                am.setMode(AudioManager.MODE_NORMAL);
                app.carMicOpen = false; app.refocus = true;
            }
        }
        try { am.removeOnModeChangedListener(calls); } catch (RuntimeException ignored) { }
        if (rec != null) rec.release();
        app.changed();
    }
}
