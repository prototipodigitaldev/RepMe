package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;

/**
 * Mantiene viva la app mientras se descarga una lista (segundo plano y pantalla apagada): un hilo que corre
 * SongQueue.work, un bloqueo de CPU con tope y la notificación. En pausa suelta el primer plano, deja la
 * notificación descartable y se detiene.
 */
public class SongDownloadService extends Service {
    private static final String TAG = "SongDownloadService";
    private static final String CHANNEL_ID = "downloads";
    private static final int NOTIFICATION_ID = 1002; // 1001 es la de reproducción
    private static final String ACTION_RUN = "com.liskovsoft.smartyoutubetv2.mobile.download.RUN";
    private static final String ACTION_PAUSE = "com.liskovsoft.smartyoutubetv2.mobile.download.PAUSE";
    private static final String ACTION_RESUME = "com.liskovsoft.smartyoutubetv2.mobile.download.RESUME";
    private static final String ACTION_STOP = "com.liskovsoft.smartyoutubetv2.mobile.download.STOP";
    // Solo se renueva por canción y un video largo con red lenta pasa de 10 min; se suelta igual al terminar
    private static final long WAKE_MS = 30 * 60_000;
    private static final long MIN_UPDATE_MS = 1_000;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mListener = this::refresh;
    private final Runnable mLateRefresh = this::refresh;
    private Thread mWorker;
    private PowerManager.WakeLock mWakeLock;
    private boolean mForeground;
    private int mStartId;
    private String mShown; // lo que dice la notificación, para no repetirla
    private long mShownAt;

    static void start(Context context) {
        try {
            ContextCompat.startForegroundService(context, new Intent(context, SongDownloadService.class).setAction(ACTION_RUN));
        } catch (RuntimeException e) {
            // Android 12+: desde segundo plano puede no estar permitido
            Log.d(TAG, "No se pudo arrancar: " + e.getClass().getSimpleName());
            SongQueue.pause(SongQueue.Reason.SYSTEM);
        }
    }

