package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelUploadsPresenter;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.util.List;

/**
 * «Ir al canal» en el celular. El de common abre ChannelView (pantalla de canal de TV), que la app móvil no registra,
 * así que aquí se abre la lista de videos del canal en ChannelUploadsFragment, que sí existe.
 */
final class ChannelOpener {
    private ChannelOpener() {
    }

    static void open(Context c, Video video, Runnable beforeShow) {
        if (c == null || video == null) {
            return;
        }
        final Handler main = new Handler(Looper.getMainLooper());
        if (!TextUtils.isEmpty(video.channelId)) {
            load(c, main, video.channelId, video.getAuthor(), beforeShow);
            return;
        }
        if (video.videoId == null) {
            MessageHelpers.showMessage(c, R.string.mobile_list_error);
            return;
        }
        // Un solo pedido, al tocar: los metadatos del video traen el canal.
        YouTubeServiceManager.instance().getMediaItemService().getMetadataObserve(video.videoId).subscribe(
                meta -> main.post(() -> {
                    if (meta == null || TextUtils.isEmpty(meta.getChannelId())) {
                        MessageHelpers.showMessage(c, R.string.mobile_list_error);
                        return;
                    }
                    video.channelId = meta.getChannelId(); // la próxima vez ya no hace falta pedirlo
                    load(c, main, meta.getChannelId(), meta.getAuthor() != null ? meta.getAuthor() : video.getAuthor(), beforeShow);
                }),
                error -> main.post(() -> MessageHelpers.showMessage(c, R.string.mobile_list_error)));
    }

    /** Enganche de ChannelPresenter: toque largo, búsqueda y enlaces llegan aquí en vez de a ChannelView (TV). */
    static final ChannelPresenter.ChannelHandler HANDLER = new ChannelPresenter.ChannelHandler() {
        @Override
        public void openChannel(Context context, String channelId, Video video) {
            if (context == null) {
                return;
            }
            // Contexto de la app: el de origen puede ser la hoja del menú, que se cierra antes de que lleguen los datos
            Context c = context.getApplicationContext();
            load(c, new Handler(Looper.getMainLooper()), channelId, nameOf(video), null);
        }

        @Override
        public void showChannel(Context context, Video video, List<MediaGroup> groups) {
            if (context == null) {
                return;
            }
            Context c = context.getApplicationContext();
            Video channel = new Video();
            channel.channelId = video != null && video.channelId != null ? video.channelId : channelIdOf(groups);
            channel.title = nameOf(video);
            MediaGroup found = pick(groups);
            new Handler(Looper.getMainLooper()).post(() -> show(c, channel, found, null));
        }
    };

    /** En una card de canal el nombre es su título; en un video, el autor (el título es el del video). */
    private static String nameOf(Video video) {
        if (video == null) {
            return null; // enlace: se saca de los videos cargados (nameFrom)
        }
        if (!video.hasVideo()) {
            return video.getTitle();
        }
        // En Inicio el autor llega con las vistas y la fecha pegadas, separadas por espacios duros
        String author = video.getAuthor();
        return author != null ? author.split("[\u00a0\n•]")[0].trim() : null;
    }

    /**
     * Enlace: no hay nada que diga el nombre, así que sale de los videos ya cargados (sin otra petición). Se toma el más
     * corto porque en una colaboración el autor viene como «Canal y Otro». Sin ninguno, la lista muestra el de la sección.
     */
    private static String nameFrom(MediaGroup group) {
        String best = null;
        for (MediaItem item : group.getMediaItems()) {
            String name = nameOf(Video.from(item));
            if (!TextUtils.isEmpty(name) && (best == null || name.length() < best.length())) {
                best = name;
            }
        }
        return best;
    }

    private static String channelIdOf(List<MediaGroup> groups) {
        MediaGroup group = pick(groups);
        return group != null ? group.getChannelId() : null;
    }

    private static void load(Context c, Handler main, String channelId, String name, Runnable beforeShow) {
        final Video channel = new Video();
        channel.channelId = channelId;
        channel.title = name;
        YouTubeServiceManager.instance().getContentService().getChannelObserve(channelId).subscribe(
                groups -> {
                    final MediaGroup found = pick(groups);
                    main.post(() -> show(c, channel, found, beforeShow));
                },
                error -> main.post(() -> MessageHelpers.showMessage(c, R.string.mobile_list_error)));
    }

    /** Pone en la lista móvil un grupo ya cargado. Solo en el hilo principal. */
    private static void show(Context c, Video channel, MediaGroup found, Runnable beforeShow) {
        if (found == null) {
            MessageHelpers.showMessage(c, R.string.mobile_list_error);
            return;
        }
        // Con datos listos y no antes: si falla, el reproductor sigue donde estaba
        if (beforeShow != null) {
            beforeShow.run();
        }
        if (channel.title == null) {
            channel.title = nameFrom(found);
        }
        PlaybackFragment.sOpenedFromMusic = false;
        PlaybackFragment.sOriginFresh = true;
        ChannelUploadsPresenter presenter = ChannelUploadsPresenter.instance(c);
        presenter.clear();
        // Abrir un canal desde otra lista reutiliza la pantalla: sin esto el canal aparece ya desplazado
        if (presenter.getView() instanceof ChannelUploadsFragment) {
            ((ChannelUploadsFragment) presenter.getView()).scrollToTop();
        }
        presenter.setChannel(channel); // el título de la lista es el nombre del canal
        presenter.update(found);
    }

    /** La sección de videos subidos; si no se reconoce por el nombre, el primer grupo con contenido. */
    private static MediaGroup pick(List<MediaGroup> groups) {
        MediaGroup first = null;
        if (groups == null) {
            return null;
        }
        for (MediaGroup g : groups) {
            if (g == null || g.getMediaItems() == null || g.getMediaItems().isEmpty()) {
                continue;
            }
            String t = g.getTitle() == null ? "" : g.getTitle().toLowerCase();
            if (t.equals("videos") || t.equals("vídeos") || t.equals("uploads") || t.equals("subidas")) {
                return g;
            }
            if (first == null) {
                first = g;
            }
        }
        return first;
    }
}
