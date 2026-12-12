package com.arrivalalert;

import android.content.Context;

import com.arrivalalert.core.RouteMap;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

/** The bundled maps and artwork IDs that the app recognizes as read-only. */
public final class BuiltInMaps {
    public static final String BEIJING_MAP_ID = "builtin:amap:beijing";
    public static final String BEIJING_ARTWORK_ID = "beijing-reference-20261212";
    private static final String BEIJING_ASSET = "maps/beijing/route-map.json";

    private BuiltInMaps() {}

    public static List<RouteMap> load(Context context) {
        if (context == null) throw new IllegalArgumentException("缺少应用环境");
        try (InputStream input = context.getAssets().open(BEIJING_ASSET)) {
            return read(input);
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException("无法读取内置北京地铁线路图", e);
        }
    }

    /** Exact pairs form the allowlist; neither an ID prefix nor artwork alone is sufficient. */
    public static boolean isBuiltIn(RouteMap map) {
        return map != null && BEIJING_MAP_ID.equals(map.id())
                && BEIJING_ARTWORK_ID.equals(map.artworkId());
    }

    /** The caller owns the asset stream. Package-visible to test UTF-8 loading on the JVM. */
    static List<RouteMap> read(InputStream input) throws IOException {
        Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8);
        StringBuilder json = new StringBuilder();
        char[] buffer = new char[4096];
        int count;
        while ((count = reader.read(buffer)) != -1) json.append(buffer, 0, count);
        RouteMap map = RouteCodec.decodeMap(json.toString());
        if (!isBuiltIn(map)) throw new IllegalArgumentException("内置线路图的 ID 或底图标识不受支持");
        return Collections.singletonList(map);
    }
}
