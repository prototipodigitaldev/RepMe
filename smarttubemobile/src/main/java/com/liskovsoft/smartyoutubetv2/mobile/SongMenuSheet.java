package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.PlaylistInfo;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.sharedutils.rx.OnError;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SimpleMediaItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelUploadsPresenter;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.youtubeapi.service.YouTubeMediaItemService;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;

import java.util.List;

import io.reactivex.disposables.CompositeDisposable;
import io.reactivex.disposables.Disposable;

/**
 * Hoja de opciones de una canción en Música (reemplaza el menú de common en esa sección) y su hoja «Guardar en».
 * Las opciones que necesitan sesión o datos que la canción no trae se ocultan. Todo se arma al abrir la hoja, no al desplazar.
 */
final class SongMenuSheet {
    private static final int ACCENT = 0xFFFF5252; // el mismo acento de SongRow sobre fondo oscuro
    private static final int SECONDARY = 0xFFAAAAAA;

    /** Qué más ofrece la hoja según desde dónde se abre. */
    static final class Options {
        /** Lista propia abierta desde Música que contiene la canción: habilita «Quitar de esta lista». */
        String listId;
        /** Se quitó de listId (por «Quitar» o desmarcando en «Guardar en»): la pantalla quita la fila. */
        Runnable onRemovedFromList;
        /** Abierta desde la hoja Siguientes del reproductor: ahí «Ir a Siguientes» sobra. */
        boolean inPlayerQueue;
        /** Se quitó la descarga desde esta hoja: la pantalla «Descargas» se vuelve a armar. */
        Runnable onDownloadRemoved;
    }

    private final Context mContext;
    private final Video mVideo;
    private final Options mOptions;
    private final MusicSheet mSheet;
    private final CompositeDisposable mBag = new CompositeDisposable();

    private SongMenuSheet(Context context, Video video, Options options) {
        mContext = context;
        mVideo = video;
        mOptions = options;
        mSheet = new MusicSheet(context);
        mSheet.setOnDismiss(mBag::clear); // las llamadas en vuelo no tocan una hoja cerrada
    }

    static void show(Context context, Video video, @Nullable Options options) {
        if (video == null) {
            return;
        }
        SongMenuSheet menu = new SongMenuSheet(context, video, options != null ? options : new Options());
        menu.showMenu();
        menu.mSheet.show();
    }

    static boolean isSigned() {
        return YouTubeSignInService.instance().isSigned();
    }

    // ---- Menú ----

    private void showMenu() {
        final Context c = mContext;
        final Video v = mVideo;
        final boolean hasId = !TextUtils.isEmpty(v.videoId);
        final boolean signed = isSigned();

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(header(c, v));
        root.addView(divider(c));

        LinearLayout rows = new LinearLayout(c);
        rows.setOrientation(LinearLayout.VERTICAL);

        if (hasId) {
            rows.addView(MusicSheet.row(c, R.drawable.ic_share, c.getString(R.string.mobile_menu_share), () -> {
                mSheet.dismiss();
                Utils.displayShareVideoDialog(c, v.videoId);
            }));
        }
        addDownloadRow(rows);
        if (hasId && signed) {
            rows.addView(MusicSheet.row(c, R.drawable.ic_playlist_add, c.getString(R.string.mobile_menu_add_to_list), this::showSaveIn));
        }
        if (v.hasVideo()) {
            rows.addView(MusicSheet.row(c, R.drawable.ic_queue_music, c.getString(R.string.mobile_menu_add_to_next), () -> {
                mSheet.dismiss();
                v.fromQueue = true; // igual que «Agregar a la cola» de common
                Playlist.instance().add(v);
                PlaybackFragment.onUserQueueChanged();
                MessageHelpers.showMessage(c, R.string.mobile_menu_added_next);
            }));
        }
        if (!mOptions.inPlayerQueue && PlaybackFragment.isMusicActive()) {
            rows.addView(MusicSheet.row(c, R.drawable.ic_playlist_play, c.getString(R.string.mobile_menu_go_next), () -> {
                mSheet.dismiss();
                PlaybackFragment.openMusicQueue(c);
            }));
        }
        // Las canciones del buscador, listas y cola no traen channelId: con videoId se pide al tocar
        if (!TextUtils.isEmpty(v.channelId) || hasId) {
            rows.addView(MusicSheet.row(c, R.drawable.ic_account, c.getString(R.string.mobile_menu_go_artist), () -> {
                mSheet.dismiss();
                openArtist();
            }));
        }
        if (signed && canMarkNotInterested(v)) {
            rows.addView(MusicSheet.row(c, R.drawable.ic_block, c.getString(R.string.mobile_menu_not_interested), () -> {
                mSheet.dismiss();
                markNotInterested();
            }));
        }
        if (mOptions.listId != null && hasId && signed) {
            rows.addView(MusicSheet.row(c, R.drawable.ic_remove_circle, c.getString(R.string.mobile_list_remove_song), () -> {
                mSheet.dismiss();
                MusicListActions.removeSong(c, mOptions.listId, v.videoId, mOptions.onRemovedFromList);
            }));
        }

        ScrollView scroll = new ScrollView(c);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(rows);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.setPadding(0, 0, 0, MusicSheet.dp(c, 8));
        mSheet.setBody(root, scroll);
    }

