package com.deepseek.assist;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Works out which Google Home device(s) a spoken name means: "bedroom lights" (every light in
 * the Bedroom, or the one device called that), "the desk lamp", "kitchen plug", "all the
 * lights". Tolerant of plurals, "bed room" vs "bedroom" and small mishearings. Pure Java so it
 * can be tested off the phone.
 */
final class HomeMatch {
    static final class Device {
        final String name;
        final String room;
        /** Everything the tile said (name, type, state); used to spot lights not named "light". */
        final String raw;

        Device(String name, String room, String raw) {
            this.name = name == null ? "" : name.trim();
            this.room = room == null ? "" : room.trim();
            this.raw = raw == null ? "" : raw;
        }

        @Override
        public String toString() {
            return room.isEmpty() ? name : name + " (" + room + ")";
        }
    }

    static final class Pick {
        final List<Device> devices;
        /** True when several devices fit equally well and the user should say which. */
        final boolean ambiguous;

        Pick(List<Device> devices, boolean ambiguous) {
            this.devices = devices;
            this.ambiguous = ambiguous;
        }
    }

    private static final Set<String> STOP = set("the", "my", "a", "an", "all", "of", "in", "at", "please",
            "both", "every", "each", "whole", "entire", "those", "these", "that", "this", "our", "some",
            "room's", "up", "for", "me", "its", "it's", "to");
    static final Set<String> LIGHT = set("light", "lamp", "bulb", "lighting", "led", "sconce", "chandelier",
            "pendant", "spotlight", "downlight", "lantern", "strip", "lightstrip", "nanoleaf", "hue");
    /** Devices that never count as "the lights", even if their name has a light word in it. */
    private static final Set<String> NOT_LIGHT = set("speaker", "hub", "display", "tv", "television",
            "chromecast", "soundbar", "thermostat", "camera", "cam", "doorbell", "lock", "router", "wifi",
            "nest", "audio", "fan", "heater", "purifier", "humidifier", "vacuum", "fridge", "oven");
    /** Generic words for non-light device kinds (matched against HomeApi.Dev.kind, kept in raw). */
    private static final java.util.Map<String, String> KIND_WORDS = new java.util.HashMap<>();

    static {
        for (String w : new String[]{"tv", "tvs", "television", "telly", "box", "streamer", "stick", "settop",
                "projector", "receiver", "chromecast", "shield", "roku", "firestick", "googletv", "androidtv"}) {
            KIND_WORDS.put(w, "tv");
        }
        for (String w : new String[]{"console", "gaming", "xbox", "playstation", "ps5", "ps4", "nintendo"}) {
            KIND_WORDS.put(w, "console");
        }
        for (String w : new String[]{"plug", "outlet", "socket"}) KIND_WORDS.put(w, "plug");
        KIND_WORDS.put("fan", "fan");
        KIND_WORDS.put("speaker", "speaker");
        KIND_WORDS.put("soundbar", "speaker");
    }

    private static final Set<String> BRANDS = set("chromecast", "shield", "roku", "firestick", "googletv",
            "androidtv", "xbox", "playstation", "ps5", "ps4", "nintendo");

    private static final String[] NUMBERS = {"zero", "one", "two", "three", "four", "five", "six", "seven",
            "eight", "nine", "ten"};

    private HomeMatch() {
    }

