package com.deepseek.assist;

import android.content.Context;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * Carries out a smart-home request headlessly through the Google Home APIs: lists the user's
 * devices, works out which ones they meant (HomeMatch), switches or dims them, and says what
 * happened. Blocking; call it from a worker thread.
 */
final class HomeControl {
    private static final String TAG = "HomeControl";

    static final class Outcome {
        boolean ok;
        String message = "";
        List<HomeApi.Dev> devices = new ArrayList<>();
    }

    private HomeControl() {
    }

    /**
     * @param query  what the user called it ("bedroom lights"); empty with status = everything
     * @param action on, off, toggle, brightness or status
     * @param value  brightness percent for action=brightness
     */
    static Outcome control(Context ctx, String query, String action, int value) {
        Outcome out = new Outcome();
        List<HomeApi.Dev> all = HomeApi.devices(ctx);
        out.devices = all;
        if (all.isEmpty()) {
            out.message = "I couldn't see any devices in your Google Home. Check that you shared them with "
                    + "DeepSeek Assist, or say \"reconnect Google Home\".";
            return out;
        }
        boolean status = "status".equals(action);
        if (status && query.trim().isEmpty()) {
            out.ok = true;
            out.message = describe(all, true);
            return out;
        }

        List<HomeApi.Dev> switchable = new ArrayList<>();
        for (HomeApi.Dev d : all) {
            if (d.switchable) switchable.add(d);
        }
        HomeMatch.Pick pick = HomeMatch.pick(query, devices(switchable));
        if (pick.devices.isEmpty()) {
            HomeMatch.Pick any = HomeMatch.pick(query, devices(all));
            if (!any.devices.isEmpty() && !any.ambiguous) {
                out.message = any.devices.get(0).name + " can't be switched on or off through Google Home.";
                return out;
            }
            out.message = "I couldn't find \"" + query + "\" in Google Home. Your devices are: " + names(all) + ".";
            return out;
        }
        if (pick.ambiguous) {
            List<String> options = new ArrayList<>();
            for (HomeMatch.Device d : pick.devices) options.add(d.toString());
            out.message = "Which one: " + join(options, "or") + "?";
            return out;
        }
        List<HomeApi.Dev> targets = new ArrayList<>();
        for (HomeMatch.Device d : pick.devices) {
            HomeApi.Dev dev = find(switchable, d);
            if (dev != null) targets.add(dev);
        }
        if (status) {
            out.ok = true;
            out.message = describe(targets, false);
            return out;
        }

        boolean wantOn = "on".equals(action) || "brightness".equals(action)
                || ("toggle".equals(action) && !anyOn(targets));
        List<String> changed = new ArrayList<>();
        List<String> already = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        List<String> offline = new ArrayList<>();
        String reason = null;
        for (HomeApi.Dev d : targets) {
            if (!d.online) {
                offline.add(d.name);
                continue;
            }
            String result;
            if ("brightness".equals(action)) {
                result = d.level >= 0 ? HomeApi.setLevel(ctx, d.id, value) : HomeApi.setOn(ctx, d.id, true);
            } else if ("toggle".equals(action) && d.on == null) {
                // TVs and consoles often don't report their state: just flip it.
                result = HomeApi.toggle(ctx, d.id);
            } else if (d.on != null && Boolean.valueOf(wantOn).equals(d.on)) {
                already.add(d.name);
                continue;
            } else {
                result = HomeApi.setOn(ctx, d.id, wantOn);
            }
            Log.i(TAG, d.name + " " + action + " -> " + result);
            if ("ok".equals(result)) {
                changed.add(d.name);
            } else {
                failed.add(d.name);
                reason = result.replaceFirst("^error: ", "");
            }
        }

        StringBuilder msg = new StringBuilder();
        if (!changed.isEmpty()) {
            if ("brightness".equals(action)) {
                msg.append("Set ").append(join(changed, "and")).append(" to ").append(value).append("%. ");
            } else if ("toggle".equals(action) && !anyKnown(targets)) {
                msg.append("Switched ").append(join(changed, "and")).append(". ");
            } else {
                msg.append("Turned ").append(wantOn ? "on " : "off ").append(join(changed, "and")).append(". ");
            }
        }
        if (!already.isEmpty()) {
            msg.append(join(already, "and")).append(already.size() == 1 ? " was" : " were")
                    .append(" already ").append(wantOn ? "on" : "off").append(". ");
        }
        if (!offline.isEmpty()) {
            msg.append(join(offline, "and")).append(offline.size() == 1 ? " is" : " are").append(" offline. ");
        }
        if (!failed.isEmpty()) {
            msg.append("Couldn't change ").append(join(failed, "or"))
                    .append(reason == null ? "" : ": " + reason).append(". ");
        }
        out.ok = failed.isEmpty() && offline.isEmpty();
        out.message = msg.toString().trim();
        return out;
    }

