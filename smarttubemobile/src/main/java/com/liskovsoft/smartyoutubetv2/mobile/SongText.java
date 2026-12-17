package com.liskovsoft.smartyoutubetv2.mobile;

/**
 * Texto de las canciones (artista y título) sin dependencias de Android, para poder probarlo en la JVM.
 * Todo se calcula al enlazar/actualizar vistas, nunca por cuadro; sin regex.
 */
final class SongText {
    private SongText() {
    }

    private static final String[] TITLE_SEPARATORS = {" - ", " – ", " — ", ": "};
    private static final String[] BAND_SEPARATORS = {" - ", " – ", " — "};

    // Colas de versión: si la parte derecha de «X - Y» empieza así, Y no es una canción y X no es la banda
    private static final String[] VERSION_WORDS = {"remaster", "live", "en vivo", "version", "versión", "edit", "radio edit",
            "mix", "remix", "acoustic", "acústic", "acustic", "mono", "stereo", "demo", "instrumental", "official",
            "oficial", "video", "vídeo", "lyric", "lyrics", "letra", "audio", "hd", "hq", "karaoke", "cover", "single",
            "bonus", "deluxe", "extended", "unplugged", "sesión", "session"};

    /**
     * Línea bajo una canción. Orden: 1) banda del título «Banda - Canción»; 2) banda de la lista (la que daba
     * getAuthor() antes de que llegaran los metadatos, cuando author pasa a ser el canal que subió el video);
     * 3) autor/texto secundario como siempre.
     */
    static String subtitle(String titleFull, String listAuthor, String author, CharSequence secondTitle) {
        String band = bandFromTitle(titleFull);
        if (band != null) {
            return band;
        }
        String list = filter(listAuthor);
        if (list != null) {
            return list;
        }
        String text = author;
        if (text == null || text.isEmpty() || "null".equals(text)) {
            if (secondTitle == null) {
                return null;
            }
            text = secondTitle.toString();
        }
        return filter(text);
    }

    /** Banda de «Banda - Canción»; null si no hay separador, falta un lado o la derecha es una cola de versión. */
    static String bandFromTitle(String title) {
        if (title == null) {
            return null;
        }
        int best = -1;
        int bestLen = 0;
        for (String sep : BAND_SEPARATORS) {
            int i = title.indexOf(sep);
            if (i >= 0 && (best < 0 || i < best)) {
                best = i;
                bestLen = sep.length();
            }
        }
        if (best <= 0) {
            return null;
        }
        String right = title.substring(best + bestLen).trim();
        if (right.isEmpty() || isVersionTail(right)) {
            return null;
        }
        return cleanBand(title.substring(0, best));
    }

    // Sin paréntesis/corchetes y sin « feat. …» / « ft. …» / « featuring …» (los dúos con & se quedan)
    private static String cleanBand(String left) {
        String b = removeBrackets(left);
        String low = b.toLowerCase();
        int cut = b.length();
        for (String f : new String[]{" feat. ", " feat ", " ft. ", " ft ", " featuring "}) {
            int i = low.indexOf(f);
            if (i >= 0 && i < cut) {
                cut = i;
            }
        }
        b = b.substring(0, cut).trim();
        return b.isEmpty() ? null : b;
    }

    private static String removeBrackets(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(' || c == '[') {
                depth++;
            } else if ((c == ')' || c == ']') && depth > 0) {
                depth--;
            } else if (depth == 0) {
                sb.append(c);
            }
        }
        return sb.toString().replace("  ", " ").trim();
    }

    private static boolean isVersionTail(String right) {
        String r = right.toLowerCase();
        char first = r.charAt(0);
        if (first == '(' || first == '[') {
            return true; // «Canción - (Live)»: no es nombre de canción
        }
        if (r.length() > 4 && isYear(r) && r.charAt(4) == ' ') {
            return isVersionTail(r.substring(5).trim()); // «2011 Remaster»; un «1979» solo sí es canción
        }
        for (String w : VERSION_WORDS) {
            if (r.startsWith(w)) {
                int e = w.length();
                boolean stem = w.equals("remaster") || w.equals("acústic") || w.equals("acustic");
                if (stem || e == r.length() || !Character.isLetterOrDigit(r.charAt(e))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isYear(String r) {
        for (int i = 0; i < 4; i++) {
            if (!Character.isDigit(r.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Título sin el artista repetido al inicio («Gotye - Hearts A Mess» con artista «Gotye» → «Hearts A Mess»).
     * Los paréntesis que quedan entre el artista y el separador («3 Doors Down (Live Houston Texas) - Loser») se
     * pasan al final («Loser (Live Houston Texas)»), salvo los de feat/ft. Si no empieza con el artista o no queda
     * texto, se devuelve tal cual.
     */
    static String stripArtist(String raw, String artist) {
        if (raw == null || raw.length() == 0 || artist == null || artist.isEmpty()) {
            return raw;
        }
        String title = raw;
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
        if (rest.isEmpty()) {
            return raw;
        }
        String extra = keptBrackets(title.substring(end, best));
        return extra.isEmpty() ? rest : rest + " " + extra;
    }

    // Grupos (…) y […] de lo que hay entre el artista y el separador, sin los de feat/ft
    private static String keptBrackets(String middle) {
        StringBuilder out = null;
        int i = 0;
        while (i < middle.length()) {
            char c = middle.charAt(i);
            if (c == '(' || c == '[') {
                int depth = 1;
                int j = i + 1;
                while (j < middle.length() && depth > 0) {
                    char d = middle.charAt(j);
                    if (d == '(' || d == '[') {
                        depth++;
                    } else if (d == ')' || d == ']') {
                        depth--;
                    }
                    j++;
                }
                String group = middle.substring(i, j);
                String low = group.toLowerCase();
                if (!(low.contains("feat") || low.contains("ft.") || low.contains("featuring"))) {
                    if (out == null) {
                        out = new StringBuilder();
                    } else {
                        out.append(' ');
                    }
                    out.append(group);
                }
                i = j;
            } else {
                i++;
            }
        }
        return out == null ? "" : out.toString();
    }

    /**
     * Solo el artista (sin « - Topic»): se parte por «•», «·» o 2+ espacios seguidos y se descartan vistas y fecha.
     */
    static String filter(String text) {
        if (text == null || text.isEmpty() || "null".equals(text)) {
            return null;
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

    // «hace 3 años», «3 years ago», «Streamed 2 days ago»: lleva un número y una unidad de tiempo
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
    // y nombra «vistas». Un número solo («The 1975», «2Pac», «50 Cent») no cuenta.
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