    static Pick pick(String query, List<Device> devices) {
        List<String> q = tokens(query);
        List<Device> none = new ArrayList<>();
        if (q.isEmpty() || devices == null || devices.isEmpty()) return new Pick(none, false);
        String qs = String.join("", q);

        // 1. The device's own name (or room + name) said outright.
        List<Device> exact = new ArrayList<>();
        for (Device d : devices) {
            String ns = String.join("", tokens(d.name));
            String rs = String.join("", tokens(d.room));
            if (ns.isEmpty()) continue;
            if (ns.equals(qs) || (rs + ns).equals(qs) || (ns + rs).equals(qs)) exact.add(d);
        }
        if (exact.isEmpty()) {
            for (Device d : devices) {
                String ns = String.join("", tokens(d.name));
                if (ns.length() >= 5 && qs.length() >= 5 && nearlySame(ns, qs)) exact.add(d);
            }
        }
        if (!exact.isEmpty()) return new Pick(exact, false);

        // 2. A room's lights ("bedroom lights"), every light ("the lights"), or every lamp.
        List<String> rest = new ArrayList<>();
        List<String> kinds = new ArrayList<>();
        for (String t : q) {
            if (LIGHT.contains(t)) kinds.add(t);
            else rest.add(t);
        }
        boolean wantsLight = !kinds.isEmpty();
        if (wantsLight) {
            boolean generic = true;
            for (String k : kinds) {
                if (!k.equals("light") && !k.equals("lighting")) generic = false;
            }
            List<Device> group = new ArrayList<>();
            for (Device d : devices) {
                if (!isLight(d)) continue;
                if (!generic) {
                    boolean kindOk = true; // "light strip": the name must have "strip"
                    for (String k : kinds) {
                        if (!k.equals("light") && !k.equals("lighting") && !hasToken(tokens(d.name), k)) kindOk = false;
                    }
                    if (!kindOk) continue;
                }
                if (rest.isEmpty() || covers(tokens(d.room), rest)
                        || covers(union(tokens(d.room), tokens(d.name)), rest)) {
                    group.add(d);
                }
            }
            if (!group.isEmpty()) {
                // "Turn off the lamp" with two lamps and no room: ask which. A room, a plural or
                // "all" means every one of them.
                boolean many = query.toLowerCase(Locale.US).matches(
                        ".*\\b(lights|lamps|bulbs|leds|sconces|chandeliers|pendants|spotlights|downlights"
                                + "|lanterns|strips|lightstrips|all|every|both|everything)\\b.*");
                boolean ask = group.size() > 1 && rest.isEmpty() && !many;
                return new Pick(group, ask);
            }
        }
        // 2b. Other kinds by their generic word: "the TV", "the TV box", "the Xbox", "the plugs".
        String kind = null;
        List<String> roomWords = new ArrayList<>();
        List<String> kindWords = new ArrayList<>();
        for (String t : rest) {
            String k = KIND_WORDS.get(t);
            if (k != null) {
                if (kind == null) kind = k;
                kindWords.add(t);
            } else {
                roomWords.add(t);
            }
        }
        if (!wantsLight && kind != null) {
            List<Device> group = new ArrayList<>();
            for (Device d : devices) {
                if (isLight(d)) continue;
                List<String> nameTokens = tokens(d.name);
                boolean brandSaid = false;
                boolean brandInName = false;
                for (String w : kindWords) {
                    if (BRANDS.contains(w)) {
                        brandSaid = true;
                        if (hasToken(nameTokens, w)) brandInName = true;
                    }
                }
                // "the TV" = any TV; "the Xbox" = a device actually called Xbox (not the PlayStation).
                boolean kindOk = brandSaid ? brandInName
                        : kind.equals(d.raw.trim().toLowerCase(Locale.US));
                for (String w : kindWords) {
                    if (hasToken(nameTokens, w)) kindOk = true;
                }
                if (!kindOk) continue;
                if (roomWords.isEmpty() || covers(tokens(d.room), roomWords)
                        || covers(union(tokens(d.room), nameTokens), roomWords)) {
                    group.add(d);
                }
            }
            if (!group.isEmpty()) {
                boolean many = query.toLowerCase(Locale.US).matches(
                        ".*\\b(tvs|televisions|boxes|consoles|plugs|outlets|fans|speakers|all|every|both|everything)\\b.*");
                return new Pick(group, group.size() > 1 && roomWords.isEmpty() && !many);
            }
        }

        // A whole room ("turn off the bedroom"): its lights, if it has any.
        if (!rest.isEmpty() && !wantsLight) {
            List<Device> room = new ArrayList<>();
            boolean roomNamed = false;
            for (Device d : devices) {
                List<String> rt = tokens(d.room);
                if (!rt.isEmpty() && String.join("", rt).equals(qs)) {
                    roomNamed = true;
                    if (isLight(d)) room.add(d);
                }
            }
            if (roomNamed && !room.isEmpty()) return new Pick(room, false);
        }

        // 3. Closest single name.
        double best = 0;
        double second = 0;
        List<Device> top = new ArrayList<>();
        for (Device d : devices) {
            double s = score(q, d);
            if (s > best + 1e-9) {
                second = best;
                best = s;
                top.clear();
                top.add(d);
            } else if (Math.abs(s - best) <= 1e-9) {
                top.add(d);
            } else if (s > second) {
                second = s;
            }
        }
        if (best < 0.6) return new Pick(none, false);
        if (top.size() > 1) {
            // Same name in two rooms is fine to act on together only if the user said a plural.
            boolean plural = query != null && query.toLowerCase(Locale.US).matches(".*\\b\\w+s\\b.*")
                    && sameNames(top);
            return new Pick(top, !plural);
        }
        if (best - second < 0.08 && second >= 0.6) {
            List<Device> close = new ArrayList<>();
            for (Device d : devices) {
                if (score(q, d) >= second - 1e-9) close.add(d);
            }
            return new Pick(close, true);
        }
        return new Pick(top, false);
    }

