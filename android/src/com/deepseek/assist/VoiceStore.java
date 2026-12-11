package com.deepseek.assist;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Imported Piper/sherpa voices, stored under filesDir/voices. */
public final class VoiceStore {
    public static final String BUNDLED = "bundled";

    public static final class Voice {
        public final String id;
        public final String label;
        public final File model;
        public final File tokens;
        public final File espeak;

        Voice(String id, String label, File model, File tokens, File espeak) {
            this.id = id;
            this.label = label;
            this.model = model;
            this.tokens = tokens;
            this.espeak = espeak;
        }
    }

    private final Context context;
    private final Prefs prefs;

    public VoiceStore(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = new Prefs(this.context);
    }

    public File voicesDir() {
        File dir = new File(context.getFilesDir(), "voices");
        dir.mkdirs();
        return dir;
    }

    public List<Voice> list() {
        List<Voice> voices = new ArrayList<>();
        voices.add(new Voice(BUNDLED, "Bundled voice", null, null, null));
        File[] dirs = voicesDir().listFiles();
        if (dirs != null) {
            Arrays.sort(dirs);
            for (File dir : dirs) {
                File model = new File(dir, "voice.onnx");
                File tokens = new File(dir, "tokens.txt");
                if (model.isFile() && tokens.isFile()) {
                    voices.add(new Voice(dir.getName(), label(dir), model, tokens,
                            new File(dir, "espeak-ng-data")));
                }
            }
        }
        return voices;
    }

    public Voice selected() {
        String id = prefs.voiceId();
        for (Voice voice : list()) {
            if (voice.id.equals(id)) return voice;
        }
        return list().get(0);
    }

    public void select(String id) {
        prefs.setVoiceId(id);
    }

    public String importModel(Uri uri) throws Exception {
        String id = "v" + System.currentTimeMillis();
        File dir = new File(voicesDir(), id);
        dir.mkdirs();
        copy(uri, new File(dir, "voice.onnx"));
        try (FileOutputStream out = new FileOutputStream(new File(dir, "name.txt"))) {
            out.write(displayName(uri).getBytes("UTF-8"));
        }
        return id;
    }

    public void rename(String id, String name) {
        if (BUNDLED.equals(id) || name == null || name.trim().isEmpty()) return;
        File dir = new File(voicesDir(), id);
        if (!dir.isDirectory()) return;
        try (FileOutputStream out = new FileOutputStream(new File(dir, "name.txt"))) {
            out.write(name.trim().getBytes("UTF-8"));
        } catch (Throwable ignored) {
        }
    }

    public void delete(String id) {
        if (BUNDLED.equals(id)) return;
        deleteTree(new File(voicesDir(), id));
        if (id.equals(prefs.voiceId())) prefs.setVoiceId(BUNDLED);
    }

    private void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) deleteTree(child);
        }
        file.delete();
    }

    public void importTokens(Uri uri, String id) throws Exception {
        File dir = new File(voicesDir(), id);
        copy(uri, new File(dir, "tokens.txt"));
    }

    public void importEspeak(Uri treeUri, String id) throws Exception {
        File dir = new File(voicesDir(), id);
        File target = new File(dir, "espeak-ng-data");
        target.mkdirs();
        String treeId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri root = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId);
        copyChildren(treeUri, root, target);
    }

    private void copyChildren(Uri treeUri, Uri parent, File target) throws Exception {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri, DocumentsContract.getDocumentId(parent));
        try (Cursor cursor = context.getContentResolver().query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            while (cursor != null && cursor.moveToNext()) {
                String id = cursor.getString(0);
                String name = cursor.getString(1);
                String mime = cursor.getString(2);
                if (name == null) continue;
                Uri child = DocumentsContract.buildDocumentUriUsingTree(treeUri, id);
                File out = new File(target, name);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    out.mkdirs();
                    copyChildren(treeUri, child, out);
                } else {
                    out.getParentFile().mkdirs();
                    try (InputStream in = context.getContentResolver().openInputStream(child);
                         FileOutputStream fos = new FileOutputStream(out)) {
                        if (in == null) continue;
                        byte[] buffer = new byte[65536];
                        int count;
                        while ((count = in.read(buffer)) != -1) fos.write(buffer, 0, count);
                    }
                }
            }
        }
    }

    public void importConfig(Uri uri, String id) throws Exception {
        File dir = new File(voicesDir(), id);
        File json = new File(dir, "voice.onnx.json");
        copy(uri, json);
        generateTokens(json, new File(dir, "tokens.txt"));
        select(id);
    }

    private String label(File dir) {
        try (FileInputStream in = new FileInputStream(new File(dir, "name.txt"))) {
            byte[] data = new byte[(int) Math.min(256, new File(dir, "name.txt").length())];
            int read = in.read(data);
            if (read > 0) {
                String name = new String(data, 0, read, "UTF-8").trim();
                if (name.endsWith(".onnx")) name = name.substring(0, name.length() - 5);
                if (!name.isEmpty()) return name;
            }
        } catch (Throwable ignored) {
        }
        return dir.getName();
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String name = cursor.getString(index);
                    if (name != null && !name.isEmpty()) return name;
                }
            }
        } catch (Throwable ignored) {
        }
        return "voice.onnx";
    }

    private void copy(Uri uri, File target) throws Exception {
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(target)) {
            if (in == null) throw new Exception("Cannot open file");
            byte[] buffer = new byte[65536];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
        }
    }

    private void generateTokens(File json, File tokens) throws Exception {
        JSONObject object = new JSONObject(readText(json));
        JSONObject map = object.optJSONObject("phoneme_id_map");
        if (map == null) throw new Exception("The .json has no phoneme_id_map");
        StringBuilder builder = new StringBuilder();
        java.util.Iterator<String> keys = map.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            JSONArray ids = map.optJSONArray(key);
            if (ids != null && ids.length() > 0) {
                builder.append(key).append(' ').append(ids.optInt(0)).append('\n');
            }
        }
        try (FileOutputStream out = new FileOutputStream(tokens)) {
            out.write(builder.toString().getBytes("UTF-8"));
        }
    }

    private String readText(File file) throws Exception {
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] data = new byte[(int) file.length()];
            int read = in.read(data);
            return new String(data, 0, Math.max(0, read), "UTF-8");
        }
    }
}
