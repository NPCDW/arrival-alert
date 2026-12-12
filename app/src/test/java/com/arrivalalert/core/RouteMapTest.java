package com.arrivalalert.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public final class RouteMapTest {
    @Test
    public void ownsItsDataAndKeepsStableIdsForUnnamedAndSameNamedPlaces() {
        RouteMap.Place first = new RouteMap.Place(" a\u3000", " 同名 ", -2.5f, 4f);
        RouteMap.Place second = new RouteMap.Place("b", "同名", 3f, -7f);
        RouteMap.Place unnamed = new RouteMap.Place("c", null, 0f, 0f);
        RouteMap.Place blank = new RouteMap.Place("d", "\u00a0\u3000", 1f, 1f);
        RouteMap.Link edge = new RouteMap.Link(" ab ", " a ", " b ");
        List<RouteMap.Place> places = new ArrayList<>(Arrays.asList(first, second, unnamed, blank));
        List<RouteMap.Link> links = new ArrayList<>(Collections.singletonList(edge));
        RouteMap map = new RouteMap(" map\u3000", "\u00a0示意图 ", places, links);
        places.clear();
        links.clear();

        assertEquals("map", map.id());
        assertEquals("示意图", map.name());
        assertEquals(Arrays.asList(first, second, unnamed, blank), map.places());
        assertEquals(Collections.singletonList(edge), map.links());
        assertSame(first, map.place("a"));
        assertSame(second, map.place("b"));
        assertSame(edge, map.link("ab"));
        assertEquals("a", edge.from());
        assertEquals("b", edge.to());
        assertEquals(-2.5f, first.x(), 0f);
        assertEquals(4f, first.y(), 0f);
        assertEquals("", unnamed.name());
        assertEquals("", blank.name());
        assertEquals("同名", map.placeLabel("a"));
        assertEquals("同名", map.placeLabel("b"));
        assertEquals("地点 3", map.placeLabel("c"));
        assertEquals("地点 4", map.placeLabel("d"));
        assertNull(map.place("missing"));
        assertNull(map.link("missing"));
        assertNull(map.place(null));
        assertNull(map.link(null));
        assertThrows(UnsupportedOperationException.class, () -> map.places().clear());
        assertThrows(UnsupportedOperationException.class, () -> map.links().clear());

        RouteMap renamed = map.withPlaceName("b", " 换乘站 ");
        assertEquals("同名", map.place("b").name());
        assertEquals("换乘站", renamed.placeLabel("b"));
        assertEquals(map.id(), renamed.id());
        assertEquals(map.name(), renamed.name());
        assertEquals("b", renamed.place("b").id());
        assertEquals(second.x(), renamed.place("b").x(), 0f);
        assertEquals(second.y(), renamed.place("b").y(), 0f);
        assertSame(first, renamed.place("a"));
        assertSame(edge, renamed.link("ab"));
        assertEquals("地点 2", renamed.withPlaceName("b", null).placeLabel("b"));
        assertThrows(IllegalArgumentException.class, () -> map.placeLabel("missing"));
        assertThrows(IllegalArgumentException.class, () -> map.placeLabel(null));
        assertThrows(IllegalArgumentException.class, () -> map.withPlaceName("missing", "新名称"));
        assertThrows(IllegalArgumentException.class, () -> map.withPlaceName(null, "新名称"));
    }

    @Test
    public void validatesRequiredIdsNamesAndFiniteCoordinates() {
        List<RouteMap.Place> places = twoPlaces();
        List<RouteMap.Link> links = Collections.emptyList();
        for (String missing : Arrays.asList(null, "", "\u00a0 \u3000\t")) {
            assertThrows(IllegalArgumentException.class, () -> new RouteMap(missing, "图", places, links));
            assertThrows(IllegalArgumentException.class, () -> new RouteMap("map", missing, places, links));
            assertThrows(IllegalArgumentException.class, () -> new RouteMap.Place(missing, "", 0f, 0f));
            assertThrows(IllegalArgumentException.class, () -> new RouteMap.Link(missing, "a", "b"));
            assertThrows(IllegalArgumentException.class, () -> new RouteMap.Link("ab", missing, "b"));
            assertThrows(IllegalArgumentException.class, () -> new RouteMap.Link("ab", "a", missing));
        }
        for (float invalid : new float[] {Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> new RouteMap.Place("a", "", invalid, 0f));
            assertThrows(IllegalArgumentException.class, () -> new RouteMap.Place("a", "", 0f, invalid));
        }
        RouteMap.Place extreme = new RouteMap.Place("p", "", -Float.MAX_VALUE, Float.MAX_VALUE);
        assertEquals(-Float.MAX_VALUE, extreme.x(), 0f);
        assertEquals(Float.MAX_VALUE, extreme.y(), 0f);
        assertThrows(IllegalArgumentException.class, () -> new RouteMap.Link("aa", " a ", "a"));

        String maxName = "名".repeat(48);
        RouteMap map = new RouteMap("map", " " + maxName + " ", places, links);
        assertEquals(maxName, map.name());
        assertEquals(maxName, map.withPlaceName("a", maxName).place("a").name());
        String tooLong = maxName + "名";
        assertThrows(IllegalArgumentException.class, () -> new RouteMap("map", tooLong, places, links));
        assertThrows(IllegalArgumentException.class, () -> new RouteMap.Place("a", tooLong, 0f, 0f));
        assertThrows(IllegalArgumentException.class, () -> map.withPlaceName("a", tooLong));
    }

    @Test
    public void validatesCountsUniqueIdsAndLinkReferences() {
        List<RouteMap.Place> places = twoPlaces();
        assertThrows(IllegalArgumentException.class, () -> new RouteMap("map", "图", null, Collections.emptyList()));
        assertThrows(IllegalArgumentException.class, () -> new RouteMap("map", "图", places, null));
        assertThrows(IllegalArgumentException.class,
                () -> new RouteMap("map", "图", Collections.emptyList(), Collections.emptyList()));
        assertThrows(IllegalArgumentException.class,
                () -> new RouteMap("map", "图", Collections.singletonList(places.get(0)), Collections.emptyList()));
        assertThrows(IllegalArgumentException.class,
                () -> new RouteMap("map", "图", Arrays.asList(places.get(0), null), Collections.emptyList()));
        assertThrows(IllegalArgumentException.class,
                () -> new RouteMap("map", "图", Arrays.asList(places.get(0),
                        new RouteMap.Place(" a ", "另一个", 1f, 1f)), Collections.emptyList()));
        assertThrows(IllegalArgumentException.class,
                () -> new RouteMap("map", "图", places, Collections.singletonList(null)));
        assertThrows(IllegalArgumentException.class,
                () -> new RouteMap("map", "图", places,
                        Arrays.asList(new RouteMap.Link("ab", "a", "b"), new RouteMap.Link(" ab ", "b", "a"))));
        assertThrows(IllegalArgumentException.class,
                () -> new RouteMap("map", "图", places, Collections.singletonList(new RouteMap.Link("ac", "a", "c"))));
        assertThrows(IllegalArgumentException.class,
                () -> new RouteMap("map", "图", places, Collections.singletonList(new RouteMap.Link("ca", "c", "a"))));
        for (RouteMap.Link duplicate : Arrays.asList(new RouteMap.Link("other", "a", "b"),
                new RouteMap.Link("other", "b", "a"))) {
            assertThrows(IllegalArgumentException.class,
                    () -> new RouteMap("map", "图", places, Arrays.asList(new RouteMap.Link("ab", "a", "b"), duplicate)));
        }
        RouteMap separateIdNamespaces = new RouteMap("map", "图", places,
                Collections.singletonList(new RouteMap.Link("a", "a", "b")));
        assertEquals("a", separateIdNamespaces.link("a").id());

        List<RouteMap.Place> manyPlaces = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            manyPlaces.add(new RouteMap.Place("p" + i, "", i, 0f));
        }
        List<RouteMap.Link> manyLinks = new ArrayList<>();
        for (int i = 0; i < 500 && manyLinks.size() < 2_001; i++) {
            for (int j = i + 1; j < 500 && manyLinks.size() < 2_001; j++) {
                manyLinks.add(new RouteMap.Link("e" + manyLinks.size(), "p" + i, "p" + j));
            }
        }
        RouteMap max = new RouteMap("map", "图", manyPlaces, manyLinks.subList(0, 2_000));
        assertEquals(500, max.places().size());
        assertEquals(2_000, max.links().size());
        assertEquals(0, new RouteMap("map", "图", places, Collections.emptyList()).links().size());
        assertThrows(IllegalArgumentException.class, () -> new RouteMap("map", "图", manyPlaces, manyLinks));
        manyPlaces.add(new RouteMap.Place("p500", "", 500f, 0f));
        assertThrows(IllegalArgumentException.class,
                () -> new RouteMap("map", "图", manyPlaces, Collections.emptyList()));
    }

    @Test
    public void optionalArtworkDefaultsToEmptyAndSurvivesPlaceRenaming() {
        List<RouteMap.Place> places = twoPlaces();
        List<RouteMap.Link> links = Collections.singletonList(new RouteMap.Link("ab", "a", "b"));
        assertEquals("", new RouteMap("custom", "自定义图", places, links).artworkId());
        assertEquals("", new RouteMap("custom", "自定义图", places, links, null).artworkId());
        RouteMap map = new RouteMap("builtin:amap:beijing", "北京地铁", places, links,
                "amap-beijing-20261212");
        RouteMap renamed = map.withPlaceName("a", "西直门");
        assertEquals("amap-beijing-20261212", map.artworkId());
        assertEquals(map.artworkId(), renamed.artworkId());
        assertEquals(map.id(), renamed.id());
        assertEquals(map.name(), renamed.name());
        assertEquals("A", map.place("a").name());
        assertEquals("西直门", renamed.place("a").name());
        assertEquals(map.link("ab"), renamed.link("ab"));
        assertEquals("", new RouteMap("custom", "自定义图", places, links)
                .withPlaceName("a", "起点").artworkId());
    }

    private static List<RouteMap.Place> twoPlaces() {
        return Arrays.asList(new RouteMap.Place("a", "A", 0f, 0f), new RouteMap.Place("b", "B", 1f, 0f));
    }
}
