package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.google.android.gms.cast.framework.CastSession;
import com.liskovsoft.sharedutils.mylogger.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Manda un video a la app de YouTube de un Chromecast / Google TV con el protocolo «lounge» (no oficial, el de casttube).
 * 1) Por el canal Cast «mdx» se pide el screenId de la tele. 2) Con él se pide el lounge token. 3) Se hace «bind»
 * (sesión remota) y 4) se manda setPlaylist con el video y su posición.
 * La red va en un hilo de fondo; los resultados vuelven al hilo principal. Nada corre por cuadro.
 */
class YouTubeCastSender {
    private static final String TAG = "YouTubeCastSender";
    private static final String NS_MDX = "urn:x-cast:com.google.youtube.mdx";
    private static final String BASE = "https://www.youtube.com/api/lounge/";
    private static final int STATUS_WAIT_SEC = 10;
    private static final Pattern SID = Pattern.compile("\"c\",\"(.*?)\",");
    private static final Pattern GSESSION = Pattern.compile("\"S\",\"(.*?)\"\\]");

    interface Callback {
        /** En el hilo principal */
        void onResult(boolean ok);
    }

    private final Context mContext;
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final Object mLock = new Object();
    private CastSession mSession;
    // Se llena con la respuesta mdxSessionStatus; el hilo de fondo la espera
    private volatile String mScreenId;
    private CountDownLatch mStatusLatch = new CountDownLatch(1);
    private String mLoungeToken;
    private String mTokenScreenId;

    YouTubeCastSender(Context context) {
        mContext = context.getApplicationContext();
    }

    ExecutorService executor() {
        return mExecutor;
    }

    boolean isAttached() {
        synchronized (mLock) {
            return mSession != null;
        }
    }

    /** Sesión Cast conectada: se abre el canal mdx y se pide el estado para saber el screenId. */
    void attach(CastSession session) {
        detach();
        synchronized (mLock) {
            mSession = session;
            mScreenId = null;
            mStatusLatch = new CountDownLatch(1);
        }
        try {
            session.setMessageReceivedCallbacks(NS_MDX, (device, ns, message) -> onMdxMessage(message));
            session.sendMessage(NS_MDX, "{\"type\":\"getMdxSessionStatus\"}");
        } catch (Exception e) {
            Log.e(TAG, "No se pudo abrir el canal mdx: " + e);
        }
    }

    void detach() {
        CastSession old;
        synchronized (mLock) {
            old = mSession;
            mSession = null;
        }
        if (old != null) {
            try {
                old.removeMessageReceivedCallbacks(NS_MDX);
            } catch (Exception e) {
                Log.e(TAG, "removeMessageReceivedCallbacks: " + e);
            }
        }
    }

    private void onMdxMessage(String message) {
        try {
            JSONObject json = new JSONObject(message);
            if (!"mdxSessionStatus".equals(json.optString("type"))) {
                return;
            }
            JSONObject data = json.optJSONObject("data");
            String id = data != null ? data.optString("screenId", null) : null;
            if (id != null && !id.isEmpty()) {
                mScreenId = id;
                mStatusLatch.countDown();
            }
        } catch (Exception e) {
            Log.e(TAG, "Mensaje mdx ilegible: " + e);
        }
    }

    /** Manda el video (con su posición en segundos) a la tele. El resultado llega al hilo principal. */
    void play(String videoId, long positionSec, Callback callback) {
        mExecutor.execute(() -> {
            boolean ok = false;
            try {
                ok = doPlay(videoId, positionSec);
            } catch (Exception e) {
                Log.e(TAG, "Falló el envío: " + e);
            }
            final boolean result = ok;
            mMain.post(() -> callback.onResult(result));
        });
    }

    private boolean doPlay(String videoId, long positionSec) throws Exception {
        CountDownLatch latch;
        synchronized (mLock) {
            latch = mStatusLatch;
        }
        if (mScreenId == null && !latch.await(STATUS_WAIT_SEC, TimeUnit.SECONDS)) {
            Log.e(TAG, "La tele no respondió a getMdxSessionStatus");
            return false;
        }
        String screenId = mScreenId;
        if (screenId == null) {
            return false;
        }
        // Dos intentos: si una request de sesión da 400/404 se hace bind de nuevo (y token nuevo) y se reintenta una vez
        for (int attempt = 0; attempt < 2; attempt++) {
            if (mLoungeToken == null || !screenId.equals(mTokenScreenId)) {
                mLoungeToken = fetchLoungeToken(screenId);
                mTokenScreenId = screenId;
            }
            if (mLoungeToken == null) {
                return false;
            }
            // Bind en cada video nuevo: es lo más robusto (casttube lo hace por un fallo de sincronía a los ~30 s)
            String[] sess = bind(mLoungeToken);
            if (sess == null) {
                mLoungeToken = null;
                continue;
            }
            int rid = 1; // tras el bind RID pasa a 1
            int code = setPlaylist(mLoungeToken, sess[0], sess[1], rid, videoId, positionSec);
            if (code >= 200 && code < 300) {
                return true;
            }
            Log.e(TAG, "setPlaylist respondió " + code);
            if (code != 400 && code != 404) {
                return false;
            }
            mLoungeToken = null;
        }
        return false;
    }