    static boolean isLight(Device d) {
        List<String> name = tokens(d.name);
        for (String t : name) {
            if (LIGHT.contains(t)) return true;
        }
        for (String t : name) {
            if (NOT_LIGHT.contains(t)) return false;
        }
        // The tile may say what kind of device it is ("Ceiling, Light, On").
        for (String t : tokens(d.raw)) {
            if (LIGHT.contains(t)) return true;
        }
        return false;
    }

    private static double score(List<String> q, Device d) {
        List<String> n = tokens(d.name);
        if (n.isEmpty()) return 0;
        List<String> all = union(n, tokens(d.room));
        int qHit = 0;
        for (String t : q) {
            if (hasToken(all, t)) qHit++;
        }
        int nHit = 0;
        for (String t : n) {
            if (hasToken(q, t)) nHit++;
        }
        double s = 0.6 * qHit / q.size() + 0.4 * nHit / n.size();
        double sim = similarity(String.join("", q), String.join("", n));
        return Math.max(s, sim);
    }

    private static boolean sameNames(List<Device> ds) {
        Set<String> names = new HashSet<>();
        for (Device d : ds) names.add(String.join("", tokens(d.name)));
        return names.size() == 1;
    }

    /** Every wanted word appears among the given words (or they're the same once spaces go). */
    private static boolean covers(List<String> have, List<String> want) {
        if (have.isEmpty()) return false;
        boolean all = true;
        for (String w : want) {
            if (!hasToken(have, w)) {
                all = false;
                break;
            }
        }
        if (all) return true;
        String h = String.join("", have);
        String w = String.join("", want);
        return h.equals(w) || (w.length() >= 4 && h.contains(w)) || (h.length() >= 5 && close(h, w));
    }

    private static boolean hasToken(List<String> list, String t) {
        for (String s : list) {
            if (tokenEq(s, t)) return true;
        }
        return false;
    }

    private static boolean tokenEq(String a, String b) {
        if (a.equals(b)) return true;
        int min = Math.min(a.length(), b.length());
        if (min < 4) return false;
        int d = lev(a, b);
        return d <= 1 || (min >= 8 && d <= 2);
    }

    /** One slip (two in long names): "desk lamb" = "desk lamp", but "living room" != "living room tv". */
    private static boolean nearlySame(String a, String b) {
        int d = lev(a, b);
        return d <= 1 || (Math.min(a.length(), b.length()) >= 12 && d <= 2 && Math.abs(a.length() - b.length()) <= 1);
    }

    private static boolean close(String a, String b) {
        int min = Math.min(a.length(), b.length());
        int d = lev(a, b);
        return d <= 1 || (min >= 9 && d <= 2);
    }

    private static double similarity(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        return 1.0 - (double) lev(a, b) / Math.max(a.length(), b.length());
    }

    static List<String> tokens(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        String norm = s.toLowerCase(Locale.US).replace("&", " and ").replace("'s ", " ")
                .replaceAll("[^a-z0-9]+", " ").trim();
        if (norm.isEmpty()) return out;
        for (String w : norm.split(" ")) {
            if (w.isEmpty() || STOP.contains(w)) continue;
            out.add(singular(number(w)));
        }
        return out;
    }

    private static String number(String w) {
        for (int i = 0; i < NUMBERS.length; i++) {
            if (NUMBERS[i].equals(w)) return Integer.toString(i);
        }
        return w;
    }

    private static String singular(String w) {
        if (w.length() <= 3 || w.matches(".*(ss|us|is|ous)$")) return w;
        if (w.endsWith("ies")) return w.substring(0, w.length() - 3) + "y";
        if (w.matches(".*(ches|shes|xes)$")) return w.substring(0, w.length() - 2);
        if (w.endsWith("s")) return w.substring(0, w.length() - 1);
        return w;
    }

    private static List<String> union(List<String> a, List<String> b) {
        LinkedHashSet<String> s = new LinkedHashSet<>(a);
        s.addAll(b);
        return new ArrayList<>(s);
    }

    private static int lev(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    private static Set<String> set(String... words) {
        return new HashSet<>(Arrays.asList(words));
    }
}
