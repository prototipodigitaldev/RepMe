package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;


/**
 * Fila compacta de canción (item_song_row), compartida por la lista de Música y la hoja «Siguientes».
 * Reúne el ViewHolder y el enlace de datos, para que los dos adaptadores no dupliquen nada.
 */
final class SongRow {
    interface Listener {
        void onClick(Video video);

        /** Menú del video; el botón ⋯ se muestra siempre; también se llama con pulsación larga en la fila. */
        void onMore(Video video);
    }

    private SongRow() {
    }

    /**
     * Si la densidad actual no es con la que se infló la fila, vuelve a fijar en px todas las medidas del layout
     * (item_song_row.xml: mismas cifras en dp/sp) con la actual, para que todas las filas queden iguales.
     * Con la densidad igual no hace nada: solo compara dos floats por fila enlazada.
     */
    private static void refit(Holder h) {
        DisplayMetrics dm = h.itemView.getResources().getDisplayMetrics();
        if (dm.density == h.density && dm.scaledDensity == h.scaledDensity) {
            return;
        }
        h.density = dm.density;
        h.scaledDensity = dm.scaledDensity;

        h.number.setTextSize(TypedValue.COMPLEX_UNIT_PX, h.itemView.getResources().getDimension(R.dimen.music_song_number));
        h.title.setTextSize(TypedValue.COMPLEX_UNIT_PX, h.itemView.getResources().getDimension(R.dimen.music_song_title));
        h.subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        h.duration.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);

