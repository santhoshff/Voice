package dev.stardive.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.IBinder;
import dev.stardive.core.ActionModel;
import dev.stardive.core.AgentLoop;
import dev.stardive.core.ModelChoice;
import dev.stardive.core.Models;
import dev.stardive.core.Status;

/** One voice session: microphone and speech in, actions on the phone, the floating pill out. */
public final class SessionService extends Service {
    static final String STOP = "dev.stardive.STOP";
    static volatile SessionService running;
    static volatile String problem = "";
    static volatile Runnable onChange;

    private AgentLoop loop;
    private Speech speech;
    private volatile AudioRecord record;
    private volatile boolean active;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (running != null) return START_NOT_STICKY;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("session", "Voice session", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, SessionService.class).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "session").setContentTitle("Stardive is listening")
                .setSmallIcon(R.drawable.icon)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build()).setOngoing(true).build();
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);

        Settings settings = new Settings(this);
        ModelChoice choice = settings.load();
        String modelKey = settings.apiKey(choice.provider), soniox = settings.sonioxKey();
        final StardiveAccessibility phone = StardiveAccessibility.instance;
        if (phone == null) { fail("Turn on Stardive under Accessibility settings first."); return START_NOT_STICKY; }
        if (choice.problem() != null) { fail(choice.problem()); return START_NOT_STICKY; }
        if (modelKey == null && !choice.provider.keyOptional) { fail("Add your " + choice.provider.name + " API key first."); return START_NOT_STICKY; }
        if (soniox == null) { fail("Add your Soniox API key first."); return START_NOT_STICKY; }

        problem = "";
        running = this;
        active = true;
        phone.sendImages = choice.screenshots;
        ActionModel model = Models.create(choice, modelKey == null ? "" : modelKey);
        phone.overlay.show(new Runnable() {
            @Override public void run() { stopSelf(); }
        }, new Runnable() {
            @Override public void run() { if (loop != null) loop.cancelConfirmation(); }
        });
        loop = new AgentLoop(phone, model, new AgentLoop.Config(), new AgentLoop.Listener() {
            @Override public void status(Status s) { phone.overlay.set(s); }
        });
        speech = new Speech(soniox, new Speech.Listener() {
            @Override public void partial(String text) { if (active) loop.partial(text); }
            @Override public void utterance(String text) { if (active) loop.utterance(text); }
            @Override public void failed(String reason) { problem = reason; stopSelf(); }
        });
        speech.start();
        startMicrophone();
        changed();
        return START_NOT_STICKY;
    }

    private void startMicrophone() {
        final int size = Math.max(AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 6400);
        try {
            record = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, size);
            if (record.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException();
            record.startRecording();
        } catch (RuntimeException e) {
            problem = "The microphone is unavailable.";
            stopSelf();
            return;
        }
        final AudioRecord mic = record;
        new Thread("stardive-mic") {
            @Override public void run() {
                while (active) {
                    byte[] chunk = new byte[3200]; // 100 ms
                    int got = 0;
                    while (got < chunk.length && active) {
                        int n = mic.read(chunk, got, chunk.length - got);
                        if (n < 0) { if (active) { problem = "The microphone stopped working."; stopSelf(); } return; }
                        got += n;
                    }
                    if (active) speech.append(chunk);
                }
            }
        }.start();
    }

    private void fail(String message) {
        problem = message;
        changed();
        stopSelf();
    }

    private void changed() {
        Runnable r = onChange;
        if (r != null) r.run();
    }

    @Override public void onDestroy() {
        active = false;
        running = null;
        if (loop != null) loop.shutdown();
        if (speech != null) speech.stop();
        AudioRecord mic = record;
        if (mic != null) { try { mic.stop(); } catch (RuntimeException ignored) { } mic.release(); }
        StardiveAccessibility phone = StardiveAccessibility.instance;
        if (phone != null) phone.overlay.hide();
        changed();
        super.onDestroy();
    }
}
