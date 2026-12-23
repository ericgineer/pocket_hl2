package app.pockethl2;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;

/** Watches for Android Auto and turns the driving lock on while the phone is connected to a car. */
final class CarMonitor {
    // Published interface of androidx.car.app.connection.CarConnection.
    private static final String ACTION = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED";
    private static final Uri STATE = Uri.parse("content://androidx.car.app.connection");
    private static final String COLUMN = "CarConnectionState";

    private final App app;
    private volatile boolean unlocked;
    volatile boolean inCar;

    CarMonitor(App a) { app = a; }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    void start() {
        BroadcastReceiver r = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { check(); } };
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, new IntentFilter(ACTION), Context.RECEIVER_EXPORTED);
        else app.registerReceiver(r, new IntentFilter(ACTION));
        check();
    }

    void check() {
        new Thread(() -> {
            int st = 0;
            try (Cursor c = app.getContentResolver().query(STATE, new String[]{COLUMN}, null, null, null)) {
                if (c != null && c.moveToFirst()) { int k = c.getColumnIndex(COLUMN); if (k >= 0) st = c.getInt(k); }
            } catch (RuntimeException ignored) { }
            boolean now = st != 0; // 1 = car's own system, 2 = Android Auto
            if (!now) unlocked = false;
            inCar = now;
            // Android Auto takes sound in large, uneven gulps, so keep more of it ready.
            app.engine.setAudioReserve(now ? 300 : 100);
            app.engine.setDriving(now && !unlocked);
        }, "car-check").start();
    }

    /** The user has said they are parked or a passenger. Lasts until the phone leaves the car. */
    void unlock() { unlocked = true; app.engine.setDriving(false); }
}
