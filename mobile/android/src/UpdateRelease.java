package com.minquankun.todoapp;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class UpdateRelease {
    static final String API = "https://api.github.com/repos/MinQuan-kun/MikuTodo/releases?per_page=100";
    static final long MAX_SIZE = 100L * 1024 * 1024;
    final String version;
    final String url;
    final String sha256;
    final String notes;
    final long size;

    private UpdateRelease(String version, String url, String sha256, String notes, long size) {
        this.version = version;
        this.url = url;
        this.sha256 = sha256;
        this.notes = notes;
        this.size = size;
    }

    static int compare(String a, String b) {
        if (!a.matches("[0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5}")
                || !b.matches("[0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5}")) {
            throw new IllegalArgumentException("Invalid version");
        }
        String[] left = a.split("\\.");
        String[] right = b.split("\\.");
        for (int i = 0; i < 3; i++) {
            int result = Integer.compare(Integer.parseInt(left[i]), Integer.parseInt(right[i]));
            if (result != 0) return result;
        }
        return 0;
    }

    static UpdateRelease find(JSONArray releases, String current) throws JSONException {
        UpdateRelease newest = null;
        for (int i = 0; i < releases.length(); i++) {
            JSONObject release = releases.getJSONObject(i);
            String tag = release.optString("tag_name");
            if (release.optBoolean("draft") || release.optBoolean("prerelease")
                    || !tag.matches("android-v[0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5}")) continue;
            String version = tag.substring("android-v".length());
            if (compare(version, current) <= 0 || (newest != null && compare(version, newest.version) <= 0)) continue;
            String filename = "TodoApp_" + version + "_android.apk";
            String expected = "https://github.com/MinQuan-kun/MikuTodo/releases/download/" + tag + "/" + filename;
            JSONArray assets = release.optJSONArray("assets");
            if (assets == null) continue;
            for (int j = 0; j < assets.length(); j++) {
                JSONObject asset = assets.getJSONObject(j);
                String digest = asset.optString("digest");
                long size = asset.optLong("size");
                if (filename.equals(asset.optString("name")) && expected.equals(asset.optString("browser_download_url"))
                        && digest.matches("sha256:[0-9a-f]{64}") && size > 0 && size <= MAX_SIZE
                        && "uploaded".equals(asset.optString("state"))) {
                    String notes = release.optString("body", "");
                    newest = new UpdateRelease(version, expected, digest.substring(7),
                        notes.substring(0, Math.min(notes.length(), 4000)), size);
                }
            }
        }
        return newest;
    }
}