    /** Quita la notificación de una pausa. Con el servicio en primer plano no hace nada: la quita él al terminar. */
    static void dismiss(Context context) {
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        manager.cancel(NOTIFICATION_ID);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        // La app puede nacer aquí (botón de la notificación), sin pasar por la pantalla de arranque
        GlobalPreferences.instance(getApplicationContext());
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, getString(R.string.mobile_queue_channel),
                    NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
        SongQueue.addListener(mListener);
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        mStartId = startId;
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_PAUSE.equals(action)) {
            SongQueue.pause();
        } else if (ACTION_STOP.equals(action)) {
            SongQueue.stop(this);
        } else {
            if (ACTION_RESUME.equals(action)) {
                SongQueue.resume(this);
            }
            // Cada startForegroundService exige llamar a startForeground enseguida
            if (!goForeground()) {
                SongQueue.pause(SongQueue.Reason.SYSTEM);
            }
        }
        startWorker();
        if (mWorker == null) {
            settle();
        }
        return START_NOT_STICKY;
    }

    private void startWorker() {
        SongQueue.Status status = SongQueue.status(this);
        if (mWorker != null || !mForeground || status == null || status.paused || status.preparing) {
            return;
        }
        final Context app = getApplicationContext();
        mWorker = new Thread(() -> {
            try {
                SongQueue.work(app, this::keepAwake);
            } catch (RuntimeException e) {
                Log.d(TAG, "Se cortó la descarga: " + e.getClass().getSimpleName());
                SongQueue.pause(SongQueue.Reason.FAILS); // sin pausa volvería a arrancar sin fin
            } finally {
                releaseWake();
                mHandler.post(this::onWorkerDone);
            }
        }, "song-queue");
        mWorker.start();
        refresh();
    }

    private void onWorkerDone() {
        mWorker = null;
        startWorker(); // se pudo reanudar o empezar otra mientras terminaba
        if (mWorker == null) {
            settle();
        }
    }

    /** Sin hilo: en pausa queda la notificación descartable; sin lista se quita (y se avisa si terminó). */
    private void settle() {
        mHandler.removeCallbacks(mLateRefresh);
        SongQueue.Status status = SongQueue.status(this);
        String summary = SongQueue.takeSummary();
        if (status != null && status.paused) {
            if (mForeground) {
                // false = deja la notificación visible pero descartable
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH);
                mForeground = false;
            }
            show(build(status));
        } else {
            if (mForeground) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
                mForeground = false;
            }
            dismiss(this);
        }
        if (summary != null) {
            int cut = summary.indexOf('\n');
            show(builder(summary.substring(0, cut), summary.substring(cut + 1)).setAutoCancel(true).build());
            MessageHelpers.showMessage(getApplicationContext(), summary.substring(cut + 1));
        }
        mShown = null;
        stopSelf(mStartId); // no se detiene si hay otro pedido en camino
    }

    /** Actualiza la notificación mientras trabaja: como mucho una vez por segundo y solo si cambió. */
    private void refresh() {
        if (mWorker == null || !mForeground) {
            // Pausa o fin pedidos con el servicio ya sin hilo
            return;
        }
        SongQueue.Status status = SongQueue.status(this);
        String shown = status == null ? "" : status.listId + status.finished + '/' + status.total + status.paused + status.song;
        if (shown.equals(mShown)) {
            return;
        }
        long wait = mShownAt + MIN_UPDATE_MS - SystemClock.elapsedRealtime();
        mHandler.removeCallbacks(mLateRefresh);
        if (wait > 0) {
            mHandler.postDelayed(mLateRefresh, wait);
            return;
        }
        mShown = shown;
        mShownAt = SystemClock.elapsedRealtime();
        show(build(status));
    }

    private boolean goForeground() {
        SongQueue.Status status = SongQueue.status(this);
        Notification notification = build(status);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            mForeground = true;
            return true;
        } catch (RuntimeException e) {
            Log.d(TAG, "No se pudo pasar a primer plano: " + e.getClass().getSimpleName());
            return false;
        }
    }

    private void show(Notification notification) {
        try {
            getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification);
        } catch (RuntimeException e) {
            Log.d(TAG, "No se pudo mostrar la notificación: " + e.getClass().getSimpleName());
        }
    }

    private NotificationCompat.Builder builder(String title, String text) {
        // Como tocar el ícono: trae la app al frente donde estaba
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open != null ? PendingIntent.getActivity(this, 1, open,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT) : null)
                .setOnlyAlertOnce(true)
                .setShowWhen(false);
    }

    /** status null: ya no hay lista y solo queda terminar la canción en curso (o cumplir el arranque). */
    private Notification build(@Nullable SongQueue.Status status) {
        if (status == null) {
            return builder(getString(R.string.mobile_queue_channel), getString(R.string.mobile_queue_stopping))
                    .setOngoing(true).build();
        }
        String text = status.paused
                ? mWorker != null && status.busy ? getString(R.string.mobile_queue_pausing) : status.line(this)
                : getString(status.isLong ? R.string.mobile_queue_position_long : R.string.mobile_queue_position,
                        status.position(), status.total, status.song != null ? status.song : "");
        NotificationCompat.Builder builder = builder(status.title, text)
                .setOngoing(!status.paused);
        if (status.paused) {
            builder.addAction(R.drawable.ic_mini_play, getString(R.string.mobile_queue_action_resume), action(ACTION_RESUME));
        } else {
            builder.setProgress(status.total, status.finished, false)
                    .addAction(R.drawable.ic_mini_pause, getString(R.string.mobile_queue_action_pause), action(ACTION_PAUSE));
        }
        builder.addAction(R.drawable.ic_close, getString(R.string.mobile_queue_action_stop), action(ACTION_STOP));
        return builder.build();
    }

    private PendingIntent action(String action) {
        Intent intent = new Intent(this, SongDownloadService.class).setAction(action);
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        // Reanudar vuelve a primer plano aunque el proceso haya muerto
        return Build.VERSION.SDK_INT >= 26 && ACTION_RESUME.equals(action)
                ? PendingIntent.getForegroundService(this, 0, intent, flags)
                : PendingIntent.getService(this, 0, intent, flags);
    }

    // Desde el hilo de trabajo
    private synchronized void keepAwake() {
        if (mWakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            mWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SmartTubeMobile:download");
            mWakeLock.setReferenceCounted(false);
        }
        mWakeLock.acquire(WAKE_MS);
    }

    private synchronized void releaseWake() {
        if (mWakeLock != null && mWakeLock.isHeld()) {
            mWakeLock.release();
        }
    }

    @Override
    public void onDestroy() {
        SongQueue.removeListener(mListener);
        mHandler.removeCallbacksAndMessages(null);
        if (mWorker != null) {
            SongQueue.pause(SongQueue.Reason.SYSTEM); // el sistema detuvo el servicio a media lista
        }
        releaseWake();
        super.onDestroy();
    }
}
