package com.brooswit.personalendislands;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Which islands server start finds on disk. Opening them is covered by {@code RestartCheckGameTests}. */
class IslandLoaderTest {

    @TempDir
    Path world;

    @Test
    void aWorldWithoutIslandsHasNone() {
        assertEquals(List.of(), IslandLoader.findIslandOwners(IslandIds.islandsFolder(world)));
    }

    @Test
    void findsEveryIslandFolderAndNothingElse() throws IOException {
        UUID first = UUID.fromString("00000000-0000-4000-8000-000000000001");
        UUID second = UUID.fromString("00000000-0000-4000-8000-000000000002");
        UUID onlyAFile = UUID.fromString("00000000-0000-4000-8000-000000000003");
        Path folder = IslandIds.islandsFolder(world);
        Files.createDirectories(folder.resolve(IslandIds.dimensionKey(second).location().getPath()));
        Files.createDirectories(folder.resolve(IslandIds.dimensionKey(first).location().getPath()));
        Files.createDirectories(folder.resolve("island_not-a-player"));
        Files.createDirectories(folder.resolve("something_else"));
        Files.writeString(folder.resolve(IslandIds.dimensionKey(onlyAFile).location().getPath()), "a file, not an island");

        assertEquals(List.of(first, second), IslandLoader.findIslandOwners(folder));
    }
}
