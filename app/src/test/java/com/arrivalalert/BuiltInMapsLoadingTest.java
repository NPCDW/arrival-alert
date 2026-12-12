package com.arrivalalert;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.arrivalalert.core.RouteMap;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

public final class BuiltInMapsLoadingTest {
    @Test
    public void readsUtf8MapAsImmutableSingletonWithArtworkAndCompleteGraph() throws Exception {
        RouteMap expected = builtin();
        List<RouteMap> maps = BuiltInMaps.read(stream(RouteCodec.encodeMap(expected)));
        assertEquals(1, maps.size());
        RouteMap loaded = maps.get(0);
        assertTrue(BuiltInMaps.isBuiltIn(loaded));
        assertEquals("北京地铁线路图", loaded.name());
        assertEquals("复兴门", loaded.place("b").name());
        assertEquals(expected.artworkId(), loaded.artworkId());
        assertEquals(expected.places().size(), loaded.places().size());
        assertEquals(expected.links().size(), loaded.links().size());
        assertEquals(expected.place("a").x(), loaded.place("a").x(), 0f);
        assertEquals(expected.link("bc").from(), loaded.link("bc").from());
        assertThrows(UnsupportedOperationException.class, maps::clear);
    }

    @Test
    public void onlyExactMapIdAndArtworkPairAreRecognized() {
        RouteMap source = builtin();
        assertTrue(BuiltInMaps.isBuiltIn(source));
        assertFalse(BuiltInMaps.isBuiltIn(null));
        for (String id : Arrays.asList("custom", "builtin:amap:beijing:copy", "builtin:amap:Beijing")) {
            assertFalse(BuiltInMaps.isBuiltIn(new RouteMap(id, source.name(), source.places(), source.links(),
                    BuiltInMaps.BEIJING_ARTWORK_ID)));
        }
        for (String artworkId : Arrays.asList("", "amap-beijing-20261213", "amap-beijing-20261212/../other",
                "amap-beijing-20261212 ")) {
            assertFalse(BuiltInMaps.isBuiltIn(new RouteMap(source.id(), source.name(), source.places(),
                    source.links(), artworkId)));
        }
    }

    @Test
    public void rejectsCorruptAndUnrecognizedAssetsInsteadOfPublishingDefaults() throws Exception {
        String valid = RouteCodec.encodeMap(builtin());
        JSONObject missingArtwork = new JSONObject(valid);
        missingArtwork.remove("artworkId");
        JSONObject invalidLink = new JSONObject(valid);
        invalidLink.getJSONArray("links").getJSONObject(0).put("to", "missing");
        for (String invalid : Arrays.asList("{", "null", "", valid + " trailing",
                new JSONObject(valid).put("id", "custom").toString(),
                new JSONObject(valid).put("artworkId", "unrecognized").toString(),
                missingArtwork.toString(), invalidLink.toString())) {
            assertThrows(IllegalArgumentException.class, () -> BuiltInMaps.read(stream(invalid)));
        }
    }

    @Test
    public void streamFailureRemainsVisible() {
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("asset read failure");
            }
        };
        IOException error = assertThrows(IOException.class, () -> BuiltInMaps.read(broken));
        assertEquals("asset read failure", error.getMessage());
    }

    private static InputStream stream(String json) {
        return new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
    }

    private static RouteMap builtin() {
        RouteMap source = RouteCodecTest.map().withPlaceName("b", "复兴门");
        return new RouteMap(BuiltInMaps.BEIJING_MAP_ID, "北京地铁线路图", source.places(), source.links(),
                BuiltInMaps.BEIJING_ARTWORK_ID);
    }
}
