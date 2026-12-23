package app.pockethl2;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import app.pockethl2.core.Engine;

/** Speaker and microphone at 48 kHz mono. */
final class Audio {
    static final class Out implements Engine.AudioOut {
        private final AudioTrack t; private short[] s = new short[0];
        Out() {
            int min = AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            t = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(Math.max(min, 4800 * 2)).setTransferMode(AudioTrack.MODE_STREAM).build();
            t.play();
        }
        @Override public void write(double[] m, int n) {
            if (s.length < n) s = new short[n];
            for (int i = 0; i < n; i++) s[i] = (short) Math.max(-32767, Math.min(32767, m[i] * 32767));
            int o = 0;
            while (o < n) {
                int k = t.write(s, o, n - o);
                if (k < 0) throw new IllegalStateException("speaker error " + k);
                if (k == 0) return;
                o += k;
            }
        }
        @Override public void close() { try { t.stop(); } catch (IllegalStateException ignored) { } t.release(); }
    }

    static final class In implements Engine.AudioIn {
        private final AudioRecord r; private short[] s = new short[0];
        private In(AudioRecord r) { this.r = r; }

        @SuppressLint("MissingPermission")
        static In open(Context c) {
            if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return null;
            int min = AudioRecord.getMinBufferSize(48000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord r = null;
            try {
                // VOICE_RECOGNITION avoids the phone's own gain riding and echo cancelling.
                r = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 48000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 4800 * 2));
                if (r.getState() == AudioRecord.STATE_INITIALIZED) { r.startRecording(); if (r.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) return new In(r); }
            } catch (RuntimeException ignored) { }
            if (r != null) r.release();
            return null;
        }
        @Override public boolean read(double[] m, int n) {
            if (s.length < n) s = new short[n];
            int o = 0;
            while (o < n) { int k = r.read(s, o, n - o); if (k <= 0) return false; o += k; }
            for (int i = 0; i < n; i++) m[i] = s[i] / 32768.0;
            return true;
        }
        @Override public void close() { try { r.stop(); } catch (IllegalStateException ignored) { } r.release(); }
    }
}
