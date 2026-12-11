package com.deepseek.assist;

import java.util.ArrayList;
import java.util.List;

/**
 * Repairs spoken digit runs: "eight seven seven three four two seven two seven oh"
 * becomes "877-342-7270". Only runs totalling 7+ digits are rewritten, so ordinary
 * sentences ("I want to go") keep their words.
 */
public final class Numbers {
    private Numbers() {
    }

    public static String normalize(String input) {
        if (input == null || input.isEmpty()) return "";
        String[] parts = input.trim().split("\\s+");
        StringBuilder out = new StringBuilder();
        List<String> raws = new ArrayList<>();
        StringBuilder digits = new StringBuilder();

        for (String raw : parts) {
            String value = numeric(raw);
            if (value != null) {
                raws.add(raw);
                digits.append(value);
            } else {
                flush(raws, digits, out);
                append(out, raw);
            }
        }
        flush(raws, digits, out);
        return out.toString().trim();
    }

    private static void flush(List<String> raws, StringBuilder digits, StringBuilder out) {
        if (raws.isEmpty()) return;
        if (digits.length() >= 7) {
            append(out, format(digits.toString()));
        } else {
            for (String raw : raws) append(out, raw);
        }
        raws.clear();
        digits.setLength(0);
    }

    private static String format(String digits) {
        if (digits.length() == 10) {
            return digits.substring(0, 3) + "-" + digits.substring(3, 6) + "-" + digits.substring(6);
        }
        if (digits.length() == 11 && digits.startsWith("1")) {
            return "1-" + digits.substring(1, 4) + "-" + digits.substring(4, 7) + "-" + digits.substring(7);
        }
        return digits;
    }

    private static void append(StringBuilder out, String token) {
        if (out.length() > 0) out.append(' ');
        out.append(token);
    }

    /** Returns digits for a number word or a numeric token, else null. */
    private static String numeric(String raw) {
        String t = raw.toLowerCase().replaceAll("[^a-z0-9]", "");
        if (t.isEmpty()) return null;
        if (t.matches("[0-9]+")) {
            return t.length() <= 6 ? t : null;
        }
        switch (t) {
            case "zero":
            case "oh":
                return "0";
            case "one":
            case "won":
                return "1";
            case "two":
            case "to":
            case "too":
                return "2";
            case "three":
            case "tree":
                return "3";
            case "four":
            case "for":
                return "4";
            case "five":
                return "5";
            case "six":
                return "6";
            case "seven":
                return "7";
            case "eight":
            case "ate":
                return "8";
            case "nine":
                return "9";
            default:
                return null;
        }
    }
}
