package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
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

    private static void load(Context c, Handler main, String channelId, String name, Runnable beforeShow) {
        final Video channel = new Video();
        channel.channelId = channelId;
        channel.title = name;
        YouTubeServiceManager.instance().getContentService().getChannelObserve(channelId).subscribe(
                groups -> {
                    final MediaGroup found = pick(groups);
                    main.post(() -> {
                        if (found == null) {
                            MessageHelpers.showMessage(c, R.string.mobile_list_error);
                            return;
                        }
                        // Con datos listos y no antes: si falla, el reproductor sigue donde estaba
                        if (beforeShow != null) {
                            beforeShow.run();
                        }
                        PlaybackFragment.sOpenedFromMusic = false;
                        PlaybackFragment.sOriginFresh = true;
                        ChannelUploadsPresenter presenter = ChannelUploadsPresenter.instance(c);
                        presenter.clear();
                        presenter.setChannel(channel); // el título de la lista es el nombre del canal
                        presenter.update(found);
                    });
                },
                error -> main.post(() -> MessageHelpers.showMessage(c, R.string.mobile_list_error)));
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