    /** Descargar, el avance (sin acción) o quitar lo descargado. El avance es el del momento de abrir la hoja. */
    private void addDownloadRow(LinearLayout rows) {
        final Context c = mContext;
        final String id = mVideo.videoId;
        if (!SongDownloads.isValidId(id)) {
            return;
        }
        if (SongDownloads.find(c, id) != null) {
            rows.addView(MusicSheet.row(c, R.drawable.ic_download_done, c.getString(R.string.mobile_download_remove), () -> {
                mSheet.dismiss();
                SongDownloads.remove(c, id);
                if (mOptions.onDownloadRemoved != null) {
                    mOptions.onDownloadRemoved.run();
                }
            }));
        } else if (SongDownloads.isDownloading(id)) {
            rows.addView(MusicSheet.row(c, R.drawable.ic_download,
                    c.getString(R.string.mobile_download_progress, SongDownloads.percent()), () -> { }));
        } else if (!mVideo.isLive) {
            rows.addView(MusicSheet.row(c, R.drawable.ic_download, c.getString(R.string.mobile_download), () -> {
                mSheet.dismiss();
                SongDownloads.start(c, mVideo);
            }));
        }
    }

    private static View header(Context c, Video v) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(MusicSheet.dp(c, 20), MusicSheet.dp(c, 4), MusicSheet.dp(c, 20), MusicSheet.dp(c, 12));

        box.addView(MusicSheet.cover(c, v.getCardImageUrl(), 48, 6));

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMarginStart(MusicSheet.dp(c, 14));
        box.addView(texts, tp);

