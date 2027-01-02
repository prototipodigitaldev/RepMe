package com.liskovsoft.smartyoutubetv2.mobile;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * El disco de una canción entre los resultados del catálogo de YouTube Music. Conservador: un disco equivocado es
 * peor que ninguno. Sin dependencias de Android ni red.
 */
final class SongAlbum {
    private static final String NOISE = "(?:video oficial|official music video|official video|music video|video clip"
            + "|videoclip|audio oficial|official audio|lyric video|lyrics video|con letra|lyrics|letra|audio|official"
            + "|oficial|full hd|hd|hq|4k|(?:(?:19|20)\\d\\d )?remaster(?:ed|izado|izada)?(?: (?:19|20)\\d\\d)?)";
    private static final Pattern ANY_NOISE = Pattern.compile("(?<= )(?:" + NOISE + "|video)(?= )");
    // Suelto solo se quita del final: en medio puede ser parte del nombre
    private static final Pattern TAIL_NOISE = Pattern.compile("(?: " + NOISE + ")+ $");
    private static final Pattern GROUP = Pattern.compile("[(\\[{]([^()\\[\\]{}]*)[)\\]}]");
    private static final Pattern FEAT = Pattern.compile(" (?:feat|ft|featuring) .*$");
    // Lo que hace que sea otra grabación: el video y el resultado tienen que decir lo mismo
    private static final Pattern[] VERSIONS = {
            word("en vivo|en directo|live"), word("acustico|acustica|acoustic"), word("unplugged"), word("remix"),
            word("cover"), word("karaoke"), word("instrumental")};
    private static final String[] VERSION_NAMES = {"en vivo", "acustico", "unplugged", "remix", "cover", "karaoke",
            "instrumental"};

    private SongAlbum() {
    }

    static final class Track {
        String id; // null si el buscador no lo dio
        final String title;
        final List<String> artists;
        final String album; // puede ser null

        Track(String title, List<String> artists, String album) {
            this.title = title;
            this.artists = artists;
            this.album = album;
        }
    }

    static final class Match {
        final String album;
        final String artist; // el del catálogo si el que se tenía no era el artista; si no, null

        private Match(String album, String artist) {
            this.album = album;
            this.artist = artist;
        }
    }

    /** El título partido por « - » y ya sin el artista. */
    private static final class Parts {
        final List<String> names = new ArrayList<>();
        int versions;
        boolean named; // algún trozo era el artista

        Parts(List<String> segments, int skip, String artist) {
            for (int i = 0; i < segments.size(); i++) {
                String segment = segments.get(i);
                String name = clean(segment, false);
                if (i == skip || (!artist.isEmpty() && (artist.equals(name) || artist.equals(norm(segment))))) {
                    named = true;
                    continue;
                }
                versions |= versions(norm(segment));
                if (!name.isEmpty()) {
                    names.add(name);
                }
            }
            // «… - Disco - 2003»: el año del final sobra, salvo que sea lo único («1979»)
            if (names.size() > 1 && names.get(names.size() - 1).matches("(?:19|20)\\d\\d")) {
                names.remove(names.size() - 1);
            }
        }
    }

    /** Lo que se le pregunta al catálogo, o null si no hay con qué. */
    static String query(String title, String artist) {
        List<String> segments = split(title);
        String who = norm(withoutTopic(artist));
        Parts parts = new Parts(segments, -1, who);
        if (parts.names.isEmpty()) {
            return null;
        }
        StringBuilder query = new StringBuilder();
        // Si el título trae varios trozos y ninguno es el artista, el que se tiene puede ser el canal: mejor sin él
        if (parts.named || parts.names.size() == 1) {
            query.append(who);
        }
        for (String name : parts.names) {
            query.append(' ').append(name);
        }
        for (int i = 0; i < VERSION_NAMES.length; i++) {
            if ((parts.versions & 1 << i) != 0) {
                query.append(' ').append(VERSION_NAMES[i]);
            }
        }
        return query.toString().trim();
    }

    /**
     * La pista del disco de un videoclip: mismo título, artista y álbum. null: no está o no es seguro.
     */
    static Track disc(String title, String artist, String album, List<Track> tracks) {
        if (title == null || artist == null) {
            return null;
        }
        String who = norm(withoutTopic(artist));
        for (Track track : tracks) {
            if (track.id != null && track.album != null && norm(track.album).equals(norm(album))
                    && norm(track.title).equals(norm(title)) && hasArtist(track, who)) {
                return track;
            }
        }
        return null;
    }

