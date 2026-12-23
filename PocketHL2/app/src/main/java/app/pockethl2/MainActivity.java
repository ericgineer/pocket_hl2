package app.pockethl2;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import app.pockethl2.core.Engine;
import app.pockethl2.core.Protocol;
import app.pockethl2.core.VoiceQuery;
import app.pockethl2.ui.RadioUi;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.function.Consumer;

public final class MainActivity extends Activity implements RadioUi.Host, App.Watcher {
    private App app; private RadioUi ui; private RadioView view; private boolean resumed;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        app = App.of(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        if (Build.VERSION.SDK_INT >= 28) getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        ui = new RadioUi(app.engine, this, app.ui());
        ui.unlock = app.car::unlock;
        view = new RadioView(this);
        setContentView(view);
        app.watchers.add(this);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        if (b == null) { voice(getIntent()); if (app.known()) app.autoConnect(); }
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); voice(i); }

    private void voice(Intent i) {
        if (i == null || !"android.media.action.MEDIA_PLAY_FROM_SEARCH".equals(i.getAction())) return;
        Engine e = app.engine; VoiceQuery v = VoiceQuery.parse(i.getStringExtra("query"), e.memories);
        if (v.band != null) e.goBand(v.band); else if (v.memory != null) e.recall(v.memory); else if (v.hz > 0) e.setFreq(v.hz);
        e.muted = false; app.autoConnect();
    }

    @Override protected void onResume() { super.onResume(); resumed = true; app.car.check(); view.invalidate(); }
    @Override protected void onPause() {
        // Never leave the transmitter running from a screen nobody can see. A hand mic on the radio is separate.
        ui.cancel();
        if (app.engine.transmitting && !app.engine.status.ptt) app.engine.forceRx(null);
        app.ui(ui.saved()); resumed = false; super.onPause();
    }
    @Override protected void onDestroy() { app.watchers.remove(this); super.onDestroy(); }
    @SuppressWarnings("deprecation") @Override public void onBackPressed() { if (!ui.back()) super.onBackPressed(); }

    // ---- App.Watcher -------------------------------------------------------
    @Override public void changed() { }
    @Override public void message(String s) { ui.message(s); }

    // ---- RadioUi.Host --------------------------------------------------------
    @Override public void askText(String title, String initial, boolean numeric, Consumer<String> done) {
        EditText t = new EditText(this); t.setText(initial); t.setSingleLine(true); t.setSelectAllOnFocus(true);
        t.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        FrameLayout f = new FrameLayout(this); int p = (int) (22 * getResources().getDisplayMetrics().density); f.setPadding(p, p / 2, p, 0); f.addView(t);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(title).setView(f).setPositiveButton("OK", (x, w) -> done.accept(t.getText().toString())).setNegativeButton("Cancel", null).create();
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show(); t.requestFocus();
    }
    @Override public void scan() { ui.scanning = true; ui.scanNote = null; app.scan((l, note) -> { ui.scanning = false; ui.found = l; ui.scanNote = note; }); }
    @Override public void connect(Protocol.Found f) { app.connect(f); }
    @Override public void connectIp(String ip) { if (ip.matches("\\d{1,3}(\\.\\d{1,3}){3}")) app.open(ip, "Hermes Lite 2"); else ui.message("Enter an address such as 192.168.1.50"); }
    @Override public void demo() { app.demo(); }
    @Override public void disconnect() { app.disconnect(); }
    @Override public void openTethering() {
        for (String a : new String[]{"android.settings.TETHER_SETTINGS", Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_SETTINGS})
            try { startActivity(new Intent(a)); return; } catch (ActivityNotFoundException | SecurityException ignored) { }
    }
    @Override public void haptic() { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); }
    @Override public boolean hasMic() { return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED; }
    @Override public void needMic() { requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1); }
    @Override public void chooseCarMic(boolean c) {
        if (!hasMic()) needMic();
        else if (c && Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 3);
    }
    @Override public void testMic() {
        if (!hasMic()) { needMic(); return; }
        ui.micTesting = true; ui.micResult = null;
        app.testMic(s -> { ui.micTesting = false; ui.micResult = s; });
    }
    @Override public void saveUi(String s) { app.ui(s); }
    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (code != 1) return;
        if (!hasMic()) ui.message("Voice needs the microphone. Allow it in the app's settings.");
        else if (app.engine.running()) startForegroundService(new Intent(this, RadioService.class).setAction(RadioService.RUN)); // adds microphone use to the running service
    }
    @Override public void licenses() {
        String s;
        try (InputStream in = getAssets().open("COPYING.txt")) { ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[8192]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n); s = o.toString("UTF-8"); }
        catch (Exception e) { s = "GNU General Public License version 3, https://www.gnu.org/licenses/gpl-3.0.html"; }
        TextView t = new TextView(this); t.setText(s); t.setTextSize(12); int p = (int) (18 * getResources().getDisplayMetrics().density); t.setPadding(p, p, p, p);
        ScrollView v = new ScrollView(this); v.addView(t); new AlertDialog.Builder(this).setView(v).setPositiveButton("Close", null).show();
    }

    // ---- the one view ----------------------------------------------------------
    private final class RadioView extends View {
        private final ScaleGestureDetector scale; private boolean pinching; private int finger = -1;

        RadioView(Context c) {
            super(c);
            setContentDescription("Pocket HL2 radio");
            scale = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                private float total;
                @Override public boolean onScaleBegin(ScaleGestureDetector d) { total = 1; pinching = true; ui.pinch(1, 0); return true; }
                @Override public boolean onScale(ScaleGestureDetector d) { total *= d.getScaleFactor(); ui.pinch(total, 1); return true; }
            });
            setOnApplyWindowInsetsListener((v, i) -> { inset(i); return i; });
        }

        @SuppressWarnings("deprecation")
        private void inset(android.view.WindowInsets i) {
            int l = i.getSystemWindowInsetLeft(), t = i.getSystemWindowInsetTop(), r = i.getSystemWindowInsetRight(), b = i.getSystemWindowInsetBottom();
            if (Build.VERSION.SDK_INT >= 28 && i.getDisplayCutout() != null) { l = Math.max(l, i.getDisplayCutout().getSafeInsetLeft()); t = Math.max(t, i.getDisplayCutout().getSafeInsetTop()); r = Math.max(r, i.getDisplayCutout().getSafeInsetRight()); }
            ui.insets(l, t, r, b);
        }

        @Override protected void onDraw(Canvas c) {
            ui.draw(c, getWidth(), getHeight(), getResources().getDisplayMetrics().density);
            if (resumed) postInvalidateDelayed(33);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent m) {
            // Two fingers zoom the spectrum, but not while a finger is holding the talk button.
            if (!app.engine.transmitting && !app.engine.driving) scale.onTouchEvent(m);
            int i = m.getActionIndex();
            switch (m.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: pinching = false; finger = m.getPointerId(0); ui.touch(m.getX(), m.getY(), 0); break;
                case MotionEvent.ACTION_MOVE: { int k = m.findPointerIndex(finger); if (k >= 0 && !pinching) ui.touch(m.getX(k), m.getY(k), 1); break; }
                case MotionEvent.ACTION_POINTER_UP: if (m.getPointerId(i) == finger) { ui.touch(m.getX(i), m.getY(i), pinching ? 3 : 2); finger = -1; } break;
                case MotionEvent.ACTION_UP: if (finger != -1) ui.touch(m.getX(), m.getY(), pinching ? 3 : 2); finger = -1; break;
                case MotionEvent.ACTION_CANCEL: ui.cancel(); finger = -1; break;
                default: break;
            }
            invalidate();
            return true;
        }
    }
}
