package com.RobinNotBad.BiliClient.service;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.*;

/** Only synthetic paths; use the same metadata policy as the API 19 production path. */
public class AudioCachePathsTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    private File root(String name) throws Exception {
        return temporary.newFolder(name).getCanonicalFile();
    }

    private static File mkdir(File parent, String name) {
        File dir = new File(parent, name);
        assertTrue(dir.mkdir());
        return dir;
    }

    @Test public void appDataAliasIsAllowedButCacheDirectoryAliasesAreNot() throws Exception {
        File data = root("data");
        File cache = mkdir(data, "cache");
        File audio = mkdir(cache, AudioCachePaths.DIRECTORY);
        File dataAlias = new File(temporary.getRoot().getCanonicalFile(), "data-alias");
        Files.createSymbolicLink(dataAlias.toPath(), data.toPath());
        File aliasAudio = new File(new File(dataAlias, "cache"), AudioCachePaths.DIRECTORY);
        assertTrue(AudioCachePaths.ownedDirectory(data, audio));
        assertTrue(AudioCachePaths.ownedDirectory(dataAlias, aliasAudio));
        assertTrue(AudioCachePaths.ownedDirectory(data, aliasAudio));
        assertTrue(AudioCachePaths.ownedDirectory(dataAlias, audio));

        File elsewhere = root("unowned");
        File outsideAudio = mkdir(elsewhere, AudioCachePaths.DIRECTORY);
        File otherData = root("other-data");
        File cacheLink = new File(otherData, "cache");
        Files.createSymbolicLink(cacheLink.toPath(), elsewhere.toPath());
        assertFalse(AudioCachePaths.ownedDirectory(otherData, new File(cacheLink, AudioCachePaths.DIRECTORY)));
        assertFalse(AudioCachePaths.ownedDirectory(data, outsideAudio));

        File third = root("third-data");
        File thirdCache = mkdir(third, "cache");
        File audioLink = new File(thirdCache, AudioCachePaths.DIRECTORY);
        Files.createSymbolicLink(audioLink.toPath(), outsideAudio.toPath());
        assertFalse(AudioCachePaths.ownedDirectory(third, audioLink));
        assertTrue(outsideAudio.isDirectory());
    }

    @Test public void onlyRegularOwnedFilesOrProvenMissingPrefixCanBeUsed() throws Exception {
        File data = root("data");
        File cache = mkdir(data, "cache");
        File audio = mkdir(cache, AudioCachePaths.DIRECTORY);
        File genuine = new File(audio, "1.m4s");
        assertTrue(AudioCachePaths.ownedFile(data, audio, genuine, 1, true));
        assertFalse(AudioCachePaths.ownedFile(data, audio, genuine, 1, false));
        assertFalse("path check is read-only", genuine.exists());
        assertTrue(genuine.createNewFile());
        assertTrue(AudioCachePaths.ownedFile(data, audio, genuine, 1, false));

        File nonregular = mkdir(audio, "2.m4s");
        File sentinel = new File(nonregular, "child.keep");
        Files.write(sentinel.toPath(), new byte[]{7});
        assertFalse(AudioCachePaths.ownedFile(data, audio, nonregular, 2, true));
        assertFalse(AudioCachePaths.ownedFile(data, audio, nonregular, 2, false));

        File outside = root("outside");
        File outsideFile = new File(outside, "3.m4s");
        Files.write(outsideFile.toPath(), new byte[]{9});
        File fileLink = new File(audio, "3.m4s");
        Files.createSymbolicLink(fileLink.toPath(), outsideFile.toPath());
        assertFalse(AudioCachePaths.ownedFile(data, audio, fileLink, 3, true));
        File dangling = new File(audio, "4.m4s");
        File absent = new File(outside, "missing");
        Files.createSymbolicLink(dangling.toPath(), absent.toPath());
        assertFalse(AudioCachePaths.ownedFile(data, audio, dangling, 4, true));
        assertFalse(absent.exists());

        File wrongName = new File(audio, "05.m4s");
        assertFalse(AudioCachePaths.ownedFile(data, audio, wrongName, 5, true));
        assertFalse(AudioCachePaths.ownedFile(data, audio, outsideFile, 3, true));
        assertEquals(7, Files.readAllBytes(sentinel.toPath())[0]);
        assertEquals(9, Files.readAllBytes(outsideFile.toPath())[0]);
    }

    @Test public void missingAudioDirectoryIsReadOnlyAndDanglingLinkIsNotMissing() throws Exception {
        File data = root("data");
        File cache = mkdir(data, "cache");
        File audio = new File(cache, AudioCachePaths.DIRECTORY);
        assertTrue(AudioCachePaths.ownedDirectory(data, audio));
        assertFalse(audio.exists());
        File outside = root("outside");
        File absent = new File(outside, "missing");
        Files.createSymbolicLink(audio.toPath(), absent.toPath());
        assertFalse(AudioCachePaths.ownedDirectory(data, audio));
        assertFalse(absent.exists());
        assertFalse(AudioCachePaths.ownedDirectory(null, audio));
    }
}
