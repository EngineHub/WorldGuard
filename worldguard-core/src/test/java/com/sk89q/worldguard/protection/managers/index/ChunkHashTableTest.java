/*
 * WorldGuard, a suite of tools for Minecraft
 * Copyright (C) sk89q <http://www.sk89q.com>
 * Copyright (C) WorldGuard team and contributors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package com.sk89q.worldguard.protection.managers.index;

import com.sk89q.worldedit.math.BlockVector2;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedPolygonalRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

public class ChunkHashTableTest {

    private static final int MIN_Y = 0;
    private static final int MAX_Y = 255;
    private static final int QUERY_Y = 64;

    /**
     * Backing indexes whose {@code applyContaining} fails the test, so every
     * query is guaranteed to be answered from the chunk cache rather than
     * silently falling back to the backing index.
     */
    enum BackingIndex {
        HASH_MAP {
            @Override
            RegionIndex create() {
                return new HashMapIndex() {
                    @Override
                    public void applyContaining(BlockVector3 position, Predicate<ProtectedRegion> consumer) {
                        fail("Query at " + position + " was not answered from the chunk cache");
                    }
                };
            }
        },
        PRIORITY_R_TREE {
            @Override
            RegionIndex create() {
                return new PriorityRTreeIndex() {
                    @Override
                    public void applyContaining(BlockVector3 position, Predicate<ProtectedRegion> consumer) {
                        fail("Query at " + position + " was not answered from the chunk cache");
                    }
                };
            }
        };

        abstract RegionIndex create();
    }

    private static ProtectedRegion polygon(String id, int... xz) {
        List<BlockVector2> points = new ArrayList<>();
        for (int i = 0; i < xz.length; i += 2) {
            points.add(BlockVector2.at(xz[i], xz[i + 1]));
        }
        return new ProtectedPolygonalRegion(id, points, MIN_Y, MAX_Y);
    }

    private static ProtectedRegion rectangle(String id, int minX, int minZ, int maxX, int maxZ) {
        return polygon(id, minX, minZ, maxX, minZ, maxX, maxZ, minX, maxZ);
    }

    private static ProtectedRegion cuboid(String id, int minX, int minZ, int maxX, int maxZ) {
        return new ProtectedCuboidRegion(id, BlockVector3.at(minX, MIN_Y, minZ), BlockVector3.at(maxX, MAX_Y, maxZ));
    }

    /**
     * Creates a table holding the given regions with the chunk cache loaded
     * for every chunk overlapping the given block range.
     */
    private static ChunkHashTable createTable(BackingIndex backing, List<ProtectedRegion> regions,
                                              int minX, int minZ, int maxX, int maxZ) throws InterruptedException {
        ChunkHashTable table = new ChunkHashTable(backing.create(), "test");
        table.addAll(regions);
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                table.bias(BlockVector2.at(cx, cz));
            }
        }
        assertTrue(table.awaitCompletion(30, TimeUnit.SECONDS), "Chunk enumeration did not finish in time");
        return table;
    }

    private static Set<String> applicable(ChunkHashTable table, int x, int y, int z) {
        Set<String> ids = new HashSet<>();
        table.applyContaining(BlockVector3.at(x, y, z), region -> ids.add(region.getId()));
        return ids;
    }

    private static Set<String> expected(List<ProtectedRegion> regions, int x, int y, int z) {
        Set<String> ids = new HashSet<>();
        BlockVector3 position = BlockVector3.at(x, y, z);
        for (ProtectedRegion region : regions) {
            if (region.contains(position)) {
                ids.add(region.getId());
            }
        }
        return ids;
    }

    private static void assertMatchesContains(ChunkHashTable table, List<ProtectedRegion> regions, int x, int z) {
        assertEquals(expected(regions, x, QUERY_Y, z), applicable(table, x, QUERY_Y, z),
                "Applicable regions at (" + x + ", " + QUERY_Y + ", " + z + ")");
    }

    @ParameterizedTest
    @EnumSource(BackingIndex.class)
    public void testPolygonMaxZEdgeOnChunkFirstRow(BackingIndex backing) throws Exception {
        // Max Z edge at z = 16, the first row of chunk z = 1
        ProtectedRegion region = rectangle("poly", 0, 5, 10, 16);
        ChunkHashTable table = createTable(backing, List.of(region), 0, 0, 15, 31);

        assertEquals(Set.of("poly"), applicable(table, 5, QUERY_Y, 16));
        assertEquals(Set.of("poly"), applicable(table, 5, QUERY_Y, 15));
        assertEquals(Set.of(), applicable(table, 5, QUERY_Y, 17));
    }

    @ParameterizedTest
    @EnumSource(BackingIndex.class)
    public void testPolygonMaxXEdgeOnChunkFirstRow(BackingIndex backing) throws Exception {
        // Max X edge at x = 16, the first row of chunk x = 1
        ProtectedRegion region = rectangle("poly", 5, 0, 16, 10);
        ChunkHashTable table = createTable(backing, List.of(region), 0, 0, 31, 15);

        assertEquals(Set.of("poly"), applicable(table, 16, QUERY_Y, 5));
        assertEquals(Set.of("poly"), applicable(table, 15, QUERY_Y, 5));
        assertEquals(Set.of(), applicable(table, 17, QUERY_Y, 5));
    }

    @ParameterizedTest
    @EnumSource(BackingIndex.class)
    public void testPolygonMaxCornerOnChunkFirstBlock(BackingIndex backing) throws Exception {
        // Both max edges on the first row of chunk (1, 1), meeting at its first block
        ProtectedRegion region = rectangle("poly", 5, 5, 16, 16);
        ChunkHashTable table = createTable(backing, List.of(region), 0, 0, 31, 31);

        assertEquals(Set.of("poly"), applicable(table, 16, QUERY_Y, 16));
        assertEquals(Set.of("poly"), applicable(table, 16, QUERY_Y, 10));
        assertEquals(Set.of("poly"), applicable(table, 10, QUERY_Y, 16));
        assertEquals(Set.of(), applicable(table, 17, QUERY_Y, 16));
        assertEquals(Set.of(), applicable(table, 16, QUERY_Y, 17));
    }

    @ParameterizedTest
    @EnumSource(BackingIndex.class)
    public void testPolygonMaxEdgeOnChunkFirstRowNegativeCoordinates(BackingIndex backing) throws Exception {
        // z = -848 is the first row of chunk z = -53
        ProtectedRegion region = rectangle("poly", -450, -861, -440, -848);
        ChunkHashTable table = createTable(backing, List.of(region), -450, -861, -440, -840);

        assertEquals(Set.of("poly"), applicable(table, -445, 92, -848));
        assertEquals(Set.of("poly"), applicable(table, -445, 92, -849));
        assertEquals(Set.of(), applicable(table, -445, 92, -847));
    }

    @ParameterizedTest
    @EnumSource(BackingIndex.class)
    public void testPolygonEndingOnChunkLastRowDoesNotLeakIntoNextChunk(BackingIndex backing) throws Exception {
        // Max edges at 15, the last row of chunk 0; the widened lookup of chunk 1 picks it up as a candidate
        ProtectedRegion region = rectangle("poly", 5, 5, 15, 15);
        ChunkHashTable table = createTable(backing, List.of(region), 0, 0, 31, 31);

        assertEquals(Set.of("poly"), applicable(table, 15, QUERY_Y, 15));
        assertEquals(Set.of(), applicable(table, 16, QUERY_Y, 15));
        assertEquals(Set.of(), applicable(table, 15, QUERY_Y, 16));
        assertEquals(Set.of(), applicable(table, 16, QUERY_Y, 16));
    }

    @ParameterizedTest
    @EnumSource(BackingIndex.class)
    public void testCuboidMaxEdgeOnChunkFirstRow(BackingIndex backing) throws Exception {
        ProtectedRegion region = cuboid("cuboid", 5, 5, 16, 16);
        ChunkHashTable table = createTable(backing, List.of(region), 0, 0, 31, 31);

        assertEquals(Set.of("cuboid"), applicable(table, 16, QUERY_Y, 16));
        assertEquals(Set.of("cuboid"), applicable(table, 5, QUERY_Y, 5));
        assertEquals(Set.of(), applicable(table, 17, QUERY_Y, 16));
        assertEquals(Set.of(), applicable(table, 4, QUERY_Y, 5));
    }

    @ParameterizedTest
    @EnumSource(BackingIndex.class)
    public void testRegionsMinEdgeOnChunkFirstRow(BackingIndex backing) throws Exception {
        ProtectedRegion poly = rectangle("poly", 16, 16, 20, 20);
        ProtectedRegion cuboid = cuboid("cuboid", 32, 32, 36, 36);
        ChunkHashTable table = createTable(backing, List.of(poly, cuboid), 0, 0, 47, 47);

        assertEquals(Set.of("poly"), applicable(table, 16, QUERY_Y, 16));
        assertEquals(Set.of(), applicable(table, 15, QUERY_Y, 16));
        assertEquals(Set.of(), applicable(table, 16, QUERY_Y, 15));
        assertEquals(Set.of("cuboid"), applicable(table, 32, QUERY_Y, 32));
        assertEquals(Set.of(), applicable(table, 31, QUERY_Y, 32));
        assertEquals(Set.of(), applicable(table, 32, QUERY_Y, 31));
    }

    @ParameterizedTest
    @EnumSource(BackingIndex.class)
    public void testApplicableRegionsMatchContainsAroundChunkBoundaries(BackingIndex backing) throws Exception {
        List<ProtectedRegion> regions = Arrays.asList(
                // Edges on the first and last rows of chunks
                rectangle("first-row", -16, -16, 16, 16),
                rectangle("last-row", -17, -17, 15, 15),
                rectangle("first-row-neg", -48, -48, -32, -32),
                rectangle("small", 3, 20, 32, 25),
                // Diagonal edges and vertices on chunk boundaries
                polygon("triangle", 0, 0, 32, 0, 0, 32),
                polygon("diamond", -16, 0, 0, -16, 16, 0, 0, 16),
                polygon("concave", -40, 0, -16, 0, -16, 16, -24, 8, -32, 16, -40, 16),
                cuboid("cuboid", -16, 16, 0, 32),
                cuboid("cuboid-neg", -33, -33, -17, -17)
        );
        int min = -56;
        int max = 55;
        ChunkHashTable table = createTable(backing, regions, min, min, max, max);

        for (int x = min; x <= max; x++) {
            for (int z = min; z <= max; z++) {
                assertMatchesContains(table, regions, x, z);
            }
        }
    }
}