    /**
     * Le dice a la tele que pare el video (lounge «stopVideo»). Es HTTP puro: no usa la CastSession, así que
     * funciona aunque la sesión ya se esté cerrando. detach() no borra screenId ni token; attach() sí resetea
     * el screenId, por eso se captura aquí, al llamar, y no dentro de la tarea.
     */
    void stop() {
        final String screenId = mScreenId;
        if (screenId == null) {
            return;
        }
        mExecutor.execute(() -> {
            try {
                String token = mLoungeToken;
                if (token == null || !screenId.equals(mTokenScreenId)) {
                    token = fetchLoungeToken(screenId);
                    mLoungeToken = token;
                    mTokenScreenId = screenId;
                }
                if (token == null) {
                    return;
                }
                String[] sess = bind(token);
                if (sess == null) {
                    mLoungeToken = null;
                    return;
                }
                String url = BASE + "bc/bind?SID=" + enc(sess[0]) + "&gsessionid=" + enc(sess[1]) + "&RID=1&VER=8&CVER=1";
                int code = post(url, form("req0__sc", "stopVideo", "count", "1"), token).code;
                if (code < 200 || code >= 300) {
                    Log.e(TAG, "stopVideo respondió " + code);
                }
            } catch (Exception e) {
                Log.e(TAG, "Falló stopVideo: " + e);
            }
        });
    }

    private String fetchLoungeToken(String screenId) throws Exception {
        Response r = post(BASE + "pairing/get_lounge_token_batch", form("screen_ids", screenId), null);
        if (r.code != 200) {
            Log.e(TAG, "get_lounge_token_batch respondió " + r.code);
            return null;
        }
        return new JSONObject(r.body).getJSONArray("screens").getJSONObject(0).optString("loungeToken", null);
    }

    /** @return {SID, gsessionid} o null */
    private String[] bind(String token) throws Exception {
        String body = form("device", "REMOTE_CONTROL", "id", deviceId(), "name", "MiTube", "mdx-version", "3",
                "pairing_type", "cast", "app", "android-phone-13.14.55", "loungeIdToken", token);
        Response r = post(BASE + "bc/bind?RID=0&VER=8&CVER=1", body, token);
        if (r.code != 200) {
            Log.e(TAG, "bind respondió " + r.code);
            return null;
        }
        Matcher sid = SID.matcher(r.body);
        Matcher gs = GSESSION.matcher(r.body);
        if (sid.find() && gs.find()) {
            return new String[]{sid.group(1), gs.group(1)};
        }
        Log.e(TAG, "bind sin SID/gsessionid");
        return null;
    }

    private int setPlaylist(String token, String sid, String gsession, int rid, String videoId, long positionSec) throws Exception {
        String url = BASE + "bc/bind?SID=" + enc(sid) + "&gsessionid=" + enc(gsession) + "&RID=" + rid + "&VER=8&CVER=1";
        String body = form("req0__sc", "setPlaylist", "req0_listId", "", "req0_currentTime", String.valueOf(positionSec),
                "req0_currentIndex", "-1", "req0_audioOnly", "false", "req0_videoId", videoId, "count", "1");
        return post(url, body, token).code;
    }

    /** Id estable de este «control remoto»: la tele lo muestra y reconoce entre envíos */
    private String deviceId() {
        SharedPreferences p = mContext.getSharedPreferences("cast", Context.MODE_PRIVATE);
        String id = p.getString("device_id", null);
        if (id == null) {
            id = UUID.randomUUID().toString();
            p.edit().putString("device_id", id).apply();
        }
        return id;
    }

    // ---- HTTP ----

    private static class Response {
        int code;
        String body;
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }

    private static String form(String... kv) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < kv.length; i += 2) {
            if (i > 0) {
                sb.append('&');
            }
            sb.append(enc(kv[i])).append('=').append(enc(kv[i + 1]));
        }
        return sb.toString();
    }

    private static Response post(String url, String body, String loungeToken) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod("POST");
            c.setConnectTimeout(10_000);
            c.setReadTimeout(10_000);
            c.setDoOutput(true);
            c.setRequestProperty("Origin", "https://www.youtube.com/");
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            if (loungeToken != null) {
                c.setRequestProperty("X-YouTube-LoungeId-Token", loungeToken);
            }
            try (OutputStream os = c.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            Response r = new Response();
            r.code = c.getResponseCode();
            InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
            r.body = in == null ? "" : readAll(in);
            return r;
        } finally {
            c.disconnect();
        }
    }

    private static String readAll(InputStream in) throws Exception {
        try (InputStream i = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = i.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toString("UTF-8");
        }
    }
}
