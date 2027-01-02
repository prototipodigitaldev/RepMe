package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;

import androidx.annotation.Nullable;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.Collator;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Géneros y estados de ánimo del buscador de Música, como en RepMe para PC: las rejillas de YouTube Music (guardadas
 * una semana) más los géneros que no tiene, que se llenan buscando listas. Sin cuenta.
 * Todo menos {@link #hl} lee disco o red: no llamar desde el hilo principal.
 */
final class MusicGenres {
    private static final String PREFS = "music_genres";
    private static final long TTL_MS = 7L * 24 * 60 * 60 * 1000;
    private static final String OWN = "b:";
    private static final String BROWSE = "FEmusic_moods_and_genres";
    private static final String PLAYLISTS_ONLY = "EgWKAQIoAWoKEAkQBRAKEAMQBA=="; // filtro «Listas» del buscador
    // En el orden de los arreglos mobile_genre_own_names y mobile_genre_own_terms
    private static final String[] OWN_KEYS = {"salsa", "merengue", "regueton", "mariachi", "banda", "corridos", "punk",
            "anime", "flamenco", "bossa", "funk", "videojuegos", "lofi", "tango", "instrumental", "naturaleza"};

    static final class Genre {
        final String id; // `params` de YouTube (igual en todos los idiomas) o «b:clave» en los propios
        final String name;
        final String query; // solo los propios: lo que se busca

        private Genre(String id, String name, String query) {
            this.id = id;
            this.name = name;
            this.query = query;
        }
    }

    static final class Section {
        final String title;
        final List<Genre> items = new ArrayList<>();

        private Section(String title) {
            this.title = title;
        }
    }

    /** Una fila de la página de un género; sin título, la rejilla de listas de un género propio. */
    static final class Row {
        final String title;
        final List<Video> items = new ArrayList<>();
        String next; // continuación de la rejilla propia; null si no hay más

        private Row(String title) {
            this.title = title;
        }
    }

    private MusicGenres() {
    }

    /** El idioma que se le pide a YouTube para estas pantallas: el de la app, si es español; si no, inglés. */
    static String hl(Context context) {
        return "es".equals(context.getResources().getConfiguration().locale.getLanguage()) ? "es" : "en";
    }

    // ---- La lista de tarjetas ----

    /** Géneros (con los propios) y después momentos; null si no hay red ni nada guardado. */
    @Nullable
    static List<Section> list(Context context) {
        String hl = hl(context);
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<Section> grids = null;
        long age = -1;
        try {
            JSONObject saved = new JSONObject(prefs.getString(hl, ""));
            grids = fromJson(saved.getJSONArray("grids"));
            age = System.currentTimeMillis() - saved.getLong("date");
        } catch (JSONException e) {
            // Nada guardado (o a medias)
        }
        // Una fecha futura (reloj cambiado) cuenta como vencida
        if (grids == null || grids.isEmpty() || age < 0 || age >= TTL_MS) {
            List<Section> fresh = fetchGrids(hl);
            // Vacía es que algo cambió en YouTube: no se guarda, para volver a pedirla
            if (!fresh.isEmpty()) {
                grids = fresh;
                try {
                    prefs.edit().putString(hl, new JSONObject()
                            .put("date", System.currentTimeMillis()).put("grids", toJson(fresh)).toString()).apply();
                } catch (JSONException e) {
                    // Se usa igual
                }
            }
        }
        return grids == null || grids.isEmpty() ? null : merge(context.getResources(), hl, grids);
    }

    private static List<Section> fetchGrids(String hl) {
        List<Section> out = new ArrayList<>();
        try {
            JSONObject response = SongInfo.query("browse", new JSONObject().put("browseId", BROWSE), hl, null);
            List<JSONObject> grids = new ArrayList<>();
            findAll(response, "gridRenderer", grids);
            for (JSONObject grid : grids) {
                Section section = new Section(text(dig(grid, "header", "gridHeaderRenderer", "title")));
                JSONArray items = grid.optJSONArray("items");
                for (int i = 0; items != null && i < items.length(); i++) {
                    JSONObject button = dig(items.optJSONObject(i), "musicNavigationButtonRenderer");
                    JSONObject browse = dig(button, "clickCommand", "browseEndpoint");
                    String id = browse != null ? browse.optString("params") : "";
                    String name = text(dig(button, "buttonText"));
                    if (!id.isEmpty() && !name.isEmpty()) {
                        section.items.add(new Genre(id, name, null));
                    }
                }
                if (!section.items.isEmpty()) {
                    out.add(section);
                }
            }
        } catch (JSONException | RuntimeException e) {
            out.clear();
        }
        return out;
    }

    // YouTube manda primero los momentos y luego los géneros; aquí van al revés. Por posición y no por título, que viene
    // traducido. Si llega una sola rejilla, es la de géneros
    private static List<Section> merge(Resources res, String hl, List<Section> grids) {
        Section genres = grids.get(grids.size() > 1 ? 1 : 0);
        Set<String> names = new HashSet<>();
        for (Genre g : genres.items) {
            names.add(plain(g.name));
        }
        String[] ownNames = res.getStringArray(R.array.mobile_genre_own_names);
        String[] ownQueries = res.getStringArray(R.array.mobile_genre_own_terms);
        for (int i = 0; i < OWN_KEYS.length; i++) {
            if (!names.contains(plain(ownNames[i]))) {
                genres.items.add(new Genre(OWN + OWN_KEYS[i], ownNames[i], ownQueries[i]));
            }
        }
        final Collator collator = Collator.getInstance(new Locale(hl));
        Collections.sort(genres.items, (a, b) -> collator.compare(a.name, b.name));
        if (grids.size() > 1) {
            Collections.swap(grids, 0, 1);
        }
        return grids;
    }

    // «Reguetón» y «regueton» son el mismo
    private static String plain(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").trim().toLowerCase(Locale.ROOT);
    }

    private static JSONArray toJson(List<Section> grids) {
        JSONArray out = new JSONArray();
        for (Section s : grids) {
            JSONArray items = new JSONArray();
            for (Genre g : s.items) {
                items.put(new JSONArray().put(g.id).put(g.name));
            }
            out.put(new JSONArray().put(s.title).put(items));
        }
        return out;
    }

    private static List<Section> fromJson(JSONArray grids) throws JSONException {
        List<Section> out = new ArrayList<>();
        for (int i = 0; i < grids.length(); i++) {
            JSONArray grid = grids.getJSONArray(i);
            Section section = new Section(grid.getString(0));
            JSONArray items = grid.getJSONArray(1);
            for (int j = 0; j < items.length(); j++) {
                JSONArray item = items.getJSONArray(j);
                section.items.add(new Genre(item.getString(0), item.getString(1), null));
            }
            out.add(section);
        }
        return out;
    }

    // ---- La página de un género ----

    /** Vacía si no trae nada; null si falló el pedido. status recibe el código HTTP. */
    @Nullable
    static List<Row> page(Genre genre, String hl, @Nullable int[] status) {
        try {
            boolean own = genre.id.startsWith(OWN);
            JSONObject body = own
                    ? new JSONObject().put("query", genre.query).put("params", PLAYLISTS_ONLY)
                    : new JSONObject().put("browseId", BROWSE + "_category").put("params", genre.id);
            JSONObject response = SongInfo.query(own ? "search" : "browse", body, hl, status);
            if (response == null) {
                return null;
            }
            List<Row> rows = new ArrayList<>();
            if (own) {
                Row row = lists(response);
                if (!row.items.isEmpty()) {
                    rows.add(row);
                }
                return rows;
            }
            List<JSONObject> shelves = new ArrayList<>();
            findAll(response, "musicCarouselShelfRenderer", shelves);
            for (JSONObject shelf : shelves) {
                Row row = new Row(text(dig(shelf, "header", "musicCarouselShelfBasicHeaderRenderer", "title")));
                JSONArray contents = shelf.optJSONArray("contents");
                for (int i = 0; contents != null && i < contents.length(); i++) {
                    JSONObject content = contents.optJSONObject(i);
                    JSONObject card = dig(content, "musicTwoRowItemRenderer");
                    Video video = card != null ? cardItem(card) : listItem(dig(content, "musicResponsiveListItemRenderer"));
                    if (video != null) {
                        row.items.add(video);
                    }
                }
                if (!row.items.isEmpty()) {
                    rows.add(row);
                }
            }
            return rows;
        } catch (JSONException | RuntimeException e) {
            return null;
        }
    }

    /** La página siguiente de la rejilla de un género propio; null si falló el pedido. */
    @Nullable
    static Row more(String token, String hl) {
        try {
            JSONObject response = SongInfo.query("search", new JSONObject().put("continuation", token), hl, null);
            return response != null ? lists(response) : null;
        } catch (JSONException | RuntimeException e) {
            return null;
        }
    }

    // Solo las listas de una respuesta del buscador (la primera o una continuación), con lo que sigue
    private static Row lists(JSONObject response) {
        Row row = new Row(null);
        List<JSONObject> found = new ArrayList<>();
        findAll(response, "musicResponsiveListItemRenderer", found);
        for (JSONObject item : found) {
            Video video = listItem(item);
            if (video != null && video.videoId == null) {
                row.items.add(video);
            }
        }
        found.clear();
        findAll(response, "nextContinuationData", found);
        String token = found.isEmpty() ? "" : found.get(0).optString("continuation");
        row.next = token.isEmpty() ? null : token;
        return row;
    }

    /**
     * La carátula que representa a un género, como en la PC: la primera lista o álbum con imagen de la primera fila que
     * las tenga; si no hay ninguna, lo primero que la traiga. "": no tiene; null: falló.
     */
    @Nullable
    static String cover(Genre genre, String hl, int[] status) {
        List<Row> rows = page(genre, hl, status);
        if (rows == null) {
            return null;
        }
        String any = null;
        for (Row row : rows) {
            for (Video v : row.items) {
                if (v.cardImageUrl == null) {
                    continue;
                }
                if (v.videoId == null) {
                    return v.cardImageUrl;
                }
                if (any == null) {
                    any = v.cardImageUrl;
                }
            }
        }
        return any != null ? any : "";
    }

    // Tarjeta de las filas: lista, álbum o video. Los artistas y lo demás se omiten
    @Nullable
    private static Video cardItem(JSONObject card) {
        JSONObject endpoint = card.optJSONObject("navigationEndpoint");
        JSONObject watch = dig(endpoint, "watchEndpoint");
        String videoId = watch != null ? watch.optString("videoId") : "";
        String playlistId = null;
        if (videoId.isEmpty()) {
            JSONObject play = dig(card, "thumbnailOverlay", "musicItemThumbnailOverlayRenderer", "content",
                    "musicPlayButtonRenderer", "playNavigationEndpoint", "watchPlaylistEndpoint");
            playlistId = playlistId(dig(endpoint, "browseEndpoint"), play);
            if (playlistId == null) {
                return null;
            }
        }
        return video(videoId.isEmpty() ? null : videoId, playlistId, text(card.optJSONObject("title")),
                text(card.optJSONObject("subtitle")), image(dig(card, "thumbnailRenderer", "musicThumbnailRenderer", "thumbnail")));
    }

    // Fila de canción o de lista (resultado del buscador): título en la primera columna y el autor en la segunda
    @Nullable
    private static Video listItem(@Nullable JSONObject item) {
        if (item == null) {
            return null;
        }
        JSONObject data = item.optJSONObject("playlistItemData");
        String videoId = data != null ? data.optString("videoId") : "";
        String playlistId = null;
        if (videoId.isEmpty()) {
            playlistId = playlistId(dig(item, "navigationEndpoint", "browseEndpoint"), null);
            if (playlistId == null) {
                return null;
            }
        }
        JSONArray columns = item.optJSONArray("flexColumns");
        String[] texts = new String[2];
        for (int i = 0; i < texts.length; i++) {
            texts[i] = text(dig(columns != null ? columns.optJSONObject(i) : null,
                    "musicResponsiveListItemFlexColumnRenderer", "text"));
        }
        return video(videoId.isEmpty() ? null : videoId, playlistId, texts[0], texts[1],
                image(dig(item, "thumbnail", "musicThumbnailRenderer", "thumbnail")));
    }

    // Las listas llegan como «VL»+id; un álbum (MPRE…) solo se puede abrir con el id de su botón de reproducir
    @Nullable
    private static String playlistId(@Nullable JSONObject browse, @Nullable JSONObject play) {
        String id = browse != null ? browse.optString("browseId") : "";
        if (id.startsWith("VL")) {
            return id.substring(2);
        }
        String album = id.startsWith("MPRE") && play != null ? play.optString("playlistId") : "";
        return album.isEmpty() ? null : album;
    }

    @Nullable
    private static Video video(String videoId, String playlistId, String title, String subtitle, String image) {
        if (title.isEmpty()) {
            return null;
        }
        Video video = new Video();
        video.videoId = videoId;
        video.playlistId = playlistId;
        video.title = title;
        video.secondTitle = subtitle;
        video.cardImageUrl = image;
        return video;
    }

    @Nullable
    private static String image(@Nullable JSONObject thumbnail) {
        JSONArray sizes = thumbnail != null ? thumbnail.optJSONArray("thumbnails") : null;
        JSONObject largest = sizes != null ? sizes.optJSONObject(sizes.length() - 1) : null;
        String url = largest != null ? largest.optString("url") : "";
        return url.startsWith("https://") ? url : null;
    }

    private static String text(@Nullable JSONObject node) {
        JSONArray runs = node != null ? node.optJSONArray("runs") : null;
        StringBuilder out = new StringBuilder();
        for (int i = 0; runs != null && i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) {
                out.append(run.optString("text"));
            }
        }
        return out.toString();
    }

    @Nullable
    private static JSONObject dig(@Nullable JSONObject node, String... keys) {
        for (String key : keys) {
            node = node != null ? node.optJSONObject(key) : null;
        }
        return node;
    }

    // Todos los objetos con esa clave, en el orden de la respuesta y sin entrar en ellos
    private static void findAll(@Nullable Object node, String key, List<JSONObject> out) {
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String name = keys.next();
                if (key.equals(name) && object.optJSONObject(name) != null) {
                    out.add(object.optJSONObject(name));
                } else {
                    findAll(object.opt(name), key, out);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                findAll(array.opt(i), key, out);
            }
        }
    }
}
