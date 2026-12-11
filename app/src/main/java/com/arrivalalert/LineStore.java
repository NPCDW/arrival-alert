package com.arrivalalert;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.arrivalalert.core.MetroLine;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

final class LineStore {
    private static final String KEY = "lines_v1";
    private final SharedPreferences preferences;

    LineStore(Context context) {
        preferences = context.getSharedPreferences("local_metro_lines", Context.MODE_PRIVATE);
    }

    List<MetroLine> list() {
        List<MetroLine> lines = new ArrayList<>();
        try {
            JSONArray json = new JSONArray(preferences.getString(KEY, "[]"));
            for (int i = 0; i < json.length(); i++) {
                try {
                    lines.add(readLine(json.getJSONObject(i)));
                } catch (JSONException | IllegalArgumentException e) {
                    Log.w("LineStore", "Ignoring an invalid saved line");
                }
            }
        } catch (JSONException e) {
            Log.w("LineStore", "Could not read saved lines");
        }
        return lines;
    }

    MetroLine find(String id) {
        for (MetroLine line : list()) {
            if (line.id().equals(id)) return line;
        }
        return null;
    }

    void save(MetroLine line) {
        List<MetroLine> lines = list();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).id().equals(line.id())) {
                lines.set(i, line);
                write(lines);
                return;
            }
        }
        lines.add(line);
        write(lines);
    }

    void delete(String id) {
        List<MetroLine> lines = list();
        if (lines.removeIf(line -> line.id().equals(id))) write(lines);
    }

    private static MetroLine readLine(JSONObject json) throws JSONException {
        JSONArray names = json.getJSONArray("stations");
        List<String> stations = new ArrayList<>(names.length());
        for (int i = 0; i < names.length(); i++) stations.add(names.getString(i));
        return new MetroLine(json.getString("id"), json.getString("name"), stations);
    }

    private void write(List<MetroLine> lines) {
        JSONArray json = new JSONArray();
        for (MetroLine line : lines) {
            try {
                json.put(new JSONObject()
                        .put("id", line.id())
                        .put("name", line.name())
                        .put("stations", new JSONArray(line.stations())));
            } catch (JSONException e) {
                throw new IllegalStateException("Could not encode a validated line", e);
            }
        }
        preferences.edit().putString(KEY, json.toString()).apply();
    }
}