        TextView title = new TextView(c);
        title.setText(SongRow.songTitle(c, v));
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);

        String artist = SongRow.songSubtitle(v); // solo el artista, igual que las filas
        if (!TextUtils.isEmpty(artist) && !"null".equals(artist)) {
            TextView sub = new TextView(c);
            sub.setText(artist);
            sub.setTextColor(SECONDARY);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            sub.setMaxLines(1);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(sub);
        }
        return box;
    }

    static View divider(Context c) {
        View line = new View(c);
        line.setBackgroundColor(0x33FFFFFF);
        line.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, MusicSheet.dp(c, 1)));
        return line;
    }

    // ---- Acciones ----

    /** «No me interesa» necesita el token de feedback que YouTube manda con la canción (solo en algunos listados). */
    static boolean canMarkNotInterested(Video v) {
        MediaItem item = v.mediaItem;
        return item != null && (item.getFeedbackToken() != null || item.getFeedbackEndpoint() != null);
    }

    private void markNotInterested() {
        markNotInterested(mContext, mVideo);
    }

    /** Versión estática para reusarla desde el reproductor (⋯ de pantalla completa). */
    static void markNotInterested(Context c, Video video) {
        final MediaItem item = video.mediaItem;
        if (item == null) {
            return;
        }
        final Runnable done = () -> MessageHelpers.showMessage(c, R.string.mobile_menu_not_interested_done);
        final OnError fail = error -> MessageHelpers.showMessage(c, R.string.mobile_list_error);
        final YouTubeMediaItemService service = YouTubeMediaItemService.instance();
        if (item.getFeedbackEndpoint() == null) {
            RxHelper.execute(service.markAsNotInterestedObserve(item.getFeedbackToken()), fail, done);
        } else {
            // El endpoint trae dos fichas: la primera es «No me interesa» (la segunda, «No recomendar el canal»)
            RxHelper.execute(service.getFeedbackTokensObserve(item.getFeedbackEndpoint()), tokens -> {
                if (tokens != null && !tokens.isEmpty()) {
                    RxHelper.execute(service.markAsNotInterestedObserve(tokens.get(0)), fail, done);
                }
            }, fail);
        }
    }

    /**
     * Abre el canal del artista como lista de Música (mismo camino que el artista del buscador: página del canal, primer
     * grupo que no sean álbumes). El «Abrir canal» de common no sirve aquí: la app móvil no tiene pantalla de canal.
     */
    private void openArtist() {
        final Context c = mContext;
        final Handler main = new Handler(Looper.getMainLooper());
        if (!TextUtils.isEmpty(mVideo.channelId)) {
            openArtist(c, main, mVideo.channelId, mVideo.getAuthor());
            return;
        }
        // Un solo pedido, al tocar: los metadatos del video traen el canal (como en el reproductor). Sin atar a la hoja,
        // que ya se cerró.
        YouTubeServiceManager.instance().getMediaItemService().getMetadataObserve(mVideo.videoId).subscribe(
                meta -> main.post(() -> {
                    if (meta == null || TextUtils.isEmpty(meta.getChannelId())) {
                        MessageHelpers.showMessage(c, R.string.mobile_list_error);
                        return;
                    }
                    mVideo.channelId = meta.getChannelId(); // la próxima vez ya no hace falta pedirlo
                    openArtist(c, main, meta.getChannelId(), meta.getAuthor() != null ? meta.getAuthor() : mVideo.getAuthor());
                }),
                error -> main.post(() -> MessageHelpers.showMessage(c, R.string.mobile_list_error)));
    }

    private static void openArtist(Context c, Handler main, String channelId, String author) {
        final Video channel = new Video();
        channel.channelId = channelId;
        channel.title = author;
        final Disposable[] holder = new Disposable[1];
        holder[0] = YouTubeServiceManager.instance().getContentService().getChannelObserve(channelId).subscribe(
                groups -> {
                    MediaGroup pick = null;
                    for (MediaGroup g : groups) {
                        String t = g != null ? g.getTitle() : null;
                        boolean albums = t != null && t.toLowerCase().contains("lbum");
                        if (g != null && g.getMediaItems() != null && !g.getMediaItems().isEmpty() && !albums) {
                            pick = g;
                            break;
                        }
                    }
                    final MediaGroup found = pick;
                    main.post(() -> {
                        if (found == null) {
                            MessageHelpers.showMessage(c, R.string.mobile_list_error);
                            return;
                        }
                        PlaybackFragment.sOpenedFromMusic = true;
                        PlaybackFragment.sOriginFresh = true;
                        ChannelUploadsPresenter presenter = ChannelUploadsPresenter.instance(c);
                        presenter.clear();
                        presenter.setChannel(channel);
                        presenter.update(found);
                    });
                },
                error -> main.post(() -> MessageHelpers.showMessage(c, R.string.mobile_list_error)));
    }

    // ---- «Guardar en» ----

    /** Cambia la hoja a la lista de listas propias, con «Listo» abajo. Sin sesión solo muestra el aviso. */
    private void showSaveIn() {
        final Context c = mContext;
        final boolean signed = isSigned();
        final int height = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.72f);

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));

        // Barra de arriba: Cancelar | Guardar en | Nueva lista
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(MusicSheet.dp(c, 8), 0, MusicSheet.dp(c, 8), 0);
        TextView cancel = barText(c, R.string.mobile_menu_cancel, Color.WHITE, Gravity.START | Gravity.CENTER_VERTICAL);
        cancel.setOnClickListener(v -> mSheet.dismiss());
        bar.addView(cancel, new LinearLayout.LayoutParams(0, MusicSheet.dp(c, 48), 1f));
        TextView title = barText(c, R.string.mobile_menu_save_in, Color.WHITE, Gravity.CENTER);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        bar.addView(title, new LinearLayout.LayoutParams(0, MusicSheet.dp(c, 48), 1.2f));
        TextView create = barText(c, R.string.mobile_list_new, ACCENT, Gravity.END | Gravity.CENTER_VERTICAL);
        create.setOnClickListener(v -> {
            mSheet.dismiss();
            MusicListActions.createWithSong(c, mVideo, BrowseFragment::refreshOwnLists);
        });
        create.setVisibility(signed ? View.VISIBLE : View.INVISIBLE);
        bar.addView(create, new LinearLayout.LayoutParams(0, MusicSheet.dp(c, 48), 1f));
        root.addView(bar);
        root.addView(divider(c));

        // Centro: la lista (o el aviso sin sesión)
        FrameLayout center = new FrameLayout(c);
        root.addView(center, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final LinearLayout rows = new LinearLayout(c);
        rows.setOrientation(LinearLayout.VERTICAL);
        final ScrollView scroll = new ScrollView(c);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(rows);
        center.addView(scroll);

        final TextView note = new TextView(c);
        note.setTextColor(SECONDARY);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        note.setGravity(Gravity.CENTER);
        note.setPadding(MusicSheet.dp(c, 32), 0, MusicSheet.dp(c, 32), 0);
        center.addView(note, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        note.setVisibility(View.GONE);

        if (!signed) {
            scroll.setVisibility(View.GONE);
            note.setText(R.string.mobile_menu_signin_save);
            note.setVisibility(View.VISIBLE);
        } else {
            // Cargando: la pantalla queda vacía hasta que llega la lista (una sola llamada, al abrir)
            mBag.add(YouTubeMediaItemService.instance().getPlaylistsInfoObserve(mVideo.videoId).subscribe(
                    infos -> fillLists(rows, scroll, note, infos),
                    error -> {
                        scroll.setVisibility(View.GONE);
                        note.setText(R.string.mobile_list_error);
                        note.setVisibility(View.VISIBLE);
                    }));
        }

        // Pie: «Listo» grande y centrado
        TextView done = new TextView(c);
        done.setText(R.string.mobile_menu_done);
        done.setTextColor(Color.BLACK);
        done.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        done.setTypeface(done.getTypeface(), android.graphics.Typeface.BOLD);
        done.setGravity(Gravity.CENTER);
        done.setBackground(shape(c, Color.WHITE, 0, 26));
        done.setOnClickListener(v -> mSheet.dismiss());
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(MusicSheet.dp(c, 220), MusicSheet.dp(c, 52));
        dp.gravity = Gravity.CENTER_HORIZONTAL;
        dp.topMargin = MusicSheet.dp(c, 10);
        dp.bottomMargin = MusicSheet.dp(c, 16);
        root.addView(done, dp);

        mSheet.setBody(root, scroll);
    }

    private static TextView barText(Context c, int text, int color, int gravity) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setGravity(gravity);
        t.setPadding(MusicSheet.dp(c, 12), 0, MusicSheet.dp(c, 12), 0);
        t.setMaxLines(1);
        return t;
    }

    private void fillLists(LinearLayout rows, ScrollView scroll, TextView note, List<PlaylistInfo> infos) {
        if (infos == null || infos.isEmpty()) {
            scroll.setVisibility(View.GONE);
            note.setText(infos == null ? R.string.mobile_menu_signin_save : R.string.mobile_menu_no_lists);
            note.setVisibility(View.VISIBLE);
            return;
        }
        for (PlaylistInfo info : infos) {
            rows.addView(listRow(info));
        }
    }

    private View listRow(PlaylistInfo info) {
        final Context c = mContext;
        final String listId = info.getPlaylistId();
        // Carátula y cuenta salen de «Tus listas» (el servicio de «Guardar en» solo da nombre y si la contiene)
        final Video known = BrowseFragment.ownList(listId);

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(MusicSheet.dp(c, 20), 0, MusicSheet.dp(c, 20), 0);
        row.setBackgroundResource(MusicSheet.selectableBackground(c));
        row.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, MusicSheet.dp(c, 64)));
        row.addView(MusicSheet.cover(c, known != null ? known.getCardImageUrl() : null, 44, 6));

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMarginStart(MusicSheet.dp(c, 14));
        tp.setMarginEnd(MusicSheet.dp(c, 12));
        row.addView(texts, tp);

        TextView name = new TextView(c);
        name.setText(info.getTitle());
        name.setTextColor(Color.WHITE);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(name);

        CharSequence count = known != null ? known.getSecondTitle() : null;
        if (!TextUtils.isEmpty(count)) {
            TextView sub = new TextView(c);
            sub.setText(count);
            sub.setTextColor(SECONDARY);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            sub.setMaxLines(1);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(sub);
        }

        final boolean[] inList = {info.isSelected() || Helpers.equals(listId, mVideo.playlistId)};
        final FrameLayout mark = new FrameLayout(c);
        final ImageView icon = new ImageView(c);
        icon.setScaleType(ImageView.ScaleType.CENTER);
        mark.addView(icon, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        row.addView(mark, new LinearLayout.LayoutParams(MusicSheet.dp(c, 28), MusicSheet.dp(c, 28)));
        paintMark(mark, icon, inList[0]);

        row.setOnClickListener(v -> {
            // Al instante; si el servicio falla se devuelve al estado de antes
            final boolean add = !inList[0];
            inList[0] = add;
            paintMark(mark, icon, add);
            final OnError fail = error -> {
                inList[0] = !add;
                paintMark(mark, icon, !add);
                MessageHelpers.showMessage(c, error != null && error.getLocalizedMessage() != null
                        ? error.getLocalizedMessage() : c.getString(R.string.mobile_list_error));
            };
            final YouTubeMediaItemService service = YouTubeMediaItemService.instance();
            if (add) {
                MediaItem item = mVideo.mediaItem != null ? mVideo.mediaItem : SimpleMediaItem.from(mVideo);
                mBag.add(RxHelper.execute(service.addToPlaylistObserve(listId, item), fail,
                        () -> MessageHelpers.showMessage(c, c.getString(R.string.mobile_menu_added_to, info.getTitle()))));
            } else {
                mBag.add(RxHelper.execute(service.removeFromPlaylistObserve(listId, mVideo.videoId), fail, () -> {
                    MessageHelpers.showMessage(c, c.getString(R.string.mobile_menu_removed_from, info.getTitle()));
                    if (Helpers.equals(listId, mOptions.listId) && mOptions.onRemovedFromList != null) {
                        mOptions.onRemovedFromList.run();
                    }
                }));
            }
        });
        return row;
    }

    /** Círculo con «+» (no está) o relleno con ✓ (ya está). */
    private void paintMark(FrameLayout mark, ImageView icon, boolean inList) {
        Context c = mark.getContext();
        if (inList) {
            mark.setBackground(shape(c, ACCENT, 0, 14));
            icon.setImageResource(R.drawable.ic_check);
            icon.setColorFilter(Color.WHITE);
        } else {
            mark.setBackground(shape(c, Color.TRANSPARENT, 0xFF8A8A8A, 14));
            icon.setImageResource(R.drawable.ic_accounts_plus);
            icon.setColorFilter(0xFFCCCCCC);
        }
        icon.setScaleX(0.6f);
        icon.setScaleY(0.6f);
    }

    /** Rectángulo redondeado (radio en dp); con stroke != 0 solo contorno de 2dp. */
    static GradientDrawable shape(Context c, int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(MusicSheet.dp(c, radiusDp));
        if (stroke != 0) {
            d.setStroke(MusicSheet.dp(c, 2), stroke);
        }
        return d;
    }
}