    private static boolean anyKnown(List<HomeApi.Dev> ds) {
        for (HomeApi.Dev d : ds) {
            if (d.on != null) return true;
        }
        return false;
    }

    private static boolean anyOn(List<HomeApi.Dev> ds) {
        for (HomeApi.Dev d : ds) {
            if (Boolean.TRUE.equals(d.on)) return true;
        }
        return false;
    }

    private static List<HomeMatch.Device> devices(List<HomeApi.Dev> ds) {
        List<HomeMatch.Device> out = new ArrayList<>();
        for (HomeApi.Dev d : ds) out.add(new HomeMatch.Device(d.name, d.room, d.kind));
        return out;
    }

    private static HomeApi.Dev find(List<HomeApi.Dev> ds, HomeMatch.Device m) {
        for (HomeApi.Dev d : ds) {
            if (d.name.equals(m.name) && d.room.equals(m.room)) return d;
        }
        return null;
    }

    private static String names(List<HomeApi.Dev> ds) {
        List<String> n = new ArrayList<>();
        for (HomeApi.Dev d : ds) n.add(d.room.isEmpty() ? d.name : d.name + " (" + d.room + ")");
        return String.join(", ", n);
    }

    private static String describe(List<HomeApi.Dev> ds, boolean everything) {
        List<String> on = new ArrayList<>();
        List<String> off = new ArrayList<>();
        List<String> offline = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        for (HomeApi.Dev d : ds) {
            if (!d.online) offline.add(d.name);
            else if (Boolean.TRUE.equals(d.on)) on.add(d.level > 0 && "light".equals(d.kind)
                    ? d.name + " (" + d.level + "%)" : d.name);
            else if (Boolean.FALSE.equals(d.on)) off.add(d.name);
            else if (d.switchable) unknown.add(d.name);
        }
        StringBuilder sb = new StringBuilder();
        if (!on.isEmpty()) sb.append(join(on, "and")).append(on.size() == 1 ? " is on. " : " are on. ");
        if (!off.isEmpty()) {
            if (on.isEmpty() && off.size() > 1) sb.append("They're all off: ").append(join(off, "and")).append(". ");
            else sb.append(join(off, "and")).append(off.size() == 1 ? " is off. " : " are off. ");
        }
        if (!offline.isEmpty()) sb.append(join(offline, "and")).append(offline.size() == 1 ? " is offline. " : " are offline. ");
        if (!unknown.isEmpty()) sb.append("Google Home doesn't say whether ").append(join(unknown, "or"))
                .append(unknown.size() == 1 ? " is" : " are").append(" on. ");
        if (sb.length() == 0) {
            sb.append(everything ? "None of your Google Home devices can be switched on or off."
                    : "I couldn't read its state.");
        }
        return sb.toString().trim();
    }

    static String join(List<String> items, String word) {
        if (items.size() <= 1) return items.isEmpty() ? "" : items.get(0);
        if (items.size() == 2) return items.get(0) + " " + word + " " + items.get(1);
        return String.join(", ", items.subList(0, items.size() - 1)) + ", " + word + " " + items.get(items.size() - 1);
    }
}