        ViewGroup.LayoutParams root = h.itemView.getLayoutParams();
        root.height = dp(64, dm);
        h.itemView.setLayoutParams(root);
        h.itemView.setPaddingRelative(dp(4, dm), 0, dp(4, dm), 0);
        h.number.getLayoutParams().width = dp(32, dm);
        ((ViewGroup.MarginLayoutParams) ((View) h.title.getParent()).getLayoutParams()).setMarginStart(dp(8, dm));
        ((ViewGroup.MarginLayoutParams) h.subtitle.getLayoutParams()).topMargin = dp(2, dm);
        ((ViewGroup.MarginLayoutParams) h.duration.getLayoutParams()).setMarginStart(dp(8, dm));
        ViewGroup.LayoutParams more = h.more.getLayoutParams();
        more.width = dp(40, dm);
        more.height = dp(40, dm);
        ViewGroup.LayoutParams grip = h.handle.getLayoutParams();
        grip.width = dp(32, dm);
        grip.height = dp(40, dm);
    }

    private static int dp(float value, DisplayMetrics dm) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, dm));
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView number;
        final TextView title;
        final TextView subtitle;
        final TextView duration;
        final ImageButton more;
        final ImageView handle;

        Holder(View view) {
            super(view);
            number = view.findViewById(R.id.song_number);
            title = view.findViewById(R.id.song_title);
            subtitle = view.findViewById(R.id.song_subtitle);
            duration = view.findViewById(R.id.song_duration);
            more = view.findViewById(R.id.song_row_more);
            handle = view.findViewById(R.id.song_row_handle);
            // Con qué densidad se infló esta fila (ver refit)
            DisplayMetrics dm = view.getResources().getDisplayMetrics();
            density = dm.density;
            scaledDensity = dm.scaledDensity;
        }

        // MotherActivity reemplaza la densidad de los Resources por la suya (2,30 en vez de 2,625 del sistema) y el
        // sistema la restituye en cambios de configuración hasta que MotherActivity la vuelve a poner: las filas
        // infladas en una u otra ventana salían con dp/sp distintos (unas grandes y otras chicas en la misma lista).
        float density;
        float scaledDensity;
    }

    static Holder create(@NonNull ViewGroup parent) {
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_song_row, parent, false));
    }

    private static final int NUMBER_COLOR = 0xFFAAAAAA;
    private static final int TITLE_COLOR = 0xFFFFFFFF;
    private static final int ACCENT = 0xFFFF5252; // acento legible sobre el fondo oscuro de la hoja

    /** position: índice base 0; se muestra desde 1. */
    static void bind(@NonNull Holder h, Video video, int position, Listener listener) {
        bind(h, video, String.valueOf(position + 1), false, listener);
    }

    /** label: lo que va en lugar del número; current: canción en curso (▶ y título en color de acento). */
    static void bind(@NonNull Holder h, Video video, String label, boolean current, Listener listener) {
        refit(h);
        h.handle.setVisibility(View.GONE); // filas recicladas: solo la hoja «Siguientes» la muestra, tras enlazar
        h.handle.setOnTouchListener(null);
        h.number.setText(current ? "▶" : label);
        h.number.setTextColor(current ? ACCENT : NUMBER_COLOR); // las filas se reciclan: siempre se fija el color
        h.title.setTextColor(current ? ACCENT : TITLE_COLOR);
        h.title.setText(songTitle(h.itemView.getContext(), video));
        bindSubtitle(h.subtitle, video);

        long ms = video.getDurationMs();
        h.duration.setText(ms > 0 ? ServiceHelper.millisToTimeText(ms) : null);

        h.itemView.setOnClickListener(v -> listener.onClick(video));
        h.more.setOnClickListener(v -> listener.onMore(video));
        h.itemView.setOnLongClickListener(v -> {
            listener.onMore(video);
            return true;
        });
    }

    // Solo el artista; sin reproducciones ni fecha. Si no hay autor, queda lo que sobre del texto secundario
    private static void bindSubtitle(TextView view, Video video) {
        view.setText(songSubtitle(video));
    }

    private static final String[] TITLE_SEPARATORS = {" - ", " – ", " — ", ": "};

    /**
     * Título de una canción sin el artista repetido al inicio («Gotye - Hearts A Mess» con artista «Gotye» →
     * «Hearts A Mess»). Si no empieza con el artista, o no queda texto, se devuelve el título tal cual.
     * Se calcula una vez al enlazar; sin regex.
     */
    static CharSequence songTitle(Context context, Video video) {
        return finishTitle(context, stripArtist(video.getTitle(), songSubtitle(video)));
    }

    /** Igual que songTitle, partiendo del título completo (con el de metadatos): mini reproductor y notificación. */
    static CharSequence songTitleFull(Context context, Video video) {
        return finishTitle(context, stripArtist(video.getTitleFull(), songSubtitle(video)));
    }

    private static final String[] WRAP_WORDS = {"official", "oficial", "video", "vídeo", "videoclip", "clip", "audio",
            "lyric", "lyrics", "letra", "visualizer", "visualiser"};
    private static final String[] WRAP_TOKENS = {"hd", "hq", "4k", "mv"}; // palabra completa
    private static final String[] KEEP_WORDS = {"live", "en vivo", "directo", "remix", "acoustic", "acústic", "acustic",
            "feat", "ft.", "version", "versión", "edit", "remaster", "cover", "instrumental", "karaoke", "slowed", "sped",
            "extended"};

    /**
     * Quita las colas de envoltorio del final («(Official Video)», «[HD]», «| Official Music Video») y, si eran de
     * video (no lyrics/audio), añade « · Video» en gris y más chico. Se calcula una vez al enlazar; sin regex.
     */
    private static CharSequence finishTitle(Context context, CharSequence raw) {
        if (raw == null || raw.length() == 0) {
            return raw;
        }
        String t = raw.toString().trim();
        boolean videoSeen = false;
        boolean plainSeen = false; // lyrics / audio / visualizer: no es la versión de video
        boolean removed = false;
        while (true) {
            char last = t.isEmpty() ? 0 : t.charAt(t.length() - 1);
            int start; // donde empieza la cola, con su delimitador
            String content;
            if (last == ')' || last == ']') {
                start = t.lastIndexOf(last == ')' ? '(' : '[');
                if (start <= 0) {
                    break;
                }
                content = t.substring(start + 1, t.length() - 1);
            } else {
                start = t.lastIndexOf(" | ");
                if (start <= 0) {
                    break;
                }
                content = t.substring(start + 3);
            }
            String rest = t.substring(0, start).trim();
            if (rest.isEmpty()) {
                break;
            }
            String c = content.toLowerCase();
            if (!isWrapper(c)) {
                break;
            }
            videoSeen |= c.contains("video") || c.contains("vídeo") || c.contains("clip") || hasToken(c, "mv");
            plainSeen |= c.contains("lyric") || c.contains("letra") || c.contains("visuali") || c.contains("audio");
            t = rest;
            removed = true;
        }
        if (!removed) {
            return raw;
        }
        if (!videoSeen || plainSeen) {
            return t;
        }
        String mark = " · " + context.getString(R.string.mobile_song_video_mark);
        SpannableStringBuilder sb = new SpannableStringBuilder(t);
        int from = sb.length();
        sb.append(mark);
        sb.setSpan(new ForegroundColorSpan(NUMBER_COLOR), from, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new RelativeSizeSpan(0.85f), from, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }

    private static boolean isWrapper(String c) {
        for (String k : KEEP_WORDS) {
            if (c.contains(k)) {
                return false;
            }
        }
        for (String w : WRAP_WORDS) {
            if (c.contains(w)) {
                return true;
            }
        }
        for (String w : WRAP_TOKENS) {
            if (hasToken(c, w)) {
                return true;
            }
        }
        return false;
    }

    // Palabra completa (delimitada por lo que no sea letra o dígito)
    private static boolean hasToken(String c, String word) {
        int i = c.indexOf(word);
        while (i >= 0) {
            int e = i + word.length();
            if ((i == 0 || !Character.isLetterOrDigit(c.charAt(i - 1))) && (e == c.length() || !Character.isLetterOrDigit(c.charAt(e)))) {
                return true;
            }
            i = c.indexOf(word, i + 1);
        }
        return false;
    }

    private static String stripArtist(String raw, String artist) {
        if (raw == null || raw.length() == 0 || artist == null || artist.isEmpty()) {
            return raw;
        }
        String title = raw.toString();
        int s = 0;
        while (s < title.length() && Character.isWhitespace(title.charAt(s))) {
            s++;
        }
        int end = s + artist.length();
        if (end > title.length() || !title.regionMatches(true, s, artist, 0, artist.length())) {
            return raw;
        }
        if (end < title.length() && Character.isLetterOrDigit(title.charAt(end))) {
            return raw; // «Gotyeson» no es «Gotye»
        }
        // Primer separador desde el final del artista; lo de en medio («feat. X») no puede traer otro
        int best = -1;
        int bestLen = 0;
        for (String sep : TITLE_SEPARATORS) {
            int i = title.indexOf(sep, end);
            if (i >= 0 && (best < 0 || i < best)) {
                best = i;
                bestLen = sep.length();
            }
        }
        if (best < 0) {
            return raw;
        }
        String rest = title.substring(best + bestLen).trim();
        return rest.isEmpty() ? raw : rest;
    }

    /**
     * Línea bajo una canción: solo el artista (sin « - Topic»). El texto (autor o, si no hay, el secundario) pasa
     * siempre por el mismo filtro: se parte por «•», «·» o 2+ espacios seguidos y se descartan vistas y fecha.
     */
    static String songSubtitle(Video video) {
        String text = video.getAuthor();
        if (text == null || text.isEmpty() || "null".equals(text)) {
            CharSequence second = video.getSecondTitle();
            if (second == null) {
                return null;
            }
            text = second.toString();
        }
        text = text.replace(" - Topic", ""); // canales automáticos de música: «Artista - Topic»
        StringBuilder sb = null;
        int start = 0;
        int n = text.length();
        for (int i = 0; i <= n; i++) {
            int skip = 0; // largo del separador que empieza en i
            if (i < n) {
                char c = text.charAt(i);
                if (c == '•' || c == '·') {
                    skip = 1;
                } else if (Character.isWhitespace(c) || c == '\u00A0' || c == '\u2009' || c == '\u202F') {
                    int j = i + 1;
                    while (j < n && (Character.isWhitespace(text.charAt(j)) || text.charAt(j) == '\u00A0'
                            || text.charAt(j) == '\u2009' || text.charAt(j) == '\u202F')) {
                        j++;
                    }
                    // un solo espacio es parte del nombre («The Strokes»); 2 o más separan campos
                    skip = j - i >= 2 ? j - i : 0;
                }
                if (skip == 0) {
                    continue;
                }
            }
            String part = text.substring(start, i).trim();
            start = i + skip;
            i += Math.max(skip - 1, 0);
            if (part.isEmpty() || isViews(part) || isDate(part)) {
                continue;
            }
            if (sb == null) {
                sb = new StringBuilder(part);
            } else {
                sb.append(" · ").append(part);
            }
        }
        return sb != null ? sb.toString() : null;
    }

    // «hace 3 años», «3 years ago», «Streamed 2 days ago»: lleva un número y una unidad de tiempo (sin regex: corre en cada fila)
    private static boolean isDate(String part) {
        boolean digit = false;
        for (int i = 0; i < part.length() && !digit; i++) {
            digit = Character.isDigit(part.charAt(i));
        }
        if (!digit) {
            return false;
        }
        String p = part.toLowerCase();
        return p.contains(" ago") || p.startsWith("hace") || p.contains("año") || p.contains("mes") || p.contains("semana")
                || p.contains("día") || p.contains("hora") || p.contains("year") || p.contains("month") || p.contains("week")
                || p.contains("day") || p.contains("hour") || p.contains("minut");
    }

    // Vistas: número + sufijo K/M/B/mil/mill («2.7B», «950K», «1,2 M»), con «views»/«vistas»... opcional; o empieza en dígito
    // y nombra «vistas». Un número solo («The 1975», «2Pac», «50 Cent») no cuenta. Sin regex: corre en cada fila.
    private static boolean isViews(String part) {
        if (part.isEmpty() || !Character.isDigit(part.charAt(0))) {
            return false;
        }
        String p = part.toLowerCase();
        if (p.contains("view") || p.contains("reprod") || p.contains("visualiz") || p.contains("vues") || p.contains("aufruf")
                || p.contains("vistas")) {
            return true;
        }
        int i = 0;
        while (i < p.length() && (Character.isDigit(p.charAt(i)) || p.charAt(i) == '.' || p.charAt(i) == ',')) {
            i++;
        }
        while (i < p.length() && (p.charAt(i) == ' ' || p.charAt(i) == '\u00A0')) {
            i++;
        }
        String suffix = p.substring(i);
        return suffix.equals("k") || suffix.equals("m") || suffix.equals("b") || suffix.equals("mil")
                || suffix.equals("mill") || suffix.equals("mll");
    }
}