    /** null: ante la duda, sin disco. */
    static Match find(String title, String artist, List<Track> tracks) {
        List<String> segments = split(title);
        String who = norm(withoutTopic(artist));
        Parts parts = new Parts(segments, -1, who);
        if (!who.isEmpty()) {
            Track track = search(who, parts, tracks);
            if (track != null) {
                return new Match(track.album, null);
            }
        }
        // «X - Canción» subida por un canal que no es el artista: X vale solo si el catálogo lo confirma
        if (segments.size() < 2) {
            return null;
        }
        for (String segment : segments) {
            if (!who.isEmpty() && who.equals(clean(segment, false))) {
                return null; // el artista que se tenía sí está en el título
            }
        }
        String first = clean(segments.get(0), false);
        if (first.isEmpty()) {
            return null;
        }
        Track track = search(first, new Parts(segments, 0, first), tracks);
        if (track == null) {
            return null;
        }
        for (String name : track.artists) {
            if (first.equals(norm(withoutTopic(name)))) {
                return new Match(track.album, withoutTopic(name));
            }
        }
        return null;
    }

    private static Track search(String artist, Parts parts, List<Track> tracks) {
        int count = parts.names.size();
        if (count == 0 || count > 2) {
            return null;
        }
        for (Track track : tracks) {
            if (track.album == null || !hasArtist(track, artist)
                    || versions(norm(track.title + " " + track.album)) != parts.versions) {
                continue;
            }
            if (count == 1) {
                if (same(parts.names.get(0), track.title)) {
                    return track;
                }
            } else {
                // Sobra un trozo además de la canción: solo puede ser el disco
                for (int i = 0; i < 2; i++) {
                    if (same(parts.names.get(i), track.title) && same(parts.names.get(1 - i), track.album)) {
                        return track;
                    }
                }
            }
        }
        return null;
    }

    private static boolean hasArtist(Track track, String artist) {
        for (String name : track.artists) {
            if (artist.equals(norm(withoutTopic(name)))) {
                return true;
            }
        }
        return false;
    }

    // Del catálogo vale también sin el paréntesis de la versión: «(En Directo Desde… / 2001)» no viene en el video
    private static boolean same(String name, String catalog) {
        return name.equals(clean(catalog, false)) || name.equals(clean(catalog, true));
    }

    private static List<String> split(String title) {
        List<String> result = new ArrayList<>();
        if (title != null) {
            for (String segment : title.split("\\s+[-–—]\\s+")) {
                result.add(segment);
            }
        }
        return result;
    }

    /** Normalizado y sin ruido. Un paréntesis que dice algo más se queda como parte del nombre. */
    private static String clean(String text, boolean dropVersionGroups) {
        Matcher group = GROUP.matcher(text);
        StringBuffer plain = new StringBuffer();
        while (group.find()) {
            String inside = " " + norm(group.group(1)) + " ";
            boolean drop = FEAT.matcher(inside).lookingAt()
                    || withoutVersions(ANY_NOISE.matcher(inside).replaceAll("")).trim().isEmpty()
                    || (dropVersionGroups && versions(inside) != 0);
            group.appendReplacement(plain, Matcher.quoteReplacement(drop ? " " : " " + group.group(1) + " "));
        }
        group.appendTail(plain);
        String result = " " + norm(plain.toString()) + " ";
        result = FEAT.matcher(result).replaceFirst(" ");
        result = TAIL_NOISE.matcher(result).replaceFirst(" ");
        result = withoutVersions(result);
        return TAIL_NOISE.matcher(result).replaceFirst(" ").trim();
    }

    private static int versions(String normalized) {
        int result = 0;
        for (int i = 0; i < VERSIONS.length; i++) {
            if (VERSIONS[i].matcher(normalized).find()) {
                result |= 1 << i;
            }
        }
        return result;
    }

    private static String withoutVersions(String normalized) {
        for (Pattern version : VERSIONS) {
            normalized = version.matcher(normalized).replaceAll("");
        }
        return normalized.replaceAll(" +", " ");
    }

    private static Pattern word(String words) {
        return Pattern.compile("\\b(?:" + words + ")\\b");
    }

    private static String withoutTopic(String artist) {
        return artist != null ? artist.replaceFirst(" - Topic$", "") : "";
    }

    /** Minúsculas, sin tildes, signos ni espacios de más. */
    static String norm(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+|['’]", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim();
    }
}
